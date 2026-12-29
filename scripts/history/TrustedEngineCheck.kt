import com.abdownloadmanager.shared.util.*
import ir.amirab.downloader.history.HistoryRecord
import kotlinx.coroutines.*
import java.net.InetAddress
import java.nio.file.Files
fun main() = runBlocking {
    val dir = Files.createTempDirectory("abdm-engine").toFile(); val workers = CoroutineScope(SupervisorJob()+Dispatchers.IO)
    val pass = "standalone test passphrase".toCharArray()
    fun record(id: String) = HistoryRecord(id,id,1,"$id.zip","",100,1,status="Completed",updatedAt=1)
    val hostService = DownloadSyncService(listOf(record("host"))); val aService = DownloadSyncService(listOf(record("a"))); val bService = DownloadSyncService(listOf(record("b")))
    val host = TrustedSyncEngine(hostService,workers,dir.resolve("host")); val a = TrustedSyncEngine(aService,workers,dir.resolve("a")); val b = TrustedSyncEngine(bService,workers,dir.resolve("b"))
    try {
        val address = InetAddress.getByName("127.0.0.1")
        val codeA = host.newHost(address,pass); val codeB = host.newHost(address,pass)
        check(codeA != codeB && host.activeIds.value.size == 2)
        a.newClient(codeA,pass); b.newClient(codeB,pass)
        withTimeout(15_000) { while(hostService.snapshot().size != 3 || aService.snapshot().size < 2 || bService.snapshot().size < 2) delay(50) }
        val first = host.peers.value.first().id; host.stopPeer(first); check(host.activeIds.value.size == 1)
        host.startPeer(first,pass); check(host.activeIds.value.size == 2)
        host.revoke(first,pass); check(host.peers.value.size == 1 && host.activeIds.value.size == 1)
        host.stopAll(); a.stopAll(); b.stopAll(); check(host.activeIds.value.isEmpty())
        val restarted = TrustedSyncEngine(hostService,workers,dir.resolve("host")); restarted.unlock(pass); check(restarted.peers.value.size == 1); restarted.stopAll()
        println("PASS: two concurrent authenticated peers; three-device history merge; independent stop/start/revoke; saved registry unlock after engine restart")
    } finally { workers.cancel(); pass.fill('\u0000'); dir.deleteRecursively() }
}
