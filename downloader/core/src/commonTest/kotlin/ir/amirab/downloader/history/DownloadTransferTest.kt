package ir.amirab.downloader.history

import ir.amirab.downloader.downloaditem.DownloadStatus
import ir.amirab.downloader.downloaditem.http.HttpDownloadItem
import ir.amirab.downloader.downloaditem.hls.HLSDownloadItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DownloadTransferTest {

    private fun source(
        status: DownloadStatus = DownloadStatus.Added,
    ) = HttpDownloadItem(
        id = 42L,
        folder = "/source/device",
        name = "archive.zip",
        link = "https://example.com/file?id=123",
        contentLength = 4096L,
        dateAdded = 100L,
        status = status,
    )

    private fun task(
        status: DownloadStatus = DownloadStatus.Added,
    ) = DownloadTransferMapper.fromDownload(
        source(status),
        "android",
        "Android",
        200L,
    )

    @Test
    fun pendingDownloadCanBeCreatedOnDesktop() {
        val item = TransferredDownloadFactory.create(
            task(),
            "/destination",
        )

        assertEquals(DownloadStatus.Added, item.status)
        assertEquals("/destination", item.folder)
        assertEquals(0L, item.id)
        assertNull(item.startTime)
        assertNull(item.completeTime)
    }

    @Test
    fun completedDownloadBecomesNewDownload() {
        val item = TransferredDownloadFactory.create(
            task(DownloadStatus.Completed),
            "/destination",
        )

        assertEquals(DownloadStatus.Added, item.status)
        assertEquals(-1L, item.contentLength)
        assertEquals(0L, item.dateAdded)
        assertNull(item.completeTime)
    }

    @Test
    fun pausedDownloadStartsWithoutOldProgress() {
        val item = TransferredDownloadFactory.create(
            task(DownloadStatus.Paused),
            "/destination",
        )

        assertEquals(DownloadStatus.Added, item.status)
        assertNull(item.startTime)
        assertNull(item.completeTime)
    }

    @Test
    fun originalQueryIsPreserved() {
        val task = task()

        assertEquals(
            "https://example.com/file?id=123",
            task.downloadUrl,
        )

        assertEquals(
            "https://example.com/file",
            task.origin.url,
        )
    }

    @Test
    fun transferJsonRoundTrip() {
        val snapshot = DownloadTransferSnapshot(
            tasks = listOf(task())
        )

        assertEquals(
            snapshot,
            DownloadTransferCodec.decode(
                DownloadTransferCodec.encode(snapshot)
            ),
        )
    }

    @Test
    fun sourceFolderIsNotExported() {
        val encoded = DownloadTransferCodec.encode(
            DownloadTransferSnapshot(
                tasks = listOf(task())
            )
        )

        assertFalse(encoded.contains("/source/device"))
    }

    @Test
    fun credentialsAreNotExported() {
        val item = source().copy(
            headers = mapOf(
                "Authorization" to "secret-token"
            ),
            username = "private-user",
            password = "private-password",
        )

        val task = DownloadTransferMapper.fromDownload(
            item, "android", "Android", 200L
        )

        assertTrue(task.requiresCredentials)

        val encoded = DownloadTransferCodec.encode(
            DownloadTransferSnapshot(tasks = listOf(task))
        )

        assertFalse(encoded.contains("secret-token"))
        assertFalse(encoded.contains("private-user"))
        assertFalse(encoded.contains("private-password"))

        assertFails {
            TransferredDownloadFactory.create(
                task, "/destination"
            )
        }
    }

    @Test
    fun hlsTypeIsPreserved() {
        val task = task().copy(
            type = TransferDownloadType.HLS
        )

        val item = TransferredDownloadFactory.create(
            task, "/destination"
        )

        assertTrue(item is HLSDownloadItem)
        assertEquals(DownloadStatus.Added, item.status)
    }

    @Test
    fun unsafeFilenameIsRejected() {
        assertFails {
            TransferredDownloadFactory.create(
                task(),
                "/destination",
                "../outside.zip",
            )
        }
    }

    @Test
    fun unsupportedUrlIsRejected() {
        assertFails {
            TransferredDownloadFactory.create(
                task().copy(
                    downloadUrl = "file:///private.txt"
                ),
                "/destination",
            )
        }
    }

    @Test
    fun embeddedCredentialsAreRejected() {
        assertFails {
            DownloadTransferMapper.validateUrl(
                "https://user:password@example.com/file"
            )
        }
    }

    @Test
    fun invalidTransferVersionIsRejected() {
        assertFails {
            DownloadTransferCodec.decode(
                """{"schemaVersion":99,"tasks":[]}"""
            )
        }
    }
}