import ir.amirab.downloader.history.SecureArchive
import ir.amirab.downloader.downloaditem.http.PortablePart
import ir.amirab.downloader.part.RangedPart
import java.io.ByteArrayOutputStream
import java.nio.file.Files
fun main() {
    val dir = Files.createTempDirectory("encrypted-portable").toFile()
    try {
        val bytes = ByteArray(1_000_000) { (it * 23).toByte() }
        val source = dir.resolve("source").also { it.writeBytes(bytes) }
        val ranges = listOf(RangedPart(0,499999,350000),RangedPart(500000,999999,600000))
        val pass = "standalone test only".toCharArray(); val url = "https://example.test/a"; val tag = "\"one\""
        val archive = ByteArrayOutputStream().also { out -> SecureArchive.writer(out,pass).use { PortablePart.write(source,it,url,bytes.size.toLong(),tag,ranges) {} } }.toByteArray()
        val dest = dir.resolve("dest")
        check(SecureArchive.reader(archive.inputStream(),pass).use { PortablePart.read(it,dest,url,bytes.size.toLong(),tag) {} } == ranges)
        val actual = dest.readBytes()
        check(actual.copyOfRange(0,350000).contentEquals(bytes.copyOfRange(0,350000)))
        check(actual.copyOfRange(500000,600000).contentEquals(bytes.copyOfRange(500000,600000)))
        check(runCatching { SecureArchive.reader(archive.copyOf(archive.size-1).inputStream(),pass).use { PortablePart.read(it,dir.resolve("bad"),url,bytes.size.toLong(),tag) {} } }.isFailure)
        println("PASS: encrypted portable archive, disjoint range round trip, authenticated end-of-stream truncation rejection")
    } finally { dir.deleteRecursively() }
}
