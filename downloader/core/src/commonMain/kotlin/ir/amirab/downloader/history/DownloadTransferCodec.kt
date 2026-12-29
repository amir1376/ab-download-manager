package ir.amirab.downloader.history

import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

object DownloadTransferCodec {

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(snapshot: DownloadTransferSnapshot): String {
        val clean = validate(snapshot)

        return json.encodeToString(clean).also {
            require(
                it.encodeToByteArray().size <= HistoryCodec.MAX_BYTES
            )
        }
    }

    fun decode(text: String): DownloadTransferSnapshot {
        require(
            text.encodeToByteArray().size <= HistoryCodec.MAX_BYTES
        )

        return validate(
            json.decodeFromString<DownloadTransferSnapshot>(text)
        )
    }

    private fun validate(
        snapshot: DownloadTransferSnapshot
    ): DownloadTransferSnapshot {
        require(snapshot.schemaVersion == 1)
        require(snapshot.tasks.size <= HistoryCodec.MAX_RECORDS)

        val origins = HistoryCodec.decode(
            HistoryCodec.encode(
                HistorySnapshot(
                    records = snapshot.tasks.map { it.origin }
                )
            )
        ).records

        return snapshot.copy(
            tasks = snapshot.tasks.mapIndexed { index, task ->
                val url =
                    DownloadTransferMapper.validateUrl(task.downloadUrl)

                task.copy(
                    origin = origins[index].copy(
                        url = HistoryRecordMapper.safeUrl(url),
                        urlFingerprint = HistoryRecordMapper.fingerprint(url)
                    ),
                    downloadUrl = url,
                )
            }
        )
    }
}