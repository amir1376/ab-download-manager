import ir.amirab.downloader.history.*
import java.io.*
import java.net.InetAddress
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.system.measureNanoTime

// A streaming loopback benchmark, not an actual Wi-Fi measurement.
fun main(args: Array<String>) {
    val mib = args.getOrNull(0)?.toInt() ?: 128
    val runs = args.getOrNull(1)?.toInt() ?: 3
    require(mib in 1..1024 && runs in 1..10)
    val dir = Files.createTempDirectory("abdm-lan-throughput").toFile()
    val source = File(dir,"source.enc")
    val buffer = ByteArray(1024*1024)
    java.util.Random(8675309).nextBytes(buffer)
    val expected = MessageDigest.getInstance("SHA-256").apply { repeat(mib) { update(buffer) } }.digest()
    val executor = Executors.newSingleThreadExecutor()
    fun seconds(ns: Long) = ns / 1e9
    try {
        repeat(runs) { run ->
            PortableLanTransfer.Host(InetAddress.getByName("127.0.0.1")).use { host ->
                val target = File(dir,"receive-$run.enc"); val checkpoint = File(dir,"receive-$run.ckpt")
                val prepared = args.getOrNull(2) == "prepared"
                val digest = MessageDigest.getInstance("SHA-256")
                val prepare = measureNanoTime {
                    val raw = source.outputStream()
                    host.archiveWriter(if(prepared) java.security.DigestOutputStream(raw,digest) else raw).use { out -> repeat(mib) { out.write(buffer) } }
                }
                val length = source.length(); val fingerprint = if(prepared) digest.digest() else null
                val transfer = measureNanoTime {
                    val sender = executor.submit { if(fingerprint != null) host.sendPrepared(source,length,fingerprint) else host.send(source) }
                    PortableLanTransfer.Receiver(host.code).use { it.receivePersistent(target,checkpoint) }
                    sender.get(60,TimeUnit.SECONDS)
                }
                val restore = measureNanoTime {
                    val hash = MessageDigest.getInstance("SHA-256")
                    val scratch = ByteArray(1024*1024)
                    PortableLanTransfer.Receiver(host.code).use { receiver ->
                        receiver.archiveReader(target.inputStream()).use { input ->
                            while(true) { val n = input.read(scratch); if(n < 0) break; hash.update(scratch,0,n) }
                        }
                    }
                    check(MessageDigest.isEqual(hash.digest(),expected))
                }
                println(java.util.Locale.US.let { l -> String.format(l,"run=%d size=%d MiB prepare=%.3fs transfer=%.3fs restore=%.3fs network=%.1f MiB/s total=%.1f MiB/s",run+1,mib,seconds(prepare),seconds(transfer),seconds(restore),mib/seconds(transfer),mib/seconds(prepare+transfer+restore)) })
                check(target.delete()); check(checkpoint.delete())
            }
        }
        println("PASS: all decrypted payload digests matched")
    } finally { executor.shutdownNow(); dir.deleteRecursively() }
}
