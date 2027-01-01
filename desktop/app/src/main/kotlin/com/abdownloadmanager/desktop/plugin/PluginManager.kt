package com.abdownloadmanager.desktop.plugin

import com.abdownloadmanager.resources.Res
import ir.amirab.util.compose.StringSource
import ir.amirab.util.compose.asStringSource
import ir.amirab.util.compose.asStringSourceWithARgs
import ir.amirab.util.compose.resources.MyStringResource
import ir.amirab.downloader.downloaditem.IDownloadCredentials
import ir.amirab.downloader.downloaditem.IDownloadItem
import ir.amirab.downloader.downloaditem.hls.HLSDownloadCredentials
import ir.amirab.downloader.downloaditem.http.HttpDownloadCredentials
import ir.amirab.downloader.downloaditem.http.IHttpBasedDownloadCredentials
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.MissingFieldException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.mozilla.javascript.RhinoException
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.ConcurrentHashMap

class Plugin(
    val manifest: PluginManifest,
    val fingerprint: String,
    val undeclared: MutableSet<String>,
    val notes: List<StringSource>,
    val sandbox: PluginSandbox,
) {
    fun runs(state: PluginState?): Boolean {
        return state != null && state.enabled && state.acceptedFingerprint == fingerprint && undeclared.isEmpty()
    }

    fun changed(state: PluginState?): Boolean {
        return state != null && state.acceptedFingerprint.isNotEmpty() && state.acceptedFingerprint != fingerprint
    }

    fun access(state: PluginState?): List<PluginAccess> {
        val previous = state?.takeIf(::changed)
        return PluginPermission.entries.filter { it.id in manifest.permissions }.map { permission ->
            PluginAccess(
                permission = permission,
                isNew = previous != null && permission.id !in previous.acceptedPermissions,
                newHosts = if (previous != null && permission == PluginPermission.Network) {
                    manifest.hosts - previous.acceptedHosts.toSet()
                } else {
                    emptyList()
                },
            )
        }
    }

    fun accept(state: PluginState): PluginState {
        return state.copy(
            enabled = true,
            acceptedFingerprint = fingerprint,
            acceptedPermissions = manifest.permissions,
            acceptedHosts = manifest.hosts,
            undeclared = emptyList(),
        )
    }
}

class PluginAccess(
    val permission: PluginPermission,
    val isNew: Boolean,
    val newHosts: List<String>,
)

class PluginAnswer(
    val plugin: PluginManifest,
    val value: JsonElement,
)

class PluginBatch(
    val plugin: PluginManifest,
    val folder: String?,
    val links: List<PluginLink>,
) {
    fun credentials(original: IDownloadCredentials?): List<IDownloadCredentials> {
        val first = original as? IHttpBasedDownloadCredentials
        val kept = first?.takeIf { PluginPermission.Credentials.id in plugin.permissions }
        return links.map { entry ->
            val link = entry.link + PLUGIN_MARK + "=" + entry.name.orEmpty().percentEncoded()
            if (entry.hls) {
                HLSDownloadCredentials(kept?.headers, kept?.username, kept?.password, first?.userAgent, link)
            } else {
                HttpDownloadCredentials(link, kept?.headers, kept?.username, kept?.password, userAgent = first?.userAgent)
            }
        }
    }
}

class PluginActivity(
    val time: Long,
    val message: StringSource,
)

private const val REFRESH_INTERVAL_MS = 2_000L
private const val MAX_RESPONSE_BYTES = 2L * 1024 * 1024
private const val MAX_FILE_BYTES = 1024L * 1024
private const val MAX_NAME_CHARS = 60
private const val CALL_TIMEOUT_MS = 120_000L
private const val MAX_BATCH_LINKS = 500
private const val MAX_ACTIVITY_LINES = 5
private const val EXPAND_HOOK = "expand"
private const val COMPLETED_HOOK = "completed"
private val pluginIdPattern = Regex("[a-z0-9_-]+")
private val hostPattern = Regex("([a-z0-9-]+\\.)+[a-z][a-z0-9-]*")
private val requestToken = Regex("[A-Za-z0-9_-]+")
private val bodyMethods = listOf("POST", "PUT", "PATCH")
private const val MANIFEST_FILE = "plugin.json"
private const val SCRIPT_FILE = "main.js"

class PluginManager(
    val pluginsDir: File,
    private val json: Json,
    client: OkHttpClient,
    val storage: PluginSettingsStorage,
    val updatesFolder: String,
) {
    private val client = client.forPluginRequests()
    private val calls = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var signature: List<String>? = null

    @Volatile
    private var lastRefresh = 0L

    private val _plugins = MutableStateFlow<List<Plugin>>(emptyList())
    val plugins = _plugins.asStateFlow()
    val rejected = MutableStateFlow<Map<String, StringSource>>(emptyMap())
    val review = MutableStateFlow(false)
    val activities = MutableStateFlow<Map<String, List<PluginActivity>>>(emptyMap())
    val batches = MutableSharedFlow<PluginBatch>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    init {
        refresh()
    }

    @Synchronized
    fun refresh() {
        lastRefresh = System.currentTimeMillis()
        val folders = (pluginsDir.listFiles() ?: if (pluginsDir.exists()) return else emptyArray())
            .filter { it.isDirectory }
            .sortedBy { it.name }
        val currentSignature = folders.map { folder ->
            listOf(MANIFEST_FILE, SCRIPT_FILE).joinToString(separator = "|", prefix = "${folder.name}|") { fileName ->
                File(folder, fileName).let { "${it.lastModified()}:${it.length()}" }
            }
        }
        if (currentSignature != signature) {
            signature = currentSignature
            val loaded = folders.map { it.name.clean() to runCatching { load(it) } }
            _plugins.value = loaded.mapNotNull { it.second.getOrNull() }
            rejected.value = loaded.mapNotNull { (folder, result) ->
                result.exceptionOrNull()?.let {
                    folder to ((it as? PluginRejected)?.reason ?: (it.message ?: it.javaClass.simpleName).clean().asStringSource())
                }
            }.toMap()
        }
        reconcile()
    }

    suspend fun refreshIfStale() {
        if (System.currentTimeMillis() - lastRefresh > REFRESH_INTERVAL_MS) {
            withContext(Dispatchers.IO) { refresh() }
        }
    }

    private fun need(valid: Boolean, reason: MyStringResource, args: Map<String, String> = emptyMap()) {
        if (!valid) {
            throw PluginRejected(reason.asStringSourceWithARgs(args))
        }
    }

    private fun read(folder: File, name: String): ByteArray {
        val file = File(folder, name)
        need(
            file.isFile && file.length() <= MAX_FILE_BYTES,
            Res.string.settings_plugin_rejected_file,
            Res.string.settings_plugin_rejected_file_createArgs(file = name),
        )
        return file.readBytes()
    }

    @OptIn(ExperimentalSerializationApi::class)
    private inline fun <reified T> decode(text: String): T {
        return try {
            json.decodeFromString<T>(text)
        } catch (e: MissingFieldException) {
            throw PluginRejected(
                Res.string.settings_plugin_rejected_missing.asStringSourceWithARgs(
                    Res.string.settings_plugin_rejected_missing_createArgs(fields = e.missingFields.joinToString())
                )
            )
        } catch (e: SerializationException) {
            throw PluginRejected(
                Res.string.settings_plugin_rejected_manifest.asStringSourceWithARgs(
                    Res.string.settings_plugin_rejected_manifest_createArgs(detail = e.message.orEmpty().lineSequence().first().clean())
                )
            )
        }
    }

    private fun load(folder: File): Plugin {
        val manifestBytes = read(folder, MANIFEST_FILE)
        val scriptBytes = read(folder, SCRIPT_FILE)
        val manifestText = manifestBytes.decodeToString().removePrefix("\uFEFF")
        val api = decode<PluginApiLevel>(manifestText).api
        need(
            api in 1..PLUGIN_API,
            Res.string.settings_plugin_rejected_api,
            Res.string.settings_plugin_rejected_api_createArgs(api = "$api", supported = "$PLUGIN_API"),
        )
        val manifest = decode<PluginManifest>(manifestText).let { raw ->
            raw.copy(
                name = raw.name.clean().take(MAX_NAME_CHARS).trim(),
                version = raw.version.clean(),
                author = raw.author.clean(),
                description = raw.description.clean(),
                settings = raw.settings.map { it.copy(title = it.title.clean(), description = it.description.clean()) },
            )
        }
        val id = manifest.id
        need(pluginIdPattern.matches(id) && id == folder.name, Res.string.settings_plugin_rejected_id)
        need(
            listOf(manifest.name, manifest.version, manifest.author, manifest.description).none { it.isEmpty() },
            Res.string.settings_plugin_rejected_fields,
        )
        need(
            manifest.permissions.all { name -> PluginPermission.entries.any { it.id == name } },
            Res.string.settings_plugin_rejected_permissions,
            Res.string.settings_plugin_rejected_permissions_createArgs(
                permissions = PluginPermission.entries.joinToString { it.id },
            ),
        )
        need(manifest.hosts.all(hostPattern::matches), Res.string.settings_plugin_rejected_hosts)
        need(
            manifest.settings.map { it.key }.let { keys -> keys.none { it.isBlank() } && keys.distinct().size == keys.size },
            Res.string.settings_plugin_rejected_settings,
        )
        val fingerprint = fingerprintOf(manifestBytes, scriptBytes)
        plugins.value.firstOrNull { it.manifest.id == id && it.fingerprint == fingerprint }?.let { return it }
        val source = scriptBytes.decodeToString()
        val undeclared = ConcurrentHashMap.newKeySet<String>()
        val (sandbox, scan) = try {
            PluginSandbox(
                name = manifest.name,
                source = source,
                permissions = manifest.permissions,
                http = { send(manifest, it) },
                warn = { record(manifest, it.clean().asStringSource()) },
                add = { text ->
                    val batch = batch(manifest, json.parseToJsonElement(text))
                    batch.links.isNotEmpty() && batches.tryEmit(batch)
                },
                denied = { permission ->
                    undeclared += permission
                    storage.data.update { states ->
                        states[id]?.takeIf { it.acceptedFingerprint == fingerprint }
                            ?.let { states + (id to it.copy(enabled = false, undeclared = undeclared.toList())) } ?: states
                    }
                    review.value = true
                    throw PluginException(
                        manifest.name,
                        Res.string.settings_plugin_error_undeclared.asStringSourceWithARgs(
                            Res.string.settings_plugin_error_undeclared_createArgs(permission = permission)
                        ),
                    )
                },
            ) to scanPlugin(source, manifest.permissions)
        } catch (e: RhinoException) {
            throw PluginRejected(e.describe())
        } catch (e: StackOverflowError) {
            throw PluginRejected(Res.string.settings_plugin_rejected_depth.asStringSource())
        }
        undeclared += scan.undeclared
        undeclared += storage.data.value[id]?.takeIf { it.acceptedFingerprint == fingerprint }?.undeclared.orEmpty()
        return Plugin(manifest, fingerprint, undeclared, manifest.notes(scan.functions), sandbox)
    }

    private fun reconcile() {
        var paused = false
        storage.data.update { states ->
            val updated = plugins.value.mapNotNull { plugin ->
                val manifest = plugin.manifest
                val state = states[manifest.id]?.takeIf { it.enabled && !plugin.runs(it) } ?: return@mapNotNull null
                val grows = state.acceptedFingerprint.isEmpty() || plugin.undeclared.isNotEmpty() ||
                    !state.acceptedPermissions.containsAll(manifest.permissions) ||
                    !state.acceptedHosts.containsAll(manifest.hosts)
                manifest.id to if (state.autoUpdate && !grows) plugin.accept(state) else state.copy(enabled = false)
            } + rejected.value.keys.mapNotNull { folder ->
                states[folder]?.takeIf { it.enabled && !it.autoUpdate }?.let { folder to it.copy(enabled = false) }
            }
            paused = updated.any { !it.second.enabled }
            val present = plugins.value.map { it.manifest.id } + rejected.value.keys
            val gone = (states - present.toSet()).filterValues { it.enabled || it.autoUpdate }
            states + updated + gone.mapValues { it.value.copy(enabled = false, autoUpdate = false) }
        }
        if (paused) {
            review.value = true
        }
    }

    private fun listeners(hook: String): List<Pair<Plugin, PluginState>> {
        val states = storage.data.value
        return plugins.value.filter { hook in it.manifest.permissions }.mapNotNull { plugin ->
            states[plugin.manifest.id]?.takeIf(plugin::runs)?.let { plugin to it }
        }
    }

    private suspend fun run(plugin: Plugin, state: PluginState, hook: String, arguments: List<Any?>, file: File? = null): JsonElement? {
        val manifest = plugin.manifest
        val settings = manifest.settings.associate { it.key to state.values[it.key].orEmpty().trim() }
        val call = calls.async { runInterruptible { plugin.sandbox.call(hook, arguments + settings, file) } }
        val value = try {
            withTimeout(CALL_TIMEOUT_MS) { call.await() }
        } catch (e: TimeoutCancellationException) {
            fail(manifest, Res.string.settings_plugin_error_timeout.asStringSource())
        } catch (e: Exception) {
            if (e is PluginException || (e is IOException && e !is InterruptedIOException)) {
                record(manifest, e.message.orEmpty().removePrefix("${manifest.name}: ").clean().asStringSource())
            }
            throw e
        } finally {
            call.cancel()
        }
        return value?.let(json::parseToJsonElement)
    }

    suspend fun call(hook: String, vararg arguments: Any?): PluginAnswer? {
        refreshIfStale()
        for ((plugin, state) in listeners(hook)) {
            return PluginAnswer(plugin.manifest, run(plugin, state, hook, arguments.toList()) ?: continue)
        }
        return null
    }

    suspend fun expand(link: String): PluginBatch? {
        if (PLUGIN_MARK in link) return null
        return try {
            call(EXPAND_HOOK, link)?.let { batch(it.plugin, it.value) }?.takeIf { it.links.isNotEmpty() }
        } catch (e: PluginException) {
            null
        } catch (e: IOException) {
            null
        }
    }

    suspend fun completed(item: IDownloadItem, file: File) {
        if (item.folder == updatesFolder) return
        refreshIfStale()
        val download = mapOf("link" to item.link.substringBefore(PLUGIN_MARK), "name" to item.name, "size" to file.length())
        for ((plugin, state) in listeners(COMPLETED_HOOK)) {
            runCatching { run(plugin, state, COMPLETED_HOOK, listOf(download), file.takeIf { it.isFile }) }
                .onFailure { if (it is CancellationException) throw it }
        }
    }

    private fun batch(manifest: PluginManifest, value: JsonElement): PluginBatch {
        val fields = value as? JsonObject
        val entries = ((fields?.get("links") ?: value) as? JsonArray)?.takeIf { it.size <= MAX_BATCH_LINKS } ?: fail(
            manifest,
            Res.string.settings_plugin_error_links.asStringSourceWithARgs(
                Res.string.settings_plugin_error_links_createArgs(max = "$MAX_BATCH_LINKS")
            ),
        )
        val links = entries.mapIndexed { index, entry ->
            entry.toPluginLink(manifest) ?: fail(
                manifest,
                Res.string.settings_plugin_error_entry.asStringSourceWithARgs(
                    Res.string.settings_plugin_error_entry_createArgs(entry = "${index + 1}")
                ),
            )
        }
        if (links.isNotEmpty()) {
            record(
                manifest,
                Res.string.settings_plugin_activity_proposed.asStringSourceWithARgs(
                    Res.string.settings_plugin_activity_proposed_createArgs(count = "${links.size}")
                ),
            )
        }
        return PluginBatch(manifest, fields?.get("folder").stringOrNull()?.fileName(), links)
    }

    fun record(manifest: PluginManifest, message: StringSource) {
        val entry = PluginActivity(System.currentTimeMillis(), message)
        activities.update { it + (manifest.id to (it[manifest.id].orEmpty() + entry).takeLast(MAX_ACTIVITY_LINES)) }
    }

    fun fail(manifest: PluginManifest, message: StringSource): Nothing {
        record(manifest, message)
        throw PluginException(manifest.name, message)
    }

    private fun send(manifest: PluginManifest, request: PluginHttpRequest): PluginHttpResponse {
        val url = request.url.toHttpUrlOrNull()
            ?: throw PluginException(manifest.name, Res.string.settings_plugin_error_http.asStringSource())
        val method = request.method
        if (!url.isHttps || url.host !in manifest.hosts || !requestToken.matches(method)) {
            throw PluginException(
                manifest.name,
                Res.string.settings_plugin_error_request.asStringSourceWithARgs(
                    Res.string.settings_plugin_error_request_createArgs(url = url.redact())
                ),
            )
        }
        request.headers.entries.firstOrNull { (key, value) ->
            !requestToken.matches(key) || !value.all { it == '\t' || it in ' '..'~' }
        }?.let {
            throw PluginException(
                manifest.name,
                Res.string.settings_plugin_error_header.asStringSourceWithARgs(
                    Res.string.settings_plugin_error_header_createArgs(header = it.key.clean())
                ),
            )
        }
        val body = request.json?.encodeToByteArray()?.toRequestBody("application/json".toMediaType())
            ?: request.form.takeIf { it.isNotEmpty() || method in bodyMethods }?.let { form ->
                FormBody.Builder().apply { form.forEach { (key, value) -> add(key, value) } }.build()
            }
        val call = client.newCall(
            Request.Builder()
                .url(url)
                .apply {
                    request.headers.filterKeys { !it.equals("Host", true) }.forEach { (key, value) -> header(key, value) }
                }
                .method(method, body)
                .build()
        )
        return call.execute().use { response ->
            val source = response.body.source()
            val truncated = source.request(MAX_RESPONSE_BYTES + 1)
            PluginHttpResponse(
                response.code,
                source.buffer.readString(
                    minOf(source.buffer.size, MAX_RESPONSE_BYTES),
                    response.body.contentType()?.charset() ?: Charsets.UTF_8,
                ),
                response.headers.toMultimap().mapValues { it.value.joinToString(", ") },
                truncated,
            )
        }
    }
}
