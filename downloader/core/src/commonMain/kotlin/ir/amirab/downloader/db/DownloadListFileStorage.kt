package ir.amirab.downloader.db

import ir.amirab.downloader.downloaditem.IDownloadItem
import ir.amirab.downloader.history.HistoryService
import ir.amirab.downloader.history.HistorySnapshot
import kotlinx.coroutines.CancellationException
import ir.amirab.downloader.utils.SuspendLockList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

class DownloadListFileStorage(
    private val downloadListFolder: File,
    private val fileSaver: TransactionalFileSaver,
) : IDownloadListDb {

    val syncStorageDirectory: File
        get() = downloadListFolder.resolve("history")

    val historyService = HistoryService(
        directory = downloadListFolder.resolve("history"),
        deviceName = System.getProperty("os.name") ?: "Device",
    )

    private suspend fun recordHistory(
        item: IDownloadItem
    ) {
        try {
            historyService.record(item)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // History failure must not stop downloads.
            System.err.println(
                "History recording failed: ${e.javaClass.simpleName}"
            )
        }
    }

    suspend fun exportDownloadTasksJson(): String {
        val snapshot = historyService.createTransferSnapshot(
            getAll()
        )

        return ir.amirab.downloader.history
            .DownloadTransferCodec.encode(snapshot)
    }

    suspend fun exportHistoryJson(): String {
        historyService.recordAll(getAll())
        return historyService.exportJson()
    }

    suspend fun importHistoryJson(
        text: String
    ): HistorySnapshot {
        ir.amirab.downloader.history.HistoryCodec.decode(text)
        historyService.recordAll(getAll())
        return historyService.importJson(text)
    }

    private val fileLocks = SuspendLockList<Long>()

    fun getDownloadItemFile(id: Long): File {
        return downloadListFolder.resolve("$id.json")
    }

    override suspend fun getAll(): List<IDownloadItem> {
        return withContext(Dispatchers.IO) {
            val jsonExtension = ".json"
            downloadListFolder.listFiles()
                ?.mapNotNull { file ->
                    file.name
                        .takeIf { it.endsWith(jsonExtension) }
                        ?.removeSuffix(jsonExtension)
                        ?.toLongOrNull()
                        ?.let { get(file, it) }
                }.orEmpty()
        }
    }

    private suspend fun get(file: File, id: Long): IDownloadItem? {
        return fileLocks.withLock(id) {
            fileSaver.readObject(file)
        }
    }

    override suspend fun getById(id: Long): IDownloadItem? {
        return withContext(Dispatchers.IO) {
            get(getDownloadItemFile(id), id)
        }
    }

    private val addLock = Mutex()
    override suspend fun add(item: IDownloadItem) {
        withContext(Dispatchers.IO) {
            addLock.withLock {
                fileLocks.withLock(item.id) {
                    fileSaver.writeObject(getDownloadItemFile(item.id), item)
                    val lastId = getLastId()
                    if (lastId < item.id) {
                        setLastId(item.id)
                    }
                    recordHistory(item)
                }
            }
        }
    }

    override suspend fun update(item: IDownloadItem) {
        withContext(Dispatchers.IO) {
            // we don't use same lock for all items , but create lock for each item
            fileLocks.withLock(item.id) {
                fileSaver.writeObject(getDownloadItemFile(item.id), item)
                recordHistory(item)
            }
        }
    }

    override suspend fun removeById(itemId: Long) {
        withContext(Dispatchers.IO) {
            fileLocks.withLock(itemId) {
                val file = getDownloadItemFile(itemId)
                val item = fileSaver.readObject<IDownloadItem>(file)
                if (item != null) {
                    recordHistory(item)
                }
                file.delete()
            }
        }
    }

    override suspend fun remove(item: IDownloadItem) {
        removeById(item.id)
    }


    private val lastIdFile = downloadListFolder.resolve("last_id.txt")
    private fun setLastId(id: Long) {
        fileSaver.writeObject(lastIdFile, id)
    }

    override suspend fun getLastId(): Long {
        return withContext(Dispatchers.IO) {
            var lastId = fileSaver.readObject<Long>(lastIdFile)
            if (lastId == null) {
                lastId = getLastIdFromFiles()
                setLastId(lastId)
            }
            lastId
        }
    }

    private fun getLastIdFromFiles(): Long {
        return downloadListFolder.listFiles()!!.filter {
            it.name.endsWith(".json") && it.isFile
        }.maxOfOrNull {
            it.name
                .substring(0, it.name.length - ".json".length)
                .toLong()
        } ?: -1L
    }
}
