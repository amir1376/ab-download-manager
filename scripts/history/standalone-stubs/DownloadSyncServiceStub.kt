// Standalone engine harness; the production service and persistence are not substituted in Gradle.
package com.abdownloadmanager.shared.util
import ir.amirab.downloader.history.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
class DownloadSyncService(initial: List<HistoryRecord>) {
    private val lock = Mutex(); private var records = initial
    suspend fun exportHistory() = lock.withLock { HistoryCodec.encode(HistorySnapshot(records=records)) }
    suspend fun importHistory(text: String) = lock.withLock {
        records = HistoryMerger.merge(records,HistoryCodec.decode(text).records); HistorySnapshot(records=records)
    }
    suspend fun snapshot() = lock.withLock { records }
}
