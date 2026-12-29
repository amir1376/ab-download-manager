package com.abdownloadmanager.shared.pages.home

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.abdownloadmanager.shared.util.DownloadSyncService
import com.abdownloadmanager.shared.util.ResponsiveDialog
import com.abdownloadmanager.shared.util.rememberResponsiveDialogState
import com.abdownloadmanager.shared.util.ui.myColors
import ir.amirab.downloader.monitor.SyncedDownloadItemState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun SyncedDownloadDetails(
    row: SyncedDownloadItemState,
    service: DownloadSyncService,
    defaultFolder: String,
    onChooseFolder: suspend (String) -> String?,
    onClose: () -> Unit,
    onRestore: (Long) -> Unit,
) {
    val dialog = rememberResponsiveDialogState(true)
    val scope = rememberCoroutineScope()
    var folder by remember { mutableStateOf(defaultFolder) }
    var name by remember { mutableStateOf(row.name) }
    var busy by remember { mutableStateOf(false) }
    var confirmed by remember { mutableStateOf(false) }
    var confirmForget by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val task = row.entry.task
    fun execute(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                message = ""
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = "Operation failed. Check the destination or try again."
            } finally { busy = false }
        }
    }
    ResponsiveDialog(state = dialog, onDismiss = { if (!busy) onClose() }) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 600.dp).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SyncUiText("Synced download", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            com.abdownloadmanager.shared.ui.widget.Text(row.name, fontWeight = FontWeight.Medium)
            SyncUiText("Device: ${row.record.deviceName}")
            SyncUiText("Last synced status: ${row.record.status}")
            SyncUiText("Not downloaded on this device. The displayed status belongs to the source device.")
            when {
                task == null -> SyncUiText("History only. To download here, sync again with download tasks enabled on the source device.")
                task.requiresCredentials -> SyncUiText("This task requires credentials or custom request settings. They were not shared. Add the download manually with the required settings.")
                else -> {
                    SyncUiText("Destination folder")
                    BasicTextField(folder, { folder = it; confirmed = false }, enabled = !busy,
                        singleLine = true, textStyle = TextStyle(color = myColors.onBackground), modifier = Modifier.fillMaxWidth())
                    SyncActionButton("Browse folders", enabled = !busy, onClick = {
                        execute { onChooseFolder(folder)?.takeIf { it.isNotBlank() }?.let { folder = it; confirmed = false } }
                    })
                    SyncUiText("Filename")
                    BasicTextField(name, { name = it; confirmed = false }, enabled = !busy,
                        singleLine = true, textStyle = TextStyle(color = myColors.onBackground), modifier = Modifier.fillMaxWidth())
                    SyncUiText("A new local download starts from zero. To reuse saved bytes, import an encrypted partial file using Sync & transfer → Continue download.")
                    if (!confirmed) {
                        SyncActionButton("Prepare local download", enabled = !busy && folder.isNotBlank() && name.isNotBlank(), onClick = {
                            execute {
                                val matches = service.findDuplicates(task).count { it.record.key != row.record.key }
                                message = if (matches > 0) "Other possible history matches: $matches. Check before downloading again." else "Confirm to create a local download."
                                confirmed = true
                            }
                        })
                    } else {
                        SyncActionButton("Add only", enabled = !busy, onClick = {
                            execute { service.downloadHere(task, folder, name, startImmediately = false); onClose() }
                        })
                        if(task.type == ir.amirab.downloader.history.TransferDownloadType.HTTP && !row.record.isCompleted) {
                            SyncActionButton("Continue using saved bytes", enabled = !busy, onClick = {
                                execute { val id = service.downloadHere(task,folder,name,startImmediately = false); onClose(); onRestore(id) }
                            })
                        }
                        SyncActionButton("Download here", enabled = !busy, onClick = {
                            execute { service.downloadHere(task, folder, name, startImmediately = true); onClose() }
                        })
                    }
                }
            }
            if(confirmForget) {
                SyncUiText("Remove this synced record from this device and suppress future imports. Files and downloads on the source device are not affected.")
                SyncActionButton("Confirm forget record", enabled = !busy, onClick = { execute { service.forgetRemote(row.record); onClose() } })
                SyncActionButton("Cancel", enabled = !busy, onClick = { confirmForget = false })
            } else SyncActionButton("Forget synced record", enabled = !busy, onClick = { confirmForget = true })
            if (busy) SyncUiText("Working…")
            if (message.isNotBlank()) SyncUiText(message)
            SyncActionButton("Close", enabled = !busy, onClick = onClose)
        }
    }
}
