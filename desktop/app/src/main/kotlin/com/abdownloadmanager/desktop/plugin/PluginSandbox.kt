package com.abdownloadmanager.desktop.plugin

import com.abdownloadmanager.resources.Res
import ir.amirab.util.compose.StringSource
import ir.amirab.util.compose.asStringSource
import ir.amirab.util.compose.asStringSourceWithARgs
import org.mozilla.javascript.BaseFunction
import org.mozilla.javascript.Context
import org.mozilla.javascript.ContextFactory
import org.mozilla.javascript.Function
import org.mozilla.javascript.JavaScriptException
import org.mozilla.javascript.NativeArray
import org.mozilla.javascript.NativeJSON
import org.mozilla.javascript.RhinoException
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject
import org.mozilla.javascript.Undefined
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.HexFormat
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

class PluginHttpRequest(
    val method: String,
    val url: String,
    val headers: Map<String, String>,
    val form: Map<String, String>,
    val json: String?,
)

class PluginHttpResponse(
    val status: Int,
    val body: String,
    val headers: Map<String, String> = emptyMap(),
    val truncated: Boolean = false,
)

private class PluginAbort(cause: Throwable) : Error(cause)

private const val INSTRUCTION_BUDGET = 20_000_000L
private const val MAX_SLEEP_MS = 30_000L
private const val MAX_STACK_DEPTH = 500
private const val MAX_STORED_CHARS = 1024 * 1024
private const val MAX_FILE_TEXT_BYTES = 1024 * 1024
private const val SCRIPT_NAME = "main.js"
private val httpOptions = listOf("method", "url", "headers", "form", "json")
private val bodilessMethods = listOf("GET", "HEAD")
private val hashNames = mapOf("md5" to "MD5", "sha1" to "SHA-1", "sha256" to "SHA-256", "sha512" to "SHA-512")

fun RhinoException.describe(): StringSource {
    val detail = details().removePrefix("Error: ").clean()
    if (this is JavaScriptException || lineNumber() <= 0 || sourceName() != SCRIPT_NAME) return detail.asStringSource()
    return Res.string.settings_plugin_rejected_script.asStringSourceWithARgs(
        Res.string.settings_plugin_rejected_script_createArgs(line = "${lineNumber()}", detail = detail)
    )
}

class PluginSandbox(
    private val name: String,
    private val source: String,
    private val permissions: List<String>,
    private val http: (PluginHttpRequest) -> PluginHttpResponse,
    private val warn: (String) -> Unit,
    private val add: (String) -> Boolean,
    private val denied: (String) -> Nothing,
) {
    private val memory = ConcurrentHashMap<String, String>()

    init {
        Run().call { it.compileString(source, SCRIPT_NAME, 1, null) }
    }

    fun call(function: String, arguments: List<Any?>, file: File? = null): String? {
        try {
            return Run().call { cx ->
                var added = false
                val scope = cx.initSafeStandardObjects()
                scope.defineFunction("http") { args -> callHttp(cx, scope, args) }
                scope.defineFunction("sleep") { args ->
                    Thread.sleep(Context.toNumber(args.firstOrNull()).toLong().coerceIn(0, MAX_SLEEP_MS))
                }
                scope.defineFunction("retry") { args ->
                    throw PluginRetry("$name: ${Context.toString(args.firstOrNull()).clean()}")
                }
                scope.defineFunction("warn") { args -> warn(Context.toString(args.firstOrNull())) }
                scope.defineFunction("load") { args -> memory[Context.toString(args.firstOrNull())] }
                scope.defineFunction("save") { args -> store(Context.toString(args.getOrNull(0)), args.getOrNull(1)) }
                scope.defineFunction("add") { args ->
                    !added && add(json(cx, scope, args.firstOrNull()) ?: "null").also { added = it }
                }
                scope.defineFunction("fileText") { file?.inputStream()?.use { String(it.readNBytes(MAX_FILE_TEXT_BYTES)) } }
                scope.defineFunction("fileHash") { args ->
                    val algorithm = hashNames[Context.toString(args.firstOrNull()).lowercase().replace("-", "")]
                        ?: throw PluginException(name, Res.string.settings_plugin_error_hash.asStringSource())
                    file?.let { hash(it, algorithm) }
                }
                PluginPermission.entries.filter { it.id !in permissions }.forEach { permission ->
                    permission.functions.forEach { scope.defineFunction(it) { denied(permission.id) } }
                }
                val own = cx.newObject(scope).apply {
                    prototype = null
                    parentScope = scope
                }
                cx.compileString(source, SCRIPT_NAME, 1, null).exec(cx, own, scope)
                val target = own.get(function, own) as? Function ?: scope.get(function, scope) as? Function
                val result = target?.call(cx, own, scope, arguments.map { toScript(cx, scope, it) }.toTypedArray())
                if (result == null || result == false || Undefined.isUndefined(result)) null else json(cx, scope, result) ?: "null"
            }
        } catch (e: PluginAbort) {
            throw when (val cause = e.cause) {
                is IOException, is InterruptedException, is PluginException -> cause
                is RhinoException -> PluginException(name, cause.describe())
                else -> PluginException("$name: ${cause?.message.orEmpty().clean()}")
            }
        } catch (e: RhinoException) {
            throw PluginException(name, e.describe())
        } catch (e: InterruptedException) {
            throw e
        } catch (e: Throwable) {
            throw PluginException("$name: ${e.javaClass.simpleName}")
        }
    }

    private fun store(key: String, value: Any?) {
        if (value == null || Undefined.isUndefined(value)) {
            memory.remove(key)
            return
        }
        val text = (value as? CharSequence)?.toString()
            ?: throw PluginException(name, Res.string.settings_plugin_error_save.asStringSource())
        val others = memory.entries.sumOf { if (it.key == key) 0 else it.key.length + it.value.length }
        if (others + key.length + text.length > MAX_STORED_CHARS) {
            throw PluginException(name, Res.string.settings_plugin_error_storage.asStringSource())
        }
        memory[key] = text
    }

    private fun hash(file: File, algorithm: String): String {
        val digest = MessageDigest.getInstance(algorithm)
        file.inputStream().use { input ->
            val block = ByteArray(65536)
            while (true) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                val read = input.read(block)
                if (read < 0) break
                digest.update(block, 0, read)
            }
        }
        return HexFormat.of().formatHex(digest.digest())
    }

    private fun callHttp(cx: Context, scope: Scriptable, args: Array<Any?>): Any {
        val request = args.firstOrNull() as? Scriptable ?: badRequest()
        request.ids.firstOrNull { "$it" !in httpOptions }?.let {
            throw PluginException(
                name,
                Res.string.settings_plugin_error_http_option.asStringSourceWithARgs(
                    Res.string.settings_plugin_error_http_option_createArgs(option = "$it".clean())
                ),
            )
        }
        val method = (request.text("method") ?: "GET").uppercase()
        val form = request.texts("form")
        val json = request.value("json")?.let { json(cx, scope, it) ?: badRequest() }
        if ((json != null && form.isNotEmpty()) || ((json != null || form.isNotEmpty()) && method in bodilessMethods)) {
            throw PluginException(name, Res.string.settings_plugin_error_http_body.asStringSource())
        }
        val response = try {
            http(PluginHttpRequest(method, request.text("url") ?: badRequest(), request.texts("headers"), form, json))
        } catch (e: IOException) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            PluginHttpResponse(0, e.message.orEmpty())
        }
        return cx.newObject(scope).also {
            ScriptableObject.putProperty(it, "status", response.status)
            ScriptableObject.putProperty(it, "body", response.body)
            ScriptableObject.putProperty(it, "headers", toScript(cx, scope, response.headers))
            ScriptableObject.putProperty(it, "truncated", response.truncated)
        }
    }

    private fun badRequest(): Nothing = throw PluginException(name, Res.string.settings_plugin_error_http.asStringSource())

    private fun json(cx: Context, scope: Scriptable, value: Any?): String? {
        return (NativeJSON.stringify(cx, scope, value, null, null) as? CharSequence)?.toString()
    }

    private fun toScript(cx: Context, scope: Scriptable, value: Any?): Any? {
        return when (value) {
            is Map<*, *> -> cx.newObject(scope).also { target ->
                value.forEach { (key, item) ->
                    ScriptableObject.putProperty(target, key.toString(), toScript(cx, scope, item))
                }
            }

            is Iterable<*> -> cx.newArray(scope, value.map { toScript(cx, scope, it) }.toTypedArray())
            is Number -> value.toDouble()
            is Boolean -> value
            else -> value?.toString()
        }
    }

    private fun Scriptable.value(key: Any): Any? {
        val found = if (key is Int) ScriptableObject.getProperty(this, key) else ScriptableObject.getProperty(this, "$key")
        return found.takeUnless { it == null || it == Scriptable.NOT_FOUND || Undefined.isUndefined(it) }
    }

    private fun Scriptable.text(key: String): String? = value(key)?.let { it as? CharSequence ?: badRequest() }?.toString()

    private fun Scriptable.texts(key: String): Map<String, String> {
        val nested = value(key)?.let { (it as? Scriptable)?.takeUnless { found -> found is NativeArray } ?: badRequest() }
            ?: return emptyMap()
        return nested.ids.mapNotNull { id ->
            nested.value(id)?.let { "$id" to Context.toString(it.takeUnless { found -> found is Scriptable } ?: badRequest()) }
        }.toMap()
    }

    private fun Scriptable.defineFunction(functionName: String, body: (Array<Any?>) -> Any?) {
        put(functionName, this, object : BaseFunction(this, ScriptableObject.getFunctionPrototype(this)) {
            override fun call(cx: Context, scope: Scriptable, thisObj: Scriptable?, args: Array<Any?>): Any? {
                return try {
                    if (Thread.currentThread().isInterrupted) throw InterruptedException()
                    body(args).takeUnless { it is Unit }
                } catch (e: Exception) {
                    throw PluginAbort(e)
                }
            }
        })
    }

    private inner class Run : ContextFactory() {
        private var budget = INSTRUCTION_BUDGET

        override fun makeContext(): Context {
            return super.makeContext().apply {
                isInterpretedMode = true
                languageVersion = Context.VERSION_ES6
                instructionObserverThreshold = 100
                maximumInterpreterStackDepth = MAX_STACK_DEPTH
                setLocale(Locale.ENGLISH)
                setClassShutter { false }
            }
        }

        override fun observeInstructionCount(cx: Context, instructionCount: Int) {
            budget -= instructionCount
            if (Thread.currentThread().isInterrupted) {
                throw PluginAbort(InterruptedException())
            }
            if (budget < 0) {
                throw PluginAbort(PluginException(name, Res.string.settings_plugin_error_budget.asStringSource()))
            }
        }
    }
}
