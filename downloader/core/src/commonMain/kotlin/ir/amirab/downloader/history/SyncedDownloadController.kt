package ir.amirab.downloader.history

import ir.amirab.downloader.DownloadManager
import ir.amirab.downloader.NewDownloadItemProps
import ir.amirab.downloader.downloaditem.EmptyContext
import ir.amirab.downloader.utils.OnDuplicateStrategy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

class SyncedDownloadController(
    private val manager: DownloadManager,
    directory: File,
) {
    private val mutex = Mutex()
    private val store by lazy {
        ImportedTaskStore(directory).apply {
            val storage = manager.dlListDb as?
                ir.amirab.downloader.db.DownloadListFileStorage

            storage?.let {
                migrateFrom(it.syncStorageDirectory)
            }
        }
    }

    private fun historyStorage() = manager.dlListDb as? ir.amirab.downloader.db.DownloadListFileStorage
        ?: error("History storage unavailable")

    // Called under the same controller mutex as all task mutations. Replay is
    // idempotent and only publishes tasks after history has been durably saved.
    private suspend fun recoverLocked(): ImportedTaskState {
        val current = store.load()
        val pending = current.pendingImport ?: return current
        val storage = historyStorage()
        val tasks = pending.tasks.filterNot { storage.historyService.isForgotten(it.origin) }
        val committed = current.copy(tasks = TransferTaskMerger.merge(current.tasks,tasks), pendingImport = null)
        store.validate(committed)
        storage.importHistoryJson(HistoryCodec.encode(pending.history))
        store.save(committed)
        return committed
    }

    suspend fun recoverPendingImport() = withContext(Dispatchers.IO) { mutex.withLock { recoverLocked(); Unit } }
    suspend fun hasPendingImport() = withContext(Dispatchers.IO) { mutex.withLock { store.load().pendingImport != null } }
    suspend fun discardPendingImport() = withContext(Dispatchers.IO) { mutex.withLock {
        val state = store.load(); if(state.pendingImport != null) store.save(state.copy(pendingImport = null))
    } }

    suspend fun importBundle(historyJson: String, tasksJson: String): List<TransferableDownload> = withContext(Dispatchers.IO) {
        val decoded = HistoryCodec.decode(historyJson)
        val history = decoded.copy(records = decoded.records.map(HistoryRecordMapper::privateHistory))
        val incoming = DownloadTransferCodec.decode(tasksJson).tasks
        mutex.withLock {
            val current = recoverLocked(); val storage = historyStorage()
            val visible = incoming.filterNot { storage.historyService.isForgotten(it.origin) }
            val committed = current.copy(tasks = TransferTaskMerger.merge(current.tasks,visible),pendingImport = null)
            store.validate(committed)
            storage.historyService.previewImport(history)
            store.save(current.copy(pendingImport = PendingSyncImport(history,visible)))
            recoverLocked().tasks
        }
    }

    suspend fun importTasks(
        text: String
    ): List<TransferableDownload> =
        withContext(Dispatchers.IO) {
            val incoming = DownloadTransferCodec.decode(text)

            mutex.withLock {
                val current = recoverLocked()

                val merged = TransferTaskMerger.merge(
                    current.tasks,
                    incoming.tasks,
                )

                store.save(
                    current.copy(tasks = merged)
                )

                merged
            }
        }

    suspend fun forgetTask(record: HistoryRecord) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val state = recoverLocked()
            store.save(state.copy(tasks = state.tasks.filterNot { it.origin.key == record.key }, bindings = state.bindings.filterNot { Triple(it.deviceId,it.originId,it.originDateAdded) == record.key }))
        }
    }

    suspend fun importedState(): ImportedTaskState =
        withContext(Dispatchers.IO) { mutex.withLock {
            try { recoverLocked() } catch(e: CancellationException) { throw e }
            catch(_: Exception) { store.load().copy(pendingImport = null) }
        } }

    suspend fun getImportedTasks(): List<TransferableDownload> =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                recoverLocked().tasks
            }
        }

    suspend fun downloadHere(
        task: TransferableDownload,
        destinationFolder: String,
        destinationName: String = task.origin.name,
        startImmediately: Boolean = true,
        forceNewDownload: Boolean = false,
        confirmedWithoutCredentials: Boolean = false,
    ): Long {
        manager.awaitBoot()

        val id = withContext(Dispatchers.IO) {
            mutex.withLock {
                val state = recoverLocked()

                val existing = state.bindings
                    .lastOrNull { it.matches(task) }

                val existingItem = existing?.let {
                    manager.dlListDb.getById(
                        it.localDownloadId
                    )
                }

                if (
                    !forceNewDownload &&
                    existing != null &&
                    existingItem != null &&
                    existingItem.dateAdded ==
                        existing.localDateAdded
                ) {
                    existingItem.id
                } else {
                    val item = TransferredDownloadFactory.create(
                        task = task,
                        destinationFolder = destinationFolder,
                        destinationName = destinationName,
                        confirmedWithoutCredentials =
                            confirmedWithoutCredentials,
                    )

                    val newId = manager.addDownload(
                        NewDownloadItemProps(
                            downloadItem = item,
                            extraConfig = null,
                            context = EmptyContext,
                            onDuplicateStrategy =
                                OnDuplicateStrategy.AddNumbered,
                        )
                    )

                    val created = requireNotNull(
                        manager.dlListDb.getById(newId)
                    )

                    val binding = LocalTaskBinding(
                        deviceId = task.origin.deviceId,
                        originId = task.origin.localId,
                        originDateAdded = task.origin.dateAdded,
                        localDownloadId = newId,
                        localDateAdded = created.dateAdded,
                    )

                    store.save(
                        state.copy(
                            bindings = state.bindings.filterNot {
                                it.matches(task)
                            } + binding
                        )
                    )

                    newId
                }
            }
        }

        if (startImmediately) {
            val item = manager.dlListDb.getById(id)

            if (
                item != null &&
                item.status !=
                    ir.amirab.downloader.downloaditem
                        .DownloadStatus.Completed
            ) {
                manager.resume(id)
            }
        }

        return id
    }
}