package ir.amirab.util.startup

import java.io.File

class UnixXDGStartupDesktop(
    name: String,
    path: String,
    args: List<String>,
    val desktopEntryFileName: String,
) : AbstractDesktopStartupManager(
    name = name,
    path = path,
    args = args,
) {


    private fun getIconFilePath(): String? {
        // Allow overriding the autostart icon value via an environment variable.
        // Enabling the support to for autostart icon to work in environments where the default path is inaccessible or custom icon is desired.
        return System.getenv("AB_DOWNLOAD_MANAGER_AUTOSTART_ICON")
            ?.takeIf { it.isNotBlank() }
            ?: runCatching {
            val file = File(path)
            val name = file.name
            return file
                .parentFile.parentFile
                .resolve("lib/$name.png")
                .takeIf { it.exists() }?.path
        }.getOrNull()
    }

    private fun getAutoStartFile(): File {
        if (!autostartDir.exists()) {
            autostartDir.mkdirs()
        }
        // Allow overriding the autostart filename via an environment variable.
        // This enables downstream packagers to keep the filename consistent with other desktop files in their packages.
        val desktopEntryFile = System.getenv("AB_DOWNLOAD_MANAGER_AUTOSTART_FILENAME")
            ?.takeIf { it.isNotBlank() }
            ?: "$desktopEntryFileName.desktop"
        return File(autostartDir, desktopEntryFile)
    }

    @Throws(Exception::class)
    override fun install() {
        val name = this.name
        val exec = getExecutableWithArgs()
        val icon = getIconFilePath()
        getAutoStartFile().writeText(
            buildString {
                appendLine("[Desktop Entry]")
                appendLine("Type=Application")
                appendLine("Name=$name")
                appendLine("Exec=$exec")
                icon?.let { icon ->
                    appendLine("Icon=$icon")
                }
                appendLine("Terminal=false")
                appendLine("NoDisplay=true")
            }
        )
    }

    override fun uninstall() {
        getAutoStartFile().delete()
    }

    companion object {
        val autostartDir: File
            get() {
                val home = System.getProperty("user.home")

                return File("$home/.config/autostart/")
            }
    }
}
