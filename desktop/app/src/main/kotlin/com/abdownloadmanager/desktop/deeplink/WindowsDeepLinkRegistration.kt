package com.abdownloadmanager.desktop.deeplink

import com.abdownloadmanager.desktop.utils.AppInfo
import com.abdownloadmanager.desktop.utils.isAppInstalled
import com.abdownloadmanager.shared.util.extractors.linkextractor.AppDeepLink
import ir.amirab.util.desktop.WindowsRegistry
import java.io.File

internal class WindowsDeepLinkRegistration : DeepLinkPlatformRegistration {
    override fun canBeRegistered(): Boolean {
        return AppInfo.isAppInstalled()
    }

    override fun register() {
        val launcher = AppInfo.mainExeFile?.let(::File)?.takeIf { it.isFile }
            ?: error("Could not locate the app executable")
        val schemeKey = "HKCU\\Software\\Classes\\${AppDeepLink.scheme}"
        WindowsRegistry.setValueInRegistry(schemeKey, null, "URL:${AppInfo.displayName}")
        WindowsRegistry.setValueInRegistry(schemeKey, "URL Protocol", "")
        WindowsRegistry.setValueInRegistry(
            "$schemeKey\\shell\\open\\command",
            null,
            "\"${launcher.path}\" \"%1\"",
        )
    }

    override fun unregister() {
        WindowsRegistry.removePathInRegistry(
            "HKCU\\Software\\Classes\\${AppDeepLink.scheme}"
        )
    }
}
