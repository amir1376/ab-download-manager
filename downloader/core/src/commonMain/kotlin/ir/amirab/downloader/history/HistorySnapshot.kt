package ir.amirab.downloader.history

import kotlinx.serialization.Serializable

@Serializable
data class HistorySnapshot(
    val schemaVersion: Int = 1,
    val records: List<HistoryRecord>,
)