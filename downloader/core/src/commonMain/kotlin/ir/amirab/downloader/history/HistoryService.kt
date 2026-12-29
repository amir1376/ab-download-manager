package ir.amirab.downloader.history

import ir.amirab.downloader.downloaditem.IDownloadItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.io.File
import java.util.UUID

class HistoryService(
    private val directory: File,
    private val deviceName: String,
) {
    private val mutex = Mutex()
    private val forgotten = ForgottenHistory(directory.resolve("forgotten-records.txt"))

    private val store = HistoryStore(
        FileSystem.SYSTEM,
        directory.resolve("history.json").toOkioPath(),
    )

    private val deviceId: String by lazy {
        check(directory.isDirectory || directory.mkdirs())

        val identityFile = directory.resolve("device-id.txt")

        if (identityFile.exists()) {
            UUID.fromString(
                identityFile.readText().trim()
            ).toString()
        } else {
            UUID.randomUUID().toString().also { id ->
                val temporary =
                    directory.resolve("device-id.tmp")

                temporary.writeText(id)

                FileSystem.SYSTEM.atomicMove(
                    temporary.toOkioPath(),
                    identityFile.toOkioPath(),
                )
            }
        }
    }

    suspend fun snapshotWithDeviceIdentity(): Pair<String, HistorySnapshot> =
        withContext(Dispatchers.IO) {
            mutex.withLock { deviceId to visibleSnapshot() }
        }

    suspend fun createTransferSnapshot(
        items: List<IDownloadItem>,
    ): DownloadTransferSnapshot =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                DownloadTransferSnapshot(
                    tasks = items.map { item ->
                        DownloadTransferMapper.fromDownload(
                            item = item,
                            deviceId = deviceId,
                            deviceName = deviceName,
                            updatedAt = System.currentTimeMillis(),
                        )
                    }
                )
            }
        }

    suspend fun migrateResumeHistory() = withContext(Dispatchers.IO) {
        mutex.withLock {
            val source = directory.parentFile.resolve("shared-history.abdh")
            val marker = directory.resolve("resume-history-migrated")
            if (source.isFile && !marker.exists()) {
                require(source.length() <= 8L * 1024 * 1024)
                store.importJson(source.readText())
                // Source remains untouched; import is idempotent if interrupted.
                marker.writeText("1")
            }
        }
    }

    private fun visibleSnapshot(): HistorySnapshot = store.load().let { it.copy(records = it.records.filterNot(forgotten::contains)) }

    suspend fun isForgotten(record: HistoryRecord): Boolean = withContext(Dispatchers.IO) { mutex.withLock { forgotten.contains(record) } }

    suspend fun forgetRemote(record: HistoryRecord) = withContext(Dispatchers.IO) {
        mutex.withLock {
            require(record.deviceId != deviceId) { "Local download history is managed separately" }
            forgotten.forget(record)
            store.save(visibleSnapshot())
        }
    }

    suspend fun record(item: IDownloadItem) {
        recordAll(listOf(item))
    }

    suspend fun recordAll(items: List<IDownloadItem>) {
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val current = visibleSnapshot()
                val existing =
                    current.records.associateBy { it.key }

                val now = System.currentTimeMillis()

                val incoming = items.map { item ->
                    val candidate =
                        HistoryRecordMapper.privateHistory(HistoryRecordMapper.fromDownload(
                            item = item,
                            deviceId = deviceId,
                            deviceName = deviceName,
                            updatedAt = now,
                        ))

                    val previous = existing[candidate.key]

                    if (
                        previous != null &&
                        candidate.copy(
                            updatedAt = previous.updatedAt
                        ) == previous
                    ) {
                        previous
                    } else {
                        candidate
                    }
                }

                val merged = HistorySnapshot(
                    records = HistoryMerger.merge(
                        current.records,
                        incoming,
                    )
                )

                if (merged != current) {
                    store.save(merged)
                }
            }
        }
    }

    suspend fun snapshot(): HistorySnapshot =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                visibleSnapshot()
            }
        }

    suspend fun exportJson(): String =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                HistoryCodec.encode(visibleSnapshot())
            }
        }

    /** Check the bounded merged size before staging a cross-store import. */
    suspend fun previewImport(snapshot: HistorySnapshot) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val merged = HistorySnapshot(records = HistoryMerger.merge(visibleSnapshot().records, snapshot.records.filterNot(forgotten::contains)).map(HistoryRecordMapper::privateHistory))
            HistoryCodec.encode(merged)
            Unit
        }
    }

    suspend fun importJson(
        text: String
    ): HistorySnapshot =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val incoming = HistoryCodec.decode(text)
                val merged = HistorySnapshot(records = HistoryMerger.merge(visibleSnapshot().records, incoming.records.filterNot(forgotten::contains)))
                store.save(merged); visibleSnapshot()
            }
        }

    suspend fun findDuplicates(
        name: String,
        url: String,
        contentLength: Long,
    ): List<DuplicateMatch> =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                DuplicateMatcher.find(
                    name,
                    url,
                    contentLength,
                    visibleSnapshot().records,
                )
            }
        }
}