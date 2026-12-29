import ir.amirab.downloader.history.*
import java.io.*
import java.net.InetAddress
import java.nio.file.Files
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

fun main() {
    val dir = Files.createTempDirectory("abdm-prepared-lan").toFile()
    val pool = Executors.newSingleThreadExecutor()
    val original = ByteArray(9_000_123).also { java.util.Random(43).nextBytes(it) }
    try {
        PortableLanTransfer.Host(InetAddress.getByName("127.0.0.1")).use { host ->
            val stage = PortableTransferStaging(dir)
            val paths = stage.forJob(host.code,11,22,true)
            val temp = stage.newExport(paths.archive)
            val hash = MessageDigest.getInstance("SHA-256")
            host.archiveWriter(DigestOutputStream(temp.outputStream(),hash)).use { it.write(original) }
            val length = temp.length(); stage.publishExport(temp,paths.archive); val digest = hash.digest()
            check(MessageDigest.isEqual(digest,MessageDigest.getInstance("SHA-256").digest(paths.archive.readBytes())))
            check(runCatching { host.sendPrepared(paths.archive,length+1,digest) }.isFailure)
            val sender = pool.submit { host.sendPrepared(paths.archive,length,digest) }
            val target = stage.forJob(host.code,33,44,false)
            PortableLanTransfer.Receiver(host.code).use { receiver ->
                receiver.receivePersistent(target.archive,target.checkpoint)
                check(receiver.isComplete(target.archive,target.checkpoint))
                check(receiver.archiveReader(target.archive.inputStream()).use { it.readBytes() }.contentEquals(original))
            }
            sender.get(20,TimeUnit.SECONDS)
        }
        println("PASS: one-pass encrypted spool fingerprint, length guard, durable receipt, exact plaintext")
    } finally { pool.shutdownNow(); dir.deleteRecursively() }
}
