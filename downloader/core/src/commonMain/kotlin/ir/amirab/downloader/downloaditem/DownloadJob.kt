package ir.amirab.downloader.downloaditem

import ir.amirab.downloader.DownloadManager
import ir.amirab.downloader.destination.DownloadDestination
import ir.amirab.downloader.downloaditem.contexts.ResumingInfo
import ir.amirab.downloader.exception.DownloadIsNotIsInUnstableStateException
import ir.amirab.downloader.utils.ExceptionUtils
import ir.amirab.downloader.utils.throwIfCancelled
import ir.amirab.util.suspendGuardedEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration.Companion.seconds

abstract class DownloadJob(
    val downloadManager: DownloadManager,
) {
    protected val _isDownloadActive = MutableStateFlow(false)
    val isDownloadActive = _isDownloadActive.asStateFlow()

    abstract val downloadItem: IDownloadItem
    val id get() = downloadItem.id
    val scope = CoroutineScope(SupervisorJob())
    var activeDownloadScope: CoroutineScope? = null
    abstract fun getDestination(): DownloadDestination
    private val booted = suspendGuardedEntry()

    protected val _status = MutableStateFlow<DownloadJobStatus>(DownloadJobStatus.IDLE)
    val status = _status.asStateFlow()

    suspend fun boot() {
        booted.action {
            actualBoot()
        }
    }

    abstract suspend fun actualBoot()
    abstract fun initializeDestination()
    abstract suspend fun reset()
    abstract suspend fun resume()
    abstract suspend fun pause(throwable: Throwable = CancellationException())

    // these are non-thread safe
    // thread safety handled by [save/restore]State
    abstract suspend fun actualSaveState()
    abstract suspend fun actualRestoreState()

    val saveLock = Mutex()
    suspend fun saveState(): Result<Unit> {
        return runCatching {
            saveLock.withLock {
                actualSaveState()
            }
        }.throwIfCancelled()
    }
    /**
     * restore to a stable state, at a position that we are sure the download is saved properly
     */
    suspend fun restoreState() {
        saveLock.withLock {
            actualRestoreState()
        }
    }

    protected fun ensureBooted() {
        require(booted.isDone()) {
            "DownloadJob is not booted! Call boot() before using this object."
        }
    }

    protected fun startAutoSaver() {
        activeDownloadScope?.launch(Dispatchers.IO) {
            while (true) {
                saveState().onFailure {
                    scope.launch {
                        pause(DownloadIsNotIsInUnstableStateException(it))
                    }
                    break
                }
                delay(1.seconds)
            }
        }
    }

    /**
     * [isFirstAttempt]: is this the first resume attempt or its after retry
     */
    protected fun onDownloadResuming(
        isFirstAttempt: Boolean,
    ) {
        _status.update {
            DownloadJobStatus.Resuming
        }
        downloadManager.onDownloadResuming(
            downloadItem,
            ResumingInfo(
                isFirstAttempt = isFirstAttempt
            )
        )
    }

    protected fun onDownloadResumed() {
        _status.update { DownloadJobStatus.Downloading }
        downloadManager.onDownloadResumed(downloadItem)
    }

    protected suspend fun onDownloadCanceled(throwable: Throwable) {
        _status.update { DownloadJobStatus.Canceled(throwable) }
        if (ExceptionUtils.isNormalCancellation(throwable)) {
            downloadItem.status = DownloadStatus.Paused
        } else {
            downloadItem.status = DownloadStatus.Error
        }
        _isDownloadActive.update { false }
        if (ExceptionUtils.isDownloadRestoreStateRequired(throwable)) {
            restoreState()
        } else {
            saveState()
        }
        downloadManager.onDownloadCanceled(downloadItem, throwable)
    }

    protected fun onDownloadFinished() {
        scope.launch {
            try {
                getDestination().onAllPartsCompleted {
                    _status.value = DownloadJobStatus.PreparingFile(it)
                }
            } catch (e: Exception) {
                pause(e)
                return@launch
            }
            downloadItem.status = DownloadStatus.Completed
            downloadItem.completeTime = System.currentTimeMillis()
            _status.value = DownloadJobStatus.Finished
            _isDownloadActive.update { false }
            onDownloadFinishedBeforeSave()
            saveState()
            downloadManager.onDownloadFinished(downloadItem)
        }
    }

    open fun onDownloadFinishedBeforeSave() {}
    abstract fun getDownloadedSize(): Long

    fun downloadRemoved(
        removeOutputFile: Boolean = true,
    ) {
        ensureBooted()
        getDestination().cleanUpJunkFiles()
        if (removeOutputFile) {
            getDestination().deleteOutputFile()
        }
    }

    abstract fun reloadSettings()

    fun newScopeBasedOn(scope: CoroutineScope): CoroutineScope {
        return CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext.job))
    }

    fun close() {
        scope.cancel()
    }

    abstract suspend fun changeConfig(
        updater: (IDownloadItem) -> Unit,
        extraConfig: DownloadJobExtraConfig?
    ): IDownloadItem

    abstract suspend fun extraConfigsReceived(config: DownloadJobExtraConfig)
}
