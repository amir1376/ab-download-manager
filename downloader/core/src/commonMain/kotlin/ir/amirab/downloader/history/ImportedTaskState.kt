package ir.amirab.downloader.history

import kotlinx.serialization.Serializable

@Serializable
data class LocalTaskBinding(
    val deviceId: String,
    val originId: Long,
    val originDateAdded: Long,
    val localDownloadId: Long,
    val localDateAdded: Long,
) {
    fun matches(task: TransferableDownload): Boolean =
        deviceId == task.origin.deviceId &&
        originId == task.origin.localId &&
        originDateAdded == task.origin.dateAdded
}

/** Durable intent: stage validated history and tasks together before touching either live store. */
@Serializable
data class PendingSyncImport(val history: HistorySnapshot, val tasks: List<TransferableDownload>)

@Serializable
data class ImportedTaskState(
    val tasks: List<TransferableDownload> = emptyList(),
    val bindings: List<LocalTaskBinding> = emptyList(),
    val pendingImport: PendingSyncImport? = null,
)
