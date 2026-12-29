package ir.amirab.downloader.history

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFalse
import java.nio.file.Files

class ImportedTaskStoreTest {

    private fun task(
        device: String = "android",
        updatedAt: Long = 100,
        status: String = "Added",
    ) = TransferableDownload(
        origin = HistoryRecord(
            deviceId = device,
            deviceName = device,
            localId = 1L,
            name = "archive.zip",
            url = "https://example.com/archive.zip",
            contentLength = 4096L,
            dateAdded = 10L,
            status = status,
            updatedAt = updatedAt,
        ),
        downloadUrl =
            "https://example.com/archive.zip?id=123",
        type = TransferDownloadType.HTTP,
    )

    @Test
    fun repeatedImportKeepsOneTask() {
        val item = task()

        val merged = TransferTaskMerger.merge(
            listOf(item),
            listOf(item),
        )

        assertEquals(1, merged.size)
    }

    @Test
    fun differentDevicesKeepIndependentTasks() {
        val merged = TransferTaskMerger.merge(
            listOf(task("android")),
            listOf(task("desktop")),
        )

        assertEquals(2, merged.size)
    }

    @Test
    fun latestTaskStatusIsPreserved() {
        val merged = TransferTaskMerger.merge(
            listOf(task()),
            listOf(
                task(
                    updatedAt = 200,
                    status = "Completed",
                )
            ),
        )

        assertEquals(
            "Completed",
            merged.single().origin.status,
        )
    }

    @Test
    fun taskMergeIsOrderIndependent() {
        val a = listOf(task(status = "Added"))
        val b = listOf(task(status = "Paused"))

        assertEquals(
            TransferTaskMerger.merge(a, b),
            TransferTaskMerger.merge(b, a),
        )
    }

    @Test
    fun bindingMatchesOnlyOriginalTask() {
        val binding = LocalTaskBinding(
            deviceId = "android",
            originId = 1L,
            originDateAdded = 10L,
            localDownloadId = 50L,
            localDateAdded = 200L,
        )

        assertTrue(binding.matches(task()))
        assertFalse(binding.matches(task("desktop")))
    }

    @Test
    fun tasksAndBindingsSurviveRestart() {
        val directory = Files.createTempDirectory(
            "abdm-sync-test"
        ).toFile()

        try {
            val binding = LocalTaskBinding(
                deviceId = "android",
                originId = 1L,
                originDateAdded = 10L,
                localDownloadId = 50L,
                localDateAdded = 200L,
            )

            val state = ImportedTaskState(
                tasks = listOf(task()),
                bindings = listOf(binding),
            )

            ImportedTaskStore(directory).save(state)

            assertEquals(
                state,
                ImportedTaskStore(directory).load(),
            )
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun emptyStoreReturnsEmptyState() {
        val directory = Files.createTempDirectory(
            "abdm-sync-empty"
        ).toFile()

        try {
            assertEquals(
                ImportedTaskState(),
                ImportedTaskStore(directory).load(),
            )
        } finally {
            directory.deleteRecursively()
        }
    }
}