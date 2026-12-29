package ir.amirab.downloader.history

import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.assertFalse

class LanPeerAuthenticationTest {

    @Test
    fun correctKeyAndRoleAreAccepted() {
        val key = ByteArray(32) { 7 }

        val proof = LanPeerAuthentication.proof(
            key,
            "server",
        )

        assertTrue(
            LanPeerAuthentication.verify(
                proof,
                key,
                "server",
            )
        )
    }

    @Test
    fun wrongKeyRoleAndModifiedProofAreRejected() {
        val key = ByteArray(32) { 7 }
        val wrongKey = ByteArray(32) { 8 }

        val proof = LanPeerAuthentication.proof(
            key,
            "client",
        )

        assertFalse(
            LanPeerAuthentication.verify(
                proof,
                wrongKey,
                "client",
            )
        )

        assertFalse(
            LanPeerAuthentication.verify(
                proof,
                key,
                "server",
            )
        )

        proof[0] = (proof[0].toInt() xor 1).toByte()

        assertFalse(
            LanPeerAuthentication.verify(
                proof,
                key,
                "client",
            )
        )
    }
}
