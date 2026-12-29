package com.abdownloadmanager.android.pages.home

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import com.abdownloadmanager.shared.pages.home.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

@Suppress("DEPRECATION")
class AndroidLanDiscovery(
    context: Context,
) : LanDiscovery {

    private val manager = context.applicationContext
        .getSystemService(Context.NSD_SERVICE) as NsdManager

    override suspend fun advertise(
        address: InetAddress,
        port: Int,
        trustedTag: String?,
    ): Closeable {
        val ready = CompletableDeferred<Unit>()
        val closed = AtomicBoolean(false)

        val info = NsdServiceInfo().apply {
            serviceName =
                "ABDM-" + UUID.randomUUID().toString().take(8)
            serviceType = if(trustedTag == null) LAN_DISCOVERY_TYPE else TRUSTED_DISCOVERY_TYPE
            setPort(port)
            setAttribute("version", if(trustedTag == null) LAN_DISCOVERY_VERSION else TRUSTED_DISCOVERY_VERSION)
            trustedTag?.let { setAttribute("peer",it) }
        }

        val listener = object : NsdManager.RegistrationListener {

            override fun onServiceRegistered(
                serviceInfo: NsdServiceInfo,
            ) {
                ready.complete(Unit)
            }

            override fun onRegistrationFailed(
                serviceInfo: NsdServiceInfo,
                errorCode: Int,
            ) {
                ready.completeExceptionally(
                    IllegalStateException("NSD registration failed")
                )
            }

            override fun onServiceUnregistered(
                serviceInfo: NsdServiceInfo,
            ) = Unit

            override fun onUnregistrationFailed(
                serviceInfo: NsdServiceInfo,
                errorCode: Int,
            ) = Unit
        }

        val handle = Closeable {
            if (closed.compareAndSet(false, true)) {
                runCatching {
                    manager.unregisterService(listener)
                }
            }
        }

        try {
            manager.registerService(
                info,
                NsdManager.PROTOCOL_DNS_SD,
                listener,
            )

            withTimeout(5000L) {
                ready.await()
            }

            return handle
        } catch (e: Exception) {
            handle.close()
            throw e
        }
    }

    override suspend fun discover(trusted: Boolean):
        List<LanDiscoveredPeer> {

        val found =
            ConcurrentHashMap<String, NsdServiceInfo>()

        val ready = CompletableDeferred<Unit>()

        val listener = object : NsdManager.DiscoveryListener {

            override fun onDiscoveryStarted(
                serviceType: String,
            ) {
                ready.complete(Unit)
            }

            override fun onDiscoveryStopped(
                serviceType: String,
            ) = Unit

            override fun onStartDiscoveryFailed(
                serviceType: String,
                errorCode: Int,
            ) {
                ready.completeExceptionally(
                    IllegalStateException("NSD discovery failed")
                )
            }

            override fun onStopDiscoveryFailed(
                serviceType: String,
                errorCode: Int,
            ) = Unit

            override fun onServiceFound(
                serviceInfo: NsdServiceInfo,
            ) {
                if (found.size < 50) {
                    found[serviceInfo.serviceName] = serviceInfo
                }
            }

            override fun onServiceLost(
                serviceInfo: NsdServiceInfo,
            ) {
                found.remove(serviceInfo.serviceName)
            }
        }

        try {
            manager.discoverServices(
                if(trusted) TRUSTED_DISCOVERY_TYPE else LAN_DISCOVERY_TYPE,
                NsdManager.PROTOCOL_DNS_SD,
                listener,
            )

            withTimeout(5000L) {
                ready.await()
            }

            delay(2500L)
        } finally {
            runCatching {
                manager.stopServiceDiscovery(listener)
            }
        }

        val peers = mutableListOf<LanDiscoveredPeer>()

        for (service in found.values.take(if(trusted) 24 else 5)) {
            val result =
                CompletableDeferred<NsdServiceInfo?>()

            manager.resolveService(
                service,
                object : NsdManager.ResolveListener {

                    override fun onResolveFailed(
                        serviceInfo: NsdServiceInfo,
                        errorCode: Int,
                    ) {
                        result.complete(null)
                    }

                    override fun onServiceResolved(
                        serviceInfo: NsdServiceInfo,
                    ) {
                        result.complete(serviceInfo)
                    }
                }
            )

            val resolved = withTimeoutOrNull(3000L) {
                result.await()
            } ?: continue

            val version = resolved.attributes["version"]
                ?.toString(Charsets.UTF_8)

            if (version != (if(trusted) TRUSTED_DISCOVERY_VERSION else LAN_DISCOVERY_VERSION)) continue
            val tag = resolved.attributes["peer"]?.toString(Charsets.UTF_8)
            if(trusted && tag == null) continue

            val ip = resolved.host ?: continue

            runCatching {
                LanDiscoveredPeer(
                    resolved.serviceName,
                    ip,
                    resolved.port,
                    tag,
                )
            }.getOrNull()?.let(peers::add)
        }

        return peers.distinctBy {
            it.address.hostAddress to it.port
        }
    }
}
