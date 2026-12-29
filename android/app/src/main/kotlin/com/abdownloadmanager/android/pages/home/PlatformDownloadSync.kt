package com.abdownloadmanager.android.pages.home

import com.abdownloadmanager.resources.Res
import ir.amirab.util.compose.asStringSource

import android.net.Uri
import com.abdownloadmanager.android.pages.directorypicker.rememberAndroidDirectoryPickerLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.abdownloadmanager.shared.pages.home.DownloadSyncPanel
import kotlinx.coroutines.CompletableDeferred

@Composable
fun PlatformDownloadSync(component: HomeComponent) {
    val context = LocalContext.current
    val lanPermission = "android.permission.ACCESS_LOCAL_NETWORK"
    var lanAllowed by remember { mutableStateOf(android.os.Build.VERSION.SDK_INT < 37 || context.checkSelfPermission(lanPermission) == android.content.pm.PackageManager.PERMISSION_GRANTED) }
    val lanPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { lanAllowed = it }

    var pendingPartOpen by remember { mutableStateOf<CompletableDeferred<Uri?>?>(null) }
    var pendingPartSave by remember { mutableStateOf<CompletableDeferred<Uri?>?>(null) }
    val partOpen = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        pendingPartOpen?.complete(it); pendingPartOpen = null
    }
    val partSave = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) {
        pendingPartSave?.complete(it); pendingPartSave = null
    }
    var pendingFolder by remember {
        mutableStateOf<CompletableDeferred<String?>?>(null)
    }

    val folderPicker = rememberAndroidDirectoryPickerLauncher(
        title = Res.string.download_location.asStringSource(),
        initialDirectory = component.syncDefaultFolder,
    ) { directory ->
        pendingFolder?.complete(directory)
        pendingFolder = null
    }

    DisposableEffect(Unit) {
        onDispose {
            pendingPartOpen?.cancel()
            pendingPartSave?.cancel()
            pendingFolder?.cancel()
        }
    }

    DownloadSyncPanel(
        service = component.downloadSyncService,
        selectedSyncedRow = component.selectedSyncedRow.collectAsState().value,
        onCloseSyncedRow = component::closeSyncedRow,
        networkAllowed = lanAllowed,
        requestNetwork = { lanPermissionLauncher.launch(lanPermission) },
        discovery = remember { AndroidLanDiscovery(context) },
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
        scanPairing = { onCode ->
            val scan = com.abdownloadmanager.android.pages.qrcode.rememberQrCodeScannerLauncher(onCode)
            com.abdownloadmanager.shared.ui.widget.ActionButton(com.abdownloadmanager.shared.pages.home.syncLabel("Scan pairing QR"), onClick = scan)
        },
        onOpenFile = {
            val result = CompletableDeferred<Uri?>(); pendingPartOpen = result
            try {
                partOpen.launch(arrayOf("*/*"))
                result.await()?.let { uri -> { requireNotNull(context.contentResolver.openInputStream(uri)) } }
            } finally { if (pendingPartOpen === result) pendingPartOpen = null }
        },
        onSaveFile = { filename ->
            val result = CompletableDeferred<Uri?>(); pendingPartSave = result
            try {
                partSave.launch(filename)
                result.await()?.let { uri -> { requireNotNull(context.contentResolver.openOutputStream(uri, "wt")) } }
            } finally { if (pendingPartSave === result) pendingPartSave = null }
        },
    )
}
