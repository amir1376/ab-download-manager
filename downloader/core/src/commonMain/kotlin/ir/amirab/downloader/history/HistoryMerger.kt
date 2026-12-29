package ir.amirab.downloader.history

object HistoryMerger {

    fun merge(
        local: List<HistoryRecord>,
        incoming: List<HistoryRecord>,
    ): List<HistoryRecord> {
        val result =
            mutableMapOf<Triple<String, Long, Long>, HistoryRecord>()

        for (record in local + incoming) {
            val existing = result[record.key]

            result[record.key] = if (existing == null) {
                record
            } else {
                choose(existing, record)
            }
        }

        return result.values.sortedWith(
            compareBy<HistoryRecord> { it.deviceId }
                .thenBy { it.localId }
                .thenBy { it.dateAdded }
        )
    }

    private fun choose(
        a: HistoryRecord,
        b: HistoryRecord,
    ): HistoryRecord {
        if (a.isCompleted != b.isCompleted) {
            return if (a.isCompleted) a else b
        }

        if (a.updatedAt != b.updatedAt) {
            return if (a.updatedAt > b.updatedAt) a else b
        }

        // Stable tie-breaker for identical timestamps.
        return if (a.toString() >= b.toString()) a else b
    }
}