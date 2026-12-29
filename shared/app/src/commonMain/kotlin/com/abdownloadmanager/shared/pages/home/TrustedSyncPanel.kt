package com.abdownloadmanager.shared.pages.home

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import io.github.alexzhirkevich.qrose.options.QrBrush
import io.github.alexzhirkevich.qrose.options.QrColors
import io.github.alexzhirkevich.qrose.options.solid
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import com.abdownloadmanager.shared.util.DownloadSyncService
import com.abdownloadmanager.shared.util.ui.myColors
import kotlinx.coroutines.*
import java.net.InetAddress

@Composable
internal fun TrustedSyncPanel(service: DownloadSyncService, enabled: Boolean, onBusyChanged: (Boolean) -> Unit, scanPairing: (@Composable ((String) -> Unit) -> Unit)? = null) {
    val scope = rememberCoroutineScope(); val engine = service.trustedSync
    val peers by engine.peers.collectAsState(); val unlocked by engine.unlocked.collectAsState(); val activeIds by engine.activeIds.collectAsState()
    var expanded by remember { mutableStateOf(false) }; var saved by remember { mutableStateOf(false) }
    var pass by remember { mutableStateOf("") }; var confirm by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }; var invite by remember { mutableStateOf("") }
    var addresses by remember { mutableStateOf(emptyList<InetAddress>()) }; var address by remember { mutableStateOf<InetAddress?>(null) }
    var busy by remember { mutableStateOf(false) }; var message by remember { mutableStateOf("") }; var revokeId by remember { mutableStateOf<String?>(null) }
    var editId by remember { mutableStateOf<String?>(null) }; var newAddress by remember { mutableStateOf("") }
    fun execute(block: suspend () -> Unit) {
        if(busy) return; busy = true; onBusyChanged(true); message = ""
        scope.launch {
            try { block(); saved = withContext(Dispatchers.IO) { engine.remembered() } }
            catch(e: CancellationException) { throw e }
            catch(_: Exception) { message = "Could not change trusted sync. Check passphrase, local address and existing peer." }
            finally { pass = ""; confirm = ""; busy = false; onBusyChanged(false) }
        }
    }
    fun withPassphrase(block: suspend (CharArray) -> Unit) { val secret = pass.toCharArray(); execute { try { block(secret) } finally { secret.fill('\u0000') } } }
    SyncActionButton(if(expanded) "Hide trusted sync" else "Automatic sync · trusted device", enabled = enabled && !busy, onClick = {
        expanded = !expanded
        if(expanded) execute { addresses = service.localNetworkAddresses(); address = addresses.firstOrNull() }
        else { pass = ""; confirm = ""; invite = ""; code = ""; revokeId = null; editId = null }
    })
    if(!expanded) return
    val canAct = enabled && !busy
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        SyncUiText("History-only automatic sync with up to 16 trusted peers. Unlock after each app launch. No tasks are started automatically.")
        SyncUiText("Trust vault passphrase")
        ArchivePasswordField(pass,{ pass = it },canAct)
        if(!saved) { SyncUiText("Confirm passphrase"); ArchivePasswordField(confirm,{ confirm = it },canAct) }
        val authenticated = canAct && pass.length >= 12 && (saved || pass == confirm)
        if(saved) {
            SyncActionButton("Unlock and start all", enabled = authenticated, onClick = { withPassphrase { engine.unlock(it) } })
            if(unlocked) SyncActionButton("Stop automatic sync", enabled = canAct, onClick = { execute { engine.stopAll(); invite = "" } })
        }
        if(unlocked && peers.isNotEmpty()) {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 200.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(peers, key = { it.id }) { peer ->
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        SyncUiText(if(peer.host) "Trusted host" else "Trusted client")
                        PrivateCodeText("${peer.address}:${peer.port}")
                        SyncUiText(peer.status)
                        if(peer.id in activeIds) SyncActionButton("Stop peer sync", enabled = canAct, onClick = { execute { engine.stopPeer(peer.id) } })
                        else SyncActionButton("Start peer sync", enabled = authenticated, onClick = { withPassphrase { engine.startPeer(peer.id,it) } })
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            SyncActionButton("Update address", Modifier.weight(1f), enabled = canAct, onClick = { editId = peer.id; newAddress = peer.address; revokeId = null })
                            SyncActionButton("Forget trusted device", Modifier.weight(1f), enabled = canAct, onClick = { revokeId = peer.id; editId = null })
                        }
                    }
                }
            }
        }
        editId?.let { id ->
            SyncUiText("Enter the peer's new local IPv4 address. The pairing key stays unchanged.")
            BasicTextField(newAddress,{ newAddress = it.take(15) }, enabled = canAct, singleLine = true, textStyle = TextStyle(color = myColors.onBackground, textDirection = androidx.compose.ui.text.style.TextDirection.Ltr), modifier = Modifier.fillMaxWidth())
            SyncActionButton("Save address", enabled = authenticated, onClick = { val entered = newAddress; withPassphrase { secret ->
                val parts = entered.split('.'); require(parts.size == 4 && parts.all { it.length in 1..3 && it.all(Char::isDigit) && it.toInt() in 0..255 })
                val ip = InetAddress.getByAddress(parts.map { it.toInt().toByte() }.toByteArray()); engine.changeAddress(id,ip,secret); editId = null
            } })
            SyncActionButton("Cancel", onClick = { editId = null })
        }
        revokeId?.let { id ->
            SyncUiText("Stops automatic sync and removes the saved key locally. Forget the peer on the other device too.")
            SyncActionButton("Confirm revoke on this device", enabled = authenticated, onClick = { withPassphrase { engine.revoke(id,it); revokeId = null; invite = "" } })
            SyncActionButton("Cancel", onClick = { revokeId = null })
        }
        if(!saved || unlocked) {
            SyncUiText("Create a trusted pair or enter the host's private trust code. Use a strong local passphrase to protect the saved key.")
            address?.let { SyncUiText("Host: ${it.hostAddress}") }
            if(addresses.size > 1) SyncActionButton("Change interface", enabled = canAct, onClick = { address = addresses[(addresses.indexOf(address) + 1) % addresses.size] })
            SyncActionButton("Create trusted host", enabled = authenticated && address != null && peers.size < 16, onClick = { val selected = requireNotNull(address); withPassphrase { invite = engine.newHost(selected,it) } })
            if(invite.isNotEmpty()) {
                SyncUiText("Private trust code — share only with your own device"); PrivateCodeText(invite)
                androidx.compose.foundation.Image(painter = io.github.alexzhirkevich.qrose.rememberQrCodePainter(data = invite, colors = QrColors(dark = QrBrush.solid(androidx.compose.ui.graphics.Color.Black), light = QrBrush.solid(androidx.compose.ui.graphics.Color.White))), contentDescription = syncLabel("Private trust QR code"), modifier = Modifier.size(156.dp).background(androidx.compose.ui.graphics.Color.White).padding(10.dp))
                SyncActionButton("Hide private code", onClick = { invite = "" })
            }
            SyncUiText("Or enter trust code")
            if(canAct) scanPairing?.invoke { code = it.take(160) }
            BasicTextField(code,{ code = it.take(160) },enabled = canAct, singleLine = true, textStyle = TextStyle(color = myColors.onBackground, textDirection = androidx.compose.ui.text.style.TextDirection.Ltr), modifier = Modifier.fillMaxWidth())
            SyncActionButton("Trust and start", enabled = authenticated && code.startsWith("ABDM-TRUST-1:") && peers.size < 16, onClick = { val entered = code; withPassphrase { engine.newClient(entered,it); code = "" } })
        }
        if(message.isNotEmpty()) SyncUiText(message)
    }
}
