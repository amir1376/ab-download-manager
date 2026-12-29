package ir.amirab.downloader.history

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HistorySyncTest {

    private fun record(
        device: String = "desktop",
        status: String = "Completed",
        updatedAt: Long = 100,
    ) = HistoryRecord(
        deviceId = device,
        deviceName = device,
        localId = 1,
        name = "archive.zip",
        url = "https://example.com/archive.zip",
        contentLength = 1024,
        dateAdded = 10,
        status = status,
        updatedAt = updatedAt,
    )

    @Test
    fun sameLocalIdOnDifferentDevicesIsPreserved() {
        val merged = HistoryMerger.merge(
            listOf(record("desktop")),
            listOf(record("android")),
        )
        assertEquals(2, merged.size)
    }

    @Test
    fun repeatedImportDoesNotDuplicateRecords() {
        val records = listOf(record())
        assertEquals(
            records,
            HistoryMerger.merge(records, records),
        )
    }

    @Test
    fun completedRecordIsNotDowngraded() {
        val merged = HistoryMerger.merge(
            listOf(record()),
            listOf(record(status = "Paused", updatedAt = 200)),
        )
        assertTrue(merged.single().isCompleted)
    }

    @Test
    fun latestIncompleteRecordWins() {
        val merged = HistoryMerger.merge(
            listOf(record(status = "Added")),
            listOf(record(status = "Paused", updatedAt = 200)),
        )
        assertEquals("Paused", merged.single().status)
    }

    @Test
    fun mergeOrderDoesNotChangeResult() {
        val a = listOf(record(status = "Added"))
        val b = listOf(record(status = "Paused"))
        assertEquals(
            HistoryMerger.merge(a, b),
            HistoryMerger.merge(b, a),
        )
    }

    @Test
    fun jsonRoundTripPreservesCompletedHistory() {
        val snapshot = HistorySnapshot(
            records = listOf(record(), record("android")),
        )

        assertEquals(
            snapshot,
            HistoryCodec.decode(HistoryCodec.encode(snapshot)),
        )
    }

    @Test
    fun malformedJsonIsRejected() {
        assertFails {
            HistoryCodec.decode("invalid json")
        }
    }

    @Test
    fun unsupportedVersionIsRejected() {
        assertFails {
            HistoryCodec.decode(
                """{"schemaVersion":99,"records":[]}"""
            )
        }
    }

    @Test
    fun credentialsAndQueryAreRemoved() {
        val unsafe = record().copy(
            url = "https://user:secret@example.com/archive.zip?token=private"
        )

        val encoded = HistoryCodec.encode(
            HistorySnapshot(records = listOf(unsafe))
        )

        assertFalse(encoded.contains("secret"))
        assertFalse(encoded.contains("private"))
        assertFalse(encoded.contains("token="))
    }

    @Test
    fun sameUrlAndSizeIsDetected() {
        val matches = DuplicateMatcher.find(
            "archive.zip",
            "https://example.com/archive.zip",
            1024,
            listOf(record()),
        )

        assertEquals(
            DuplicateConfidence.SAME_URL_AND_SIZE,
            matches.single().confidence,
        )
    }

    @Test
    fun sameNameWithUnknownSizeIsNotEnough() {
        assertTrue(
            DuplicateMatcher.find(
                "archive.zip",
                "https://other.example/file",
                -1,
                listOf(record()),
            ).isEmpty()
        )
    }

    @Test
    fun sameNameAndSizeWithDifferentUrlIsDetected() {
        val matches = DuplicateMatcher.find(
            "archive.zip",
            "https://other.example/file",
            1024,
            listOf(record()),
        )

        assertEquals(
            DuplicateConfidence.SAME_NAME_AND_SIZE,
            matches.single().confidence,
        )
    }

    @Test
    fun differentKnownSizesAreNotMatched() {
        assertTrue(
            DuplicateMatcher.find(
                "archive.zip",
                "https://example.com/archive.zip",
                2048,
                listOf(record()),
            ).isEmpty()
        )
    }
}