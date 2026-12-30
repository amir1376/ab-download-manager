package ir.amirab.downloader.destination

import okio.Buffer
import okio.Closeable
import okio.FileHandle
import okio.ForwardingSink
import okio.ForwardingSource
import okio.IOException
import okio.Sink
import okio.Source
import java.io.SyncFailedException

class ABDMFileHandle(
    val delegate: FileHandle,
) : Closeable {
    @Volatile
    var ruined = false
        private set

    @Volatile
    var ruinedCause: Throwable? = null
        private set

    private fun markRuined(throwable: Throwable) {
        if (ruinedCause == null) {
            ruinedCause = throwable
        }
        ruined = true
    }

    fun flushOrThrowIfRuined() {
        try {
            if (ruined) {
                val cause = ruinedCause
                val detail = cause?.localizedMessage?.takeIf { it.isNotBlank() }
                val message = if (detail != null) {
                    "the sink ruined while writing: $detail"
                } else {
                    "the sink ruined while writing"
                }
                throw SyncFailedException(message).apply {
                    if (cause != null) {
                        initCause(cause)
                    }
                }
            }
            delegate.flush()
        } catch (e: Exception) {
            e.printStackTrace()
            // ignore closed state but throw if sync failed by filesystem
            if (e is IOException) {
                markRuined(e)
                throw e
            }
        }
    }

    override fun close() {
        delegate.close()
    }

    fun size() = delegate.size()
    fun resize(size: Long) = delegate.resize(size)

    fun write(
        fileOffset: Long,
        array: ByteArray,
        arrayOffset: Int = 0,
        byteCount: Int = array.size - arrayOffset,
    ) {
        try {
            delegate.write(fileOffset, array, arrayOffset, byteCount)
        } catch (t: Throwable) {
            markRuined(t)
            throw t
        }
    }

    fun sink(offset: Long): Sink {
        return RuinAwareSink(
            delegate.sink(fileOffset = offset),
            ::markRuined
        )
    }

    fun source(offset: Long): Source {
        return RuinAwareSource(
            delegate.source(offset),
            ::markRuined
        )
    }

    private class RuinAwareSink(
        sink: Sink,
        private val onFail: (Throwable) -> Unit,
    ) : ForwardingSink(sink) {
        override fun write(source: Buffer, byteCount: Long) {
            try {
                super.write(source, byteCount)
            } catch (t: Throwable) {
                onFail(t)
                throw t
            }
        }
    }

    private class RuinAwareSource(
        source: Source,
        private val onFail: (Throwable) -> Unit,
    ) : ForwardingSource(source) {
        override fun read(sink: Buffer, byteCount: Long): Long {
            try {
                return super.read(sink, byteCount)
            } catch (t: Throwable) {
                onFail(t)
                throw t
            }
        }
    }
}
