package ir.amirab.downloader.downloaditem.http

import ir.amirab.downloader.part.RangedPart
import java.io.*
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.UUID

/** Write-ahead record for the file/parts/item commit. Paths are matched against the
 * current job, never trusted as instructions to move arbitrary files. Recovery never
 * deletes a destination file: owned incomplete bytes are quarantined on rollback. */
internal class PortableImportJournal(private val marker: File) {
    data class Entry(val target: String, val size: Long, val tag: String, val originalSize: Long,
        val originalTag: String?, val originalPortable: Boolean, val parts: List<RangedPart>, val digest: ByteArray, val fileKey: String?)
    fun exists() = marker.exists()
    private fun syncDir(dir: File) { runCatching { FileChannel.open(dir.toPath(), StandardOpenOption.READ).use { it.force(true) } } }
    fun prepare(target: File, staged: File, size: Long, tag: String, originalSize: Long, originalTag: String?, originalPortable: Boolean, parts: List<RangedPart>, check: () -> Unit): Entry {
        require(!exists()); val entry = Entry(target.absolutePath,size,tag,originalSize,originalTag,originalPortable,parts.map { it.copy() },digest(staged, size, parts,check),fileKey(staged))
        val parent = requireNotNull(marker.parentFile); require(parent.isDirectory || parent.mkdirs())
        val tmp = File.createTempFile("portable-journal-", ".tmp", parent)
        try {
            DataOutputStream(tmp.outputStream().buffered()).use { out ->
                out.writeUTF("ABDM-IMPORT-1"); out.writeUTF(entry.target); out.writeLong(size); out.writeUTF(tag)
                out.writeLong(originalSize); out.writeBoolean(originalTag != null); originalTag?.let(out::writeUTF); out.writeBoolean(originalPortable)
                out.writeInt(parts.size); parts.forEach { out.writeLong(it.from); out.writeLong(requireNotNull(it.to)); out.writeLong(it.current) }; out.write(entry.digest); out.writeBoolean(entry.fileKey != null); entry.fileKey?.let(out::writeUTF)
            }
            RandomAccessFile(tmp,"rw").use { it.fd.sync() }; Files.move(tmp.toPath(),marker.toPath(),StandardCopyOption.ATOMIC_MOVE); syncDir(parent)
        } finally { tmp.delete() }
        return entry
    }
    fun load(target: File): Entry {
        require(marker.length() in 1..256*1024)
        return DataInputStream(marker.inputStream().buffered()).use { input ->
            require(input.readUTF() == "ABDM-IMPORT-1"); val path = input.readUTF(); require(path == target.absolutePath) { "Portable recovery destination changed" }
            val size = input.readLong(); val tag = input.readUTF(); val oldSize = input.readLong(); val oldTag = if(input.readBoolean()) input.readUTF() else null; val oldPortable = input.readBoolean()
            val count = input.readInt(); require(count in 1..4096)
            val parts = List(count) { RangedPart(input.readLong(), input.readLong(), input.readLong()) }; validate(size,parts)
            val hash = ByteArray(32).also(input::readFully); val key = if(input.readBoolean()) input.readUTF() else null; require(input.read() == -1)
            Entry(path,size,tag,oldSize,oldTag,oldPortable,parts,hash,key)
        }
    }
    private fun fileKey(file: File): String? = runCatching { Files.readAttributes(file.toPath(), java.nio.file.attribute.BasicFileAttributes::class.java, java.nio.file.LinkOption.NOFOLLOW_LINKS).fileKey()?.toString() }.getOrNull()
    fun matches(entry: Entry, file: File, check: () -> Unit): Boolean = file.isFile && !Files.isSymbolicLink(file.toPath()) && file.length() == entry.size && MessageDigest.isEqual(entry.digest,digest(file,entry.size,entry.parts,check))
    fun quarantine(entry: Entry, target: File, check: () -> Unit) {
        if(!target.exists()) return
        require(entry.target == target.absolutePath && entry.fileKey != null && entry.fileKey == fileKey(target) && matches(entry,target,check)) { "Unexpected destination; recovery stopped without modifying the file" }
        val safe = File(target.parentFile,".abdm-recovered-${UUID.randomUUID()}.part")
        Files.move(target.toPath(),safe.toPath(),StandardCopyOption.ATOMIC_MOVE); syncDir(target.parentFile)
    }
    fun clear() { if(marker.exists()) kotlin.check(marker.delete()); marker.parentFile?.let(::syncDir) }
    private fun validate(size: Long, parts: List<RangedPart>) {
        require(size > 0 && parts.size in 1..4096); var next = 0L
        for(p in parts) { val end = requireNotNull(p.to); require(p.from == next && end in next until size && p.current in next..end+1); next = end+1 }
        require(next == size)
    }
    private fun digest(file: File,size: Long,parts: List<RangedPart>,check: () -> Unit): ByteArray {
        validate(size,parts); require(file.length() == size)
        val hash = MessageDigest.getInstance("SHA-256"); val buffer = ByteArray(256*1024)
        RandomAccessFile(file,"r").use { src -> for(p in parts) { src.seek(p.from); var left = p.current-p.from; while(left > 0) { check(); val n = minOf(left,buffer.size.toLong()).toInt(); src.readFully(buffer,0,n); hash.update(buffer,0,n); left -= n } } }
        return hash.digest()
    }
}
