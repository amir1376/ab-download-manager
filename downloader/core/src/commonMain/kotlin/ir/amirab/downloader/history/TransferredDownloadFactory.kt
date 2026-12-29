package ir.amirab.downloader.history

import ir.amirab.downloader.downloaditem.DownloadStatus
import ir.amirab.downloader.downloaditem.IDownloadItem
import ir.amirab.downloader.downloaditem.http.HttpDownloadItem
import ir.amirab.downloader.downloaditem.hls.HLSDownloadItem

object TransferredDownloadFactory {

    fun create(
        task: TransferableDownload,
        destinationFolder: String,
        destinationName: String = task.origin.name,
        confirmedWithoutCredentials: Boolean = false,
    ): IDownloadItem {

        require(destinationFolder.isNotBlank())
        require(destinationName.isNotBlank())
        require(destinationName != ".")
        require(destinationName != "..")

        require(destinationName.none {
            it == '/' || it == '\\' || it.code < 32
        }) {
            "Invalid destination filename"
        }

        require(
            !task.requiresCredentials ||
            confirmedWithoutCredentials
        ) {
            "Download requires additional configuration"
        }

        val url =
            DownloadTransferMapper.validateUrl(task.downloadUrl)

        return when (task.type) {

            TransferDownloadType.HTTP -> HttpDownloadItem(
                id = 0L,
                folder = destinationFolder,
                name = destinationName,
                link = url,
                contentLength = -1L,
                dateAdded = 0L,
                startTime = null,
                completeTime = null,
                status = DownloadStatus.Added,
            )

            TransferDownloadType.HLS -> HLSDownloadItem(
                id = 0L,
                folder = destinationFolder,
                name = destinationName,
                link = url,
                contentLength = -1L,
                dateAdded = 0L,
                startTime = null,
                completeTime = null,
                status = DownloadStatus.Added,
            )
        }
    }
}