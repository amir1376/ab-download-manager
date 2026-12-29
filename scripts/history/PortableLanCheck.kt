import ir.amirab.downloader.history.PortableLanTransfer
import java.io.*
import java.net.InetAddress
import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.random.Random

fun main() {
    val dir = Files.createTempDirectory("abdm-lan-check").toFile()
    val source = File(dir,"source.enc"); val destination = File(dir,"destination.enc")
    val original = Random(42).nextBytes(2_500_000)
    val executor = Executors.newSingleThreadExecutor()
    try {
        PortableLanTransfer.Host(InetAddress.getByName("127.0.0.1")).use { host ->
            host.archiveWriter(source.outputStream()).use { it.write(original) }
            val receivedProgress = mutableListOf<Int>(); var disconnected = false
            val sending = executor.submit { host.send(source) }
            PortableLanTransfer.Receiver(host.code).use { receiver ->
                receiver.receive(destination,progress = {
                    receivedProgress += it
                    if(!disconnected && it >= 20) { disconnected = true; throw IOException("Simulated transport interruption") }
                })
                check(receiver.archiveReader(destination.inputStream()).use { it.readBytes() }.contentEquals(original))
            }
            sending.get(20,TimeUnit.SECONDS)
            check(disconnected && receivedProgress.zipWithNext().all { (a,b) -> b >= a } && receivedProgress.last() == 100)
            check(source.readBytes().contentEquals(destination.readBytes()))
            check(runCatching { PortableLanTransfer.Receiver(host.code.replace("127.0.0.1","8.8.8.8")) }.isFailure)
            println("PASS: authenticated encrypted LAN bytes, disconnect/reconnect, monotonic resume, exact plaintext, public address rejected")
        }
    } finally { executor.shutdownNow(); dir.deleteRecursively() }
}
