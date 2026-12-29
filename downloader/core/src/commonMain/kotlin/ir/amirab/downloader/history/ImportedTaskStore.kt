package ir.amirab.downloader.history

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import okio.FileSystem
import okio.Path.Companion.toOkioPath

class ImportedTaskStore(
    private val directory: File,
) {
    private val maxPendingBytes = 96L * 1024 * 1024
    private val file = directory.resolve("imported-tasks.json")

    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    fun migrateFrom(legacyDirectory: File) {
        val legacyFile =
            legacyDirectory.resolve("imported-tasks.json")

        if (!legacyFile.isFile) return

        if (legacyFile.canonicalFile == file.canonicalFile) {
            return
        }

        val marker =
            directory.resolve("legacy-import-migrated")

        if (marker.exists()) return

        val legacy = ImportedTaskStore(legacyDirectory).load()
        require(legacy.pendingImport == null) { "Resolve pending import in the legacy store before migration" }
        val current = load()

        val merged = ImportedTaskState(
            tasks = TransferTaskMerger.merge(
                legacy.tasks,
                current.tasks,
            ),
            pendingImport = current.pendingImport,
            bindings = (current.bindings + legacy.bindings)
                .distinctBy {
                    Triple(
                        it.deviceId,
                        it.originId,
                        it.originDateAdded,
                    )
                },
        )

        save(merged)

        // Preserve the original file as a recovery copy.
        marker.writeText("1")
    }

    fun load(): ImportedTaskState {
        if (!file.exists()) {
            return ImportedTaskState()
        }

        require(file.length() <= maxPendingBytes)

        return json.decodeFromString<ImportedTaskState>(file.readText()).also { validate(it) }
    }

    fun validate(state: ImportedTaskState) {
        require(json.encodeToString(state.copy(pendingImport = null)).encodeToByteArray().size <= HistoryCodec.MAX_BYTES)
        state.pendingImport?.let { pending ->
            HistoryCodec.encode(pending.history)
            DownloadTransferCodec.encode(DownloadTransferSnapshot(tasks = pending.tasks))
        }
    }

    fun save(state: ImportedTaskState) {
        require(directory.isDirectory || directory.mkdirs())
        validate(state)
        val text = json.encodeToString(state)
        require(text.encodeToByteArray().size <= maxPendingBytes)
        val temporary = File.createTempFile("imported-tasks-", ".tmp", directory)
        try {
            java.io.FileOutputStream(temporary).use { it.write(text.encodeToByteArray()); it.fd.sync() }
            FileSystem.SYSTEM.atomicMove(temporary.toOkioPath(),file.toOkioPath())
        } finally { temporary.delete() }
    }
}
