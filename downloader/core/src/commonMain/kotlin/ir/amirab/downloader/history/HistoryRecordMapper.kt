package ir.amirab.downloader.history

import ir.amirab.downloader.downloaditem.IDownloadItem
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object HistoryRecordMapper {

    fun fingerprint(url: String): String? {
        val parsed = url.toHttpUrlOrNull() ?: return null
        val canonical = parsed.newBuilder().username("").password("").fragment(null).build().toString()
        return java.security.MessageDigest.getInstance("SHA-256").digest(canonical.encodeToByteArray())
            .joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    fun safeUrl(url: String): String {
        val parsed = url.toHttpUrlOrNull() ?: return ""

        return parsed.newBuilder()
            .username("")
            .password("")
            .query(null)
            .fragment(null)
            .build()
            .toString()
    }

    fun sanitizedFingerprint(url: String): String? = safeUrl(url).takeIf { it.isNotBlank() }?.let(::fingerprint)

    /** Hide paths as well as query parameters for metadata-only history. A legacy
     * sanitized hash is a weaker match; never treat it as an exact URL hash. */
    fun privateHistory(record: HistoryRecord): HistoryRecord = record.copy(
        url = "", sanitizedUrlFingerprint = record.sanitizedUrlFingerprint ?: sanitizedFingerprint(record.url)
    )

    fun fromDownload(
        item: IDownloadItem,
        deviceId: String,
        deviceName: String,
        updatedAt: Long,
    ): HistoryRecord = HistoryRecord(
        deviceId = deviceId,
        deviceName = deviceName,
        localId = item.id,
        name = item.name,
        url = safeUrl(item.link),
        contentLength = item.contentLength,
        dateAdded = item.dateAdded,
        startTime = item.startTime,
        completeTime = item.completeTime,
        status = item.status.name,
        updatedAt = updatedAt,
        urlFingerprint = fingerprint(item.link),
    )
}