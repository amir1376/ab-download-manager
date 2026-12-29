package ir.amirab.downloader.monitor

import androidx.compose.runtime.Immutable
import ir.amirab.downloader.history.RemoteDownloadEntry
import java.io.File

/** Display-only row. It is not a local download job or a local file. */
@Immutable
data class SyncedDownloadItemState(
    override val id: Long,
    val entry: RemoteDownloadEntry,
) : IDownloadItemState {
    val record get() = entry.record
    override val name get() = record.name
    override val contentLength get() = record.contentLength
    override val dateAdded get() = record.dateAdded
    override val startTime get() = record.startTime ?: -1L
    override val completeTime get() = record.completeTime ?: -1L
    override val folder get() = ""
    override val saveLocation get() = ""
    override val downloadLink get() = ""
    override fun getFullPath(): File = error("A synced record has no local file")
    val statusLabel get() = "${record.status} · Remote"
}
