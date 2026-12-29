package ir.amirab.downloader.history

import java.io.*
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Base64

/** History-only, authenticated, incremental exchange. The inventory describes
 * exact record versions currently on disk, not a cursor that can advance before
 * durable import. A lost ACK is harmless: the next inventory repairs the gap. */
internal object TrustedHistoryDelta {
    private const val INVENTORY = 1
    private const val PAGE = 2
    private const val END = 3
    private const val ACK = 4
    private const val MAX_PAGE = 1024 * 1024
    private const val MAX_TOTAL = 64L * 1024 * 1024
    private const val MAX_PACKET = 4 * 1024 * 1024
    private val base64 = Base64.getUrlEncoder().withoutPadding()

    /** Canonical explicit field encoding, independent of JSON property order. */
    fun version(record: HistoryRecord): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        val sink = object : OutputStream() {
            override fun write(b: Int) = digest.update(b.toByte())
            override fun write(b: ByteArray, off: Int, len: Int) = digest.update(b,off,len)
        }
        DataOutputStream(sink).use { out ->
            fun text(value: String?) { if(value == null) out.writeInt(-1) else { val bytes = value.encodeToByteArray(); out.writeInt(bytes.size); out.write(bytes) } }
            fun optional(value: Long?) { out.writeBoolean(value != null); if(value != null) out.writeLong(value) }
            text("ABDM-HISTORY-VERSION-1"); text(record.deviceId); text(record.deviceName); out.writeLong(record.localId); text(record.name); text(record.url)
            out.writeLong(record.contentLength); out.writeLong(record.dateAdded); optional(record.startTime); optional(record.completeTime); text(record.status); out.writeLong(record.updatedAt)
            text(record.urlFingerprint); text(record.sanitizedUrlFingerprint)
        }
        return digest.digest()
    }
    fun missing(local: List<HistoryRecord>, known: Set<String>): List<HistoryRecord> = local.filter { base64.encodeToString(version(it)) !in known }
    private fun inventory(records: List<HistoryRecord>): ByteArray {
        require(records.size <= HistoryCodec.MAX_RECORDS)
        val bytes = ByteBuffer.allocate(4+32*records.size).putInt(records.size)
        records.forEach { bytes.put(version(it)) }; return bytes.array()
    }
    private fun parseInventory(bytes: ByteArray): Set<String> {
        require(bytes.size >= 4); val input = ByteBuffer.wrap(bytes); val count = input.int
        require(count in 0..HistoryCodec.MAX_RECORDS && bytes.size == 4+32*count)
        val result = HashSet<String>(count); repeat(count) { result.add(base64.encodeToString(ByteArray(32).also(input::get))) }; return result
    }
    private class Channel(val input: DataInputStream, val output: DataOutputStream, val incoming: ByteArray, val outgoing: ByteArray) {
        private var sendSequence = 0
        private var receiveSequence = 0
        fun send(kind: Int, payload: ByteArray = ByteArray(0)) {
            require(payload.size <= MAX_PACKET-64)
            val bytes = ByteBuffer.allocate(payload.size+5).put(kind.toByte()).putInt(sendSequence++).put(payload).array()
            LanSyncProtocol.writePacket(output,SyncCrypto.encrypt(bytes,outgoing))
        }
        fun read(): Pair<Int,ByteArray> {
            val bytes = SyncCrypto.decrypt(LanSyncProtocol.readPacket(input,MAX_PACKET),incoming)
            require(bytes.size >= 5); val data = ByteBuffer.wrap(bytes); val kind = data.get().toInt(); require(data.int == receiveSequence++)
            return kind to ByteArray(data.remaining()).also(data::get)
        }
        fun expect(kind: Int): ByteArray { val (actual,body) = read(); require(actual == kind); return body }
        fun expectEmpty(kind: Int) { require(expect(kind).isEmpty()) }
    }
    private fun sendPages(channel: Channel, records: List<HistoryRecord>) {
        var total = 0L
        fun page(batch: List<HistoryRecord>) {
            val bytes = HistoryCodec.encode(HistorySnapshot(records = batch)).encodeToByteArray()
            if(bytes.size > MAX_PAGE && batch.size > 1) { val middle = batch.size/2; page(batch.subList(0,middle)); page(batch.subList(middle,batch.size)); return }
            require(bytes.size <= MAX_PAGE); total += bytes.size; require(total <= MAX_TOTAL); channel.send(PAGE,bytes)
        }
        records.chunked(128).forEach(::page); channel.send(END)
    }
    private suspend fun receivePages(channel: Channel, import: suspend (HistorySnapshot) -> Unit) {
        val records = mutableListOf<HistoryRecord>(); val identities = mutableSetOf<Triple<String,Long,Long>>(); var total = 0L; var pages = 0
        while(true) {
            val (kind,bytes) = channel.read()
            if(kind == END) { require(bytes.isEmpty()); break }
            require(kind == PAGE && bytes.size in 1..MAX_PAGE && ++pages <= HistoryCodec.MAX_RECORDS)
            total += bytes.size; require(total <= MAX_TOTAL)
            val batch = HistoryCodec.decode(bytes.decodeToString(throwOnInvalidSequence = true)).records
            require(batch.isNotEmpty() && batch.size <= HistoryCodec.MAX_RECORDS-records.size)
            for(record in batch) { require(identities.add(record.key)); records.add(record) }
        }
        // Import all pages atomically via the existing history service. Never ack on failure.
        if(records.isNotEmpty()) import(HistorySnapshot(records = records))
        channel.send(ACK)
    }
    suspend fun exchange(client: Boolean, input: DataInputStream, output: DataOutputStream, incoming: ByteArray, outgoing: ByteArray,
        local: HistorySnapshot, import: suspend (HistorySnapshot) -> Unit) {
        val channel = Channel(input,output,incoming,outgoing)
        val known: Set<String>
        if(client) { channel.send(INVENTORY,inventory(local.records)); known = parseInventory(channel.expect(INVENTORY)) }
        else { known = parseInventory(channel.expect(INVENTORY)); channel.send(INVENTORY,inventory(local.records)) }
        val delta = missing(local.records,known)
        if(client) { sendPages(channel,delta); channel.expectEmpty(ACK); receivePages(channel,import) }
        else { receivePages(channel,import); sendPages(channel,delta); channel.expectEmpty(ACK) }
    }
}
