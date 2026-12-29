import ir.amirab.downloader.downloaditem.http.PortablePart
import ir.amirab.downloader.part.RangedPart
import java.io.*
import java.nio.file.Files
import com.sun.net.httpserver.HttpServer
import java.net.*

fun main() {
    val dir = Files.createTempDirectory("portable-check").toFile()
    val bytes = ByteArray(1048576) { (it * 13).toByte() }
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    var received = 0
    server.createContext("/") { exchange ->
        val (first, last) = exchange.requestHeaders.getFirst("Range").removePrefix("bytes=").split("-").map { it.toInt() }
        val count = last - first + 1
        received += count
        exchange.responseHeaders.add("Content-Range", "bytes $first-$last/${bytes.size}")
        exchange.sendResponseHeaders(206, count.toLong())
        exchange.responseBody.use { it.write(bytes, first, count) }
    }
    server.start()
    try {
        val link = "http://127.0.0.1:${server.address.port}/?secret=private"
        val tag = "\"v1\""
        val size = bytes.size.toLong()
        val ranges = listOf(RangedPart(0, 499999, 350000), RangedPart(500000, 799999, 800000),
            RangedPart(800000, size - 1, 800010))
        val source = dir.resolve("raw.part")
        RandomAccessFile(source, "rw").use { file ->
            file.setLength(size)
            for (part in ranges) {
                file.seek(part.from)
                file.write(bytes, part.from.toInt(), part.howMuchProceed().toInt())
            }
        }
        val output = ByteArrayOutputStream()
        PortablePart.write(source, output, link, size, tag, ranges.reversed()) {}
        val packed = output.toByteArray()
        check(packed.size < 651000 && !packed.decodeToString().contains("secret=private"))
        val target = dir.resolve("staging")
        fun unpack(data: ByteArray = packed, url: String = link, etag: String = tag, length: Long = size): List<RangedPart> {
            target.delete()
            return PortablePart.read(data.inputStream(), target, url, length, etag) {}
        }
        check(runCatching { unpack(url = "https://other.example/") }.isFailure)
        check(runCatching { unpack(etag = "changed") }.isFailure)
        check(runCatching { unpack(length = size - 1) }.isFailure)
        check(runCatching { unpack(packed.copyOf(100)) }.isFailure)
        check(runCatching { unpack(packed + 1.toByte()) }.isFailure)
        check(runCatching { unpack(packed.clone().also { it[200]++ }) }.isFailure)
        check(runCatching {
            PortablePart.write(source, output, link, size, tag, listOf(RangedPart(0, 99, 101), RangedPart(100, size-1))) {}
        }.isFailure)
        val restored = unpack()
        check(restored == ranges)
        RandomAccessFile(target, "rw").use { file ->
            for (part in restored.filterNot { it.isCompleted }) {
                val connection = URI(link).toURL().openConnection() as HttpURLConnection
                connection.setRequestProperty("Range", "bytes=${part.current}-${part.to}")
                check(connection.responseCode == 206)
                file.seek(part.current)
                connection.inputStream.use { file.write(it.readBytes()) }
                connection.disconnect()
            }
        }
        check(received == bytes.size - 650010)
        check(target.readBytes().contentEquals(bytes))
        println("PASS: disjoint ranges, invalid input, URL and ETag mismatch, HTTP missing bytes only ($received), identical output")
    } finally {
        server.stop(0)
        dir.deleteRecursively()
    }
}
