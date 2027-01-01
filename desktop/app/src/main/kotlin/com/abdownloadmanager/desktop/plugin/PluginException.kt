package com.abdownloadmanager.desktop.plugin

import com.abdownloadmanager.resources.Res
import com.abdownloadmanager.shared.util.downloaderror.DownloadErrorMapper
import com.abdownloadmanager.shared.util.downloaderror.DownloadErrorReason
import com.abdownloadmanager.shared.util.downloaderror.IDownloadErrorMapperRegistry
import ir.amirab.downloader.exception.DownloadValidationException
import ir.amirab.downloader.exception.TooManyErrorException
import ir.amirab.util.compose.StringSource
import ir.amirab.util.compose.asStringSource
import ir.amirab.util.compose.asStringSourceWithARgs
import java.io.IOException

class PluginException(message: String) : DownloadValidationException(message) {
    constructor(name: String, message: StringSource) : this("$name: ${message.getString()}")

    override fun isCritical(): Boolean = true
}

class PluginRetry(message: String) : IOException(message)

class PluginRejected(val reason: StringSource) : Exception()

fun pluginErrors(registry: IDownloadErrorMapperRegistry): IDownloadErrorMapperRegistry {
    return object : IDownloadErrorMapperRegistry {
        override fun getReason(throwable: Throwable): DownloadErrorReason? {
            val cause = (throwable as? TooManyErrorException)?.findActualDownloadErrorCause() ?: throwable
            if (cause !is PluginException && cause !is PluginRetry) return registry.getReason(throwable)
            return DownloadErrorMapper.createErrorReason(
                title = Res.string.settings_plugin_failure_title.asStringSource().getString(),
                description = Res.string.settings_plugin_failure_description.asStringSourceWithARgs(
                    Res.string.settings_plugin_failure_description_createArgs(message = cause.message.orEmpty())
                ).getString(),
                suggestion = Res.string.settings_plugin_failure_suggestion.asStringSource().getString(),
                throwable = cause,
            )
        }
    }
}
