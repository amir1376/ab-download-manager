package com.abdownloadmanager.desktop.deeplink

internal class NoopDeepLinkRegistration : DeepLinkPlatformRegistration {
    override fun canBeRegistered() = false
    override fun register() = Unit
    override fun unregister() = Unit
}
