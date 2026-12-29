package com.abdownloadmanager.shared.pages.home

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import com.abdownloadmanager.shared.util.ui.myColors
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.abdownloadmanager.shared.util.DownloadSyncService
import ir.amirab.downloader.downloaditem.DownloadStatus
import ir.amirab.downloader.downloaditem.http.HttpDownloadJob
import ir.amirab.downloader.history.SecureArchive
import ir.amirab.downloader.history.PortableLanTransfer
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.text.TextStyle
import java.io.Closeable
import java.io.File
import java.net.InetAddress
import io.github.alexzhirkevich.qrose.options.QrBrush
import io.github.alexzhirkevich.qrose.options.QrColors
import io.github.alexzhirkevich.qrose.options.solid
import kotlinx.coroutines.*
import java.io.InputStream
import java.io.OutputStream

@Composable
internal fun PortableResumePanel(service: DownloadSyncService,
    onOpen: suspend () -> (() -> InputStream)?, onSave: suspend () -> (() -> OutputStream)?,
    onBusyChanged: (Boolean) -> Unit, networkAllowed: Boolean, requestNetwork: () -> Unit, scanPairing: (@Composable ((String) -> Unit) -> Unit)? = null, initialRestoreJob: Long? = null) {
    val scope = rememberCoroutineScope()
    var jobs by remember { mutableStateOf(emptyList<HttpDownloadJob>()) }
    var selected by remember { mutableStateOf<HttpDownloadJob?>(null) }
    var password by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var running by remember { mutableStateOf<Job?>(null) }
    var progress by remember { mutableStateOf(0) }
    var message by remember { mutableStateOf("") }
    var export by remember { mutableStateOf(initialRestoreJob == null) }
    var lan by remember { mutableStateOf(initialRestoreJob != null) }
    var addresses by remember { mutableStateOf(emptyList<InetAddress>()) }
    var address by remember { mutableStateOf<InetAddress?>(null) }
    var legacyPartial by remember { mutableStateOf(false) }
    var pairing by remember { mutableStateOf("") }
    var visibleCode by remember { mutableStateOf("") }
    var resumeSending by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var transport by remember { mutableStateOf<Closeable?>(null) }
    var phase by remember { mutableStateOf("") }
    DisposableEffect(Unit) { onDispose { transport?.close() } }
    LaunchedEffect(lan, networkAllowed) {
        if(lan && networkAllowed) {
            addresses = runCatching { service.localNetworkAddresses() }.getOrDefault(emptyList())
            address = addresses.firstOrNull()
        }
    }
    suspend fun refresh() { jobs = service.portableJobs(); if (selected !in jobs) selected = null }
    LaunchedEffect(initialRestoreJob) { try { refresh(); if(initialRestoreJob != null) { export = false; lan = true; selected = jobs.firstOrNull { it.id == initialRestoreJob && it.downloadItem.status == DownloadStatus.Added } } } catch (e: CancellationException) { throw e } catch (_: Exception) { message = "Could not load downloads." } }
    SyncUiText("Continue a partially downloaded file")
    SyncUiText("Pause the source download. On the receiving device add the same link without starting it, then restore saved bytes.")
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SyncActionButton(if(!lan) "✓ Offline file" else "Offline file", Modifier.weight(1f), enabled = running == null, onClick = { lan = false; pairing = "" })
        SyncActionButton(if(lan) "✓ Local network" else "Local network", Modifier.weight(1f), enabled = running == null, onClick = { lan = true; password = ""; confirmation = "" })
    }
    if(lan && !networkAllowed) { SyncActionButton("Allow local network access", onClick = requestNetwork); return }
    if(lan && running == null) {
        SyncActionButton(if(confirmDiscard) "Confirm clear saved transfers" else "Clear saved transfers", enabled = running == null, onClick = {
            if(!confirmDiscard) confirmDiscard = true else {
                confirmDiscard = false; onBusyChanged(true); phase = "Clearing saved transfers"; progress = 0
                running = scope.launch(start = CoroutineStart.LAZY) {
                    try { withContext(Dispatchers.IO) { service.portableStaging().discardAll() }; message = "Saved transfer staging cleared." }
                    catch(e: CancellationException) { throw e } catch(_: Exception) { message = "Could not clear saved transfers." }
                    finally { running = null; phase = ""; onBusyChanged(false) }
                }
                running?.start()
            }
        })
        if(confirmDiscard) { SyncUiText("Only encrypted staging files are removed. Original downloads are not deleted."); SyncActionButton("Cancel", onClick = { confirmDiscard = false }) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SyncActionButton(if(export) "✓ Send saved bytes" else "Send saved bytes", Modifier.weight(1f), enabled = running == null, onClick = { export = true; selected = null; message = "" })
        SyncActionButton(if(!export) "✓ Restore bytes" else "Restore bytes", Modifier.weight(1f), enabled = running == null, onClick = { export = false; selected = null; message = "" })
    }
    val candidates = jobs.filter { if(export) it.downloadItem.status == DownloadStatus.Paused else it.downloadItem.status == DownloadStatus.Added }
    if (running == null) {
        SyncActionButton("Refresh downloads", onClick = { scope.launch { try { refresh() } catch (e: CancellationException) { throw e } catch (_: Exception) { message = "Could not refresh downloads." } } })
        if(candidates.isEmpty()) SyncUiText(if(export) "Pause an HTTP download in the main list first." else "Add the same HTTP link using Download later first.")
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 112.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(candidates, key = { it.id }) { job ->
                SyncActionButton((if(selected == job) "✓ " else "") + job.downloadItem.name, Modifier.fillMaxWidth(), onClick = { selected = job; message = "" })
            }
        }
        selected?.let { job ->
            val eligible = !export || (job.getDownloadedSize() > 0 && ir.amirab.downloader.downloaditem.http.PortableHttpIdentity.isStrong(job.downloadItem.serverETag))
            if(!eligible) SyncUiText("No saved data or strong ETag. This server cannot safely transfer progress.")
            else {
                if(lan) {
                    SyncUiText("Encrypted transfer. Save the private code to resume after restarting either app. Staging uses local disk space until completion or manual cleanup.")
                    if(export) {
                        SyncActionButton(if(resumeSending) "✓ Resume saved send" else "Resume saved send", onClick = { resumeSending = !resumeSending; pairing = "" })
                        if(resumeSending) {
                            SyncUiText("Enter the original private transfer code and select the same download.")
                            BasicTextField(pairing, { pairing = it.take(160) }, modifier = Modifier.fillMaxWidth(), singleLine = true, textStyle = TextStyle(color = myColors.onBackground, textDirection = androidx.compose.ui.text.style.TextDirection.Ltr))
                        }
                        if(address == null) SyncUiText("No local IPv4 interface found.")
                        else SyncUiText("Host: ${address?.hostAddress}")
                        if(addresses.size > 1) SyncActionButton("Change interface", onClick = { address = addresses[(addresses.indexOf(address) + 1) % addresses.size] })
                    } else {
                        SyncUiText("Private transfer code from the sending device")
                        scanPairing?.invoke { pairing = it.take(160) }
                        BasicTextField(pairing, { pairing = it.take(160) }, modifier = Modifier.fillMaxWidth(), singleLine = true, textStyle = TextStyle(color = myColors.onBackground, textDirection = androidx.compose.ui.text.style.TextDirection.Ltr))
                    }
                } else {
                    if(!export) SyncActionButton(if(legacyPartial) "Legacy plaintext: allowed" else "Legacy plaintext: blocked", onClick = { legacyPartial = !legacyPartial })
                    if(legacyPartial && !export) SyncUiText("Only import a legacy archive from a trusted source; the format is not authenticated.")
                    else { SyncUiText("Archive passphrase (12+ characters). Keep it separate from the file."); ArchivePasswordField(password, { password = it }, true) }
                    if(export) {
                        SyncUiText("Confirm passphrase")
                        ArchivePasswordField(confirmation, { confirmation = it }, true)
                    }
                }
                SyncActionButton(if(lan) { if(export) "Host encrypted transfer" else "Receive saved bytes" } else { if(export) "Save encrypted partial file" else "Open encrypted partial file" }, Modifier.fillMaxWidth(),
                    enabled = if(lan) { if(export) address != null && (!resumeSending || pairing.startsWith("ABDM-PART-LAN-1:")) else pairing.startsWith("ABDM-PART-LAN-1:") } else (!export && legacyPartial) || (password.length >= 12 && (!export || password == confirmation)), onClick = {
                        val sending = export; val pass = password.toCharArray(); val useLan = lan; val code = pairing; val hostAddress = address; val useLegacy = !sending && legacyPartial; val reopen = resumeSending
                        progress = 0; message = ""; onBusyChanged(true)
                        running = scope.launch(start = CoroutineStart.LAZY) {
                            try {
                                if(useLan) {
                                    val staging = service.portableStaging()
                                    if(sending) {
                                        val host = withContext(Dispatchers.IO) { if(reopen) PortableLanTransfer.Host.reopen(code,requireNotNull(hostAddress)) else PortableLanTransfer.Host(requireNotNull(hostAddress)) }
                                        transport = host
                                        host.use {
                                            val files = withContext(Dispatchers.IO) { staging.forJob(host.code,job.id,job.downloadItem.dateAdded,true) }
                                            var preparedDigest: ByteArray? = null
                                            var preparedLength = 0L
                                            if(reopen) require(files.archive.isFile) { "Saved send archive is unavailable" }
                                            else {
                                                phase = "Preparing encrypted archive"
                                                withContext(Dispatchers.IO) {
                                                    val ctx = currentCoroutineContext(); val spool = staging.newExport(files.archive)
                                                    try {
                                                        require(spool.parentFile.usableSpace > job.getDownloadedSize() + job.getDownloadedSize()/100 + 1024*1024)
                                                        val digest = java.security.MessageDigest.getInstance("SHA-256")
                                                        job.exportPortable({ host.archiveWriter(java.security.DigestOutputStream(spool.outputStream(),digest)) }) { ctx.ensureActive(); progress = it.coerceAtMost(99) }
                                                        preparedLength = spool.length()
                                                        staging.publishExport(spool,files.archive)
                                                        preparedDigest = digest.digest()
                                                    } finally { spool.delete() }
                                                }
                                            }
                                            // Only offer the code when ready: a slow multi-GB export must not
                                            // consume the receiving peer's reconnect deadline before it can connect.
                                            visibleCode = host.code
                                            phase = "Waiting for receiving device / sending"; progress = 0
                                            withContext(Dispatchers.IO) {
                                                val ctx = currentCoroutineContext()
                                                val digest = preparedDigest
                                                if(digest != null) host.sendPrepared(files.archive,preparedLength,digest,{ ctx.ensureActive() }) { progress = it.coerceAtMost(99) }
                                                else host.send(files.archive, { ctx.ensureActive() }) { progress = it.coerceAtMost(99) }
                                                files.discard()
                                            }
                                        }
                                    } else {
                                        val receiver = PortableLanTransfer.Receiver(code); transport = receiver
                                        receiver.use {
                                            val files = withContext(Dispatchers.IO) { staging.forJob(code,job.id,job.downloadItem.dateAdded,false) }
                                            phase = "Receiving encrypted archive"
                                            withContext(Dispatchers.IO) {
                                                val ctx = currentCoroutineContext()
                                                if(!receiver.isComplete(files.archive,files.checkpoint) { ctx.ensureActive() }) receiver.receivePersistent(files.archive,files.checkpoint, { ctx.ensureActive() }) { progress = it.coerceAtMost(99) }
                                            }
                                            phase = "Verifying and restoring saved bytes"; progress = 0
                                            withContext(Dispatchers.IO) { val ctx = currentCoroutineContext(); job.importPortable({ receiver.archiveReader(files.archive.inputStream()) }) { ctx.ensureActive(); progress = it.coerceAtMost(99) }; files.discard() }
                                        }
                                    }
                                } else if(sending) {
                                    val open = onSave() ?: return@launch
                                    withContext(Dispatchers.IO) {
                                        val ctx = currentCoroutineContext()
                                        job.exportPortable({ SecureArchive.writer(open(), pass) }) { ctx.ensureActive(); progress = it.coerceAtMost(99) }
                                    }
                                } else {
                                    val open = onOpen() ?: return@launch
                                    withContext(Dispatchers.IO) {
                                        val ctx = currentCoroutineContext()
                                        job.importPortable({ if(useLegacy) open() else SecureArchive.reader(open(), pass) }) { ctx.ensureActive(); progress = it.coerceAtMost(99) }
                                    }
                                }
                                progress = 100
                                message = if(sending) "Transfer/archive complete. Keep the original until the receiving download finishes." else "Restored. Use Resume in the downloads list."
                                selected = null; refresh()
                            } catch(e: CancellationException) { message = if(useLan) "Cancelled. Use the same private code to resume saved staging." else "Cancelled. Discard any incomplete export."; throw e }
                            catch(_: Exception) { message = if(useLan) "Transfer failed. Check the code, disk space and file identity. Retry with the same code or clear invalid staging." else "Transfer failed. Check passphrase, free space, same URL, ETag and range support. Discard incomplete exports." }
                            finally { transport?.close(); transport = null; visibleCode = ""; pairing = ""; phase = ""; pass.fill('\u0000'); password = ""; confirmation = ""; running = null; onBusyChanged(false) }
                        }
                        running?.start()
                    })
            }
        }
    } else {
        SyncUiText("${phase.ifBlank { "Working" }}… $progress%")
        if(visibleCode.isNotEmpty()) {
            SyncUiText("Private code — share only with the receiving device")
            PrivateCodeText(visibleCode)
            androidx.compose.foundation.Image(painter = io.github.alexzhirkevich.qrose.rememberQrCodePainter(data = visibleCode, colors = QrColors(dark = QrBrush.solid(androidx.compose.ui.graphics.Color.Black), light = QrBrush.solid(androidx.compose.ui.graphics.Color.White))), contentDescription = syncLabel("Private transfer QR code"), modifier = Modifier.size(156.dp).background(androidx.compose.ui.graphics.Color.White).padding(10.dp))
        }
        Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(myColors.onBackground.copy(alpha = .12f))) {
            Box(Modifier.fillMaxWidth(progress.coerceIn(0,100) / 100f).fillMaxHeight().background(myColors.primary))
        }
        SyncActionButton("Cancel transfer", onClick = { running?.cancel(); transport?.close() })
    }
    if(message.isNotBlank()) SyncUiText(message)
}
