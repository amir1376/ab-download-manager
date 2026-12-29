package ir.amirab.downloader.downloaditem.http

import ir.amirab.downloader.part.RangedPart
import java.io.*
import java.security.DigestInputStream
import java.security.DigestOutputStream
import java.security.MessageDigest

/** A compact snapshot. Only [from, current) is present for each inclusive range. */
object PortablePart {
    private const val MAGIC = "ABDM-PART-1"
    private fun digest() = MessageDigest.getInstance("SHA-256")
    private fun fingerprint(link: String) = digest().digest(link.substringBefore('#').encodeToByteArray())

    private fun validate(parts: List<RangedPart>, size: Long, tag: String) {
        require(size > 0 && parts.size in 1..4096)
        require(PortableHttpIdentity.isStrong(tag))
        var next = 0L
        for (part in parts) {
            val end = requireNotNull(part.to)
            require(part.from == next && end in next until size)
            next = end + 1
            require(part.current in part.from..next)
        }
        require(next == size && parts.sumOf { it.howMuchProceed() } in 1 until size)
    }

    private fun transfer(file: RandomAccessFile, parts: List<RangedPart>, progress: (Int) -> Unit,
                         copy: (ByteArray, Int) -> Unit) {
        val buffer = ByteArray(1024 * 1024)
        val total = parts.sumOf { it.howMuchProceed() }
        var done = 0L
        for (part in parts) {
            file.seek(part.from)
            var left = part.howMuchProceed()
            while (left > 0) {
                val count = minOf(left, buffer.size.toLong()).toInt()
                copy(buffer, count)
                left -= count
                done += count
                progress((100.0 * done / total).toInt())
            }
        }
    }

    fun write(source: File, output: OutputStream, link: String, size: Long, tag: String,
              ranges: List<RangedPart>, progress: (Int) -> Unit) {
        val parts = ranges.sortedBy { it.from }
        validate(parts, size, tag)
        val hash = digest()
        val stream = DigestOutputStream(output.buffered(512*1024), hash)
        val data = DataOutputStream(stream)
        RandomAccessFile(source, "r").use { file ->
            require(file.length() == size)
            data.writeUTF(MAGIC)
            data.write(fingerprint(link))
            data.writeLong(size)
            data.writeUTF(tag)
            data.writeInt(parts.size)
            for (part in parts) {
                data.writeLong(part.from)
                data.writeLong(requireNotNull(part.to))
                data.writeLong(part.current)
            }
            transfer(file, parts, progress) { buffer, count ->
                file.readFully(buffer, 0, count)
                data.write(buffer, 0, count)
            }
        }
        stream.on(false)
        data.write(hash.digest())
        data.flush()
    }

    /** Destination is a private staging file. Never publish it before the digest matches. */
    fun read(input: InputStream, staging: File, link: String, size: Long, tag: String,
             progress: (Int) -> Unit): List<RangedPart> {
        val hash = digest()
        val stream = DigestInputStream(input.buffered(512*1024), hash)
        val data = DataInputStream(stream)
        require(data.readUTF() == MAGIC)
        require(ByteArray(32).also { data.readFully(it) }.contentEquals(fingerprint(link)))
        require(data.readLong() == size && data.readUTF() == tag)
        val count = data.readInt()
        require(count in 1..4096)
        val parts = List(count) { RangedPart(data.readLong(), data.readLong(), data.readLong()) }
        validate(parts, size, tag)
        RandomAccessFile(staging, "rw").use { file ->
            require(file.length() == 0L)
            file.setLength(size)
            transfer(file, parts, progress) { buffer, n ->
                data.readFully(buffer, 0, n)
                file.write(buffer, 0, n)
            }
            file.fd.sync()
        }
        stream.on(false)
        require(ByteArray(32).also { data.readFully(it) }.contentEquals(hash.digest()) && data.read() == -1)
        return parts
    }
}
