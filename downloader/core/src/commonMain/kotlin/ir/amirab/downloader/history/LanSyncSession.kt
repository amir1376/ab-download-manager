package ir.amirab.downloader.history

import java.io.Closeable
import java.net.InetAddress
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class LanSyncSession private constructor(
    private val server: LanSyncServer,
    val pairingCode: String,
) : Closeable {

    private val used = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)

    private val timer =
        Executors.newSingleThreadScheduledExecutor { action ->
            Thread(action, "ABDM-Sync-Timeout").apply {
                isDaemon = true
            }
        }

    init {
        timer.schedule(
            { close() },
            120,
            TimeUnit.SECONDS,
        )
    }

    suspend fun exchange(
        bundle: SyncBundle,
    ): SyncBundle {
        check(!closed.get())
        check(used.compareAndSet(false, true))

        return try {
            server.exchangeOnce(bundle)
        } finally {
            close()
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            try {
                server.close()
            } finally {
                timer.shutdownNow()
            }
        }
    }

    companion object {
        suspend fun host(
            address: InetAddress,
        ): LanSyncSession =
            withContext(Dispatchers.IO) {
                val key = SyncCrypto.generateKey()

                try {
                    val server = LanSyncServer(
                        address,
                        0,
                        key,
                    )

                    try {
                        LanSyncSession(
                            server,
                            LanPairingCode.create(
                                address,
                                server.localPort,
                                key,
                            ).encode(),
                        )
                    } catch (e: Exception) {
                        server.close()
                        throw e
                    }
                } finally {
                    key.fill(0)
                }
            }

        suspend fun connect(
            code: String,
            bundle: SyncBundle,
        ): SyncBundle {
            val pairing = LanPairingCode.decode(code)
            val key = pairing.key()

            return try {
                LanSyncClient.exchange(
                    pairing.address,
                    pairing.port,
                    key,
                    bundle,
                )
            } finally {
                key.fill(0)
            }
        }
    }
}