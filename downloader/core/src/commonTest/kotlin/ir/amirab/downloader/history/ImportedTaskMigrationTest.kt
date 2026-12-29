package ir.amirab.downloader.history

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFails

class ImportedTaskMigrationTest {

    private fun task(id: Long) =
        TransferableDownload(
            origin = HistoryRecord(
                deviceId = "android",
                deviceName = "Phone",
                localId = id,
                name = "file-$id.zip",
                url = "https://example.com/file-$id.zip",
                contentLength = 100L,
                dateAdded = 10L,
                status = "Added",
                updatedAt = 100L,
            ),
            downloadUrl =
                "https://example.com/file-$id.zip",
            type = TransferDownloadType.HTTP,
        )

    private fun binding(
        origin: Long,
        local: Long,
    ) = LocalTaskBinding(
        deviceId = "android",
        originId = origin,
        originDateAdded = 10L,
        localDownloadId = local,
        localDateAdded = 20L,
    )

    private fun withStores(
        block: (File, File) -> Unit,
    ) {
        val root = Files.createTempDirectory(
            "abdm-migration-test"
        ).toFile()

        try {
            block(
                root.resolve("legacy"),
                root.resolve("current"),
            )
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun legacyTasksArePreserved() =
        withStores { legacy, current ->
            ImportedTaskStore(legacy).save(
                ImportedTaskState(
                    tasks = listOf(task(1L)),
                )
            )

            val store = ImportedTaskStore(current)
            store.migrateFrom(legacy)

            assertEquals(
                listOf(task(1L)),
                store.load().tasks,
            )

            assertTrue(
                legacy.resolve(
                    "imported-tasks.json"
                ).exists()
            )
        }

    @Test
    fun bothStoresAreMerged() =
        withStores { legacy, current ->
            ImportedTaskStore(legacy).save(
                ImportedTaskState(
                    tasks = listOf(task(1L)),
                )
            )

            val store = ImportedTaskStore(current)

            store.save(
                ImportedTaskState(
                    tasks = listOf(task(2L)),
                )
            )

            store.migrateFrom(legacy)

            assertEquals(
                listOf(task(1L), task(2L)),
                store.load().tasks,
            )
        }

    @Test
    fun repeatedMigrationDoesNotDuplicateTasks() =
        withStores { legacy, current ->
            ImportedTaskStore(legacy).save(
                ImportedTaskState(
                    tasks = listOf(task(1L)),
                )
            )

            val store = ImportedTaskStore(current)

            repeat(3) {
                store.migrateFrom(legacy)
            }

            assertEquals(1, store.load().tasks.size)
        }

    @Test
    fun currentBindingTakesPrecedence() =
        withStores { legacy, current ->
            ImportedTaskStore(legacy).save(
                ImportedTaskState(
                    tasks = listOf(task(1L)),
                    bindings = listOf(binding(1L, 10L)),
                )
            )

            val store = ImportedTaskStore(current)

            store.save(
                ImportedTaskState(
                    tasks = listOf(task(1L)),
                    bindings = listOf(binding(1L, 20L)),
                )
            )

            store.migrateFrom(legacy)

            assertEquals(
                listOf(binding(1L, 20L)),
                store.load().bindings,
            )
        }

    @Test
    fun missingLegacyStoreIsHarmless() =
        withStores { legacy, current ->
            val store = ImportedTaskStore(current)

            store.migrateFrom(legacy)

            assertEquals(
                ImportedTaskState(),
                store.load(),
            )
        }

    @Test
    fun invalidLegacyDataDoesNotOverwriteCurrent() =
        withStores { legacy, current ->
            legacy.mkdirs()

            legacy.resolve("imported-tasks.json")
                .writeText("invalid json")

            val store = ImportedTaskStore(current)

            val original = ImportedTaskState(
                tasks = listOf(task(2L)),
            )

            store.save(original)

            assertFails {
                store.migrateFrom(legacy)
            }

            assertEquals(original, store.load())
        }
}