package com.abdownloadmanager.shared.pages.home

import java.io.Closeable
import java.net.InetAddress
import java.net.Inet4Address

const val LAN_DISCOVERY_TYPE = "_abdm-sync._tcp."
const val LAN_DISCOVERY_VERSION = "2"
const val TRUSTED_DISCOVERY_TYPE = "_abdm-trust._tcp."
const val TRUSTED_DISCOVERY_VERSION = "3"

data class LanDiscoveredPeer(
    val name: String,
    val address: InetAddress,
    val port: Int,
    val trustedTag: String? = null,
) {
    init {
        require(address is Inet4Address)
        require(address.isSiteLocalAddress)
        require(port in 1..65535)
        require(trustedTag == null || trustedTag.matches(Regex("[A-Za-z0-9_-]{43}")))
    }
}

interface LanDiscovery {
    suspend fun advertise(
        address: InetAddress,
        port: Int,
        trustedTag: String? = null,
    ): Closeable

    suspend fun discover(trusted: Boolean = false): List<LanDiscoveredPeer>
}
