package ir.amirab.downloader.exception

class DestinationWriteException(
    cause: Throwable
) : DownloadValidationException(
    "There is a problem when writing to the destination",
    cause,
) {
    override fun isCritical(): Boolean {
        // don't retry write, there is a problem in the output file
        return true
    }
}
