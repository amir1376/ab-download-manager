package ir.amirab.downloader.history

enum class DuplicateConfidence {
    SAME_URL_AND_SIZE,
    SAME_URL,
    SAME_NAME_AND_SIZE,
}

data class DuplicateMatch(
    val record: HistoryRecord,
    val confidence: DuplicateConfidence,
)

object DuplicateMatcher {

    fun find(
        name: String,
        url: String,
        contentLength: Long,
        history: List<HistoryRecord>,
    ): List<DuplicateMatch> {
        val safeUrl = HistoryRecordMapper.safeUrl(url)
        val fingerprint = HistoryRecordMapper.fingerprint(url)

        return history.mapNotNull { record ->
            val sameUrl =
                if (record.urlFingerprint != null) {
                    if (record.deviceId.startsWith("legacy-resume-")) LegacyResumeHistory.fingerprint(url) == record.urlFingerprint
                    else fingerprint != null && fingerprint == record.urlFingerprint
                }
                else if (record.sanitizedUrlFingerprint != null) HistoryRecordMapper.sanitizedFingerprint(url) == record.sanitizedUrlFingerprint
                else safeUrl.isNotBlank() && safeUrl == HistoryRecordMapper.safeUrl(record.url)

            val knownSize =
                contentLength >= 0 &&
                record.contentLength >= 0

            val sameSize =
                knownSize && contentLength == record.contentLength

            val sameName = name.equals(
                record.name,
                ignoreCase = true,
            )

            val confidence = when {
                knownSize && !sameSize -> null
                sameUrl && sameSize ->
                    DuplicateConfidence.SAME_URL_AND_SIZE
                sameUrl ->
                    DuplicateConfidence.SAME_URL
                sameName && sameSize ->
                    DuplicateConfidence.SAME_NAME_AND_SIZE
                else -> null
            }

            confidence?.let {
                DuplicateMatch(record, it)
            }
        }.sortedWith(
            compareBy<DuplicateMatch> { it.confidence.ordinal }
                .thenByDescending { it.record.isCompleted }
        )
    }
}