package ir.amirab.downloader.exception

/**
 * download is in unstable state.
 * it means we should pause the download and rollback to a stable snapshot before proceeding
 */
class DownloadIsInUnstableStateException(
    cause: Throwable
) : DownloadValidationException(
    cause.localizedMessage
        ?.takeIf { it.isNotBlank() }
        ?.let { "The download is in unstable state: $it" }
        ?: "The download is in unstable state",
    cause,
) {
    override fun isCritical(): Boolean {
        // don't retry
        return true
    }
}
