package ir.amirab.downloader.history

import ir.amirab.downloader.downloaditem.IDownloadItem
import ir.amirab.downloader.downloaditem.http.HttpDownloadItem
import ir.amirab.downloader.downloaditem.hls.HLSDownloadItem
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object DownloadTransferMapper {

    fun validateUrl(url: String): String {
        val parsed = requireNotNull(url.toHttpUrlOrNull()) {
            "Only HTTP and HTTPS URLs are supported"
        }

        require(parsed.username.isEmpty())
        require(parsed.password.isEmpty())

        return parsed.newBuilder()
            .fragment(null)
            .build()
            .toString()
    }

    fun fromDownload(
        item: IDownloadItem,
        deviceId: String,
        deviceName: String,
        updatedAt: Long,
    ): TransferableDownload {

        val type = when (item) {
            is HttpDownloadItem -> TransferDownloadType.HTTP
            is HLSDownloadItem -> TransferDownloadType.HLS
            else -> error("Unsupported download type")
        }

        val requiresCredentials = when (item) {
            is HttpDownloadItem ->
                !item.headers.isNullOrEmpty() ||
                !item.username.isNullOrEmpty() ||
                !item.password.isNullOrEmpty() ||
                !item.userAgent.isNullOrEmpty()

            is HLSDownloadItem ->
                !item.headers.isNullOrEmpty() ||
                !item.username.isNullOrEmpty() ||
                !item.password.isNullOrEmpty() ||
                !item.userAgent.isNullOrEmpty()

            else -> true
        }

        return TransferableDownload(
            origin = HistoryRecordMapper.fromDownload(
                item,
                deviceId,
                deviceName,
                updatedAt,
            ),
            downloadUrl = validateUrl(item.link),
            type = type,
            requiresCredentials = requiresCredentials,
        )
    }
}