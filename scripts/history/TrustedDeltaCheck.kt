import ir.amirab.downloader.history.*
import kotlinx.coroutines.*
import java.net.InetAddress

fun main() = runBlocking {
    val key = SyncCrypto.generateKey(); val address = InetAddress.getLoopbackAddress()
    fun record(id: Long, status: String = "Paused", revision: Long = 1) = HistoryRecord("device-a","A",id,"file-$id.zip","",1024,id,status=status,updatedAt=revision)
    val original = (1L..2200L).map { record(it) }
    var clientRecords = original.take(2000).toList(); var serverRecords = original.drop(1999).toList() + record(5,"Completed",2)
    var clientReceived = 0; var serverReceived = 0
    suspend fun exchange() = coroutineScope {
        LanSyncServer.trustedHistory(address,0,key).use { server ->
            val serverJob = async(Dispatchers.IO) { server.exchangeHistoryOnce(HistorySnapshot(records=serverRecords)) { incoming -> serverReceived += incoming.records.size; serverRecords = HistoryMerger.merge(serverRecords,incoming.records) } }
            LanSyncClient.exchangeHistory(address,server.localPort,key,HistorySnapshot(records=clientRecords)) { incoming -> clientReceived += incoming.records.size; clientRecords = HistoryMerger.merge(clientRecords,incoming.records) }
            serverJob.await()
        }
    }
    exchange(); check(clientReceived == 201 && serverReceived == 1999); check(clientRecords == serverRecords && clientRecords.size == 2200 && clientRecords.first { it.localId == 5L }.isCompleted)
    clientReceived = 0; serverReceived = 0; exchange(); check(clientReceived == 0 && serverReceived == 0)
    clientRecords = clientRecords.map { if(it.localId == 6L) it.copy(status="Completed",updatedAt=3) else it }; exchange(); check(serverReceived == 1 && clientReceived == 1 && serverRecords == clientRecords)
    // An unauthenticated peer cannot submit any history.
    supervisorScope {
        LanSyncServer.trustedHistory(address,0,key).use { server ->
            var imported = false
            val serverJob = async(Dispatchers.IO) { runCatching { server.exchangeHistoryOnce(HistorySnapshot(records=serverRecords)) { imported = true } } }
            val failure = runCatching { LanSyncClient.exchangeHistory(address,server.localPort,SyncCrypto.generateKey(),HistorySnapshot(records=clientRecords)) { imported = true } }
            check(failure.isFailure && serverJob.await().isFailure && !imported)
        }
    }
    // Failed application commit cannot produce an ACK. A subsequent sync retries.
    clientRecords = clientRecords + record(99999)
    supervisorScope {
        LanSyncServer.trustedHistory(address,0,key).use { server ->
            val serverJob = async(Dispatchers.IO) { runCatching { server.exchangeHistoryOnce(HistorySnapshot(records=serverRecords)) { error("Simulated import failure") } }.also { server.close() } }
            val failure = runCatching { LanSyncClient.exchangeHistory(address,server.localPort,key,HistorySnapshot(records=clientRecords)) { error("Unexpected import") } }
            check(failure.isFailure && serverJob.await().isFailure)
        }
    }
    serverReceived = 0; clientReceived = 0; exchange(); check(serverReceived == 1 && clientRecords == serverRecords)
    key.fill(0)
    println("PASS: authenticated delta, multi-page 2200-record convergence, unchanged sync sends zero records, exact version change, wrong key rejected, failed commit retried")
}
