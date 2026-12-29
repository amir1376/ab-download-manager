import ir.amirab.downloader.history.*
import java.io.File
import java.nio.file.Files
fun main() {
    val dir = Files.createTempDirectory("abdm-forget").toFile()
    try {
        val file = File(dir,"forgotten.txt"); val a = HistoryRecord("peer","Device",1,"private.zip","https://private.test",1,2,status="Completed",updatedAt=3)
        val store = ForgottenHistory(file); check(!store.contains(a)); store.forget(a)
        check(ForgottenHistory(file).contains(a.copy(name="changed.zip",updatedAt=10))); check(!store.contains(a.copy(deviceId="other"))); check(!file.readText().contains("private"))
        println("PASS: persistent local tombstone suppresses reimport, origin isolation, no filename or URL saved")
    } finally { dir.deleteRecursively() }
}
