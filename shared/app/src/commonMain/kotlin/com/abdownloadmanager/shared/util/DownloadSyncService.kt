package com.abdownloadmanager.shared.util

import ir.amirab.downloader.db.DownloadListFileStorage
import ir.amirab.downloader.downloaditem.DownloadStatus
import ir.amirab.downloader.history.DownloadTransferCodec
import ir.amirab.downloader.history.TransferableDownload
import ir.amirab.downloader.history.SyncedDownloadController
import ir.amirab.downloader.history.DuplicateMatch
import ir.amirab.downloader.history.HistorySnapshot
import ir.amirab.downloader.history.SyncBundle
import ir.amirab.downloader.history.SyncBundleCodec
import ir.amirab.downloader.history.LanSyncSession
import ir.amirab.downloader.history.LanPairingCode
import ir.amirab.downloader.history.RemoteDownloadProjection
import ir.amirab.downloader.monitor.SyncedDownloadItemState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.net.InetAddress

class DownloadSyncService(
    private val system: DownloadSystem,
) {
    private val manager
        get() = system.downloadManager

    private val storage: DownloadListFileStorage
        get() = manager.dlListDb as? DownloadListFileStorage
            ?: error("Sync storage is unavailable")

    internal val trustedSync by lazy {
        TrustedSyncEngine(this, manager.scope, storage.syncStorageDirectory.resolve("trusted-peer.abdmenc"))
    }

    val automaticHistorySyncActive get() = trustedSync.activeIds.map { it.isNotEmpty() }.distinctUntilChanged()

    private val controller get() = manager.syncedDownloads
    private val importLock = Mutex()
    private val _listRevision = MutableStateFlow(0L)
    val listRevision = _listRevision.asStateFlow()
    private val rowIds = mutableMapOf<Triple<String, Long, Long>, Long>()
    private var nextRowId = -1L

    suspend fun remoteRows(): List<SyncedDownloadItemState> = importLock.withLock {
        manager.awaitBoot()
        val imported = controller.importedState()
        val (device, snapshot) = storage.historyService.snapshotWithDeviceIdentity()
        val localIdentities = manager.getDownloadList().map { it.id to it.dateAdded }.toSet()
        val visible = imported.copy(tasks = imported.tasks.filterNot { storage.historyService.isForgotten(it.origin) })
        val entries = withContext(Dispatchers.Default) {
            RemoteDownloadProjection.build(device, snapshot.records, visible, localIdentities)
        }
        synchronized(rowIds) {
            entries.map { entry ->
                SyncedDownloadItemState(rowIds.getOrPut(entry.record.key) { nextRowId-- }, entry)
            }
        }
    }


    internal fun portableStaging() = ir.amirab.downloader.history.PortableTransferStaging(storage.syncStorageDirectory.resolve("portable-lan-staging"))

    suspend fun portableJobs(): List<ir.amirab.downloader.downloaditem.http.HttpDownloadJob> {
        manager.awaitBoot()
        return manager.downloadJobs.filterIsInstance<ir.amirab.downloader.downloaditem.http.HttpDownloadJob>()
            .filter { !it.isDownloadActive.value && it.downloadItem.status in listOf(DownloadStatus.Added, DownloadStatus.Paused) }
    }

    suspend fun findDuplicates(name: String, url: String, length: Long): List<DuplicateMatch> {
        manager.awaitBoot()
        return storage.historyService.findDuplicates(name, url, length)
    }

    suspend fun localNetworkAddresses(): List<InetAddress> =
        withContext(Dispatchers.IO) {
            LanPairingCode.localAddresses()
        }

    suspend fun createSyncBundle(includeTasks: Boolean = true): SyncBundle =
        withContext(Dispatchers.IO) {
            SyncBundleCodec.create(
                historyJson = exportHistory(),
                tasksJson = if (includeTasks) exportTasks() else DownloadTransferCodec.encode(ir.amirab.downloader.history.DownloadTransferSnapshot(tasks = emptyList())),
            )
        }

    suspend fun importSyncBundle(
        bundle: SyncBundle,
    ): List<TransferableDownload> {
        val validated = withContext(Dispatchers.IO) {
            SyncBundleCodec.validate(bundle)
        }

        manager.awaitBoot()
        return importLock.withLock {
            controller.importBundle(validated.historyJson,validated.tasksJson).also { _listRevision.update { it + 1 } }
        }
    }

    suspend fun hasPendingSyncImport(): Boolean { manager.awaitBoot(); return importLock.withLock { controller.hasPendingImport() } }
    suspend fun retryPendingSyncImport() { manager.awaitBoot(); importLock.withLock { controller.recoverPendingImport(); _listRevision.update { it + 1 } } }
    suspend fun discardPendingSyncImport() { manager.awaitBoot(); importLock.withLock { controller.discardPendingImport(); _listRevision.update { it + 1 } } }

    suspend fun hostLan(
        address: InetAddress,
    ): LanSyncSession =
        LanSyncSession.host(address)

    suspend fun receiveLan(
        session: LanSyncSession,
        includeTasks: Boolean = true,
    ): List<TransferableDownload> {
        val remote = session.exchange(createSyncBundle(includeTasks))

        return importSyncBundle(remote)
    }

    suspend fun connectLan(
        pairingCode: String,
        includeTasks: Boolean = true,
    ): List<TransferableDownload> {
        val remote = LanSyncSession.connect(
            pairingCode,
            createSyncBundle(includeTasks),
        )

        return importSyncBundle(remote)
    }

    suspend fun exportUnified(): String =
        withContext(Dispatchers.IO) {
            SyncBundleCodec.encode(createSyncBundle())
        }

    suspend fun importUnified(
        text: String,
    ): List<TransferableDownload> {
        val bundle = withContext(Dispatchers.IO) {
            SyncBundleCodec.decode(text)
        }

        return importSyncBundle(bundle)
    }

    suspend fun exportTasks(): String {
        manager.awaitBoot()

        val snapshot = storage.historyService
            .createTransferSnapshot(
                manager.getDownloadList()
            )

        return DownloadTransferCodec.encode(snapshot)
    }

    suspend fun importTasks(
        text: String
    ): List<TransferableDownload> {
        manager.awaitBoot()
        return importLock.withLock {
            val decoded = DownloadTransferCodec.decode(text)
            val visible = decoded.copy(tasks = decoded.tasks.filterNot { storage.historyService.isForgotten(it.origin) })
            controller.importTasks(DownloadTransferCodec.encode(visible)).also { _listRevision.update { it + 1 } }
        }
    }

    suspend fun forgetRemote(record: ir.amirab.downloader.history.HistoryRecord) {
        manager.awaitBoot()
        importLock.withLock {
            storage.historyService.forgetRemote(record)
            controller.forgetTask(record)
            _listRevision.update { it + 1 }
        }
    }

    suspend fun getImportedTasks(): List<TransferableDownload> {
        manager.awaitBoot()
        return controller.getImportedTasks()
    }

    suspend fun historyRecords(): List<ir.amirab.downloader.history.HistoryRecord> {
        manager.awaitBoot()
        return storage.historyService.snapshot().records
    }

    suspend fun exportHistory(): String {
        manager.awaitBoot()
        return storage.exportHistoryJson()
    }

    suspend fun importHistory(
        text: String
    ): HistorySnapshot {
        manager.awaitBoot()
        return importLock.withLock { storage.importHistoryJson(text).also { _listRevision.update { it + 1 } } }
    }

    suspend fun findDuplicates(
        task: TransferableDownload
    ): List<DuplicateMatch> {
        manager.awaitBoot()

        return storage.historyService.findDuplicates(
            name = task.origin.name,
            url = task.downloadUrl,
            contentLength = task.origin.contentLength,
        )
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

        val id = controller.downloadHere(
            task = task,
            destinationFolder = destinationFolder,
            destinationName = destinationName,
            startImmediately = false,
            forceNewDownload = forceNewDownload,
            confirmedWithoutCredentials =
                confirmedWithoutCredentials,
        )

        _listRevision.update { it + 1 }
        val item = manager.dlListDb.getById(id)

        if (
            startImmediately &&
            item != null &&
            item.status != DownloadStatus.Completed
        ) {
            system.userManualResume(id)
        }

        return id
    }
}