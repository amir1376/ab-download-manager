package com.abdownloadmanager.shared.util

import androidx.compose.runtime.Immutable
import com.abdownloadmanager.integration.model.AddDownloadOptionsFromIntegration
import com.abdownloadmanager.integration.model.AddDownloadsFromIntegration
import com.abdownloadmanager.integration.model.HLSDownloadCredentialsFromIntegration
import com.abdownloadmanager.integration.model.HttpDownloadCredentialsFromIntegration
import com.abdownloadmanager.integration.model.IDownloadCredentialsFromIntegration
import com.abdownloadmanager.shared.pages.adddownload.AddDownloadCredentialsInUiProps
import com.abdownloadmanager.shared.pages.adddownload.ImportOptions
import com.abdownloadmanager.shared.pages.adddownload.SilentImportOptions
import ir.amirab.downloader.downloaditem.hls.HLSDownloadCredentials
import ir.amirab.downloader.downloaditem.http.HttpDownloadCredentials

@Immutable
data class AddDownloadIntegrationRequestInUi(
    val addDownloadCredentials: List<AddDownloadCredentialsInUiProps>,
    val options: ImportOptions,
)

fun AddDownloadOptionsFromIntegration.toImportOptions(): ImportOptions {
    return ImportOptions(
        silentImport = if (silentAdd) {
            SilentImportOptions(
                silentDownload = silentStart
            )
        } else null
    )
}

fun AddDownloadsFromIntegration.toAddDownloadIntegrationRequestInUi(): AddDownloadIntegrationRequestInUi {
    val list = items
    val options = options
    return AddDownloadIntegrationRequestInUi(
        list.map {
            it.toAddDownloadCredentialsInUi()
        },
        options = options.toImportOptions()
    )
}

fun IDownloadCredentialsFromIntegration.toAddDownloadCredentialsInUi(): AddDownloadCredentialsInUiProps {
    val integrationCredentials = this
    val credentials = when (integrationCredentials) {
        is HttpDownloadCredentialsFromIntegration -> {
            HttpDownloadCredentials(
                link = integrationCredentials.link,
                headers = integrationCredentials.headers,
                downloadPage = integrationCredentials.downloadPage,
            )
        }

        is HLSDownloadCredentialsFromIntegration -> {
            HLSDownloadCredentials(
                link = integrationCredentials.link,
                headers = integrationCredentials.headers,
                downloadPage = integrationCredentials.downloadPage,
            )
        }
    }
    return AddDownloadCredentialsInUiProps(
        credentials = credentials,
        extraConfig = AddDownloadCredentialsInUiProps.Configs(
            suggestedName = integrationCredentials.suggestedName,
        )
    )
}
