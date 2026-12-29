// Standalone network harness ONLY. The real kotlinx.serialization JSON codec is
// deliberately not replaced in production. This tests framing/auth/delta, not JSON.
package ir.amirab.downloader.history
import java.io.*
import java.util.Base64
class SyncBundle(val historyJson: String = "", val tasksJson: String = "")
object SyncBundleCodec {
    const val MAX_BYTES = 64*1024*1024
    fun encode(bundle: SyncBundle): String = bundle.historyJson + "\n" + bundle.tasksJson
    fun decode(text: String): SyncBundle = SyncBundle(text.substringBefore('\n'),text.substringAfter('\n'))
}
object HistoryCodec {
    const val MAX_RECORDS = 100_000
    const val MAX_BYTES = 32*1024*1024
    fun encode(snapshot: HistorySnapshot): String {
        val buffer = ByteArrayOutputStream(); DataOutputStream(buffer).use { out ->
            out.writeInt(snapshot.records.size)
            fun optionalLong(n: Long?) { out.writeBoolean(n != null); if(n != null) out.writeLong(n) }
            fun optionalText(s: String?) { out.writeBoolean(s != null); if(s != null) out.writeUTF(s) }
            for(r in snapshot.records) {
                out.writeUTF(r.deviceId); out.writeUTF(r.deviceName); out.writeLong(r.localId); out.writeUTF(r.name); out.writeUTF(r.url); out.writeLong(r.contentLength); out.writeLong(r.dateAdded); optionalLong(r.startTime); optionalLong(r.completeTime); out.writeUTF(r.status); out.writeLong(r.updatedAt); optionalText(r.urlFingerprint); optionalText(r.sanitizedUrlFingerprint)
            }
        }; return Base64.getEncoder().encodeToString(buffer.toByteArray())
    }
    fun decode(text: String): HistorySnapshot = DataInputStream(ByteArrayInputStream(Base64.getDecoder().decode(text))).use { input ->
        val count = input.readInt(); require(count in 0..MAX_RECORDS)
        fun optionalLong() = if(input.readBoolean()) input.readLong() else null
        fun optionalText() = if(input.readBoolean()) input.readUTF() else null
        HistorySnapshot(records = List(count) { HistoryRecord(input.readUTF(),input.readUTF(),input.readLong(),input.readUTF(),input.readUTF(),input.readLong(),input.readLong(),optionalLong(),optionalLong(),input.readUTF(),input.readLong(),optionalText(),optionalText()) })
    }
}
