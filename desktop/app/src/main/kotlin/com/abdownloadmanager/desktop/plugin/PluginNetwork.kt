package com.abdownloadmanager.desktop.plugin

import com.abdownloadmanager.shared.util.FilenameFixer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.ProtocolException
import java.net.URLEncoder
import java.net.Proxy
import java.net.UnknownHostException

const val PLUGIN_MARK = "#abdm-plugin"
private val linkKinds = listOf("file", "hls")

class PluginLinkRefused : ProtocolException()

class PluginLink(
    val plugin: PluginManifest,
    val link: String,
    val name: String?,
    val hls: Boolean,
)

fun JsonElement?.stringOrNull(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

fun String.percentEncoded(): String = URLEncoder.encode(this, Charsets.UTF_8).replace("+", "%20")

fun String.fileName(): String? {
    return FilenameFixer.fix(clean().replace('/', '_').replace('\\', '_')).takeUnless { name -> name.all { it == '.' } }
}

fun JsonElement.toPluginLink(plugin: PluginManifest): PluginLink? {
    val fields = this as? JsonObject
    val url = (fields?.get("link") ?: this).stringOrNull()?.substringBefore('#')?.toHttpUrlOrNull()?.takeIf { it.isHttps }
        ?: return null
    if (runCatching { InetAddress.ofLiteral(url.host) }.getOrNull()?.isPrivate() == true) return null
    val kind = fields?.get("kind")?.takeUnless { it is JsonNull }
    if (kind != null && kind.stringOrNull() !in linkKinds) return null
    return PluginLink(
        plugin = plugin,
        link = url.toString(),
        name = fields?.get("name").stringOrNull(),
        hls = kind.stringOrNull() == "hls",
    )
}

fun InetAddress.isPrivate(): Boolean {
    val ip = InetAddress.getByAddress(address)
    val bytes = ip.address
    return ip.isLoopbackAddress || ip.isAnyLocalAddress || ip.isLinkLocalAddress || ip.isSiteLocalAddress || ip.isMulticastAddress ||
        (ip is Inet6Address && (bytes[0].toInt() and 0xfe) == 0xfc) ||
        (ip is Inet4Address && bytes[0].toInt() == 100 && (bytes[1].toInt() and 0xc0) == 64)
}

fun OkHttpClient.forPluginRequests(): OkHttpClient {
    return newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .dns { host -> dns.lookup(host).filterNot { it.isPrivate() }.ifEmpty { throw UnknownHostException(host) } }
        .build()
}

fun OkHttpClient.forResolvedLinks(): OkHttpClient {
    return newBuilder()
        .dns { host -> dns.lookup(host).let { all -> all.filterNot { it.isPrivate() }.ifEmpty { all } } }
        .addNetworkInterceptor { chain ->
            val route = chain.connection()?.route()
            val private = route?.proxy?.type() == Proxy.Type.DIRECT && route.socketAddress.address.isPrivate()
            if (!chain.request().isHttps || private) throw PluginLinkRefused()
            chain.proceed(chain.request())
        }
        .build()
}
