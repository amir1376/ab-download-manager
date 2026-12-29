import ir.amirab.downloader.history.*
import java.io.File
import java.net.InetAddress
import java.nio.file.Files
fun main() {
    val dir = Files.createTempDirectory("abdm-trust-check").toFile()
    val file = File(dir,"peer.abdmenc"); val store = TrustedSyncProfileStore(file)
    val pass = "correct test passphrase".toCharArray(); val wrong = "incorrect test passphrase".toCharArray()
    try {
        val key = SyncCrypto.generateKey()
        val code = LanPairingCode.create(InetAddress.getByName("127.0.0.1"),38752,key).encode().replaceFirst("ABDM1:","ABDM-TRUST-1:")
        val profile = TrustedSyncProfile(false,code); store.save(profile,pass)
        check(store.exists() && store.load(pass).code == code && !store.load(pass).host)
        check(!file.readBytes().toString(Charsets.ISO_8859_1).contains(code)); check(runCatching { store.load(wrong) }.isFailure)
        val data = file.readBytes(); data[data.lastIndex-3] = (data[data.lastIndex-3].toInt() xor 1).toByte(); file.writeBytes(data)
        check(runCatching { store.load(pass) }.isFailure)
        store.revoke(); check(!store.exists()); key.fill(0)
        println("PASS: persistent peer key encrypted, correct unlock, wrong password and tamper rejected, local revoke")
    } finally { pass.fill('\u0000'); wrong.fill('\u0000'); dir.deleteRecursively() }
}
