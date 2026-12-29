import ir.amirab.downloader.history.*
import java.io.*
import java.net.InetAddress
import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.random.Random

private class SimulatedExit : RuntimeException()
fun main() {
    val dir = Files.createTempDirectory("abdm-persistent-lan").toFile()
    val stage = PortableTransferStaging(dir)
    val address = InetAddress.getByName("127.0.0.1")
    val original = Random(23).nextBytes(6_900_000)
    val executor = Executors.newSingleThreadExecutor()
    try {
        var code = ""; lateinit var sent: PortableTransferStaging.FilesForJob; lateinit var received: PortableTransferStaging.FilesForJob
        PortableLanTransfer.Host(address).use { host ->
            code = host.code
            sent = stage.forJob(code,1,1,true); received = stage.forJob(code,2,2,false)
            val temporary = stage.newExport(sent.archive); host.archiveWriter(temporary.outputStream()).use { it.write(original) }; stage.publishExport(temporary,sent.archive)
            val sender = executor.submit { host.send(sent.archive) }
            PortableLanTransfer.Receiver(code).use { receiver ->
                val result = runCatching { receiver.receivePersistent(received.archive,received.checkpoint,progress = { if(it >= 35) throw SimulatedExit() }) }
                check(result.exceptionOrNull() is SimulatedExit)
            }
            host.close(); runCatching { sender.get(20,TimeUnit.SECONDS) }
        }
        val retained = received.archive.length(); check(retained in 1 until sent.archive.length()); check(received.checkpoint.isFile)
        // New host and receiver instances, same code and disk only, with no in-memory state.
        PortableLanTransfer.Host.reopen(code).use { host ->
            check(host.code == code); val sender = executor.submit { host.send(sent.archive) }
            PortableLanTransfer.Receiver(code).use { receiver ->
                var first = -1
                receiver.receivePersistent(received.archive,received.checkpoint,progress = { if(first < 0) first = it })
                check(first >= 35); check(receiver.isComplete(received.archive,received.checkpoint)); check(receiver.archiveReader(received.archive.inputStream()).use { it.readBytes() }.contentEquals(original))
            }
            sender.get(20,TimeUnit.SECONDS)
        }
        PortableLanTransfer.Receiver(code).use { receiver ->
            check(receiver.isComplete(received.archive,received.checkpoint))
            // Corrupt stored bytes; never resume using unverified prefix.
            RandomAccessFile(received.archive,"rw").use { val first = it.read(); it.seek(0); it.write(first xor 1) }
            check(runCatching { receiver.isComplete(received.archive,received.checkpoint) }.isFailure)
        }
        val unrelated = dir.resolve("original-download.zip").apply { writeText("keep") }; stage.discardAll(); check(unrelated.readText() == "keep" && !sent.archive.exists() && !received.archive.exists())
        println("PASS: persistent authenticated checkpoint; new host and receiver resume at $retained bytes; offline verification; tamper rejected; staging cleanup preserves unrelated files")
    } finally { executor.shutdownNow(); dir.deleteRecursively() }
}
