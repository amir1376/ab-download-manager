package ir.amirab.downloader.history

import java.io.RandomAccessFile
import java.net.InetAddress
import java.nio.file.Files
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlin.test.*

class UnifiedContinuationTest {
    private fun history(id: Long, status: String = "Paused", revision: Long = 1) = HistoryRecord("peer","Device",id,"file-$id.zip","",1024,id,status=status,updatedAt=revision)
    @Test fun trustedRegistryMigrationAndIndependentRevocation() {
        val dir = Files.createTempDirectory("trust-v2").toFile(); val pass = "correct test passphrase".toCharArray()
        fun profile(port: Int) = TrustedSyncProfile(false,LanPairingCode.create(InetAddress.getByName("127.0.0.1"),port,SyncCrypto.generateKey()).encode().replaceFirst("ABDM1:","ABDM-TRUST-1:"))
        try {
            val file = dir.resolve("trust"); TrustedSyncProfileStore(file).save(profile(1234),pass)
            val store = TrustedPeerRegistry(file); val first = store.load(pass).single(); val second = store.add(profile(1235),pass)
            assertEquals(2,store.load(pass).size); assertFails { store.add(second.profile,pass) }; store.remove(first.id,pass)
            assertEquals(second.id,TrustedPeerRegistry(file).load(pass).single().id)
        } finally { pass.fill('\u0000'); dir.deleteRecursively() }
    }
    @Test fun trustedDeltaRealJsonConvergesAndSkipsUnchanged() = runBlocking {
        val key = SyncCrypto.generateKey(); val address = InetAddress.getByName("127.0.0.1")
        var a = (1L..350).map { history(it) }; var b = listOf(history(1,"Completed",2),history(400))
        var received = 0
        suspend fun exchange() = coroutineScope {
            LanSyncServer.trustedHistory(address,0,key).use { server ->
                val job = async(Dispatchers.IO) { server.exchangeHistoryOnce(HistorySnapshot(records=b)) { remote -> received += remote.records.size; b = HistoryMerger.merge(b,remote.records) } }
                LanSyncClient.exchangeHistory(address,server.localPort,key,HistorySnapshot(records=a)) { remote -> a = HistoryMerger.merge(a,remote.records) }
                job.await()
            }
        }
        try { exchange(); assertEquals(a,b); assertEquals(350,received); assertEquals(351,a.size); received = 0; exchange(); assertEquals(0,received) }
        finally { key.fill(0) }
    }
    @Test fun durableTransferRestartsWithAuthenticatedPrefix() {
        val dir = Files.createTempDirectory("persistent-lan-test").toFile(); val pool = Executors.newSingleThreadExecutor()
        val staging = PortableTransferStaging(dir); val address = InetAddress.getByName("127.0.0.1"); val bytes = ByteArray(2_000_000) { (it % 239).toByte() }
        try {
            var code = ""; lateinit var sent: PortableTransferStaging.FilesForJob; lateinit var received: PortableTransferStaging.FilesForJob
            PortableLanTransfer.Host(address).use { host ->
                code = host.code; sent = staging.forJob(code,1,1,true); received = staging.forJob(code,2,2,false)
                val tmp = staging.newExport(sent.archive); host.archiveWriter(tmp.outputStream()).use { it.write(bytes) }; staging.publishExport(tmp,sent.archive)
                val job = pool.submit { host.send(sent.archive) }
                PortableLanTransfer.Receiver(code).use { receiver -> assertFails { receiver.receivePersistent(received.archive,received.checkpoint,progress={ if(it >= 20) error("interrupt") }) } }
                host.close(); runCatching { job.get(20,TimeUnit.SECONDS) }
            }
            val retained = received.archive.length(); assertTrue(retained in 1 until sent.archive.length())
            PortableLanTransfer.Host.reopen(code).use { host ->
                val job = pool.submit { host.send(sent.archive) }
                PortableLanTransfer.Receiver(code).use { receiver ->
                    var first = -1; receiver.receivePersistent(received.archive,received.checkpoint,progress={ if(first < 0) first=it })
                    assertTrue(first >= 20); assertTrue(receiver.isComplete(received.archive,received.checkpoint)); assertContentEquals(bytes,receiver.archiveReader(received.archive.inputStream()).use { it.readBytes() })
                    RandomAccessFile(received.archive,"rw").use { val value=it.read(); it.seek(0); it.write(value xor 1) }
                    assertFails { receiver.isComplete(received.archive,received.checkpoint) }
                }; job.get(20,TimeUnit.SECONDS)
            }
        } finally { pool.shutdownNow(); dir.deleteRecursively() }
    }
    @Test fun pendingCrossStoreIntentSurvivesReopeningWithoutPublishingTasks() {
        val dir = Files.createTempDirectory("sync-intent").toFile()
        try {
            val record=history(1); val task=TransferableDownload(record.copy(url="https://example.test/a"),"https://example.test/a",TransferDownloadType.HTTP)
            val pending=PendingSyncImport(HistorySnapshot(records=listOf(record)),listOf(task))
            ImportedTaskStore(dir).save(ImportedTaskState(pendingImport=pending))
            val reopened=ImportedTaskStore(dir); val state=reopened.load(); assertEquals(pending,state.pendingImport); assertTrue(state.tasks.isEmpty())
            reopened.save(state.copy(tasks=TransferTaskMerger.merge(state.tasks,pending.tasks),pendingImport=null)); assertNull(reopened.load().pendingImport); assertEquals(1,reopened.load().tasks.size)
        } finally { dir.deleteRecursively() }
    }
}
