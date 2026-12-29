package ir.amirab.downloader.history

import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Private encrypted staging, bound to the selected local job and pairing secret.
 * No raw pairing code or source URL is saved. The caller must serialize UI operations. */
class PortableTransferStaging(private val directory: File) {
    data class FilesForJob(val archive: File, val checkpoint: File) {
        fun discard() { if (archive.exists()) check(archive.delete()); if (checkpoint.exists()) check(checkpoint.delete()) }
    }
    fun forJob(code: String, id: Long, dateAdded: Long, sending: Boolean): FilesForJob {
        require(id >= 0 && dateAdded >= 0)
        require(directory.isDirectory || directory.mkdirs())
        val name = "${if(sending) "send" else "receive"}-$id-$dateAdded-${PortableLanTransfer.archiveId(code)}"
        fun file(suffix: String): File = directory.resolve(name + suffix).also { require(it.canonicalFile == directory.canonicalFile.resolve(it.name) && !Files.isSymbolicLink(it.toPath())) }
        return FilesForJob(file(".enc"),file(".checkpoint"))
    }
    fun newExport(target: File): File {
        require(target.parentFile == directory && !target.exists()); return File.createTempFile("export-", ".tmp", directory)
    }
    fun publishExport(temporary: File, target: File) {
        require(temporary.parentFile == directory && target.parentFile == directory && !target.exists() && temporary.length() > 0)
        RandomAccessFile(temporary,"rw").use { it.fd.sync() }
        Files.move(temporary.toPath(),target.toPath(),StandardCopyOption.ATOMIC_MOVE)
    }
    /** Explicit local cleanup only; never traverses or deletes download destinations. */
    fun discardAll() {
        if(!directory.isDirectory) return
        val allowed = Regex("(?:send|receive)-[0-9]+-[0-9]+-[A-Za-z0-9_-]{43}\\.(?:enc|checkpoint)|(?:export|checkpoint)-[0-9]+\\.tmp")
        for(file in directory.listFiles().orEmpty()) if(allowed.matches(file.name) && file.isFile && !Files.isSymbolicLink(file.toPath())) check(file.delete())
    }
}
