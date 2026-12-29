package ir.amirab.downloader.history

import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive

object LanSyncClient {

    suspend fun exchange(address: InetAddress, port: Int, pairingKey: ByteArray, localBundle: SyncBundle): SyncBundle =
        exchangeAuthenticated(address,port,pairingKey,LanSyncProtocol.VERSION) { input, output, incomingKey, outgoingKey ->
            LanSyncProtocol.writePacket(output,SyncCrypto.encryptBundle(localBundle,outgoingKey))
            SyncCrypto.decryptBundle(LanSyncProtocol.readPacket(input),incomingKey)
        }

    suspend fun exchangeHistory(address: InetAddress, port: Int, pairingKey: ByteArray, local: HistorySnapshot, registerSocket: (Socket?) -> Unit = {}, import: suspend (HistorySnapshot) -> Unit) =
        exchangeAuthenticated(address,port,pairingKey,LanSyncProtocol.TRUSTED_DELTA_VERSION,registerSocket) { input, output, incomingKey, outgoingKey ->
            TrustedHistoryDelta.exchange(true,input,output,incomingKey,outgoingKey,local,import)
        }

    private suspend fun <T> exchangeAuthenticated(
        address: InetAddress, port: Int, pairingKey: ByteArray, protocolVersion: Int, registerSocket: (Socket?) -> Unit = {},
        exchange: suspend (DataInputStream,DataOutputStream,ByteArray,ByteArray) -> T,
    ): T = withContext(Dispatchers.IO) {

        require(port in 1..65535)
        require(pairingKey.size == 32)

        require(
            address.isSiteLocalAddress ||
                address.isLinkLocalAddress ||
                address.isLoopbackAddress
        ) {
            "Only local network addresses are allowed"
        }

        val key = pairingKey.copyOf()

        val timer =
            Executors.newSingleThreadScheduledExecutor { action ->
                Thread(action, "ABDM-Sync-Client-Timeout").apply {
                    isDaemon = true
                }
            }

        try {
            Socket().use { socket ->
                registerSocket(socket)
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                timer.schedule(
                    { runCatching { socket.close() } },
                    120,
                    TimeUnit.SECONDS,
                )

                socket.connect(
                    InetSocketAddress(address, port),
                    LanSyncProtocol.TIMEOUT_MS,
                )

                socket.soTimeout =
                    LanSyncProtocol.TIMEOUT_MS

                val input = DataInputStream(
                    socket.getInputStream().buffered()
                )

                val output = DataOutputStream(
                    socket.getOutputStream().buffered()
                )

                require(
                    input.readInt() ==
                        protocolVersion
                )

                val serverChallenge =
                    LanSyncProtocol.readChallenge(input)

                val clientChallenge =
                    LanSyncProtocol.challenge()

                val outgoingKey =
                    LanSyncProtocol.sessionKey(
                        key,
                        serverChallenge,
                        clientChallenge,
                        "client-to-server", protocolVersion,
                    )

                val incomingKey =
                    LanSyncProtocol.sessionKey(
                        key,
                        serverChallenge,
                        clientChallenge,
                        "server-to-client", protocolVersion,
                    )

                try {
                    output.writeInt(
                        protocolVersion
                    )

                    output.write(clientChallenge)
                    output.flush()

                    LanPeerAuthentication.receive(
                        input,
                        incomingKey,
                        "server",
                    )

                    LanPeerAuthentication.send(
                        output,
                        outgoingKey,
                        "client",
                    )

                    exchange(input,output,incomingKey,outgoingKey)
                } finally {
                    outgoingKey.fill(0)
                    incomingKey.fill(0)
                }
            }
        } finally {
            registerSocket(null)
            timer.shutdownNow()
            key.fill(0)
        }
    }
}