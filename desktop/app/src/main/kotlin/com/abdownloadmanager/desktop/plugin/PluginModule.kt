package com.abdownloadmanager.desktop.plugin

import com.abdownloadmanager.shared.util.DefinedPaths
import ir.amirab.downloader.connection.HttpDownloaderClient
import ir.amirab.downloader.connection.OkHttpHttpDownloaderClient
import ir.amirab.util.config.datastore.kotlinxSerializationDataStore
import okhttp3.OkHttpClient
import org.koin.core.scope.Scope
import org.koin.dsl.module

fun Scope.pluginHttpDownloaderClient(client: HttpDownloaderClient): HttpDownloaderClient {
    return PluginHttpDownloaderClient(
        client = client,
        resolvedClient = OkHttpHttpDownloaderClient(get<OkHttpClient>().forResolvedLinks(), get(), get(), get(), get()),
        plugins = get(),
    )
}

val pluginModule = module {
    single {
        PluginSettingsStorage(
            kotlinxSerializationDataStore<Map<String, PluginState>>(
                get<DefinedPaths>().optionsDir.resolve("pluginSettings.json").toFile(),
                get(),
                ::emptyMap,
            )
        )
    }
    single {
        PluginManager(
            pluginsDir = get<DefinedPaths>().dataDir.resolve("plugins").toFile(),
            json = get(),
            client = get(),
            storage = get(),
            updatesFolder = get<DefinedPaths>().updateDownloadLocation.toFile().path,
        )
    }
}
