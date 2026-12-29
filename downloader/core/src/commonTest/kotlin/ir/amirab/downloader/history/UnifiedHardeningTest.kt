package ir.amirab.downloader.history

import ir.amirab.downloader.downloaditem.http.PortableHttpIdentity
import ir.amirab.downloader.downloaditem.http.PortableImportJournal
import ir.amirab.downloader.part.RangedPart
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.*

class UnifiedHardeningTest {
    @Test fun exactRangeAndStrongETag() {
        val tag = "\"test\""
        assertTrue(PortableHttpIdentity.isStrong(tag)); assertFalse(PortableHttpIdentity.isStrong("W/$tag")); assertFalse(PortableHttpIdentity.isStrong("\"a b\""))
        assertTrue(PortableHttpIdentity.validRange(206,"bytes 0-255/1024",null,256,tag,tag,1024,0,255))
        assertFalse(PortableHttpIdentity.validRange(206,"bytes 0-255/1024/1",null,256,tag,tag,1024,0,255))
        assertFalse(PortableHttpIdentity.validRange(200,"bytes 0-255/1024",null,256,tag,tag,1024,0,255))
    }
    @Test fun legacyImportAndPrivateMetadata() {
        val enc = Base64.getUrlEncoder().withoutPadding(); val hash = enc.encodeToString(ByteArray(32)); val name = enc.encodeToString("file.zip".encodeToByteArray())
        val legacy = "ABDM-HISTORY-1\n$hash\t$name\tPaused\t1\t2\n$hash\t$name\tCompleted\t1\t3\n"
        val result = HistoryCodec.decode(legacy).records.single(); assertTrue(result.isCompleted); assertEquals("",result.url)
        val old = result.copy(deviceId="other",url="https://example.test/secret-path?token=private",urlFingerprint=null)
        val redacted = HistoryRecordMapper.privateHistory(old)
        assertFalse(HistoryCodec.encode(HistorySnapshot(records=listOf(redacted))).contains("secret-path"))
        assertEquals(1,DuplicateMatcher.find("file.zip","https://example.test/secret-path?token=new",-1,listOf(redacted)).size)
    }
    @Test fun encryptedLanResumesAfterDisconnect() {
        val dir = Files.createTempDirectory("abdm-lan-test").toFile(); val executor = Executors.newSingleThreadExecutor()
        try {
            PortableLanTransfer.Host(InetAddress.getByName("127.0.0.1")).use { host ->
                val source = File(dir,"source"); val target = File(dir,"target"); val bytes = ByteArray(1_500_000) { (it % 239).toByte() }
                host.archiveWriter(source.outputStream()).use { it.write(bytes) }
                val sender = executor.submit { host.send(source) }; var interrupted = false; val observed = mutableListOf<Int>()
                PortableLanTransfer.Receiver(host.code).use { receiver ->
                    receiver.receive(target, progress = { observed += it; if(!interrupted && it >= 25) { interrupted = true; throw IOException("test interruption") } })
                    assertContentEquals(bytes,receiver.archiveReader(target.inputStream()).use { it.readBytes() })
                }
                sender.get(20,TimeUnit.SECONDS); assertTrue(interrupted); assertTrue(observed.zipWithNext().all { (a,b) -> a <= b }); assertEquals(100,observed.last())
            }
        } finally { executor.shutdownNow(); dir.deleteRecursively() }
    }
    @Test fun persistedTrustRequiresUnlockAndCanBeRevoked() {
        val dir = Files.createTempDirectory("abdm-trust-test").toFile()
        try {
            val file = File(dir,"trust"); val store = TrustedSyncProfileStore(file)
            val code = LanPairingCode.create(InetAddress.getByName("127.0.0.1"),4321,SyncCrypto.generateKey()).encode().replaceFirst("ABDM1:","ABDM-TRUST-1:")
            val pass = "test passphrase long".toCharArray()
            store.save(TrustedSyncProfile(false,code),pass); assertEquals(code,store.load(pass).code); assertFails { store.load("wrong passphrase".toCharArray()) }
            store.revoke(); assertFalse(store.exists())
        } finally { dir.deleteRecursively() }
    }
    @Test fun recoveryDoesNotTouchUnrelatedFile() {
        val dir = Files.createTempDirectory("abdm-journal-test").toFile()
        try {
            val journal = PortableImportJournal(File(dir,"transaction")); val staging = File(dir,"stage"); val target = File(dir,"target")
            staging.writeBytes(ByteArray(100) { it.toByte() }); val parts = listOf(RangedPart(0,49,10),RangedPart(50,99,70))
            val entry = journal.prepare(target,staging,100,"\"etag\"",-1,null,false,parts) {}
            // Same content is insufficient: file identity differs.
            target.writeBytes(staging.readBytes()); assertFails { journal.quarantine(entry,target) {} }; assertTrue(target.exists())
            assertEquals(parts,journal.load(target).parts); assertFails { journal.load(File(dir,"unrelated")) }
        } finally { dir.deleteRecursively() }
    }
}
