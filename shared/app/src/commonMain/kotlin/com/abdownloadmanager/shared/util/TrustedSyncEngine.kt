package com.abdownloadmanager.shared.util

import ir.amirab.downloader.history.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.Closeable
import java.net.Socket
import com.abdownloadmanager.shared.pages.home.LanDiscovery
import com.abdownloadmanager.shared.pages.home.LanDiscoveredPeer
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicReference

internal data class TrustedPeerView(val id: String, val host: Boolean, val address: String, val port: Int, val status: String = "Stopped")
/** Each trusted peer has an independent worker, key and listener. No automatic task import. */
internal class TrustedSyncEngine(private val service: DownloadSyncService, private val scope: CoroutineScope, file: File) {
    private val store = TrustedPeerRegistry(file)
    private val mutex = Mutex()
    private data class Worker(val job: Job, val server: AtomicReference<LanSyncServer?>, val client: AtomicReference<Socket?>)
    private val workers = mutableMapOf<String, Worker>()
    private val _peers = MutableStateFlow<List<TrustedPeerView>>(emptyList())
    val peers = _peers.asStateFlow()
    private val _unlocked = MutableStateFlow(false)
    val unlocked = _unlocked.asStateFlow()
    private val _activeIds = MutableStateFlow<Set<String>>(emptySet())
    val activeIds = _activeIds.asStateFlow()
    @Volatile private var discovery: LanDiscovery? = null
    private val discoveryMutex = Mutex()
    private var discoveredAt = 0L
    private var discovered = emptyList<LanDiscoveredPeer>()
    fun configureDiscovery(provider: LanDiscovery?) { discovery = provider }
    private suspend fun discover(): List<LanDiscoveredPeer> = discoveryMutex.withLock {
        val now = System.nanoTime()
        if(discoveredAt == 0L || now-discoveredAt > 15_000_000_000L) {
            discovered = try { discovery?.discover(trusted = true).orEmpty() }
            catch(e: CancellationException) { throw e } catch(_: Exception) { emptyList() }
            discoveredAt = System.nanoTime()
        }
        discovered
    }
    fun remembered() = store.exists()
    private fun publish(profiles: List<TrustedPeer>) {
        _peers.update { old -> profiles.map { peer ->
            val pairing = peer.profile.pairing()
            TrustedPeerView(peer.id, peer.profile.host, pairing.address.hostAddress.orEmpty(), pairing.port, old.find { it.id == peer.id }?.status ?: "Stopped")
        } }
        _unlocked.value = true
    }
    private fun status(id: String, value: String) { _peers.update { list -> list.map { if(it.id == id) it.copy(status = value) else it } } }
    suspend fun unlock(pass: CharArray) = mutex.withLock {
        val profiles = withContext(Dispatchers.IO) { store.load(pass) }; publish(profiles)
        for (peer in profiles) if (workers[peer.id]?.job?.isActive != true) {
            try { start(peer) } catch (e: CancellationException) { throw e } catch (_: Exception) { status(peer.id, "Peer unavailable; retrying") }
        }
    }
    suspend fun newHost(address: InetAddress, pass: CharArray): String = mutex.withLock {
        withContext(Dispatchers.IO) {
            val key = SyncCrypto.generateKey()
            try {
                val listener = LanSyncServer.trustedHistory(address, 0, key)
                try {
                    val code = LanPairingCode.create(address, listener.localPort, key).encode().replaceFirst("ABDM1:", "ABDM-TRUST-1:")
                    val peer = store.add(TrustedSyncProfile(true, code), pass)
                    publish(store.load(pass)); start(peer, listener); code
                } catch(e: Throwable) { listener.close(); throw e }
            } finally { key.fill(0) }
        }
    }
    suspend fun newClient(code: String, pass: CharArray) = mutex.withLock {
        withContext(Dispatchers.IO) { val peer = store.add(TrustedSyncProfile(false, code), pass); publish(store.load(pass)); start(peer) }
    }
    private fun start(peer: TrustedPeer, existing: LanSyncServer? = null) {
        check(workers[peer.id]?.job?.isCompleted != false)
        val pairing = peer.profile.pairing(); val key = pairing.key()
        // Recreate host listener on each failed bind/exchange, including network changes.
        val activeListener = AtomicReference(existing)
        val activeClient = AtomicReference<Socket?>(null)
        val tag = TrustedPeerDiscoveryTag.fromKey(key)
        val job = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            var listener = existing
            var advertised: Closeable? = null
            var bindAddress = pairing.address
            var clientAddress = pairing.address
            try {
                while(isActive) {
                    try {
                        if(peer.profile.host && listener == null) {
                            val available = LanPairingCode.localAddresses()
                            val address = pairing.address.takeIf { it.isLoopbackAddress || it in available } ?: available.singleOrNull() ?: error("Select a local interface")
                            listener = LanSyncServer.trustedHistory(address, pairing.port, key); bindAddress = address; activeListener.set(listener); ensureActive()
                        }
                        if(listener != null && advertised == null) {
                            advertised = try { discovery?.advertise(bindAddress,pairing.port,tag) } catch(e: CancellationException) { throw e } catch(_: Exception) { null }
                            _peers.update { rows -> rows.map { if(it.id == peer.id) it.copy(address = bindAddress.hostAddress.orEmpty()) else it } }
                        }
                        status(peer.id, if(peer.profile.host) "Waiting for trusted peer" else "Connecting to trusted peer")
                        val local = HistoryCodec.decode(service.exportHistory())
                        val apply: suspend (HistorySnapshot) -> Unit = { remote -> ensureActive(); service.importHistory(HistoryCodec.encode(remote)) }
                        if(listener != null) listener.exchangeHistoryOnce(local,apply) else {
                            val endpoints = (discover().filter { it.trustedTag == tag && it.port == pairing.port }.map { it.address }.take(2) + clientAddress + pairing.address).distinct()
                            var failure: Exception? = null
                            for(candidate in endpoints) {
                                try {
                                    LanSyncClient.exchangeHistory(candidate,pairing.port,key,local,{ activeClient.set(it) },apply)
                                    clientAddress = candidate; failure = null; break
                                } catch(e: CancellationException) { throw e } catch(e: Exception) { failure = e; ensureActive() }
                            }
                            failure?.let { throw it }
                            _peers.update { rows -> rows.map { if(it.id == peer.id) it.copy(address = clientAddress.hostAddress.orEmpty()) else it } }
                        }
                        ensureActive()
                        status(peer.id, "History synchronized")
                    } catch(e: CancellationException) { throw e }
                    catch(_: Exception) { ensureActive(); runCatching { advertised?.close() }; advertised = null; listener?.close(); listener = null; activeListener.set(null); status(peer.id, "Peer unavailable; retrying") }
                    delay(if(peer.profile.host) 1_000L else 60_000L)
                }
            } finally { runCatching { advertised?.close() }; listener?.close(); activeClient.getAndSet(null)?.close(); status(peer.id, "Stopped") }
        }
        // Also clears key / pre-created socket if lazy worker never starts.
        _activeIds.update { it + peer.id }
        job.invokeOnCompletion { key.fill(0); existing?.close(); _activeIds.update { it - peer.id } }
        workers[peer.id] = Worker(job, activeListener,activeClient); job.start()
    }
    private suspend fun stopWorker(id: String) {
        val worker = workers.remove(id) ?: return
        worker.job.cancel(); runCatching { worker.server.getAndSet(null)?.close() }; runCatching { worker.client.getAndSet(null)?.close() }; worker.job.join(); status(id, "Stopped")
    }
    suspend fun stopPeer(id: String) = mutex.withLock { stopWorker(id) }
    suspend fun startPeer(id: String, pass: CharArray) = mutex.withLock {
        val profiles = withContext(Dispatchers.IO) { store.load(pass) }; publish(profiles)
        if(workers[id]?.job?.isActive != true) start(profiles.single { it.id == id })
    }
    suspend fun stopAll() = mutex.withLock { for(id in workers.keys.toList()) stopWorker(id) }
    suspend fun revoke(id: String, pass: CharArray) = mutex.withLock {
        withContext(Dispatchers.IO) { store.remove(id, pass) }; stopWorker(id)
        publish(withContext(Dispatchers.IO) { store.load(pass) })
    }
    suspend fun changeAddress(id: String, address: InetAddress, pass: CharArray) = mutex.withLock {
        withContext(Dispatchers.IO) { store.updateAddress(id, address, pass) }; stopWorker(id)
        val profiles = withContext(Dispatchers.IO) { store.load(pass) }; publish(profiles); start(profiles.single { it.id == id })
    }
}
