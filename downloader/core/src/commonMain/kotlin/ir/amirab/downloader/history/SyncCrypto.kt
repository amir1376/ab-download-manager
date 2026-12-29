package ir.amirab.downloader.history

import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object SyncCrypto {
    private const val KEY_BYTES = 32
    private const val NONCE_BYTES = 12
    private const val TAG_BYTES = 16
    private const val TAG_BITS = 128

    private val magic = byteArrayOf(
        65, 66, 68, 77, 1
    )

    private val random = SecureRandom()

    const val MAX_ENCRYPTED_BYTES =
        SyncBundleCodec.MAX_BYTES + 33

    fun generateKey(): ByteArray =
        ByteArray(KEY_BYTES).also {
            random.nextBytes(it)
        }

    fun encodeKey(key: ByteArray): String {
        require(key.size == KEY_BYTES)

        return Base64.getUrlEncoder()
            .withoutPadding()
            .encodeToString(key)
    }

    fun decodeKey(text: String): ByteArray {
        require(text.length == 43)

        return Base64.getUrlDecoder()
            .decode(text)
            .also {
                require(it.size == KEY_BYTES)
            }
    }

    fun encrypt(
        plaintext: ByteArray,
        key: ByteArray,
    ): ByteArray {
        require(key.size == KEY_BYTES)
        require(plaintext.size <= SyncBundleCodec.MAX_BYTES)

        val nonce = ByteArray(NONCE_BYTES).also {
            random.nextBytes(it)
        }

        val cipher = Cipher.getInstance(
            "AES/GCM/NoPadding"
        )

        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(TAG_BITS, nonce),
        )

        cipher.updateAAD(magic)

        val encrypted = cipher.doFinal(plaintext)

        return magic + nonce + encrypted
    }

    fun decrypt(
        packet: ByteArray,
        key: ByteArray,
    ): ByteArray {
        require(key.size == KEY_BYTES)

        val headerSize = magic.size + NONCE_BYTES

        require(
            packet.size in
                (headerSize + TAG_BYTES)..MAX_ENCRYPTED_BYTES
        )

        require(
            packet.copyOfRange(0, magic.size)
                .contentEquals(magic)
        ) {
            "Invalid sync packet"
        }

        val nonce = packet.copyOfRange(
            magic.size,
            headerSize,
        )

        val cipher = Cipher.getInstance(
            "AES/GCM/NoPadding"
        )

        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(TAG_BITS, nonce),
        )

        cipher.updateAAD(magic)

        return cipher.doFinal(
            packet,
            headerSize,
            packet.size - headerSize,
        )
    }

    fun encryptBundle(
        bundle: SyncBundle,
        key: ByteArray,
    ): ByteArray {
        return encrypt(
            SyncBundleCodec.encode(bundle)
                .encodeToByteArray(),
            key,
        )
    }

    fun decryptBundle(
        packet: ByteArray,
        key: ByteArray,
    ): SyncBundle {
        return SyncBundleCodec.decode(
            decrypt(packet, key).decodeToString()
        )
    }
}