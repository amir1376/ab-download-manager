package ir.amirab.downloader.history

object TransferTaskMerger {

    fun merge(
        current: List<TransferableDownload>,
        incoming: List<TransferableDownload>,
    ): List<TransferableDownload> {
        val tasks = mutableMapOf<
            Triple<String, Long, Long>,
            TransferableDownload
        >()

        for (task in current + incoming) {
            val old = tasks[task.origin.key]

            tasks[task.origin.key] =
                if (old == null) {
                    task
                } else {
                    choose(old, task)
                }
        }

        return tasks.values.sortedWith(
            compareBy<TransferableDownload> {
                it.origin.deviceId
            }.thenBy {
                it.origin.localId
            }.thenBy {
                it.origin.dateAdded
            }
        )
    }

    private fun choose(
        a: TransferableDownload,
        b: TransferableDownload,
    ): TransferableDownload {
        if (a.origin.updatedAt != b.origin.updatedAt) {
            return if (
                a.origin.updatedAt > b.origin.updatedAt
            ) a else b
        }

        val first = DownloadTransferCodec.encode(
            DownloadTransferSnapshot(tasks = listOf(a))
        )

        val second = DownloadTransferCodec.encode(
            DownloadTransferSnapshot(tasks = listOf(b))
        )

        return if (first >= second) a else b
    }
}