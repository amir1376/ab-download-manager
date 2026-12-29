package com.abdownloadmanager.desktop.pages.home

import com.abdownloadmanager.shared.pages.home.*
import ir.amirab.downloader.history.LanPairingCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.net.InetAddress
import java.util.UUID
import javax.jmdns.JmDNS
import javax.jmdns.ServiceInfo

class DesktopLanDiscovery : LanDiscovery {

    private fun serviceType(trusted: Boolean) = (if(trusted) TRUSTED_DISCOVERY_TYPE else LAN_DISCOVERY_TYPE) + "local."

    override suspend fun advertise(
        address: InetAddress,
        port: Int,
        trustedTag: String?,
    ): Closeable = withContext(Dispatchers.IO) {
        val dns = JmDNS.create(address)

        try {
            val info = ServiceInfo.create(
                serviceType(trustedTag != null),
                "ABDM-" + UUID.randomUUID().toString().take(8),
                port,
                0,
                0,
                if(trustedTag == null) mapOf("version" to LAN_DISCOVERY_VERSION) else mapOf("version" to TRUSTED_DISCOVERY_VERSION, "peer" to trustedTag),
            )

            dns.registerService(info)

            Closeable {
                try {
                    dns.unregisterService(info)
                } finally {
                    dns.close()
                }
            }
        } catch (e: Exception) {
            dns.close()
            throw e
        }
    }

    override suspend fun discover(trusted: Boolean):
        List<LanDiscoveredPeer> =
        withContext(Dispatchers.IO) {
            val peers = mutableListOf<LanDiscoveredPeer>()

            for (address in LanPairingCode.localAddresses().take(4)) {
                JmDNS.create(address).use { dns ->
                    for (info in dns.list(serviceType(trusted), 2500L)) {
                        if (
                            info.getPropertyString("version") !=
                            (if(trusted) TRUSTED_DISCOVERY_VERSION else LAN_DISCOVERY_VERSION)
                        ) continue

                        val tag = info.getPropertyString("peer")
                        if(trusted && (tag == null || !tag.matches(Regex("[A-Za-z0-9_-]{43}")))) continue
                        for (ip in info.inet4Addresses) {
                            if (!ip.isSiteLocalAddress) continue
                            if (info.port !in 1..65535) continue

                            peers.add(
                                LanDiscoveredPeer(
                                    info.name,
                                    ip,
                                    info.port,
                                    tag,
                                )
                            )
                        }
                    }
                }
            }

            peers.distinctBy {
                it.address.hostAddress to it.port
            }.take(50)
        }
}
