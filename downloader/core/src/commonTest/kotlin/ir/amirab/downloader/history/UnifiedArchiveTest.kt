package ir.amirab.downloader.history

import ir.amirab.downloader.downloaditem.http.PortablePart
import ir.amirab.downloader.part.RangedPart
import java.io.ByteArrayOutputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import kotlin.test.*

class UnifiedArchiveTest {
    private val password = "a-test-passphrase-only".toCharArray()
    private fun encrypt(data: ByteArray): ByteArray = ByteArrayOutputStream().also { out ->
        SecureArchive.writer(out,password).use { it.write(data) }
    }.toByteArray()
    private fun decrypt(data: ByteArray, pass: CharArray = password): ByteArray =
        SecureArchive.reader(data.inputStream(),pass).use { it.readBytes() }

    @Test fun encryptedMultiFrameRoundTrip() {
        val bytes = ByteArray(700_001) { it.toByte() }
        val a = encrypt(bytes)
        assertContentEquals(bytes,decrypt(a))
        assertFalse(a.contentEquals(encrypt(bytes)))
    }
    @Test fun rejectsWrongPassphraseTamperingAndTruncation() {
        val a = encrypt(ByteArray(1000))
        assertFails { decrypt(a,"wrong-passphrase".toCharArray()) }
        assertFails { decrypt(a.copyOf(a.size-1)) }
        assertFails { decrypt(a + 1.toByte()) }
        assertFails { decrypt(a.clone().also { it[90] = (it[90].toInt() xor 1).toByte() }) }
    }
    @Test fun encryptedPartialPreservesOnlyDownloadedRanges() {
        val root = Files.createTempDirectory("unified-range-test").toFile()
        try {
            val source = root.resolve("source"); val staging = root.resolve("staging")
            val bytes = ByteArray(1000) { it.toByte() }
            source.writeBytes(bytes)
            val ranges = listOf(RangedPart(0,499,100), RangedPart(500,999,700))
            val url = "https://example.com/archive?id=1"; val tag = "\"version-1\""
            val archive = ByteArrayOutputStream().also { out ->
                SecureArchive.writer(out,password).use { PortablePart.write(source,it,url,1000,tag,ranges) {} }
            }.toByteArray()
            val restored = SecureArchive.reader(archive.inputStream(),password).use { PortablePart.read(it,staging,url,1000,tag) {} }
            assertEquals(ranges,restored)
            RandomAccessFile(staging,"r").use { file ->
                val actual = ByteArray(200); file.seek(500); file.readFully(actual)
                assertContentEquals(bytes.copyOfRange(500,700),actual)
            }
            assertFails {
                SecureArchive.reader(archive.inputStream(),password).use { PortablePart.read(it,root.resolve("wrong"),url,1000,"\"version-2\"") {} }
            }
        } finally { root.deleteRecursively() }
    }
    @Test fun differentQueryDoesNotBecomeExactUrlMatch() {
        val url = "https://example.com/download?id=1"
        val record = HistoryRecord("peer","Device",1,"a.zip",HistoryRecordMapper.safeUrl(url),100,1,status="Completed",updatedAt=2,urlFingerprint=HistoryRecordMapper.fingerprint(url))
        assertTrue(DuplicateMatcher.find("b.zip","https://example.com/download?id=2",100,listOf(record)).isEmpty())
        assertEquals(DuplicateConfidence.SAME_URL_AND_SIZE,DuplicateMatcher.find("a.zip",url,100,listOf(record)).single().confidence)
    }
}
