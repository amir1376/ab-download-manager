package com.abdownloadmanager.shared.ui.configurable.item

import com.abdownloadmanager.shared.ui.configurable.Configurable
import com.abdownloadmanager.shared.util.FileChecksum
import com.abdownloadmanager.shared.util.FileChecksumAlgorithm
import ir.amirab.util.compose.StringSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

fun FileChecksum.withEditedText(text: String): FileChecksum {
    return if (value.isEmpty()) {
        withPastedText(text)
    } else {
        copy(value = text.checksumCharacters())
    }
}

fun FileChecksum.withPastedText(text: String): FileChecksum {
    val parsedChecksum = runCatching {
        FileChecksum.fromString(text)
    }.getOrNull()
    if (parsedChecksum != null) {
        val name = parsedChecksum.algorithm.trim()
        val algorithm = findAlgorithm(name)
        if (algorithm != null) {
            return FileChecksum(algorithm.algorithm, parsedChecksum.value.checksumCharacters())
        }
    }
    return copy(value = text.checksumCharacters())
}

private fun findAlgorithm(name: String): FileChecksumAlgorithm? {
    return FileChecksumAlgorithm.all().firstOrNull {
        it.algorithm.equals(name, ignoreCase = true) ||
                it.algorithm.replace("-", "").equals(name, ignoreCase = true)
    }
}

private fun String.checksumCharacters(): String =
    filter { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }

class FileChecksumConfigurable(
    title: StringSource,
    description: StringSource,
    backedBy: MutableStateFlow<FileChecksum?>,
    describe: (FileChecksum?) -> StringSource,
    enabled: StateFlow<Boolean> = DefaultEnabledValue,
    visible: StateFlow<Boolean> = DefaultVisibleValue,
) : Configurable<FileChecksum?>(
    title = title,
    description = description,
    backedBy = backedBy,
    describe = describe,
    enabled = enabled,
    visible = visible,
) {
    object Key : Configurable.Key

    override fun getKey() = Key
}

