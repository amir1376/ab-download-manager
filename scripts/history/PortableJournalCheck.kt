package ir.amirab.downloader.downloaditem.http
import ir.amirab.downloader.part.RangedPart
import java.io.File
import java.nio.file.Files
fun main() {
    val dir = Files.createTempDirectory("abdm-journal-check").toFile()
    try {
        val journal = PortableImportJournal(File(dir,"transaction")); val staging = File(dir,"stage"); val target = File(dir,"target")
        staging.writeBytes(ByteArray(100) { it.toByte() }); val parts = listOf(RangedPart(0,49,10),RangedPart(50,99,70))
        val entry = journal.prepare(target,staging,100,"\"etag\"",-1,null,false,parts) {}
        check(journal.exists() && journal.load(target).parts == parts)
        check(runCatching { journal.load(File(dir,"other")) }.isFailure)
        Files.move(staging.toPath(),target.toPath()); check(journal.matches(entry,target) {})
        val bytes = target.readBytes(); bytes[0] = 77; target.writeBytes(bytes)
        check(runCatching { journal.quarantine(entry,target) {} }.isFailure && target.exists())
        bytes[0] = 0; target.writeBytes(bytes); journal.quarantine(entry,target) {}; check(!target.exists() && dir.listFiles()!!.any { it.name.startsWith(".abdm-recovered-") && it.readBytes().contentEquals(bytes) })
        journal.clear(); check(!journal.exists()); println("PASS: durable journal, exact destination binding, tampered file preserved, rollback quarantines owned bytes")
    } finally { dir.deleteRecursively() }
}
