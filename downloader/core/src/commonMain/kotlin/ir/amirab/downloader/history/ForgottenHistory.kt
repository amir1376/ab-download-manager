package ir.amirab.downloader.history

import java.io.*
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/** Device-local tombstones. Only the local user can create them. A peer cannot
 * remotely delete someone else's history or local download. Store identity hashes,
 * not URLs, filenames or device names. */
class ForgottenHistory(private val file: File) {
    private val lock = Any()
    private var cached: Set<String>? = null
    private fun identity(key: Triple<String,Long,Long>): String {
        val data = ByteArrayOutputStream(); DataOutputStream(data).use { it.writeUTF(key.first); it.writeLong(key.second); it.writeLong(key.third) }
        return MessageDigest.getInstance("SHA-256").digest(data.toByteArray()).joinToString("") { "%02x".format(it.toInt() and 255) }
    }
    private fun load(): Set<String> = cached ?: (if(file.exists()) {
        require(file.length() <= 6_500_000L); file.readLines().filter { it.isNotBlank() }.onEach { require(it.matches(Regex("[0-9a-f]{64}"))) }.toSet()
    } else emptySet()).also { cached = it }
    fun contains(record: HistoryRecord): Boolean = synchronized(lock) { identity(record.key) in load() }
    fun forget(record: HistoryRecord) = synchronized(lock) {
        val next = load() + identity(record.key); require(next.size <= 100_000)
        val parent = requireNotNull(file.absoluteFile.parentFile); require(parent.isDirectory || parent.mkdirs())
        val temp = File.createTempFile("forgotten-", ".tmp", parent)
        try {
            temp.writeText(next.sorted().joinToString("\n",postfix="\n")); RandomAccessFile(temp,"rw").use { it.fd.sync() }
            Files.move(temp.toPath(),file.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING); cached = next
        } finally { temp.delete() }
    }
}
