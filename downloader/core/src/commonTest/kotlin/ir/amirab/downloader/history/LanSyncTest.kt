package ir.amirab.downloader.history

import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.net.InetAddress
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFails
import kotlin.test.assertContentEquals

class LanSyncTest {

    private val loopback =
        InetAddress.getByName("127.0.0.1")

    private fun bundle(
        device: String,
        status: String,
    ): SyncBundle {

        val record = HistoryRecord(
            deviceId = device,
            deviceName = device,
            localId = 1L,
            name = "$device.zip",
            url = "https://example.com/$device.zip",
            contentLength = 4096L,
            dateAdded = 10L,
            status = status,
            updatedAt = 100L,
        )

        val task = TransferableDownload(
            origin = record,
            downloadUrl =
                "https://example.com/$device.zip?token=test",
            type = TransferDownloadType.HTTP,
        )

        return SyncBundleCodec.create(
            HistoryCodec.encode(
                HistorySnapshot(records = listOf(record))
            ),
            DownloadTransferCodec.encode(
                DownloadTransferSnapshot(
                    tasks = listOf(task)
                )
            ),
        )
    }

    @Test
    fun twoWayLoopbackExchange() = runBlocking {
        val key = SyncCrypto.generateKey()
        val desktop = bundle("Desktop", "Completed")
        val android = bundle("Android", "Added")

        LanSyncServer(loopback, 0, key).use { server ->

            val serverResult = async {
                server.exchangeOnce(desktop)
            }

            val clientResult = LanSyncClient.exchange(
                loopback,
                server.localPort,
                key,
                android,
            )

            assertEquals(desktop, clientResult)
            assertEquals(android, serverResult.await())
        }
    }

    @Test
    fun wrongPairingKeyCannotExchange() = runBlocking {
        supervisorScope {
            val key = SyncCrypto.generateKey()

            LanSyncServer(loopback, 0, key).use { server ->

                val serverResult = async {
                    runCatching {
                        server.exchangeOnce(
                            bundle("Desktop", "Completed")
                        )
                    }
                }

                assertFails {
                    LanSyncClient.exchange(
                        loopback,
                        server.localPort,
                        SyncCrypto.generateKey(),
                        bundle("Android", "Added"),
                    )
                }

                assertEquals(
                    true,
                    serverResult.await().isFailure,
                )
            }
        }
    }

    @Test
    fun sessionKeysAreDeterministic() {
        val key = SyncCrypto.generateKey()
        val server = LanSyncProtocol.challenge()
        val client = LanSyncProtocol.challenge()

        assertContentEquals(
            LanSyncProtocol.sessionKey(
                key, server, client, "client-to-server"
            ),
            LanSyncProtocol.sessionKey(
                key, server, client, "client-to-server"
            ),
        )
    }

    @Test
    fun directionalKeysAreDifferent() {
        val key = SyncCrypto.generateKey()
        val server = LanSyncProtocol.challenge()
        val client = LanSyncProtocol.challenge()

        val outgoing = LanSyncProtocol.sessionKey(
            key, server, client, "client-to-server"
        )

        val incoming = LanSyncProtocol.sessionKey(
            key, server, client, "server-to-client"
        )

        assertFalse(outgoing.contentEquals(incoming))
    }

    @Test
    fun oldSessionPacketCannotBeReplayed() {
        val key = SyncCrypto.generateKey()
        val client = LanSyncProtocol.challenge()

        val first = LanSyncProtocol.sessionKey(
            key,
            LanSyncProtocol.challenge(),
            client,
            "client-to-server",
        )

        val second = LanSyncProtocol.sessionKey(
            key,
            LanSyncProtocol.challenge(),
            client,
            "client-to-server",
        )

        val packet = SyncCrypto.encryptBundle(
            bundle("Android", "Added"),
            first,
        )

        assertFails {
            SyncCrypto.decryptBundle(packet, second)
        }
    }

    @Test
    fun reflectedPacketIsRejected() {
        val key = SyncCrypto.generateKey()
        val server = LanSyncProtocol.challenge()
        val client = LanSyncProtocol.challenge()

        val outgoing = LanSyncProtocol.sessionKey(
            key, server, client, "client-to-server"
        )

        val incoming = LanSyncProtocol.sessionKey(
            key, server, client, "server-to-client"
        )

        val packet = SyncCrypto.encryptBundle(
            bundle("Android", "Added"),
            outgoing,
        )

        assertFails {
            SyncCrypto.decryptBundle(packet, incoming)
        }
    }

    @Test
    fun oversizedFrameIsRejected() {
        val input = DataInputStream(
            ByteArrayInputStream(
                byteArrayOf(
                    0x7f,
                    0xff.toByte(),
                    0xff.toByte(),
                    0xff.toByte(),
                )
            )
        )

        assertFails {
            LanSyncProtocol.readPacket(input)
        }
    }

    @Test
    fun negativeFrameIsRejected() {
        val input = DataInputStream(
            ByteArrayInputStream(
                ByteArray(4) { 0xff.toByte() }
            )
        )

        assertFails {
            LanSyncProtocol.readPacket(input)
        }
    }

    @Test
    fun truncatedFrameIsRejected() {
        val input = DataInputStream(
            ByteArrayInputStream(
                byteArrayOf(0, 0, 0, 33, 1, 2)
            )
        )

        assertFails {
            LanSyncProtocol.readPacket(input)
        }
    }

    @Test
    fun wildcardServerAddressIsRejected() {
        assertFails {
            LanSyncServer(
                InetAddress.getByName("0.0.0.0"),
                0,
                SyncCrypto.generateKey(),
            ).close()
        }
    }

    @Test
    fun publicAddressIsRejected() = runBlocking {
        assertFails {
            LanSyncClient.exchange(
                InetAddress.getByName("8.8.8.8"),
                12345,
                SyncCrypto.generateKey(),
                bundle("Android", "Added"),
            )
        }

        Unit
    }

    @Test
    fun closedServerCannotAcceptConnection() = runBlocking {
        val server = LanSyncServer(
            loopback,
            0,
            SyncCrypto.generateKey(),
        )

        server.close()

        assertFails {
            server.exchangeOnce(
                bundle("Desktop", "Completed")
            )
        }

        Unit
    }
}