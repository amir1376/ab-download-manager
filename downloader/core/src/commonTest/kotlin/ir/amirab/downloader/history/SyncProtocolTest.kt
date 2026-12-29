package ir.amirab.downloader.history

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFalse
import kotlin.test.assertFails
import kotlin.test.assertContentEquals

class SyncProtocolTest {

    private fun record() = HistoryRecord(
        deviceId = "android-device",
        deviceName = "Android",
        localId = 1L,
        name = "archive.zip",
        url = "https://example.com/archive.zip",
        contentLength = 4096L,
        dateAdded = 10L,
        status = "Added",
        updatedAt = 100L,
    )

    private fun bundle(): SyncBundle {
        val record = record()

        val task = TransferableDownload(
            origin = record,
            downloadUrl =
                "https://example.com/archive.zip?token=private",
            type = TransferDownloadType.HTTP,
        )

        return SyncBundleCodec.create(
            historyJson = HistoryCodec.encode(
                HistorySnapshot(records = listOf(record))
            ),
            tasksJson = DownloadTransferCodec.encode(
                DownloadTransferSnapshot(tasks = listOf(task))
            ),
        )
    }

    @Test
    fun bundleRoundTrip() {
        val original = bundle()

        assertEquals(
            original,
            SyncBundleCodec.decode(
                SyncBundleCodec.encode(original)
            )
        )
    }

    @Test
    fun encryptedBundleRoundTrip() {
        val original = bundle()
        val key = SyncCrypto.generateKey()

        assertEquals(
            original,
            SyncCrypto.decryptBundle(
                SyncCrypto.encryptBundle(original, key),
                key,
            )
        )
    }

    @Test
    fun keyRoundTrip() {
        val key = SyncCrypto.generateKey()

        assertEquals(32, key.size)

        assertContentEquals(
            key,
            SyncCrypto.decodeKey(
                SyncCrypto.encodeKey(key)
            )
        )
    }

    @Test
    fun wrongKeyIsRejected() {
        val packet = SyncCrypto.encryptBundle(
            bundle(),
            SyncCrypto.generateKey(),
        )

        assertFails {
            SyncCrypto.decryptBundle(
                packet,
                SyncCrypto.generateKey(),
            )
        }
    }

    @Test
    fun modifiedCiphertextIsRejected() {
        val key = SyncCrypto.generateKey()

        val packet = SyncCrypto.encryptBundle(
            bundle(),
            key,
        )

        val index = packet.lastIndex

        packet[index] =
            (packet[index].toInt() xor 1).toByte()

        assertFails {
            SyncCrypto.decryptBundle(packet, key)
        }
    }

    @Test
    fun modifiedNonceIsRejected() {
        val key = SyncCrypto.generateKey()

        val packet = SyncCrypto.encryptBundle(
            bundle(),
            key,
        )

        packet[5] =
            (packet[5].toInt() xor 1).toByte()

        assertFails {
            SyncCrypto.decryptBundle(packet, key)
        }
    }

    @Test
    fun invalidHeaderIsRejected() {
        val key = SyncCrypto.generateKey()

        val packet = SyncCrypto.encryptBundle(
            bundle(),
            key,
        )

        packet[0] = 0

        assertFails {
            SyncCrypto.decryptBundle(packet, key)
        }
    }

    @Test
    fun truncatedPacketIsRejected() {
        val key = SyncCrypto.generateKey()

        val packet = SyncCrypto.encryptBundle(
            bundle(),
            key,
        )

        assertFails {
            SyncCrypto.decryptBundle(
                packet.copyOf(packet.size - 1),
                key,
            )
        }
    }

    @Test
    fun repeatedEncryptionUsesDifferentNonces() {
        val key = SyncCrypto.generateKey()
        val original = bundle()

        val first = SyncCrypto.encryptBundle(original, key)
        val second = SyncCrypto.encryptBundle(original, key)

        assertFalse(
            first.copyOfRange(5, 17)
                .contentEquals(
                    second.copyOfRange(5, 17)
                )
        )
    }

    @Test
    fun unsupportedProtocolIsRejected() {
        assertFails {
            SyncBundleCodec.encode(
                bundle().copy(protocolVersion = 999)
            )
        }
    }

    @Test
    fun invalidNestedHistoryIsRejected() {
        assertFails {
            SyncBundleCodec.encode(
                bundle().copy(historyJson = "invalid")
            )
        }
    }

    @Test
    fun invalidNestedTasksAreRejected() {
        assertFails {
            SyncBundleCodec.encode(
                bundle().copy(tasksJson = "invalid")
            )
        }
    }

    @Test
    fun pendingDownloadAndFullUrlArePreserved() {
        val key = SyncCrypto.generateKey()

        val decoded = SyncCrypto.decryptBundle(
            SyncCrypto.encryptBundle(bundle(), key),
            key,
        )

        val task = DownloadTransferCodec
            .decode(decoded.tasksJson)
            .tasks.single()

        assertEquals("Added", task.origin.status)

        assertTrue(
            task.downloadUrl.contains("token=private")
        )

        assertFalse(
            task.origin.url.contains("token=private")
        )
    }

    @Test
    fun shortKeyIsRejected() {
        assertFails {
            SyncCrypto.encrypt(
                byteArrayOf(1, 2, 3),
                ByteArray(16),
            )
        }
    }

    @Test
    fun invalidPairingKeyIsRejected() {
        assertFails {
            SyncCrypto.decodeKey("123456")
        }
    }
}