package com.abdownloadmanager.shared.util

import ir.amirab.downloader.utils.calcPercent
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

sealed class FileChecksumAlgorithm(
    val algorithm: String,
) {
    data object MD5 : FileChecksumAlgorithm("MD5")
    data object SHA1 : FileChecksumAlgorithm("SHA-1")
    data object SHA256 : FileChecksumAlgorithm("SHA-256")
    data object SHA512 : FileChecksumAlgorithm("SHA-512")

    companion object {
        fun default() = SHA256
        fun all() = listOf(
            MD5,
            SHA1,
            SHA256,
            SHA512,
        )
    }
}

data class FileChecksum(
    val algorithm: String,
    val value: String,
) {

    override fun toString(): String {
        return "$algorithm:$value"
    }

    companion object {
        fun fromString(string: String): FileChecksum {
            // Split on the first colon only: users often paste the format
            // shown on GitHub release pages ("sha256:<hex>") as the value,
            // which would otherwise produce "SHA-256:sha256:<hex>" and
            // break parsing (see issue #1558).
            val segments = string.split(":", limit = 2)
            require(segments.size == 2) {
                "Invalid checksum string: $string it should be in format algorithm:value"
            }
            var value = segments[1].trim()
            // Strip a redundant algorithm prefix inside the value, e.g.
            // "sha256:<hex>", "SHA-256:<hex>" or "md5:<hex>".
            val prefix = value.substringBefore(":", "")
            if (prefix.isNotEmpty() && prefix.length < value.length) {
                val normalized = prefix.replace("-", "").uppercase()
                if (normalized in setOf("MD5", "SHA1", "SHA256", "SHA512")) {
                    value = value.substringAfter(":").trim()
                }
            }
            return FileChecksum(
                algorithm = segments[0].trim(),
                value = value,
            )
        }

        fun fromNullableString(string: String?): FileChecksum? {
            return string?.let {
                fromString(it)
            }
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false

        other as FileChecksum
        return algorithm.equals(other.algorithm, true) && value.equals(other.value, true)
    }

    override fun hashCode(): Int {
        var result = algorithm.hashCode()
        result = 31 * result + value.hashCode()
        return result
    }
}

object HashUtil {
    fun hash(
        algorithm: String,
        inputStream: InputStream,
        size: Long,
        onNewPercent: (Int) -> Unit,
    ): String {
        val messageDigest = MessageDigest.getInstance(algorithm)
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var processedBytes = 0L
        var lastPercent = 0
        while (true) {
            val readCount = inputStream.read(buffer)
            if (readCount == -1) {
                break
            }
            messageDigest.update(buffer, 0, readCount)
            processedBytes += readCount
            val newPercent = calcPercent(processedBytes, size)
            if (newPercent != lastPercent) {
                onNewPercent(newPercent)
                lastPercent = newPercent
            }
        }
        return messageDigest
            .digest()
            .joinToString("") {
                "%02x".format(it)
            }
    }

    fun fileHash(
        algorithm: String,
        file: File,
        onNewPercent: (Int) -> Unit
    ): String {
        val fileSize = file.length()
        return file.inputStream().use {
            hash(
                algorithm = algorithm,
                inputStream = it,
                size = fileSize,
                onNewPercent = onNewPercent
            )
        }
    }
}
