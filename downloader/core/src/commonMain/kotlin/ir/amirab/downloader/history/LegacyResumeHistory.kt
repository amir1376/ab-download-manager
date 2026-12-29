package ir.amirab.downloader.history

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Base64

/** Resume's original export did not include device identity, URL or file length.
 * Preserve that fact with a synthetic origin; do not invent URLs or size. */
object LegacyResumeHistory {
    const val HEADER = "ABDM-HISTORY-1"
    private const val LIMIT = 8 * 1024 * 1024
    fun fingerprint(url: String): String = hex(MessageDigest.getInstance("SHA-256").digest(url.trim().substringBefore('#').encodeToByteArray()))
    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it.toInt() and 255) }
    fun parse(text: String): HistorySnapshot {
        require(text.encodeToByteArray().size <= LIMIT)
        val lines = text.lineSequence().iterator(); require(lines.hasNext() && lines.next() == HEADER)
        val records = mutableListOf<HistoryRecord>()
        while(lines.hasNext()) {
            val line = lines.next(); if(line.isEmpty()) continue
            require(records.size < 100_000)
            val fields = line.split('\t'); require(fields.size == 5 && fields[0].matches(Regex("[A-Za-z0-9_-]{43}")) && fields[1].length <= 8192)
            val hash = Base64.getUrlDecoder().decode(fields[0]); require(hash.size == 32)
            val name = Base64.getUrlDecoder().decode(fields[1]).decodeToString(throwOnInvalidSequence = true)
            require(name.isNotBlank() && name.none { it.isISOControl() })
            val status = fields[2]; require(status in setOf("Added","Paused","Downloading","Completed","Error"))
            val added = fields[3].toLong(); val observed = fields[4].toLong(); require(added >= 0 && observed >= 0)
            records.add(HistoryRecord(deviceId = "legacy-resume-${hex(hash)}", deviceName = "Legacy Resume (unknown device)", localId = ByteBuffer.wrap(hash).long and Long.MAX_VALUE, name = name, url = "", contentLength = -1, dateAdded = added, status = status, updatedAt = observed, urlFingerprint = hex(hash)))
        }
        return HistorySnapshot(records = HistoryMerger.merge(emptyList(), records))
    }
}
