package ir.amirab.downloader.history

import java.io.*
import java.net.*
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** One explicitly authorized, immutable encrypted archive. Reconnection resumes at a
 * verified chunk boundary, optionally using an authenticated durable checkpoint. No URL or plaintext
 * is sent. The archive is independently authenticated by SecureArchive on import. */
object PortableLanTransfer {
    private const val MAGIC = 0x41425033
    private const val CHUNK = 256 * 1024 // Wire/checkpoint format: must not change.
    private const val STREAM_BUFFER = 1024 * 1024
    private val chunkLabel = "ABDM-PART-LAN-1:chunk".encodeToByteArray()
    /** Same MAC as the original wire format, with one provider and scratch buffers per connection. */
    private class ChunkAuthenticator(session: ByteArray) {
        private val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(session,"HmacSHA256")) }
        private val position = ByteBuffer.allocate(8)
        private val tag = ByteArray(32)
        private val received = ByteArray(32)
        private fun calculate(offset: Long, bytes: ByteArray, length: Int) {
            position.putLong(0,offset)
            mac.update(chunkLabel); mac.update(position.array()); mac.update(bytes,0,length); mac.doFinal(tag,0)
        }
        fun write(out: DataOutputStream, offset: Long, bytes: ByteArray, length: Int) {
            calculate(offset,bytes,length); out.write(bytes,0,length); out.write(tag)
        }
        fun read(input: DataInputStream, offset: Long, bytes: ByteArray, length: Int) {
            input.readFully(bytes,0,length); input.readFully(received); calculate(offset,bytes,length)
            require(MessageDigest.isEqual(tag,received)) { "Invalid transfer authentication" }
        }
    }
    private const val RETRY_MS = 120_000L
    private val random = SecureRandom()
    private fun random32() = ByteArray(32).also(random::nextBytes)
    private fun long(n: Long) = ByteBuffer.allocate(8).putLong(n).array()
    private fun mac(key: ByteArray, label: String, vararg fields: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(key, "HmacSHA256")); update("ABDM-PART-LAN-1:$label".encodeToByteArray()); fields.forEach { update(it) }; doFinal()
    }
    private fun read(input: DataInputStream, n: Int) = ByteArray(n).also(input::readFully)
    private fun verify(input: DataInputStream, expected: ByteArray) {
        require(MessageDigest.isEqual(read(input, expected.size), expected)) { "Invalid transfer authentication" }
    }
    private fun local(address: InetAddress) = address is Inet4Address && (address.isSiteLocalAddress || address.isLinkLocalAddress || address.isLoopbackAddress)
    private fun password(key: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(mac(key,"archive")).toCharArray()
    private fun fingerprint(file: File, check: () -> Unit): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input -> val bytes = ByteArray(STREAM_BUFFER); while (true) { check(); val n = input.read(bytes); if(n < 0) break; digest.update(bytes, 0, n) } }
        return digest.digest()
    }
    private fun percent(offset: Long, length: Long) = ((offset.toDouble() / length) * 100).toInt().coerceIn(0,100)
    /** SO_TIMEOUT only bounds reads; this also interrupts a stalled write. */
    private class SocketIdleWatchdog(private val socket: Socket) : Closeable {
        private val deadline = AtomicLong(System.nanoTime()+30_000_000_000L)
        private val timer = Executors.newSingleThreadScheduledExecutor { action -> Thread(action,"ABDM-Portable-Timeout").apply { isDaemon = true } }
        init { timer.scheduleAtFixedRate({ if(System.nanoTime() > deadline.get()) runCatching { socket.close() } },1,1,TimeUnit.SECONDS) }
        fun pulse(seconds: Long = 30) { deadline.set(System.nanoTime()+seconds*1_000_000_000L) }
        override fun close() { timer.shutdownNow() }
    }
    private data class Pairing(val address: InetAddress, val port: Int, val key: ByteArray)
    private fun parse(code: String): Pairing {
        require(code.length <= 160); val parts = code.trim().split(':'); require(parts.size == 4 && parts[0] == "ABDM-PART-LAN-1")
        val octets = parts[1].split('.'); require(octets.size == 4 && octets.all { it.length in 1..3 && it.all(Char::isDigit) && it.toInt() in 0..255 })
        val address = InetAddress.getByAddress(octets.map { it.toInt().toByte() }.toByteArray()); require(local(address))
        val port = parts[2].toInt(); require(port in 1..65535); val key = Base64.getUrlDecoder().decode(parts[3]); require(key.size == 32)
        return Pairing(address, port, key)
    }
    /** The code is kept by the user, not saved in plaintext. Staging names contain
     * only an opaque fingerprint of its random secret; the endpoint may change. */
    fun archiveId(code: String): String {
        val key = parse(code).key
        return try { Base64.getUrlEncoder().withoutPadding().encodeToString(mac(key,"spool-id")) } finally { key.fill(0) }
    }
    class Host private constructor(address: InetAddress, port: Int, private val key: ByteArray) : Closeable {
        constructor(address: InetAddress) : this(address,0,random32())
        companion object {
            fun reopen(code: String, address: InetAddress? = null): Host {
                val pairing = parse(code)
                return Host(address ?: pairing.address,pairing.port,pairing.key)
            }
        }
        private val server = ServerSocket().apply {
            try { require(local(address)); reuseAddress = true; bind(InetSocketAddress(address, port)); soTimeout = 1000 }
            catch(e: Throwable) { close(); key.fill(0); throw e }
        }
        @Volatile private var active: Socket? = null
        val code: String get() = "ABDM-PART-LAN-1:${server.inetAddress.hostAddress}:${server.localPort}:${Base64.getUrlEncoder().withoutPadding().encodeToString(key)}"
        fun archiveWriter(output: OutputStream): OutputStream {
            val pass = password(key); return try { SecureArchive.writer(output,pass) } finally { pass.fill('\u0000') }
        }
        fun send(archive: File, check: () -> Unit = {}, progress: (Int) -> Unit = {}) =
            sendInternal(archive, null, check, progress)

        /** Only use a fresh, finalized private archive's SHA-256, computed as it was written.
         * Restored spools use send() and a full disk scan. The receiver still verifies the
         * entire archive on disk before acknowledging receipt. */
        fun sendPrepared(archive: File, writtenLength: Long, writtenDigest: ByteArray,
                         check: () -> Unit = {}, progress: (Int) -> Unit = {}) {
            require(writtenLength > 0 && archive.length() == writtenLength && writtenDigest.size == 32)
            sendInternal(archive, writtenDigest.copyOf(), check, progress)
        }
        private fun sendInternal(archive: File, preparedDigest: ByteArray?, check: () -> Unit, progress: (Int) -> Unit) {
            val length = archive.length(); require(length > 0)
            val digest = preparedDigest ?: fingerprint(archive,check)
            var deadline = System.nanoTime() + RETRY_MS * 1_000_000
            while(true) {
                check(); kotlin.check(!server.isClosed); if(System.nanoTime() > deadline) throw SocketTimeoutException("Transfer reconnect expired")
                try {
                    server.accept().use { socket ->
                        active = socket; require(local(socket.inetAddress)); socket.soTimeout = 15_000
                        SocketIdleWatchdog(socket).use { watchdog ->
                        val input = DataInputStream(socket.getInputStream().buffered(STREAM_BUFFER)); val out = DataOutputStream(socket.getOutputStream().buffered(STREAM_BUFFER))
                        val challenge = random32(); out.writeInt(MAGIC); out.write(challenge); out.flush()
                        val client = read(input,32); val session = mac(key,"session",challenge,client)
                        try {
                            verify(input,mac(session,"client"))
                            out.writeLong(length); out.write(digest); out.write(mac(session,"manifest",long(length),digest)); out.flush()
                            val offset = input.readLong(); verify(input,mac(session,"offset",long(offset)))
                            require(offset in 0..length && (offset == length || offset % CHUNK == 0L))
                            RandomAccessFile(archive,"r").use { file ->
                                file.seek(offset); var pos = offset; val buffer = ByteArray(CHUNK); val auth = ChunkAuthenticator(session)
                                while(pos < length) {
                                    check(); val n = minOf(CHUNK.toLong(),length-pos).toInt(); file.readFully(buffer,0,n)
                                    auth.write(out,pos,buffer,n)
                                    pos += n; watchdog.pulse(); deadline = System.nanoTime() + RETRY_MS * 1_000_000; progress(percent(pos,length))
                                }
                            }
                            out.flush(); socket.soTimeout = 120_000; watchdog.pulse(120); verify(input,mac(session,"received",digest)); return
                        } finally { session.fill(0) }
                        }
                    }
                } catch(e: IOException) { if(server.isClosed) throw e; check() }
                catch(e: IllegalArgumentException) { if(server.isClosed) throw e; check() }
                finally { active = null }
            }
        }
        override fun close() { runCatching { server.close() }; runCatching { active?.close() }; key.fill(0) }
    }
    class Receiver(code: String) : Closeable {
        private val address: InetAddress
        private val port: Int
        private val key: ByteArray
        @Volatile private var active: Socket? = null
        @Volatile private var closed = false
        private val lifecycle = Any()
        private var receiving = false
        private fun <T> operation(block: () -> T): T {
            synchronized(lifecycle) { kotlin.check(!closed && !receiving); receiving = true }
            try { return block() } finally { synchronized(lifecycle) { receiving = false; if(closed) key.fill(0) } }
        }
        init { val pairing = parse(code); address = pairing.address; port = pairing.port; key = pairing.key }
        private data class Checkpoint(val length: Long, val offset: Long, val digest: ByteArray, val chain: ByteArray)
        private fun nextChain(digest: MessageDigest, previous: ByteArray, bytes: ByteArray, length: Int): ByteArray {
            digest.update(previous); digest.update(bytes,0,length); return digest.digest()
        }
        private fun loadCheckpoint(target: File, checkpoint: File, check: () -> Unit): Checkpoint? {
            if(!checkpoint.exists()) { require(target.length() == 0L) { "Missing transfer checkpoint; discard the staging file first" }; return null }
            require(checkpoint.length() == 112L && target.isFile)
            val bytes = checkpoint.readBytes(); val payload = bytes.copyOfRange(0,80)
            require(MessageDigest.isEqual(bytes.copyOfRange(80,112),mac(key,"checkpoint",payload))) { "Invalid transfer checkpoint" }
            val data = ByteBuffer.wrap(payload); val length = data.long; val offset = data.long
            val digest = ByteArray(32).also(data::get); val chain = ByteArray(32).also(data::get)
            require(length > 0 && offset in 0..length && offset <= target.length() && (offset == length || offset % CHUNK == 0L))
            var actual = ByteArray(32)
            RandomAccessFile(target,"r").use { file ->
                var pos = 0L; val chunk = ByteArray(CHUNK); val chainDigest = MessageDigest.getInstance("SHA-256")
                while(pos < offset) { check(); val n = minOf(CHUNK.toLong(),offset-pos).toInt(); file.readFully(chunk,0,n); actual = nextChain(chainDigest,actual,chunk,n); pos += n }
            }
            require(MessageDigest.isEqual(chain,actual)) { "Staged bytes changed; discard the transfer before retrying" }
            return Checkpoint(length,offset,digest,chain)
        }
        private fun saveCheckpoint(checkpoint: File, length: Long, offset: Long, digest: ByteArray, chain: ByteArray) {
            val payload = ByteBuffer.allocate(80).putLong(length).putLong(offset).put(digest).put(chain).array()
            val temp = File.createTempFile("checkpoint-", ".tmp", checkpoint.absoluteFile.parentFile)
            try {
                FileOutputStream(temp).use { it.write(payload); it.write(mac(key,"checkpoint",payload)); it.fd.sync() }
                Files.move(temp.toPath(),checkpoint.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
            } finally { temp.delete() }
        }
        fun archiveReader(input: InputStream): InputStream = operation {
            val pass = password(key); try { SecureArchive.reader(input,pass) } finally { pass.fill('\u0000') }
        }
        fun isComplete(target: File, checkpoint: File, check: () -> Unit = {}): Boolean = operation {
            val saved = loadCheckpoint(target,checkpoint,check)
            saved != null && saved.offset == saved.length && target.length() == saved.length && MessageDigest.isEqual(fingerprint(target,check),saved.digest)
        }
        fun receive(target: File, check: () -> Unit = {}, progress: (Int) -> Unit = {}) = operation { receiveInternal(target,null,check,progress) }
        /** Retains only authenticated, flushed bytes. A new process must present the same code. */
        fun receivePersistent(target: File, checkpoint: File, check: () -> Unit = {}, progress: (Int) -> Unit = {}) = operation { receiveInternal(target,checkpoint,check,progress) }
        private fun receiveInternal(target: File, checkpoint: File?, check: () -> Unit, progress: (Int) -> Unit) {
            require(checkpoint == null || target.canonicalFile != checkpoint.canonicalFile)
            val saved = checkpoint?.let { loadCheckpoint(target,it,check) }
            if(checkpoint == null) require(target.length() == 0L)
            var offset = saved?.offset ?: 0L; var expectedLength = saved?.length ?: -1L; var expectedDigest: ByteArray? = saved?.digest
            var chain = saved?.chain ?: ByteArray(32)
            var durableOffset = saved?.offset ?: -1L
            var deadline = System.nanoTime() + RETRY_MS * 1_000_000
            while(true) {
                check(); kotlin.check(!closed); if(System.nanoTime() > deadline) throw SocketTimeoutException("Transfer reconnect expired")
                try {
                    Socket().use { socket ->
                        active = socket; kotlin.check(!closed); socket.connect(InetSocketAddress(address,port),5000); socket.soTimeout = 15_000
                        SocketIdleWatchdog(socket).use { watchdog ->
                        val input = DataInputStream(socket.getInputStream().buffered(STREAM_BUFFER)); val out = DataOutputStream(socket.getOutputStream().buffered(STREAM_BUFFER))
                        require(input.readInt() == MAGIC); val challenge = read(input,32); val client = random32(); val session = mac(key,"session",challenge,client)
                        try {
                            out.write(client); out.write(mac(session,"client")); out.flush()
                            val length = input.readLong(); val digest = read(input,32); verify(input,mac(session,"manifest",long(length),digest))
                            require(length > 0 && offset <= length && length-offset <= target.absoluteFile.parentFile.usableSpace) { "Insufficient disk space" }
                            if(expectedDigest == null) { expectedDigest = digest; expectedLength = length }
                            else require(expectedLength == length && MessageDigest.isEqual(expectedDigest,digest)) { "Source archive changed" }
                            out.writeLong(offset); out.write(mac(session,"offset",long(offset))); out.flush()
                            RandomAccessFile(target,"rw").use { file ->
                                if(file.length() != offset) { file.setLength(offset); durableOffset = -1L }; file.seek(offset)
                                val bytes = ByteArray(CHUNK); val auth = ChunkAuthenticator(session)
                                val chainDigest = MessageDigest.getInstance("SHA-256")
                                try {
                                    // Create a zero-offset checkpoint before writing any data.
                                    if(checkpoint != null && !checkpoint.exists()) { file.fd.sync(); saveCheckpoint(checkpoint,length,offset,digest,chain); durableOffset = offset }
                                    if(offset > 0) progress(percent(offset,length))
                                    while(offset < length) {
                                        check(); val n = minOf(CHUNK.toLong(),length-offset).toInt(); auth.read(input,offset,bytes,n)
                                        file.write(bytes,0,n); offset += n
                                        if(checkpoint != null) {
                                            chain = nextChain(chainDigest,chain,bytes,n)
                                            if(offset % (16L*CHUNK) == 0L || offset == length) { file.fd.sync(); saveCheckpoint(checkpoint,length,offset,digest,chain); durableOffset = offset }
                                        }
                                        watchdog.pulse(); deadline = System.nanoTime() + RETRY_MS * 1_000_000; progress(percent(offset,length))
                                    }
                                } finally {
                                    // Keep the original 4 MiB durability window, avoid a second identical fsync.
                                    if(checkpoint == null || durableOffset != offset) {
                                        file.fd.sync()
                                        if(checkpoint != null) { saveCheckpoint(checkpoint,length,offset,digest,chain); durableOffset = offset }
                                    }
                                }
                            }
                            require(MessageDigest.isEqual(fingerprint(target) { check(); watchdog.pulse() },digest)) { "Archive integrity mismatch" }
                            out.write(mac(session,"received",digest)); out.flush(); return
                        } finally { session.fill(0) }
                        }
                    }
                } catch(e: IOException) { check(); if(closed) throw e; Thread.sleep(500) }
                finally { active = null }
            }
        }
        override fun close() { synchronized(lifecycle) { closed = true; runCatching { active?.close() }; if(!receiving) key.fill(0) } }
    }
}
