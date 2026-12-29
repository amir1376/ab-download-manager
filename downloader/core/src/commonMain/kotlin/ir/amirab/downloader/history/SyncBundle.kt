package ir.amirab.downloader.history

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class SyncBundle(
    val protocolVersion: Int = 1,
    val historyJson: String,
    val tasksJson: String,
) {
    override fun toString(): String =
        "SyncBundle(version=$protocolVersion)"
}

object SyncBundleCodec {
    const val MAX_BYTES = 64 * 1024 * 1024

    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    fun create(
        historyJson: String,
        tasksJson: String,
    ): SyncBundle {
        return validate(
            SyncBundle(
                historyJson = historyJson,
                tasksJson = tasksJson,
            )
        )
    }

    fun encode(bundle: SyncBundle): String {
        val text = json.encodeToString(validate(bundle))

        require(text.encodeToByteArray().size <= MAX_BYTES)

        return text
    }

    fun decode(text: String): SyncBundle {
        require(text.encodeToByteArray().size <= MAX_BYTES)

        return validate(
            json.decodeFromString<SyncBundle>(text)
        )
    }

    fun validate(bundle: SyncBundle): SyncBundle {
        require(bundle.protocolVersion == 1) {
            "Unsupported sync protocol"
        }

        val history = HistoryCodec.decode(bundle.historyJson)
        val tasks = DownloadTransferCodec.decode(bundle.tasksJson)

        return bundle.copy(
            historyJson = HistoryCodec.encode(history),
            tasksJson = DownloadTransferCodec.encode(tasks),
        )
    }
}