package ir.amirab.downloader.history

import kotlin.test.Test

class RemoteDownloadProjectionTest {
    @Test fun integratedListIdentityAndBinding() { runRemoteDownloadProjectionChecks() }
}

fun runRemoteDownloadProjectionChecks() {
    fun record(device: String, id: Long = 1, date: Long = 100, status: String = "Paused", updated: Long = 200) =
        HistoryRecord(device, device, id, "sample.zip", "https://example.com/file", 4096, date,
            status = status, updatedAt = updated)
    fun task(r: HistoryRecord) = TransferableDownload(r, "https://example.com/file?private=token", TransferDownloadType.HTTP)
    val a = record("phone")
    val b = record("desktop")
    val own = record("this-device")
    val updated = a.copy(status = "Completed", updatedAt = 300)
    fun rows(history: List<HistoryRecord>, tasks: List<TransferableDownload> = emptyList(),
             bindings: List<LocalTaskBinding> = emptyList(), local: Set<Pair<Long, Long>> = emptySet()) =
        RemoteDownloadProjection.build("this-device", history, ImportedTaskState(tasks, bindings), local)

    check(rows(listOf(own)).isEmpty()) // never re-import this device's own history
    check(rows(listOf(a)).single().task == null) // history-only is not an executable task
    check(rows(emptyList(), listOf(task(a))).single().record == a) // tasks-only import
    check(rows(listOf(a), listOf(task(a))).size == 1) // history + task is one row
    val combined = rows(listOf(a, updated, updated), listOf(task(a))).single()
    check(combined.record.isCompleted && combined.task != null) // merged status and capability
    check(rows(listOf(a, b)).size == 2) // same filename and URL on distinct devices are distinct identities
    check(rows(listOf(a, a.copy(dateAdded = 101))).size == 2) // reused source ID is a distinct identity
    check(rows(listOf(own), listOf(task(own))).isEmpty()) // round-trip of own task is excluded
    val binding = LocalTaskBinding(a.deviceId, a.localId, a.dateAdded, 8, 900)
    check(rows(listOf(a), listOf(task(a)), listOf(binding), setOf(8L to 900L)).isEmpty()) // local replaces remote
    check(rows(listOf(a), listOf(task(a)), listOf(binding), setOf(8L to 901L)).size == 1) // stale/reused local ID does not hide
    check(rows(listOf(a), listOf(task(a)), listOf(binding)).size == 1) // local deletion restores remote record
    check(rows(listOf(a,b), listOf(task(a),task(b)), listOf(binding), setOf(8L to 900L)).single().record == b)
    println("PASS: 12 remote download projection checks")
}
