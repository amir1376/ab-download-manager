import ir.amirab.downloader.history.SecureArchive
import java.io.ByteArrayOutputStream

fun main() {
    val pass = "correct horse battery staple".toCharArray()
    val data = ByteArray(700_001) { (it * 17).toByte() }
    fun pack(bytes: ByteArray): ByteArray = ByteArrayOutputStream().also { out ->
        SecureArchive.writer(out, pass).use { it.write(bytes) }
    }.toByteArray()
    fun unpack(bytes: ByteArray, p: CharArray = pass): ByteArray = SecureArchive.reader(bytes.inputStream(), p).use { it.readBytes() }
    val a = pack(data)
    check(unpack(a).contentEquals(data))
    check(!a.contentEquals(pack(data)))
    check(unpack(pack(byteArrayOf())).isEmpty())
    check(runCatching { unpack(a, "incorrect passphrase".toCharArray()) }.isFailure)
    check(runCatching { unpack(a.copyOf(a.size-1)) }.isFailure)
    check(runCatching { unpack(a + 7.toByte()) }.isFailure)
    check(runCatching { unpack(a.clone().also { it[90] = (it[90].toInt() xor 1).toByte() }) }.isFailure)
    check(runCatching { unpack(a.clone().also { it[12] = (it[12].toInt() xor 1).toByte() }) }.isFailure)
    check(runCatching { unpack(a.clone().also { it[28] = 127 }) }.isFailure)
    check(runCatching { SecureArchive.writer(ByteArrayOutputStream(), "short".toCharArray()) }.isFailure)
    println("PASS: 10 assertions: round trip, randomized output, empty, wrong password, truncation, trailing, ciphertext tamper, salt tamper, oversized frame, short password")
}
