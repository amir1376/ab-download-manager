package com.abdownloadmanager.shared.pages.home

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.abdownloadmanager.shared.util.DownloadSyncService
import com.abdownloadmanager.shared.util.ResponsiveDialog
import com.abdownloadmanager.shared.util.rememberResponsiveDialogState
import com.abdownloadmanager.shared.util.ui.myColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun DownloadSyncPanel(
    service: DownloadSyncService,
    discovery: LanDiscovery,
    defaultFolder: String,
    onOpenFile: suspend () -> (() -> java.io.InputStream)?,
    onSaveFile: suspend (String) -> (() -> java.io.OutputStream)?,
    onChooseFolder: suspend (String) -> String?,
    scanPairing: (@Composable ((String) -> Unit) -> Unit)? = null,
    networkAllowed: Boolean = true,
    requestNetwork: () -> Unit = {},
    selectedSyncedRow: ir.amirab.downloader.monitor.SyncedDownloadItemState? = null,
    onCloseSyncedRow: () -> Unit = {},
) {
    val dialog = rememberResponsiveDialogState(false)
    val scope = rememberCoroutineScope()
    LaunchedEffect(discovery,networkAllowed) { service.trustedSync.configureDiscovery(if(networkAllowed) discovery else null) }

    var message by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var lanBusy by remember { mutableStateOf(false) }
    var trustedBusy by remember { mutableStateOf(false) }
    var portableMode by remember { mutableStateOf(false) }
    var restoreJob by remember { mutableStateOf<Long?>(null) }
    var portableBusy by remember { mutableStateOf(false) }
    var archivePassword by remember { mutableStateOf("") }
    var archiveConfirmation by remember { mutableStateOf("") }
    var allowLegacy by remember { mutableStateOf(false) }
    var historyMode by remember { mutableStateOf(false) }
    var confirmExport by remember { mutableStateOf(false) }
    var unifiedExport by remember { mutableStateOf(false) }
    var pendingRecovery by remember { mutableStateOf(false) }
    var confirmDiscardRecovery by remember { mutableStateOf(false) }
    suspend fun refreshRecovery() { pendingRecovery = try { service.hasPendingSyncImport() } catch(e: CancellationException) { throw e } catch(_: Exception) { false } }

    fun execute(block: suspend () -> Unit) {
        if (busy || lanBusy || trustedBusy) return

        busy = true

        scope.launch {
            try {
                message = ""
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = "Operation failed. Check the file, passphrase, connection and destination; then retry."
            } finally {
                try { refreshRecovery() } finally { busy = false }
            }
        }
    }

    selectedSyncedRow?.let { row ->
        key(row.id) {
            SyncedDownloadDetails(row, service, defaultFolder, onChooseFolder, onCloseSyncedRow, onRestore = { id -> restoreJob = id; portableMode = true; dialog.show() })
        }
    }

    SyncActionButton(
        text = "Sync & transfer",
        onClick = {
            confirmExport = false
            portableMode = false
            restoreJob = null
            archivePassword = ""
            archiveConfirmation = ""
            allowLegacy = false
            dialog.show()
        },
    )

    ResponsiveDialog(
        state = dialog,
        onDismiss = {
            if (!busy && !lanBusy && !trustedBusy && !portableBusy) { archivePassword = ""; archiveConfirmation = ""; dialog.hide() }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 640.dp)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LaunchedEffect(Unit) { refreshRecovery() }
            SyncUiText("Sync & transfer", fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, fontSize = 20.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SyncActionButton(if (!portableMode) "✓ History & tasks" else "History & tasks", Modifier.weight(1f), enabled = !busy && !lanBusy && !trustedBusy && !portableBusy, onClick = { portableMode = false; restoreJob = null })
                SyncActionButton(if (portableMode) "✓ Continue download" else "Continue download", Modifier.weight(1f), enabled = !busy && !lanBusy && !trustedBusy && !portableBusy, onClick = { portableMode = true })
            }
            if (portableMode) {
                PortableResumePanel(service, onOpenFile, { onSaveFile("transfer.abdm.part") }, onBusyChanged = { portableBusy = it }, networkAllowed = networkAllowed, requestNetwork = requestNetwork, scanPairing = scanPairing, initialRestoreJob = restoreJob)
                SyncActionButton("Close", enabled = !portableBusy, onClick = { archivePassword = ""; archiveConfirmation = ""; dialog.hide() })
                return@Column
            }
            SyncText("History and tasks exchange metadata and links, not downloaded bytes.")
            if(pendingRecovery) {
                SyncUiText("A previous sync import was interrupted. Retry recovery before importing more tasks.")
                SyncActionButton("Retry sync recovery", enabled = !busy && !lanBusy && !trustedBusy, onClick = { execute { service.retryPendingSyncImport(); message = "Sync recovery completed." } })
                SyncActionButton(if(confirmDiscardRecovery) "Confirm discard pending import" else "Discard pending import", enabled = !busy && !lanBusy && !trustedBusy, onClick = {
                    if(!confirmDiscardRecovery) confirmDiscardRecovery = true else execute { service.discardPendingSyncImport(); confirmDiscardRecovery = false }
                })
                if(confirmDiscardRecovery) { SyncUiText("Uncommitted tasks will be lost; already saved history stays. You can sync again later."); SyncActionButton("Cancel", onClick = { confirmDiscardRecovery = false }) }
            }

            if (!networkAllowed) SyncActionButton("Allow local network access", onClick = requestNetwork)
            else LanSyncControls(
                    discovery = discovery,
                scanPairing = scanPairing,
                service = service,
                enabled = !busy && !trustedBusy,
                onBusyChanged = { lanBusy = it },
                onImported = {
                    message = "Sync completed. Received records are in the main download list."
                    scope.launch { refreshRecovery() }
                },
            )

            if (networkAllowed) TrustedSyncPanel(service, enabled = !busy && !lanBusy, onBusyChanged = { trustedBusy = it }, scanPairing = scanPairing)

            Row(
                horizontalArrangement =
                    Arrangement.spacedBy(6.dp)
            ) {
                SyncActionButton(
                    text = if (!historyMode) "✓ Task archive" else "Task archive",
                    enabled = !busy && !lanBusy && !trustedBusy,
                    onClick = {
                        historyMode = false
                        confirmExport = false
                    },
                )

                SyncActionButton(
                    text = if (historyMode) "✓ History archive" else "History archive",
                    enabled = !busy && !lanBusy && !trustedBusy,
                    onClick = {
                        historyMode = true
                        confirmExport = false
                    },
                )

                SyncActionButton(
                    text = "Close",
                    enabled = !busy && !lanBusy && !trustedBusy,
                    onClick = { archivePassword = ""; archiveConfirmation = ""; dialog.hide() },
                )
            }

            SyncText("Offline files · encrypted with your passphrase (12+ characters)")
            ArchivePasswordField(archivePassword, { archivePassword = it }, !busy && !lanBusy && !trustedBusy)
            SyncText("Confirm passphrase for export (not needed for import)")
            ArchivePasswordField(archiveConfirmation, { archiveConfirmation = it }, !busy && !lanBusy && !trustedBusy)
            SyncActionButton(if (allowLegacy) "Legacy plaintext import: allowed" else "Legacy plaintext import: blocked", enabled = !busy && !lanBusy && !trustedBusy, onClick = { allowLegacy = !allowLegacy })
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SyncActionButton(
                    text = "Import",
                    enabled = !busy && !lanBusy && !trustedBusy,
                    onClick = {
                        execute {
                            val text = onOpenFile()?.let { decodeOfflineArchive(it, archivePassword, allowLegacy) }

                            if (text != null) {
                                if (historyMode) {
                                    service.importHistory(text)
                                } else {
                                    service.importTasks(text)
                                }

                                message = "Import completed. See the main download list."
                            }
                        }
                    },
                )

                SyncActionButton(
                    text = "Export",
                    enabled = !busy && !lanBusy && !trustedBusy && archivePassword.length >= 12 && archivePassword == archiveConfirmation,
                    onClick = {
                        if (historyMode) {
                            execute {
                                onSaveFile("abdm-history.abdmenc")?.let { output ->
                                    encodeOfflineArchive(output, service.exportHistory(), archivePassword)
                                    message = "Encrypted history saved."
                                }
                            }
                        } else {
                            unifiedExport = false
                            confirmExport = true
                        }
                    },
                )
            }

            Row(
                horizontalArrangement =
                    Arrangement.spacedBy(6.dp)
            ) {
                SyncActionButton(
                    text = "Import all",
                    enabled = !busy && !lanBusy && !trustedBusy,
                    onClick = {
                        execute {
                            val text = onOpenFile()?.let { decodeOfflineArchive(it, archivePassword, allowLegacy) }

                            if (text != null) {
                                service.importUnified(text)
                                historyMode = false
                                message = "Sync bundle imported. See the main download list."
                            }
                        }
                    },
                )

                SyncActionButton(
                    text = "Export all",
                    enabled = !busy && !lanBusy && !trustedBusy && archivePassword.length >= 12 && archivePassword == archiveConfirmation,
                    onClick = {
                        unifiedExport = true
                        confirmExport = true
                    },
                )
            }

            if (confirmExport) {
                SyncText(
                    "The encrypted export contains full download URLs, which may contain private access tokens. Share the file and passphrase separately."
                )

                SyncActionButton(
                    text = "Confirm export",
                    enabled = !busy && !lanBusy && !trustedBusy,
                    onClick = {
                        confirmExport = false

                        execute {
                            if (unifiedExport) {
                                onSaveFile("abdm-sync.abdmenc")?.let { output ->
                                    encodeOfflineArchive(output, service.exportUnified(), archivePassword)
                                    message = "Encrypted sync bundle saved."
                                }
                            } else {
                                onSaveFile("abdm-tasks.abdmenc")?.let { output ->
                                    encodeOfflineArchive(output, service.exportTasks(), archivePassword)
                                    message = "Encrypted task file saved."
                                }
                            }
                        }
                    },
                )

                SyncActionButton(
                    text = "Cancel",
                    onClick = { confirmExport = false },
                )
            }

            SyncText("Synced downloads appear in the main download list. Select a remote row to see its device, status, and available download actions.")

            if (busy) SyncText("Working...")
            if (message.isNotBlank()) SyncText(message)
        }
    }
}

@Composable
private fun SyncText(text: String) {
    BasicText(
        text = syncLabel(text),
        style = TextStyle(color = myColors.onBackground),
    )
}