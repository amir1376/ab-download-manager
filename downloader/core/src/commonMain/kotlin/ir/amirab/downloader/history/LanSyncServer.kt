package ir.amirab.downloader.history

import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class LanSyncServer(
    address: InetAddress,
    port: Int,
    pairingKey: ByteArray,
    private val protocolVersion: Int = LanSyncProtocol.VERSION,
) : Closeable {

    companion object {
        fun trustedHistory(address: InetAddress, port: Int, key: ByteArray): LanSyncServer =
            LanSyncServer(address,port,key,LanSyncProtocol.TRUSTED_DELTA_VERSION)
    }

    private val key: ByteArray

    private val server: ServerSocket

    private val lock = Any()

    @Volatile
    private var closed = false

    private var activeSocket: Socket? = null

    init {
        require(port in 0..65535)
        require(protocolVersion == LanSyncProtocol.VERSION || protocolVersion == LanSyncProtocol.TRUSTED_DELTA_VERSION)
        require(pairingKey.size == 32)

        require(
            address.isSiteLocalAddress ||
                address.isLinkLocalAddress ||
                address.isLoopbackAddress
        ) {
            "Bind to a specific local interface"
        }

        key = pairingKey.copyOf()

        server = ServerSocket().apply {
            try {
                reuseAddress = true

                bind(
                    InetSocketAddress(address, port),
                    1,
                )

                soTimeout = 120_000
            } catch (e: Exception) {
                close()
                key.fill(0)
                throw e
            }
        }
    }

    val localPort: Int
        get() = server.localPort

    suspend fun exchangeOnce(localBundle: SyncBundle): SyncBundle {
        require(protocolVersion == LanSyncProtocol.VERSION)
        return exchangeAuthenticated { input, output, incomingKey, outgoingKey ->
            val remoteBundle = SyncCrypto.decryptBundle(LanSyncProtocol.readPacket(input),incomingKey)
            LanSyncProtocol.writePacket(output,SyncCrypto.encryptBundle(localBundle,outgoingKey)); remoteBundle
        }
    }

    suspend fun exchangeHistoryOnce(local: HistorySnapshot, import: suspend (HistorySnapshot) -> Unit): Unit {
        require(protocolVersion == LanSyncProtocol.TRUSTED_DELTA_VERSION)
        exchangeAuthenticated { input, output, incomingKey, outgoingKey ->
            TrustedHistoryDelta.exchange(false,input,output,incomingKey,outgoingKey,local,import)
        }
    }

    private suspend fun <T> exchangeAuthenticated(
        exchange: suspend (DataInputStream,DataOutputStream,ByteArray,ByteArray) -> T,
    ): T = withContext(Dispatchers.IO) {

        val sessionPairingKey = synchronized(lock) {
            check(!closed)
            key.copyOf()
        }

        try {
            val socket = server.accept()

            socket.use {
                synchronized(lock) {
                    check(!closed)
                    check(activeSocket == null)
                    activeSocket = socket
                }

                try {
                    require(
                        socket.inetAddress.isSiteLocalAddress ||
                            socket.inetAddress.isLinkLocalAddress ||
                            socket.inetAddress.isLoopbackAddress
                    )

                    socket.soTimeout = LanSyncProtocol.TIMEOUT_MS
                    val timer = Executors.newSingleThreadScheduledExecutor { action -> Thread(action,"ABDM-Sync-Server-Timeout").apply { isDaemon = true } }
                    try {
                    timer.schedule({ runCatching { socket.close() } },120,TimeUnit.SECONDS)

                    val input = DataInputStream(
                        socket.getInputStream().buffered()
                    )

                    val output = DataOutputStream(
                        socket.getOutputStream().buffered()
                    )

                    val serverChallenge =
                        LanSyncProtocol.challenge()

                    output.writeInt(
                        protocolVersion
                    )

                    output.write(serverChallenge)
                    output.flush()

                    require(
                        input.readInt() ==
                            protocolVersion
                    )

                    val clientChallenge =
                        LanSyncProtocol.readChallenge(input)

                    val incomingKey =
                        LanSyncProtocol.sessionKey(
                            sessionPairingKey,
                            serverChallenge,
                            clientChallenge,
                            "client-to-server", protocolVersion,
                        )

                    val outgoingKey =
                        LanSyncProtocol.sessionKey(
                            sessionPairingKey,
                            serverChallenge,
                            clientChallenge,
                            "server-to-client", protocolVersion,
                        )

                    try {
                        LanPeerAuthentication.send(
                            output,
                            outgoingKey,
                            "server",
                        )

                        LanPeerAuthentication.receive(
                            input,
                            incomingKey,
                            "client",
                        )

                        exchange(input,output,incomingKey,outgoingKey)
                    } finally {
                        incomingKey.fill(0)
                        outgoingKey.fill(0)
                    }
                    } finally { timer.shutdownNow() }
                } finally {
                    synchronized(lock) {
                        activeSocket = null
                    }
                }
            }
        } finally {
            sessionPairingKey.fill(0)
        }
    }

    override fun close() {
        synchronized(lock) {
            if (closed) return

            closed = true
            key.fill(0)

            try {
                activeSocket?.close()
            } finally {
                server.close()
            }
        }
    }
}