package ir.amirab.downloader.history

import kotlinx.serialization.Serializable

@Serializable
data class HistoryRecord(
    val deviceId: String,
    val deviceName: String,
    val localId: Long,
    val name: String,
    val url: String,
    val contentLength: Long,
    val dateAdded: Long,
    val startTime: Long? = null,
    val completeTime: Long? = null,
    val status: String,
    val updatedAt: Long,
    val urlFingerprint: String? = null,
    val sanitizedUrlFingerprint: String? = null,
) {
    val key: Triple<String, Long, Long>
        get() = Triple(deviceId, localId, dateAdded)

    val isCompleted: Boolean
        get() = status == "Completed"
}