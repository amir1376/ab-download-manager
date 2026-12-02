package com.abdownloadmanager.shared.util

import okio.Path
import java.io.File

/**
 * this is used to boot when file permission are granted!
 */
class DownloadFoldersRegistry {
    private val foldersToCreate = mutableListOf<File>()
    private var booted = false

    fun boot() {
//        println("folder registery is $this")
        val snapshot = synchronized(this) {
            booted = true
            foldersToCreate.toList()
        }
        snapshot.forEach {
            it.mkdirs()
        }
    }

    override fun toString(): String {
        val snapshot = synchronized(this) {
            foldersToCreate.toList()
        }
        return snapshot.map {
            it.absolutePath
        }.joinToString("\n").let {
            "DownloadFoldersRegistry(\nlist=$it\n)"
        }
    }
    fun registerAndGet(folder: Path): File {
        val file = folder.toFile()
        val shouldCreateNow = synchronized(this) {
            foldersToCreate.add(file)
            booted
        }
        if (shouldCreateNow) {
            file.mkdirs()
        }
        return file
    }
}
