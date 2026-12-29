package ir.amirab.downloader.history

import kotlinx.serialization.Serializable

@Serializable
enum class TransferDownloadType {
    HTTP,
    HLS,
}

@Serializable
data class TransferableDownload(
    val origin: HistoryRecord,
    val downloadUrl: String,
    val type: TransferDownloadType,
    val requiresCredentials: Boolean = false,
) {
    override fun toString(): String =
        "TransferableDownload(type=$type)"
}

@Serializable
data class DownloadTransferSnapshot(
    val schemaVersion: Int = 1,
    val tasks: List<TransferableDownload>,
)