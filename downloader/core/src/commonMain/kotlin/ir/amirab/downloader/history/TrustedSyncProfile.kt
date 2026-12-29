package ir.amirab.downloader.history

import java.io.*
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Opt-in persistent trust. Keys are encrypted with the user's passphrase at rest.
 * Unlocking is deliberately required each process launch; no plaintext credential file. */
class TrustedSyncProfile(val host: Boolean, val code: String) {
    fun pairing(): LanPairingCode = LanPairingCode.decode(code.replaceFirst("ABDM-TRUST-1:", "ABDM1:"))
    init { require(code.startsWith("ABDM-TRUST-1:")); pairing() }
    override fun toString() = "TrustedSyncProfile(redacted)"
}
class TrustedSyncProfileStore(private val file: File) {
    fun exists() = file.isFile
    fun save(profile: TrustedSyncProfile, pass: CharArray) {
        val parent = requireNotNull(file.absoluteFile.parentFile); require(parent.isDirectory || parent.mkdirs())
        val temp = File.createTempFile("trust-", ".tmp", parent)
        try {
            SecureArchive.writer(temp.outputStream(),pass).use { it.write((if(profile.host) "host\n" else "client\n").plus(profile.code).encodeToByteArray()) }
            RandomAccessFile(temp,"rw").use { it.fd.sync() }
            Files.move(temp.toPath(),file.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
        } finally { temp.delete() }
    }
    fun load(pass: CharArray): TrustedSyncProfile {
        require(file.length() in 1..8192)
        val bytes = SecureArchive.reader(file.inputStream(),pass).use { it.readBytes() }; require(bytes.size <= 256)
        val fields = bytes.decodeToString(throwOnInvalidSequence = true).split('\n'); require(fields.size == 2 && fields[0] in setOf("host","client"))
        return TrustedSyncProfile(fields[0] == "host",fields[1])
    }
    fun revoke() { if(file.exists()) check(file.delete()) }
}
