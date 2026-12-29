package com.abdownloadmanager.shared.pages.home

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import io.github.alexzhirkevich.qrose.options.QrBrush
import io.github.alexzhirkevich.qrose.options.QrColors
import io.github.alexzhirkevich.qrose.options.solid
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import com.abdownloadmanager.shared.util.DownloadSyncService
import com.abdownloadmanager.shared.util.ui.myColors
import ir.amirab.downloader.history.LanSyncSession
import ir.amirab.downloader.history.TransferableDownload
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.net.InetAddress
import java.io.Closeable
import ir.amirab.downloader.history.LanPairingCode
import ir.amirab.downloader.history.SyncCrypto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.TimeoutCancellationException
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll

@Composable
internal fun LanSyncControls(
    service: DownloadSyncService,
    discovery: LanDiscovery,
    enabled: Boolean,
    onBusyChanged: (Boolean) -> Unit,
    onImported: (List<TransferableDownload>) -> Unit,
    scanPairing: (@Composable ((String) -> Unit) -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()

    var expanded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var consent by remember { mutableStateOf(false) }
    var includeTasks by remember { mutableStateOf(false) }
    var addresses by remember {
        mutableStateOf(emptyList<InetAddress>())
    }

    var selectedAddress by remember {
        mutableStateOf<InetAddress?>(null)
    }

    var session by remember {
        mutableStateOf<LanSyncSession?>(null)
    }

    var peers by remember {
        mutableStateOf(emptyList<LanDiscoveredPeer>())
    }

    var selectedPeer by remember {
        mutableStateOf<LanDiscoveredPeer?>(null)
    }

    var advertisement by remember {
        mutableStateOf<Closeable?>(null)
    }

    var incomingCode by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }

    DisposableEffect(Unit) {
        onDispose {
            session?.close()
        }
    }

    fun execute(block: suspend () -> Unit) {
        if (busy || !enabled) return

        busy = true
        onBusyChanged(true)

        scope.launch {
            try {
                message = ""
                block()
            } catch (e: TimeoutCancellationException) {
                message = "LAN operation timed out. Try manual pairing."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = "LAN sync failed: " +
                    e.javaClass.simpleName
            } finally {
                session?.close()
                session = null

                val registration = advertisement
                advertisement = null

                withContext(NonCancellable + Dispatchers.IO) {
                    runCatching { registration?.close() }
                }
                incomingCode = ""
                busy = false
                onBusyChanged(false)
            }
        }
    }

    SyncActionButton(
        text = if (expanded) "Hide LAN" else "LAN Sync",
        enabled = enabled && !busy,
        onClick = {
            expanded = !expanded
            consent = false
            includeTasks = false

            if (expanded) {
                execute {
                    addresses = service.localNetworkAddresses()
                    selectedAddress = addresses.firstOrNull()
                }
            }
        },
    )

    if (!expanded) return

    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth()
            .heightIn(max = 300.dp)
            .verticalScroll(rememberScrollState()),
    ) {
        if (!consent) {
            LanText(
                "LAN sync shares history. Sharing tasks also sends full URLs that may contain private tokens. Share the pairing code only with your own device."
            )

            SyncActionButton(
                text = "Continue",
                enabled = enabled && !busy,
                onClick = { consent = true },
            )
        } else {
            SyncActionButton(if (includeTasks) "✓ Also share task URLs" else "History only · tap to also share task URLs", enabled = enabled && !busy, onClick = { includeTasks = !includeTasks })
            if (addresses.isEmpty()) {
                LanText("No local IPv4 interface found.")
            }

            selectedAddress?.let { address ->
                LanText("Host IP: ${address.hostAddress}")

                if (addresses.size > 1) {
                    SyncActionButton(
                        text = "Change interface",
                        enabled = enabled && !busy,
                        onClick = {
                            val index = addresses.indexOf(address)

                            selectedAddress = addresses[
                                (index + 1) % addresses.size
                            ]
                        },
                    )
                }
            }

            SyncActionButton(
                text = "Host session",
                enabled = enabled && !busy &&
                    selectedAddress != null,
                onClick = {
                    val address = selectedAddress

                    if (address != null) {
                        execute {
                            val host = service.hostLan(address)

                            session = host
                            message = "Waiting for another device..."

                            try {
                                val pairing =
                                    LanPairingCode.decode(host.pairingCode)

                                advertisement = discovery.advertise(
                                    pairing.address,
                                    pairing.port,
                                )

                                message = "Discoverable on local network"
                            } catch (e: TimeoutCancellationException) {
                                message = "Use manual pairing"
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                message = "Discovery unavailable. Use manual pairing."
                            }

                            val imported = service.receiveLan(host, includeTasks)

                            onImported(imported)
                            message = "Synchronization completed"
                        }
                    }
                },
            )

            session?.let { host ->
                LanText("Pairing code (private):")

                PrivateCodeText(host.pairingCode)
                androidx.compose.foundation.Image(
                    painter = io.github.alexzhirkevich.qrose.rememberQrCodePainter(data = host.pairingCode, colors = QrColors(dark = QrBrush.solid(androidx.compose.ui.graphics.Color.Black), light = QrBrush.solid(androidx.compose.ui.graphics.Color.White))),
                    contentDescription = syncLabel("Private pairing QR code"),
                    modifier = Modifier.size(156.dp).background(androidx.compose.ui.graphics.Color.White).padding(10.dp),
                )

                SyncActionButton(
                    text = "Cancel hosting",
                    onClick = {
                        host.close()
                    },
                )
            }

            SyncActionButton(
                text = "Find devices",
                enabled = enabled && !busy,
                onClick = {
                    execute {
                        selectedPeer = null
                        peers = discovery.discover()

                        message = if (peers.isEmpty()) {
                            "No devices found. Manual pairing is available."
                        } else {
                            "${peers.size} device(s) found"
                        }
                    }
                },
            )

            for (peer in peers) {
                SyncActionButton(
                    text = if (selectedPeer == peer) {
                        "Selected: ${peer.name}"
                    } else {
                        "${peer.name} - ${peer.address.hostAddress}"
                    },
                    enabled = enabled && !busy,
                    onClick = {
                        selectedPeer = peer
                        incomingCode = ""
                    },
                )
            }

            if (selectedPeer != null) {
                SyncActionButton(
                    text = "Use manual pairing instead",
                    enabled = enabled && !busy,
                    onClick = {
                        selectedPeer = null
                        incomingCode = ""
                    },
                )
            }

            LanText(
                if (selectedPeer == null) {
                    "Connect using pairing code:"
                } else {
                    "Enter the private pairing key or full code:"
                }
            )

            if (enabled && !busy) scanPairing?.invoke { code ->
                selectedPeer = null
                incomingCode = code.take(128)
            }
            BasicTextField(
                value = incomingCode,
                onValueChange = { incomingCode = it.take(128) },
                enabled = enabled && !busy,
                singleLine = true,
                textStyle = TextStyle(
                    color = myColors.onBackground, textDirection = androidx.compose.ui.text.style.TextDirection.Ltr
                ),
                modifier = Modifier.fillMaxWidth(),
            )

            SyncActionButton(
                text = "Synchronize",
                enabled = enabled && !busy &&
                    incomingCode.isNotBlank(),
                onClick = {
                    val entered = incomingCode.trim()
                    val peer = selectedPeer

                    execute {
                        val code = if (peer == null) {
                            entered
                        } else if (entered.startsWith("ABDM1:")) {
                            val pairing = LanPairingCode.decode(entered)

                            require(pairing.address == peer.address)
                            require(pairing.port == peer.port)

                            entered
                        } else {
                            val key = SyncCrypto.decodeKey(entered)

                            try {
                                LanPairingCode.create(
                                    peer.address,
                                    peer.port,
                                    key,
                                ).encode()
                            } finally {
                                key.fill(0)
                            }
                        }

                        val imported = service.connectLan(code, includeTasks)

                        onImported(imported)
                        message = "Synchronization completed"
                    }
                },
            )
        }

        if (busy) LanText("LAN operation in progress...")

        if (message.isNotBlank()) {
            LanText(message)
        }
    }
}

@Composable
private fun LanText(text: String) {
    BasicText(
        text = syncLabel(text),
        style = TextStyle(color = myColors.onBackground),
    )
}