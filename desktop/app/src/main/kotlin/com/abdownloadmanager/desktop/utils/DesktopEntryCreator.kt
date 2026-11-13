package com.abdownloadmanager.desktop.utils

import com.abdownloadmanager.shared.util.extractors.linkextractor.AppDeepLink
import ir.amirab.util.platform.Platform
import ir.amirab.util.platform.isLinux
import java.io.File

object DesktopEntryCreator {
    fun createLinuxDesktopEntry(
        linuxSupportsDeepLink: Boolean = true,
    ) {
        if (!Platform.isLinux()) {
            return
        }
        runCatching {
            LinuxDesktopEntryCreator.createDesktopEntry(
                name = AppInfo.displayName,
                comment = "Manage and organize your download files better than before",
                desktopEntryFilename = AppInfo.packageName,
                execFile = requireNotNull(AppInfo.mainExeFile) {
                    "Exe file not known"
                },
                startupWMClass = "com-abdownloadmanager-desktop-AppKt",
                supportsDeepLink = linuxSupportsDeepLink,
            )
        }.onFailure {
            it.printStackTrace()
        }
    }

    fun linuxDesktopEntryExists(): Boolean {
        return Platform.isLinux() && LinuxDesktopEntryCreator.desktopEntryFile().isFile
    }
}


private object LinuxDesktopEntryCreator {
    fun createDesktopEntry(
        name: String,
        execFile: String,
        comment: String,
        desktopEntryFilename: String,
        startupWMClass: String,
        supportsDeepLink: Boolean,
    ) {
        val iconFilePath = requireNotNull(getIconFilePath(execFile)) {
            "Icon path is null! for this exe file: $execFile"
        }
        val desktopEntryContent = buildString {
            appendLine("[Desktop Entry]")
            appendLine("Name=$name")
            appendLine("Comment=$comment")
            appendLine("GenericName=Downloader")
            appendLine("Categories=Utility;Network;")
            if (supportsDeepLink) {
                appendLine("Exec=\"$execFile\" %u")
            } else {
                appendLine("Exec=\"$execFile\"")
            }
            appendLine("Exec=\"$execFile\"${if (supportsDeepLink) " %u" else ""}")
            appendLine("Icon=${iconFilePath}")
            appendLine("Terminal=false")
            appendLine("Type=Application")
            appendLine("StartupWMClass=${startupWMClass}")
            if (supportsDeepLink) {
                appendLine("MimeType=x-scheme-handler/${AppDeepLink.scheme};")
            }
        }
        val desktopEntryFile = desktopEntryFile(desktopEntryFilename)
        desktopEntryFile.writeText(desktopEntryContent)
    }

    fun desktopEntryFile(
        desktopEntryFilename: String = AppInfo.packageName,
    ): File {
        val homePath = System.getProperty("user.home")
        return File(homePath, ".local/share/applications/${desktopEntryFilename}.desktop")
    }

    private fun getIconFilePath(execFile: String): String? {
        return runCatching {
            val file = File(execFile)
            val name = file.name
            file
                .parentFile.parentFile
                .resolve("lib/$name.png")
                .takeIf { it.exists() }?.path
        }.getOrNull()
    }
}
