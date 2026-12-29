import ir.amirab.downloader.history.*
import java.net.InetAddress
import java.nio.file.Files
fun main() {
    val dir = Files.createTempDirectory("abdm-registry").toFile(); val file = dir.resolve("trust.enc")
    val pass = "correct test passphrase".toCharArray(); val wrong = "incorrect test passphrase".toCharArray()
    fun profile(port: Int, host: Boolean = false): TrustedSyncProfile {
        val key = SyncCrypto.generateKey()
        return try { TrustedSyncProfile(host,LanPairingCode.create(InetAddress.getByName("127.0.0.1"),port,key).encode().replaceFirst("ABDM1:","ABDM-TRUST-1:")) } finally { key.fill(0) }
    }
    try {
        val old = profile(12345,true); TrustedSyncProfileStore(file).save(old,pass)
        val registry = TrustedPeerRegistry(file); val legacy = registry.load(pass).single(); check(legacy.profile.code == old.code && legacy.profile.host)
        check(registry.load(pass).single().id == legacy.id)
        val second = registry.add(profile(12346),pass); val third = registry.add(profile(12347),pass)
        check(TrustedPeerRegistry(file).load(pass).map { it.id } == listOf(legacy.id,second.id,third.id))
        check(runCatching { registry.add(second.profile,pass) }.isFailure)
        check(runCatching { registry.load(wrong) }.isFailure)
        check(runCatching { registry.remove(second.id,wrong) }.isFailure)
        val oldKey = second.profile.pairing().key()
        registry.updateAddress(second.id,InetAddress.getByName("192.168.1.23"),pass)
        val changed = registry.load(pass).single { it.id == second.id }.profile.pairing(); check(changed.address.hostAddress == "192.168.1.23" && changed.key().contentEquals(oldKey))
        registry.remove(second.id,pass); check(registry.load(pass).map { it.id } == listOf(legacy.id,third.id))
        check(!file.readBytes().toString(Charsets.ISO_8859_1).contains(old.code))
        val bytes = file.readBytes(); bytes[bytes.lastIndex-3] = (bytes[bytes.lastIndex-3].toInt() xor 1).toByte(); file.writeBytes(bytes); check(runCatching { registry.load(pass) }.isFailure)
        println("PASS: single-peer migration, three peers, restart, duplicate rejection, bad password, address change retains key, selective revocation, tamper rejection")
    } finally { pass.fill('\u0000'); wrong.fill('\u0000'); dir.deleteRecursively() }
}
