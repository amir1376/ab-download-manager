import ir.amirab.downloader.history.*
import java.security.MessageDigest
import java.util.Base64
fun main() {
    val enc = Base64.getUrlEncoder().withoutPadding()
    val url = "https://example.test/a?token=1"
    val id = enc.encodeToString(MessageDigest.getInstance("SHA-256").digest(url.encodeToByteArray()))
    val name = enc.encodeToString("file.zip".encodeToByteArray())
    val text = "ABDM-HISTORY-1\n$id\t$name\tPaused\t1\t2\n$id\t$name\tCompleted\t1\t3\n"
    val record = LegacyResumeHistory.parse(text).records.single()
    check(record.isCompleted && record.url.isEmpty() && record.contentLength == -1L && record.urlFingerprint == LegacyResumeHistory.fingerprint(url))
    check(record == LegacyResumeHistory.parse(text).records.single())
    check(runCatching { LegacyResumeHistory.parse(text.replace("Completed", "Invalid")) }.isFailure)
    check(runCatching { LegacyResumeHistory.parse(text.replace("\t1\t3", "\t-1\t3")) }.isFailure)
    println("PASS: legacy history parsing, stable identity, completed precedence, invalid status and time rejection")
}
