package ir.amirab.downloader.history

import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

internal object LanPeerAuthentication {

    private const val PROOF_BYTES = 32

    fun proof(
        sessionKey: ByteArray,
        role: String,
    ): ByteArray {
        require(sessionKey.size == 32)
        require(role == "client" || role == "server")

        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(sessionKey, "HmacSHA256"))

        return mac.doFinal(
            "ABDM-LAN-peer-proof-v2:$role"
                .toByteArray(Charsets.UTF_8)
        )
    }

    fun verify(
        received: ByteArray,
        sessionKey: ByteArray,
        role: String,
    ): Boolean {
        if (received.size != PROOF_BYTES) return false

        val expected = proof(sessionKey, role)

        return try {
            MessageDigest.isEqual(received, expected)
        } finally {
            expected.fill(0)
        }
    }

    fun send(
        output: DataOutputStream,
        sessionKey: ByteArray,
        role: String,
    ) {
        val value = proof(sessionKey, role)

        try {
            output.write(value)
            output.flush()
        } finally {
            value.fill(0)
        }
    }

    fun receive(
        input: DataInputStream,
        sessionKey: ByteArray,
        role: String,
    ) {
        val value = ByteArray(PROOF_BYTES)

        try {
            input.readFully(value)

            require(verify(value, sessionKey, role)) {
                "Peer authentication failed"
            }
        } finally {
            value.fill(0)
        }
    }
}
