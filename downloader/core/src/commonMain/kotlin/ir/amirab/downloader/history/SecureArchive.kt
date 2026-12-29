package ir.amirab.downloader.history

import java.io.*
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** Versioned, bounded, authenticated stream. Each frame has a unique nonce;
 * an authenticated empty final frame detects truncation. No plaintext is returned
 * from a frame until its tag verifies. The caller must stage before publishing. */
object SecureArchive {
    private val magic = "ABDMENC2".encodeToByteArray()
    private const val CHUNK = 256 * 1024
    private const val ITERATIONS = 600_000
    private val random = SecureRandom()
    private fun key(password: CharArray, salt: ByteArray): ByteArray {
        require(password.size in 12..1024) { "Use a passphrase of at least 12 characters" }
        val spec = PBEKeySpec(password, salt, ITERATIONS, 256)
        return try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded }
        finally { spec.clearPassword() }
    }
    private fun crypt(cipher: Cipher, mode: Int, key: SecretKeySpec, header: ByteArray, counter: Long, length: Int, bytes: ByteArray, inputLength: Int, output: ByteArray): Int {
        require(counter >= 0)
        val nonce = java.nio.ByteBuffer.allocate(12).put(header, 24, 4).putLong(counter).array()
        val aad = java.nio.ByteBuffer.allocate(header.size + 12).put(header).putLong(counter).putInt(length).array()
        cipher.init(mode,key,GCMParameterSpec(128,nonce)); cipher.updateAAD(aad)
        return cipher.doFinal(bytes,0,inputLength,output,0)
    }
    fun writer(output: OutputStream, password: CharArray): OutputStream {
        val header = magic + ByteArray(20).also(random::nextBytes)
        val secret = try { key(password, header.copyOfRange(8,24)) }
        catch (e: Throwable) { runCatching { output.close() }; throw e }
        val data = DataOutputStream(output.buffered(512*1024))
        try { data.write(header) } catch (e: Throwable) { secret.fill(0); runCatching { data.close() }; throw e }
        return object : OutputStream() {
            private val buffer = ByteArray(CHUNK)
            private val encrypted = ByteArray(CHUNK+16)
            private val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            private val secretKey = SecretKeySpec(secret,"AES")
            private var used = 0
            private var counter = 0L
            private var closed = false
            private var failed = false
            private fun frame() {
                try {
                    val written = crypt(cipher,Cipher.ENCRYPT_MODE,secretKey,header,counter++,used,buffer,used,encrypted)
                    data.writeInt(used); data.write(encrypted,0,written); used = 0
                } catch (e: Throwable) { failed = true; throw e }
            }
            override fun write(b: Int) { check(!closed); buffer[used++] = b.toByte(); if (used == CHUNK) frame() }
            override fun write(b: ByteArray, off: Int, len: Int) {
                check(!closed); require(off >= 0 && len >= 0 && off <= b.size - len)
                var pos = off; var left = len
                while (left > 0) { val n = minOf(left, CHUNK-used); b.copyInto(buffer,used,pos,pos+n); used += n; pos += n; left -= n; if(used==CHUNK) frame() }
            }
            override fun flush() { check(!closed); data.flush() }
            override fun close() {
                if (closed) return
                closed = true
                try { if(!failed) { if(used>0) frame(); frame(); data.flush() } }
                finally { secret.fill(0); buffer.fill(0); data.close() }
            }
        }
    }
    fun reader(input: InputStream, password: CharArray): InputStream {
        val data = DataInputStream(input.buffered(512*1024))
        val header = ByteArray(28)
        val secret = try { data.readFully(header); require(header.copyOfRange(0,8).contentEquals(magic)) { "Not an encrypted ABDM archive" }; key(password, header.copyOfRange(8,24)) }
        catch(e: Throwable) { runCatching { data.close() }; throw e }
        return object : InputStream() {
            private val buffer = ByteArray(CHUNK)
            private val encrypted = ByteArray(CHUNK+16)
            private val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            private val secretKey = SecretKeySpec(secret,"AES")
            private var available = 0
            private var failed = false
            private var pos = 0
            private var counter = 0L
            private var ended = false
            private var closed = false
            private fun ready(): Boolean {
                check(!closed && !failed)
                if(pos < available) return true
                if(ended) return false
                try {
                    val length = data.readInt(); require(length in 0..CHUNK)
                    data.readFully(encrypted,0,length+16)
                    // Publish bytes only after the GCM tag has verified.
                    available = crypt(cipher,Cipher.DECRYPT_MODE,secretKey,header,counter++,length,encrypted,length+16,buffer); pos = 0
                    check(available == length)
                    if(length==0) { require(data.read() == -1) { "Trailing data" }; ended=true; return false }
                    return true
                } catch(e: Throwable) { failed = true; available = 0; buffer.fill(0); throw e }
            }
            override fun read(): Int = if(ready()) buffer[pos++].toInt() and 255 else -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                require(off >= 0 && len >= 0 && off <= b.size-len); if(len==0) return 0
                if(!ready()) return -1
                val n=minOf(len,available-pos); buffer.copyInto(b,off,pos,pos+n); pos+=n; return n
            }
            override fun close() { if(!closed) { closed=true; secret.fill(0); buffer.fill(0); data.close() } }
        }
    }
}
