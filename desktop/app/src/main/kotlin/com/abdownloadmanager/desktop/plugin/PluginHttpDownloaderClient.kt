package com.abdownloadmanager.desktop.plugin

import com.abdownloadmanager.resources.Res
import io.lindstrom.m3u8.model.MediaPlaylist
import io.lindstrom.m3u8.model.MediaSegment
import io.lindstrom.m3u8.parser.MediaPlaylistParser
import io.lindstrom.m3u8.parser.ParsingMode
import ir.amirab.downloader.connection.Connection
import ir.amirab.downloader.connection.HttpDownloaderClient
import ir.amirab.downloader.connection.response.HttpResponseInfo
import ir.amirab.downloader.downloaditem.IDownloadItem
import ir.amirab.downloader.downloaditem.hls.IHLSCredentials
import ir.amirab.downloader.downloaditem.http.HttpDownloadCredentials
import ir.amirab.downloader.downloaditem.http.IHttpBasedDownloadCredentials
import ir.amirab.downloader.downloaditem.http.IHttpDownloadCredentials
import ir.amirab.util.compose.StringSource
import ir.amirab.util.compose.asStringSource
import ir.amirab.util.compose.asStringSourceWithARgs
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okio.Buffer
import okio.buffer
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap

private const val RESOLVE_HOOK = "resolve"
private const val RESOLVED_LINK_TTL_MS = 30 * 60 * 1000L
private const val UNRESOLVED_LINK_TTL_MS = 5_000L
private const val RETRY_LINK_TTL_MS = 1_000L
private const val MAX_PLAYLIST_BYTES = 16L * 1024 * 1024

private class Route(
    val key: String,
    val plugin: PluginManifest?,
    val credentials: HttpDownloadCredentials,
    val name: String?,
)

class PluginHttpDownloaderClient(
    private val client: HttpDownloaderClient,
    private val resolvedClient: HttpDownloaderClient,
    private val plugins: PluginManager,
) : HttpDownloaderClient() {
    private val links = ConcurrentHashMap<String, Pair<Result<PluginLink?>, Long>>()

    @Volatile
    private var linksOwner: Any? = null

    override suspend fun actualHead(
        credentials: IHttpDownloadCredentials,
        start: Long?,
        end: Long?,
    ): HttpResponseInfo {
        val route = route(credentials) ?: return client.head(credentials, start, end)
        return checked(route, guarded(route) { resolvedClient.head(route.credentials, start, end) })
    }

    override suspend fun actualConnect(
        credentials: IHttpBasedDownloadCredentials,
        start: Long?,
        end: Long?,
    ): Connection<HttpResponseInfo> {
        val route = route(credentials) ?: return client.connect(credentials, start, end)
        val connection = guarded(route) { resolvedClient.connect(route.credentials, start, end) }
        val response = checked(route, connection.responseInfo)
        if (credentials !is IHLSCredentials || !response.isSuccessFul) {
            return connection.copy(responseInfo = response)
        }
        val text = connection.source.buffer().use { if (it.request(MAX_PLAYLIST_BYTES + 1)) null else it.readUtf8() }
        val playlist = text?.let { runCatching { markSegments(it, response.requestUrl.toHttpUrl()) }.getOrNull() }
            ?: refuse(route.plugin, Res.string.settings_plugin_error_playlist.asStringSource())
        return Connection(
            source = Buffer().write(playlist),
            contentLength = playlist.size.toLong(),
            responseInfo = response.copy(responseHeaders = response.responseHeaders + ("content-length" to "${playlist.size}")),
        )
    }

    private fun markSegments(text: String, base: HttpUrl): ByteArray {
        val parser = MediaPlaylistParser(ParsingMode.LENIENT)
        val playlist = parser.readPlaylist(text)
        val segments = playlist.mediaSegments().map { segment ->
            val url = requireNotNull(base.resolve(segment.uri())).newBuilder().fragment(null)
            MediaSegment.builder().from(segment).uri("$url$PLUGIN_MARK").build()
        }
        return parser.writePlaylistAsString(MediaPlaylist.builder().from(playlist).mediaSegments(segments).build())
            .encodeToByteArray()
    }

    private suspend fun route(credentials: IHttpBasedDownloadCredentials): Route? {
        if ((credentials as? IDownloadItem)?.folder == plugins.updatesFolder) return null
        val pieces = credentials.link.split(PLUGIN_MARK, limit = 2)
        val mark = pieces.getOrNull(1)
        val answer = if (mark == "") null else resolve(pieces[0])
        if (answer == null && mark == null) return null
        val forward = answer == null || PluginPermission.Credentials.id in answer.plugin.permissions
        val name = answer?.name ?: mark?.drop(1)?.let { runCatching { URLDecoder.decode(it, Charsets.UTF_8) }.getOrNull() }
        return Route(
            key = pieces[0],
            plugin = answer?.plugin,
            credentials = HttpDownloadCredentials(
                link = answer?.link ?: pieces[0],
                headers = credentials.headers.takeIf { forward },
                username = credentials.username.takeIf { forward },
                password = credentials.password.takeIf { forward },
                userAgent = credentials.userAgent,
            ),
            name = name?.fileName(),
        )
    }

    private fun refuse(plugin: PluginManifest?, reason: StringSource): Nothing {
        if (plugin != null) plugins.fail(plugin, reason)
        throw PluginException(reason.getString())
    }

    private inline fun <T> guarded(route: Route, request: () -> T): T {
        return try {
            request()
        } catch (e: PluginLinkRefused) {
            refuse(route.plugin, Res.string.settings_plugin_error_link.asStringSource())
        }
    }

    private fun checked(route: Route, response: HttpResponseInfo): HttpResponseInfo {
        if (!response.isSuccessFul) {
            links.remove(route.key)
        }
        val name = route.name?.let { "content-disposition" to "attachment; filename*=UTF-8''${it.percentEncoded()}" }
        val headers = if (route.plugin == null) response.responseHeaders else response.responseHeaders - "etag"
        return response.copy(responseHeaders = headers + listOfNotNull(name))
    }

    private suspend fun resolve(link: String): PluginLink? {
        plugins.refreshIfStale()
        val owner = plugins.plugins.value to plugins.storage.data.value
        synchronized(links) {
            if (owner != linksOwner) {
                links.clear()
                linksOwner = owner
            }
        }
        links[link]?.takeIf { it.second > System.currentTimeMillis() }?.let { return it.first.getOrThrow() }
        val outcome = try {
            Result.success(askPlugins(link))
        } catch (e: PluginException) {
            Result.failure(e)
        } catch (e: PluginRetry) {
            Result.failure(e)
        }
        val now = System.currentTimeMillis()
        synchronized(links) {
            links.values.removeIf { it.second <= now }
            if (owner == (plugins.plugins.value to plugins.storage.data.value)) {
                links[link] = outcome to now + when {
                    outcome.getOrNull() != null -> RESOLVED_LINK_TTL_MS
                    outcome.exceptionOrNull() is PluginRetry -> RETRY_LINK_TTL_MS
                    else -> UNRESOLVED_LINK_TTL_MS
                }
            }
        }
        return outcome.getOrThrow()
    }

    private suspend fun askPlugins(link: String): PluginLink? {
        val answer = plugins.call(RESOLVE_HOOK, link) ?: return null
        if ((answer.value as? JsonObject)?.get("kind").let { it != null && it !is JsonNull }) {
            plugins.fail(answer.plugin, Res.string.settings_plugin_error_kind.asStringSource())
        }
        val resolved = answer.value.toPluginLink(answer.plugin)
            ?: plugins.fail(answer.plugin, Res.string.settings_plugin_error_link.asStringSource())
        plugins.record(
            answer.plugin,
            Res.string.settings_plugin_activity_resolved.asStringSourceWithARgs(
                Res.string.settings_plugin_activity_resolved_createArgs(host = link.toHttpUrlOrNull()?.host.orEmpty())
            ),
        )
        return resolved
    }
}
