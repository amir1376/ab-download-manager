package com.abdownloadmanager.desktop.pages.home

import androidx.compose.runtime.*
import com.abdownloadmanager.desktop.ui.util.rememberMyDirectoryPickerLauncher
import kotlinx.coroutines.CompletableDeferred
import com.abdownloadmanager.shared.pages.home.DownloadSyncPanel
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

private fun chooseSyncFile(
    save: Boolean,
    filename: String? = null,
): File? {
    val dialog = FileDialog(
        null as Frame?,
        if (save) "Export downloads" else "Import downloads",
        if (save) FileDialog.SAVE else FileDialog.LOAD,
    )

    try {
        dialog.file = filename ?: "*"
        dialog.isVisible = true

        val directory = dialog.directory ?: return null
        val file = dialog.file ?: return null

        return File(directory, file)
    } finally {
        dialog.dispose()
    }
}

@Composable
fun PlatformDownloadSync(component: HomeComponent) {
    var pendingFolder by remember {
        mutableStateOf<CompletableDeferred<String?>?>(null)
    }

    val folderPicker = rememberMyDirectoryPickerLauncher(
        title = "Download location",
        initialDirectory = component.syncDefaultFolder,
        attachToWindow = true,
    ) { directory ->
        pendingFolder?.complete(directory)
        pendingFolder = null
    }

    DisposableEffect(Unit) {
        onDispose {
            pendingFolder?.cancel()
        }
    }

    DownloadSyncPanel(
        service = component.downloadSyncService,
        selectedSyncedRow = component.selectedSyncedRow.collectAsState().value,
        onCloseSyncedRow = component::closeSyncedRow,
        discovery = remember { DesktopLanDiscovery() },
        defaultFolder = component.syncDefaultFolder,
        onChooseFolder = {
            val result = CompletableDeferred<String?>()
            pendingFolder = result

            try {
                folderPicker.launch()
                result.await()
            } finally {
                if (pendingFolder === result) {
                    pendingFolder = null
                }
            }
        },
        onOpenFile = {
            chooseSyncFile(false)?.let { file -> { file.inputStream() } }
        },
        onSaveFile = { name ->
            chooseSyncFile(true, name)?.let { file -> { java.nio.file.Files.newOutputStream(file.toPath(), java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE) } }
        },
    )
}
