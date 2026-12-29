package ir.amirab.downloader.history

/** A remote record may have history only, or an explicitly shared download task. */
data class RemoteDownloadEntry(
    val record: HistoryRecord,
    val task: TransferableDownload?,
)

object RemoteDownloadProjection {
    fun build(
        ownDeviceId: String,
        history: List<HistoryRecord>,
        imported: ImportedTaskState,
        localIdentities: Set<Pair<Long, Long>>,
    ): List<RemoteDownloadEntry> {
        val bound = imported.bindings.asSequence()
            .filter { (it.localDownloadId to it.localDateAdded) in localIdentities }
            .map { Triple(it.deviceId, it.originId, it.originDateAdded) }
            .toHashSet()
        val tasks = imported.tasks.associateBy { it.origin.key }
        return HistoryMerger.merge(history, imported.tasks.map { it.origin })
            .asSequence()
            .filter { it.deviceId != ownDeviceId && it.key !in bound }
            .map { RemoteDownloadEntry(it, tasks[it.key]) }
            .toList()
    }
}
