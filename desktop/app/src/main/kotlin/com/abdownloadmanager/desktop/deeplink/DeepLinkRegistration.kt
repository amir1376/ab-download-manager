package com.abdownloadmanager.desktop.deeplink

import ir.amirab.util.platform.Platform
import ir.amirab.util.platform.asDesktop

object DeepLinkRegistration {
    private val platformRegistration by lazy {
        when (Platform.asDesktop()) {
            Platform.Desktop.Linux -> LinuxDeepLinkRegistration()
            Platform.Desktop.MacOS -> NoopDeepLinkRegistration()
            Platform.Desktop.Windows -> WindowsDeepLinkRegistration()
        }
    }

    fun isSupported(): Boolean = platformRegistration !is NoopDeepLinkRegistration
    fun canBeRegistered(): Boolean = isSupported() && platformRegistration.canBeRegistered()

    fun register() {
        if (canBeRegistered()) {
            platformRegistration.register()
        }
    }

    fun unregister() {
        if (canBeRegistered()) {
            platformRegistration.unregister()
        }
    }
}
