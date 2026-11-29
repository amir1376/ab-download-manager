package ir.amirab.downloader.exception

/**
 * download is in unstable state.
 * it means we should pause the download and rollback to a stable snapshot before proceeding
 */
class DownloadIsNotIsInUnstableStateException(
    cause: Throwable
) : DownloadValidationException(
    "The download is in unstable state",
    cause,
) {
    override fun isCritical(): Boolean {
        // don't retry
        return true
    }
}
