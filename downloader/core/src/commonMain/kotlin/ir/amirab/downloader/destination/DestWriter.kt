package ir.amirab.downloader.destination

import ir.amirab.downloader.anntation.HeavyCall
import ir.amirab.downloader.exception.DestinationWriteException
import okio.Buffer
import okio.Sink
import java.io.File

/**
 * this class provide an interface for independent write buffer by Part Manager Crew
 * */
class DestWriter(
    val id: Long,
    val file: File,
    var seekPos: Long,
    val writer: ABDMFileHandle,
    private val writeBufferSize: Int = 0,
) {

    private var status: Status = Status.NotPrepared

    @Volatile
    var writtenPos: Long = seekPos
        private set

    @Transient
    private var sink: Sink? = null

    @Transient
    private var writeBuffer: ByteArray? = null

    @Transient
    private var writeBufferOffset: Int = 0

    @HeavyCall
    @Synchronized
    fun prepare() {
        if (status != Status.NotPrepared) {
            error("already prepared : status=$status")
        }
        if (!file.exists()) {
            error("file not exists, can't prepare file")
        }

        status = Status.Preparing
        writtenPos = seekPos
        writeBufferOffset = 0
        if (writeBufferSize > 0) {
            if (writeBuffer == null || writeBuffer!!.size != writeBufferSize) {
                writeBuffer = ByteArray(writeBufferSize)
            }
            sink = null
        } else {
            sink = writer.sink(seekPos)
        }
        status = Status.Prepared
//        println("part #$id started to write from $seekPos")
    }

    @Synchronized
    fun flushBuffer() {
        val count = writeBufferOffset
        if (count <= 0) {
            return
        }
        val buf = writeBuffer ?: return
        try {
            writer.write(writtenPos, buf, 0, count)
            writtenPos += count
            writeBufferOffset = 0
        } catch (e: Exception) {
            writeBufferOffset = 0
            seekPos = writtenPos
            throw DestinationWriteException(e)
        }
    }

    @Synchronized
    fun release() {
        var flushError: Exception? = null
        try {
            if (writeBufferOffset > 0) {
                flushBuffer()
            }
        } catch (e: Exception) {
            flushError = e
        } finally {
            sink?.close()
            sink = null
            writeBuffer = null
            writeBufferOffset = 0
            status = Status.NotPrepared
        }
        if (flushError != null) {
            throw flushError
        }
//        println("part #$id stopped to write to $seekPos")
    }

    fun write(buffer: Buffer, length: Long = buffer.size) {
        val currentStatus = status
        if (currentStatus == Status.NotPrepared) {
            throw Exception("first prepare")
        }
        if (currentStatus == Status.Finished) {
            throw Exception("finished still writing?")
        }
        if (currentStatus == Status.Prepared) {
            status = Status.Writing
        }
        if (writeBufferSize <= 0) {
            try {
                sink!!.write(buffer, length)
            } catch (e: Exception) {
                throw DestinationWriteException(e)
            }
            seekPos += length
            writtenPos = seekPos
            return
        }

        val buf = writeBuffer ?: throw DestinationWriteException(
            IllegalStateException("write buffer is not prepared")
        )
        var remaining = length
        while (remaining > 0L) {
            val available = buf.size - writeBufferOffset
            val toRead = minOf(remaining, available.toLong()).toInt()
            val read = buffer.read(buf, writeBufferOffset, toRead)
            if (read <= 0) {
                throw DestinationWriteException(
                    IllegalStateException("unexpected EOF while reading from source buffer")
                )
            }
            writeBufferOffset += read
            remaining -= read
            if (writeBufferOffset >= buf.size) {
                flushBuffer()
            }
        }
        seekPos += length
//    println("seek :$seekPos")
    }

    enum class Status { NotPrepared, Preparing, Prepared, Writing, Finished }

    fun use(block: (DestWriter) -> Unit) {
//        println("using dest")
        prepare()
        var blockError: Throwable? = null
        try {
            block(this)
        } catch (e: Exception) {
            blockError = e
            throw e
        } finally {
            try {
//                println("release dest")
                release()
            } catch (e: Exception) {
                if (blockError == null) {
                    throw e
                }
            }
        }
    }

}
