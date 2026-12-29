package ir.amirab.downloader.history

import java.io.*
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID

/** Encrypted, bounded multi-peer registry. Each pairing has its own secret and
 * independent revocation. Reads old single-peer archives without modifying them. */
class TrustedPeer(val id: String, val profile: TrustedSyncProfile) {
    init { require(UUID.fromString(id).toString() == id) }
    override fun toString() = "TrustedPeer($id, redacted)"
}
class TrustedPeerRegistry(private val file: File) {
    companion object { const val MAX_PEERS = 16; private const val MAGIC = "ABDM-TRUST-REGISTRY-2" }
    fun exists() = file.isFile
    @Synchronized fun load(pass: CharArray): List<TrustedPeer> {
        if (!file.exists()) return emptyList()
        require(file.length() in 1..16384)
        val data = SecureArchive.reader(file.inputStream(), pass).use { it.readBytes() }
        try {
            require(data.size <= 8192)
            val lines = data.decodeToString(throwOnInvalidSequence = true).split('\n')
            if (lines.firstOrNull() != MAGIC) {
                require(lines.size == 2 && lines[0] in setOf("host", "client"))
                // Stable migration ID without retaining the plaintext secret in a filename.
                val id = UUID.nameUUIDFromBytes(data).toString()
                return listOf(TrustedPeer(id, TrustedSyncProfile(lines[0] == "host", lines[1])))
            }
            require(lines.size in 1..MAX_PEERS + 1)
            return validate(lines.drop(1).map { line ->
                val fields = line.split('\t'); require(fields.size == 3 && fields[1] in setOf("host", "client"))
                TrustedPeer(fields[0], TrustedSyncProfile(fields[1] == "host", fields[2]))
            })
        } finally { data.fill(0) }
    }
    private fun validate(peers: List<TrustedPeer>): List<TrustedPeer> {
        require(peers.size <= MAX_PEERS && peers.map { it.id }.distinct().size == peers.size)
        val fingerprints = peers.map { peer ->
            val key = peer.profile.pairing().key()
            try { MessageDigest.getInstance("SHA-256").digest(key).toList() } finally { key.fill(0) }
        }
        require(fingerprints.distinct().size == peers.size) { "Peer already trusted" }
        return peers
    }
    @Synchronized fun save(peers: List<TrustedPeer>, pass: CharArray) {
        validate(peers)
        val parent = requireNotNull(file.absoluteFile.parentFile); require(parent.isDirectory || parent.mkdirs())
        val temp = File.createTempFile("trust-registry-", ".tmp", parent)
        try {
            SecureArchive.writer(temp.outputStream(), pass).use { out ->
                out.write(MAGIC.encodeToByteArray())
                for (peer in peers) out.write("\n${peer.id}\t${if(peer.profile.host) "host" else "client"}\t${peer.profile.code}".encodeToByteArray())
            }
            RandomAccessFile(temp, "rw").use { it.fd.sync() }
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally { temp.delete() }
    }
    @Synchronized fun add(profile: TrustedSyncProfile, pass: CharArray): TrustedPeer {
        val peers = load(pass)
        val peer = TrustedPeer(UUID.randomUUID().toString(), profile)
        save(peers + peer, pass); return peer
    }
    @Synchronized fun remove(id: String, pass: CharArray) {
        val peers = load(pass); require(peers.any { it.id == id }); save(peers.filterNot { it.id == id }, pass)
    }
    @Synchronized fun updateAddress(id: String, address: java.net.InetAddress, pass: CharArray) {
        val peers = load(pass); require(peers.any { it.id == id })
        save(peers.map { peer ->
            if (peer.id != id) peer else {
                val old = peer.profile.pairing(); val key = old.key()
                try { TrustedPeer(id, TrustedSyncProfile(peer.profile.host, LanPairingCode.create(address, old.port, key).encode().replaceFirst("ABDM1:", "ABDM-TRUST-1:"))) }
                finally { key.fill(0) }
            }
        }, pass)
    }
}

/** Public discovery hint derived from a random secret; the transport still authenticates the peer. */
object TrustedPeerDiscoveryTag {
    fun fromKey(key: ByteArray): String {
        require(key.size == 32)
        val mac = javax.crypto.Mac.getInstance("HmacSHA256")
        mac.init(javax.crypto.spec.SecretKeySpec(key,"HmacSHA256"))
        return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal("ABDM-TRUST-DISCOVERY-3".encodeToByteArray()))
    }
}
