package ir.amirab.downloader.history

import java.net.InetAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFails
import kotlin.test.assertContentEquals

class LanPairingCodeTest {

    private val address =
        InetAddress.getByName("192.168.1.10")

    @Test
    fun pairingCodeRoundTrip() {
        val key = SyncCrypto.generateKey()

        val original = LanPairingCode.create(
            address, 49152, key
        )

        val decoded =
            LanPairingCode.decode(original.encode())

        assertEquals(address, decoded.address)
        assertEquals(49152, decoded.port)
        assertContentEquals(key, decoded.key())
    }

    @Test
    fun invalidVersionIsRejected() {
        assertFails {
            LanPairingCode.decode(
                "ABDM2:192.168.1.10:49152:" +
                    SyncCrypto.encodeKey(
                        SyncCrypto.generateKey()
                    )
            )
        }
    }

    @Test
    fun publicAddressIsRejected() {
        assertFails {
            LanPairingCode.create(
                InetAddress.getByName("8.8.8.8"),
                49152,
                SyncCrypto.generateKey(),
            )
        }
    }

    @Test
    fun invalidPortIsRejected() {
        assertFails {
            LanPairingCode.create(
                address,
                65536,
                SyncCrypto.generateKey(),
            )
        }
    }

    @Test
    fun hostnameIsRejectedWithoutDnsLookup() {
        assertFails {
            LanPairingCode.decode(
                "ABDM1:example.com:49152:" +
                    SyncCrypto.encodeKey(
                        SyncCrypto.generateKey()
                    )
            )
        }
    }

    @Test
    fun invalidIpv4IsRejected() {
        assertFails {
            LanPairingCode.decode(
                "ABDM1:192.168.999.10:49152:" +
                    SyncCrypto.encodeKey(
                        SyncCrypto.generateKey()
                    )
            )
        }
    }

    @Test
    fun secretIsNotIncludedInToString() {
        val key = SyncCrypto.generateKey()

        val code = LanPairingCode.create(
            address, 49152, key
        )

        assertFalse(
            code.toString().contains(
                SyncCrypto.encodeKey(key)
            )
        )
    }

    @Test
    fun returnedKeyIsAnIndependentCopy() {
        val key = SyncCrypto.generateKey()

        val code = LanPairingCode.create(
            address, 49152, key
        )

        code.key().fill(0)

        assertContentEquals(key, code.key())
    }
}