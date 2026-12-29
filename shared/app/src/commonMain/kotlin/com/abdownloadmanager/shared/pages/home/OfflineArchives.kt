package com.abdownloadmanager.shared.pages.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.abdownloadmanager.shared.util.ui.myColors
import ir.amirab.downloader.history.SecureArchive
import ir.amirab.downloader.history.SyncBundleCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.*

@Composable
internal fun ArchivePasswordField(password: String, onChange: (String) -> Unit, enabled: Boolean) {
    BasicTextField(value = password, onValueChange = { onChange(it.take(1024)) }, enabled = enabled,
        modifier = Modifier.fillMaxWidth().border(1.dp, myColors.onBackground.copy(alpha = .3f), RoundedCornerShape(8.dp)).padding(12.dp), singleLine = true,
        visualTransformation = PasswordVisualTransformation(), textStyle = TextStyle(color = myColors.onBackground),
        decorationBox = { field ->
            Box {
                if (password.isEmpty()) androidx.compose.foundation.text.BasicText(syncLabel("Archive passphrase"), style = TextStyle(color = myColors.onBackground.copy(alpha = .55f)))
                field()
            }
        })
}

internal suspend fun encodeOfflineArchive(open: () -> OutputStream, text: String, password: String) = withContext(Dispatchers.IO) {
    val pass = password.toCharArray()
    try {
        val bytes = text.encodeToByteArray()
        require(bytes.size <= SyncBundleCodec.MAX_BYTES)
        SecureArchive.writer(open(), pass).use { output ->
            var offset = 0
            while(offset < bytes.size) {
                currentCoroutineContext().ensureActive()
                val n = minOf(65536, bytes.size - offset); output.write(bytes, offset, n); offset += n
            }
        }
    } finally { pass.fill('\u0000') }
}

internal suspend fun decodeOfflineArchive(open: () -> InputStream, password: String, allowLegacy: Boolean): String = withContext(Dispatchers.IO) {
    val pass = password.toCharArray()
    try {
        PushbackInputStream(open().buffered(), 8).use { input ->
            val header = ByteArray(8); var offset = 0
            while(offset < header.size) { val n = input.read(header, offset, header.size-offset); if(n < 0) break; offset += n }
            input.unread(header, 0, offset)
            val encrypted = offset == 8 && header.contentEquals("ABDMENC2".encodeToByteArray())
            require(encrypted || allowLegacy) { "Legacy plaintext import is blocked" }
            val source = if(encrypted) SecureArchive.reader(input, pass) else input
            source.use { plain ->
                val out = ByteArrayOutputStream(); val buffer = ByteArray(65536)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = plain.read(buffer); if (n < 0) break
                    require(out.size() + n <= SyncBundleCodec.MAX_BYTES); out.write(buffer,0,n)
                }
                out.toString("UTF-8")
            }
        }
    } finally { pass.fill('\u0000') }
}
