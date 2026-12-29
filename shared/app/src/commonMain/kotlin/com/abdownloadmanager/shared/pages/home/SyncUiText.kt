package com.abdownloadmanager.shared.pages.home

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import com.abdownloadmanager.shared.ui.widget.ActionButton
import com.abdownloadmanager.shared.ui.widget.Text
import ir.amirab.util.compose.resources.MyStringResource
import ir.amirab.util.compose.resources.myStringResource

/** Catalog keys are deterministic from English templates, keeping fallback text
 * readable when a third-party language pack lacks the new resource. */
@Composable
fun syncLabel(english: String): String {
    if(english.startsWith("✓ ")) return "✓ " + syncResource(english.removePrefix("✓ "))
    // Dynamic values remain data, never resource IDs supplied by a remote peer.
    val templates = listOf(
        "Host IP: " to "Host IP: {0}", "Host: " to "Host: {0}", "Device: " to "Device: {0}",
        "Last synced status: " to "Last synced status: {0}", "Selected: " to "Selected: {0}",
        "LAN sync failed: " to "LAN sync failed: {0}"
    )
    for((prefix,template) in templates) if(english.startsWith(prefix)) {
        val raw = english.removePrefix(prefix)
        val value = if(prefix == "Last synced status: ") syncResource(raw) else raw
        return syncResource(template).replace("{0}", "\u2068$value\u2069")
    }
    if(english.endsWith(" device(s) found")) return syncResource("{0} device(s) found").replace("{0}",english.removeSuffix(" device(s) found"))
    if(english.startsWith("Other possible history matches: ") && english.endsWith(". Check before downloading again."))
        return syncResource("Other possible history matches: {0}. Check before downloading again.").replace("{0}", english.removePrefix("Other possible history matches: ").removeSuffix(". Check before downloading again."))
    if(english.endsWith("%") && english.contains("… ")) {
        val phase = english.substringBeforeLast("… "); val progress = english.substringAfterLast("… ")
        return syncResource(phase) + "… \u2066$progress\u2069"
    }
    return syncResource(english)
}
@Composable
private fun syncResource(english: String): String {
    val key = "unified_ui_" + english.hashCode().toUInt().toString(16)
    return myStringResource(MyStringResource(key)).takeUnless { it == key } ?: english
}
@Composable
fun syncedStatusLabel(status: String) = syncLabel(status) + " · " + syncLabel("Remote")
@Composable
internal fun SyncUiText(text: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified, fontSize: TextUnit = TextUnit.Unspecified, fontWeight: FontWeight? = null, maxLines: Int = Int.MAX_VALUE) =
    Text(syncLabel(text), modifier, color, fontSize, fontWeight = fontWeight, maxLines = maxLines)
@Composable
internal fun SyncActionButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) =
    ActionButton(syncLabel(text), modifier, enabled, onClick, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp))

@Composable
internal fun PrivateCodeText(code: String) {
    androidx.compose.foundation.text.selection.SelectionContainer {
        androidx.compose.foundation.text.BasicText(code, style = androidx.compose.ui.text.TextStyle(color = com.abdownloadmanager.shared.util.ui.myColors.onBackground, textDirection = androidx.compose.ui.text.style.TextDirection.Ltr))
    }
}
