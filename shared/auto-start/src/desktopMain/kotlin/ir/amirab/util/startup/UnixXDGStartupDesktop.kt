package ir.amirab.util.startup

import java.io.File
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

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
        return runCatching {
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
        return File(autostartDir, "$desktopEntryFileName.desktop")
    }

    @Throws(Exception::class)
    override fun install() {
        if (!usePortal) 
        return writeDesktopFile()
        
        getAutoStartFile().delete()
        requestAutostart(true)        
    }

    override fun uninstall() {
        if (usePortal) requestAutostart(false)
        getAutoStartFile().delete()
    }

    private fun requestAutostart(enable: Boolean): Boolean {
        if (!usePortal) return false
        return runCatching {
            DBusConnectionBuilder.forSessionBus().build().use { connection ->
                val responses = ConcurrentHashMap<String, CompletableFuture<PortalRequest.Response>>()

            fun responseFor(dbusPath: String) = responses.computeIfAbsent(dbusPath) { CompletableFuture() }
            connection.addSigHandler(PortalRequest.Response::class.java) { 
                signal -> responseFor(signal.path).complete(signal) 
            }.use {
                    val portal = connection.getRemoteObject(
                        PORTAL_BUS_NAME,
                        PORTAL_OBJECT_PATH,
                        BackgroundPortal::class.java,
                    )

                    val options = mapOf<String, Variant<*>>(
                        "reason" to Variant("Allow $name to run in the background"),
                        "autostart" to Variant(enable),
                        "commandline" to Variant(listOf(path) + args, "as"),
                    )

                    val request = portal.RequestBackground("", options)
                    val response = responseFor(request.path).get(RESPONSE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    response.response.toInt() == 0 && response.results["autostart"]?.value == enable
            }
        }
    }.getOrDefault(false)
}

    private fun writeDesktopFile() {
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

    @DBusInterfaceName("org.freedesktop.portal.Background")
    interface BackgroundPortal : DBusInterface {
        fun RequestBackground(
            parentWindow: String,
            options: Map<String, @JvmSuppressWildcards Variant<*>>,
        ): DBusPath
    }

    @DBusInterfaceName("org.freedesktop.portal.Request")
    interface PortalRequest : DBusInterface {
        class Response(
            objectPath: String,
            val response: UInt32,
            val results: Map<String, @JvmSuppressWildcards Variant<*>>,
        ) : DBusSignal(objectPath, response, results)
    }

    companion object {
        private const val PORTAL_BUS_NAME = "org.freedesktop.portal.Desktop"
        private const val PORTAL_OBJECT_PATH = "/org/freedesktop/portal/desktop"
        private const val RESPONSE_TIMEOUT_SECONDS = 30L

        private val usePortal: Boolean by lazy {
            if (System.getenv("AB_DOWNLOAD_MANAGER_AUTOSTART_SKIP_PORTAL").toBoolean()) return@lazy false
            runCatching {
                DBusConnectionBuilder.forSessionBus().build().use { connection ->
                    connection
                        .getRemoteObject(PORTAL_BUS_NAME, PORTAL_OBJECT_PATH, Properties::class.java)
                        .Get<Any>("org.freedesktop.portal.Background", "version")
                }
            }.isSuccess
        }

        val autostartDir: File
            get() {
                val home = System.getProperty("user.home")

                return File("$home/.config/autostart/")
            }
    }
}
