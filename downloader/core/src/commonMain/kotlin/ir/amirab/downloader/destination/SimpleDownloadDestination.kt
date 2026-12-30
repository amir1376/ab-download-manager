package ir.amirab.downloader.destination

import ir.amirab.downloader.anntation.HeavyCall
import ir.amirab.downloader.part.DownloadPart
import ir.amirab.downloader.part.RangedPart
import ir.amirab.downloader.utils.EmptyFileCreator
import ir.amirab.util.tryAtomicMove
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.io.File

class SimpleDownloadDestination(
    file: File,
    val appendExtensionToIncompleteDownloads: Boolean,
    val downloadId: Long,
    private val emptyFileCreator: EmptyFileCreator,
    private val requestedConnectionCountProvider: () -> Int = { 1 },
) : DownloadDestination(
    outputFile = file,
) {
    // this is only used when appendExtensionToIncompleteDownloads is true
    val incompleteFile by lazy {
        IncompleteFileUtil.addIncompleteIndicator(outputFile, downloadId)
    }

    private val fileToWrite: File = if (appendExtensionToIncompleteDownloads) {
        incompleteFile
    } else {
        outputFile
    }

    private var _fileHandle: ABDMFileHandle? = null
    private val fileHandle: ABDMFileHandle
        get() {
            synchronized(this) {
                if (_fileHandle == null) {
                    return initFileHandle()
                }
            }
            return _fileHandle!!
        }

    private fun initFileHandle(): ABDMFileHandle {
        // let's open a file for writing to it!
        // it will be removed when all parts are cancelled so this method
        // maybe called multiple times
        val handle = FileSystem.SYSTEM.openReadWrite(fileToWrite.toOkioPath())
            .let(::ABDMFileHandle)
        _fileHandle = handle
        return handle
    }

    private fun removeFileHandle() {
        //close and release handle to unlock the file
        synchronized(this) {
            _fileHandle?.close()
            _fileHandle = null
        }
    }

    override fun onAllFilePartsRemoved() {
        super.onAllFilePartsRemoved()
//        println("release handle")
        removeFileHandle()
    }

    override fun onAllPartsCompleted(onProgressUpdate: (Int?) -> Unit) {
        if (appendExtensionToIncompleteDownloads) {
            // this function maybe called at some point that we may not even start download yet.
            // for example when the download has already completed, the DownloadJob will call this function! so we should do nothing.
            val incompleteFile = incompleteFile
            if (!incompleteFile.exists()) {
                return
            }
            val completeFile = outputFile
            // delete old file if exists to override with new one!
            if (completeFile.exists()) {
                completeFile.delete()
            }
            try {
                incompleteFile.tryAtomicMove(completeFile)
            } catch (e: Exception) {
                // prevent remove the part file if it can't be moved by us!
                throw IllegalStateException(
                    "failed to move .part file to the actual output file! ${e.localizedMessage}",
                    e
                )
            }
        }
        // clean up junk files called in the super class
        super.onAllPartsCompleted(onProgressUpdate)
    }

    var outputSize: Long = -1
    override fun getWriterFor(
        part: DownloadPart,
    ): DestWriter {
        if (!canGetFileWriter()) {
            throw IllegalStateException("First check then ask for...")
        }
        val outFile = fileToWrite
        val returned = returnIfAlreadyHaveWriter(part.getID())
        returned?.let { return it }
        val writer = DestWriter(
            id = part.getID(),
            file = outFile,
            seekPos = part.current,
            writer = fileHandle,
            writeBufferSize = computeWriteBufferSize(part),
        )
        synchronized(this) {
            fileParts.add(writer)
        }
        return writer
    }

    fun getWrittenPosition(part: DownloadPart): Long? {
        return returnIfAlreadyHaveWriter(part.getID())?.writtenPos
    }

    private fun computeWriteBufferSize(part: DownloadPart): Int {
        if (outputSize <= 0L) {
            return UNKNOWN_SIZE_WRITE_BUFFER_BYTES.toInt()
        }
        val maxHeap = Runtime.getRuntime().maxMemory()
        val totalBufferBudget = if (maxHeap > 0L && maxHeap != Long.MAX_VALUE) {
            (maxHeap / 16L).coerceIn(MIN_TOTAL_WRITE_BUFFER_BYTES, MAX_TOTAL_WRITE_BUFFER_BYTES)
        } else {
            DEFAULT_TOTAL_WRITE_BUFFER_BYTES
        }
        val activeOrRequested = maxOf(
            requestedConnectionCountProvider(),
            synchronized(this) { fileParts.size + 1 },
            1,
        )
        var perPart = (totalBufferBudget / activeOrRequested)
            .coerceIn(MIN_PART_WRITE_BUFFER_BYTES, MAX_PART_WRITE_BUFFER_BYTES)

        val remainingHint = (part as? RangedPart)?.remainingLength ?: outputSize
        if (remainingHint > 0L) {
            perPart = minOf(perPart, remainingHint)
        }
        return perPart.toInt().coerceAtLeast(DEFAULT_BUFFER_SIZE)
    }

    companion object {
        private const val UNKNOWN_SIZE_WRITE_BUFFER_BYTES: Long = 256L * 1024
        private const val MIN_PART_WRITE_BUFFER_BYTES: Long = 512L * 1024
        private const val MAX_PART_WRITE_BUFFER_BYTES: Long = 4L * 1024 * 1024
        private const val MIN_TOTAL_WRITE_BUFFER_BYTES: Long = 16L * 1024 * 1024
        private const val DEFAULT_TOTAL_WRITE_BUFFER_BYTES: Long = 64L * 1024 * 1024
        private const val MAX_TOTAL_WRITE_BUFFER_BYTES: Long = 128L * 1024 * 1024
    }

    override fun flush() {
        _fileHandle?.flushOrThrowIfRuined()
    }

    fun prepareDestinationFolder() {
        DownloadDestination.prepareDestinationFolder(fileToWrite)
    }

    @HeavyCall
    override suspend fun prepareFile(onProgressUpdate: (Int?) -> Unit) {
//        println("preparing file ")
//        println("file info path=$outputFile size=${outputFile.runCatching { length() }.getOrNull()}")
        val incompleteFile = fileToWrite
        prepareDestinationFolder()
        emptyFileCreator
            .prepareFile(incompleteFile, outputSize, onProgressUpdate)
    }

    /**
     * restart download if file was deleted by user!
     * this function will be called when the download is resumed, and it's not completed yet.
     */
    override suspend fun isDownloadedPartsIsValid(): Boolean {
        val targetFile = fileToWrite
        val fileExists = targetFile.exists()
        val fileEqualToContentSize = targetFile.length() == outputSize
        return fileExists && fileEqualToContentSize
    }

    override fun canGetFileWriter(): Boolean {
        return true
    }

    override fun updateLastModified() {
        runCatching {
            requestedToChangeLastModified?.let {
                fileToWrite.setLastModified(it)
            }
        }
    }

    override fun moveOutput(to: File) {
        if (appendExtensionToIncompleteDownloads) {
            val incompleteFile = incompleteFile
            if (incompleteFile.exists()) {
                try {
                    incompleteFile.tryAtomicMove(IncompleteFileUtil.addIncompleteIndicator(to, downloadId))
                } catch (e: Exception) {
                    throw IllegalStateException(
                        "Failed to move .part file to the new destination: ${e.localizedMessage}",
                        e,
                    )
                }
            }
        }
        super.moveOutput(to)
    }

    override fun cleanUpJunkFiles() {
        // remove incomplete file if exists
        val incompleteFile = incompleteFile
        if (incompleteFile.exists()) {
            incompleteFile.delete()
        }
    }
}
