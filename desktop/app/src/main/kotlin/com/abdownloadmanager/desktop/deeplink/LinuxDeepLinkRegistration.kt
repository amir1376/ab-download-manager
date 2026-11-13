package com.abdownloadmanager.desktop.deeplink

import com.abdownloadmanager.desktop.utils.AppInfo
import com.abdownloadmanager.desktop.utils.DesktopEntryCreator
import com.abdownloadmanager.desktop.utils.isAppInstalled

internal class LinuxDeepLinkRegistration : DeepLinkPlatformRegistration {
    override fun canBeRegistered(): Boolean {
        return AppInfo.isAppInstalled()
    }


    override fun register() {
        DesktopEntryCreator.createLinuxDesktopEntry(linuxSupportsDeepLink = true)
    }

    override fun unregister() {
        if (DesktopEntryCreator.linuxDesktopEntryExists()) {
            DesktopEntryCreator.createLinuxDesktopEntry(linuxSupportsDeepLink = false)
        }
    }
}
