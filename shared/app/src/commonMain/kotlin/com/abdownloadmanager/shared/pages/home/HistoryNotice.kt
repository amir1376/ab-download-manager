package com.abdownloadmanager.shared.pages.home

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.abdownloadmanager.shared.ui.widget.Text
import com.abdownloadmanager.shared.util.DownloadSystem
import com.abdownloadmanager.shared.util.ui.myColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

@Composable
fun HistoryNotice(system: DownloadSystem, url: String) {
    var notice by remember(url) { mutableStateOf<ir.amirab.downloader.history.HistoryRecord?>(null) }
    LaunchedEffect(system, url) {
        if (url.isBlank()) return@LaunchedEffect
        delay(300)
        try {
            val matches = system.downloadSyncService.findDuplicates("", url, -1)
            if (matches.isNotEmpty()) notice = matches.first().record
        } catch(e: CancellationException) { throw e } catch (_: Exception) { /* do not block normal manual additions */ }
    }
    notice?.let { record -> Text(syncLabel("Possible history match · {0} · {1}. You can still download again.").replace("{0}", "\u2068${record.deviceName}\u2069").replace("{1}",syncLabel(record.status)), Modifier.fillMaxWidth().padding(vertical = 6.dp), color = myColors.primary, maxLines = 4) }
}
