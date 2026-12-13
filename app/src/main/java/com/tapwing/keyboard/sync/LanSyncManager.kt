// SPDX-License-Identifier: GPL-3.0-or-later

package com.tapwing.keyboard.sync

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.SystemClock
import com.tapwing.keyboard.data.TapwingPreferencesRepository
import com.tapwing.keyboard.data.TapwingPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

enum class LanSyncStateKind {
    DISABLED,
    IDLE,
    NO_LOCAL_NETWORK,
    LISTENING,
    SYNCING,
    SYNCED,
    PEER_UNREACHABLE
}

data class LanSyncUiStatus(
    val syncEnabled: Boolean = false,
    val stateKind: LanSyncStateKind = LanSyncStateKind.DISABLED,
    val localDeviceName: String = "",
    val localHost: String = "",
    val listeningPort: Int = 0,
    val peers: List<PairedSyncPeer> = emptyList(),
    val activePairingPayload: SyncPairingPayload? = null,
    val lastSyncEpochMs: Long = 0L,
    val lastAppliedChanges: Int = 0,
    val statusDetail: String = ""
)

/**
 * Coordinates cloud-free LAN multi-device settings synchronization:
 * - Zero cloud servers, zero accounts, zero internet payloads
 * - mDNS/NSD discovery (`_tapwingsync._tcp.`) + direct last-known-LAN-IP fallback
 * - E2E encrypted transport via [LanSyncTransport] + field-level LWW merge via [SyncStateEngine]
 * - Battery-safe burst windows triggered by settings edits or throttled IME resume
 */
class LanSyncManager private constructor(private val appContext: Context) {

    private val prefsRepo = TapwingPreferencesRepository.getInstance(appContext)
    private val peerStore = SyncPeerStore(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val nsdExecutor = Executors.newSingleThreadExecutor()
    private val nsdManager: NsdManager? =
        runCatching { appContext.getSystemService(NsdManager::class.java) }.getOrNull()

    private val applyingRemotePrefs = AtomicBoolean(false)
    @Volatile
    private var uiSettingsActive = false
    @Volatile
    private var registeredServiceName: String? = null
    @Volatile
    private var registrationListener: NsdManager.RegistrationListener? = null
    @Volatile
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    @Volatile
    private var burstStopJob: Job? = null
    @Volatile
    private var lastImeCatchupElapsedMs: Long = -1L

    private val _status = MutableStateFlow(LanSyncUiStatus())
    val status: StateFlow<LanSyncUiStatus> = _status.asStateFlow()

    private val transport = LanSyncTransport(
        object : LanSyncTransport.Delegate {
            override fun localIdentity(): LocalSyncIdentity =
                peerStore.loadSnapshot()?.identity ?: LocalSyncIdentity("uninitialized", "Tapwing", "", "")

            override fun isSyncEnabled(): Boolean = peerStore.isSyncEnabled()

            override fun findPeer(deviceId: String): PairedSyncPeer? = peerStore.findPeer(deviceId)

            override fun onPeerPaired(peer: PairedSyncPeer) {
                peerStore.upsertPeer(peer)
                scope.launch {
                    val currentPrefs = runCatching { prefsRepo.prefsFlow.first() }.getOrNull()
                    if (currentPrefs != null) {
                        val snap = peerStore.loadSnapshot()
                        if (snap != null && snap.fieldStates.isEmpty()) {
                            peerStore.updateFieldStates(
                                SyncStateEngine.initializeFromPrefs(currentPrefs, snap.identity.deviceId)
                            )
                        }
                    }
                    refreshStatus(LanSyncStateKind.LISTENING)
                    triggerImmediateSyncWithPeer(peer.deviceId)
                }
            }

            override fun onExchangeState(
                peerId: String,
                remoteHost: String,
                remoteListenPort: Int,
                remoteState: Map<String, SyncFieldState>
            ): Map<String, SyncFieldState> {
                val snap = peerStore.loadSnapshot() ?: return emptyMap()
                val basePrefs = runCatching {
                    kotlinx.coroutines.runBlocking { prefsRepo.prefsFlow.first() }
                }.getOrDefault(TapwingPrefs())
                val currentLocalState = snap.fieldStates.ifEmpty {
                    SyncStateEngine.initializeFromPrefs(basePrefs, snap.identity.deviceId)
                }
                val merged = SyncStateEngine.mergeRemote(currentLocalState, remoteState, basePrefs)
                peerStore.updateFieldStates(merged.mergedState)
                val now = System.currentTimeMillis()
                peerStore.markPeerSynced(peerId, remoteHost, remoteListenPort, now)
                if (merged.appliedRemoteFields > 0) {
                    applyMergedPrefsSafely(merged.mergedPrefs)
                }
                refreshStatus(
                    kind = LanSyncStateKind.SYNCED,
                    lastSyncMs = now,
                    appliedChanges = merged.appliedRemoteFields
                )
                return merged.mergedState
            }

            override fun onRemoteUnpaired(peerId: String) {
                peerStore.removePeer(peerId)
                refreshStatus(LanSyncStateKind.IDLE)
            }
        }
    )

    fun refreshStatusFromDisk() {
        scope.launch {
            val snap = peerStore.loadSnapshot()
            if (snap == null) {
                _status.value = LanSyncUiStatus(syncEnabled = false, stateKind = LanSyncStateKind.DISABLED)
                return@launch
            }
            val kind = when {
                !snap.syncEnabled -> LanSyncStateKind.DISABLED
                !hasLocalNetwork() -> LanSyncStateKind.NO_LOCAL_NETWORK
                transport.listeningPort > 0 -> LanSyncStateKind.LISTENING
                else -> LanSyncStateKind.IDLE
            }
            refreshStatus(kind)
        }
    }

    fun setSyncEnabled(enabled: Boolean) {
        scope.launch {
            val currentPrefs = runCatching { prefsRepo.prefsFlow.first() }.getOrDefault(TapwingPrefs())
            val snap = peerStore.setSyncEnabled(enabled) ?: return@launch
            if (enabled) {
                if (snap.fieldStates.isEmpty()) {
                    peerStore.updateFieldStates(
                        SyncStateEngine.initializeFromPrefs(currentPrefs, snap.identity.deviceId)
                    )
                }
                startActiveWindow(forceSync = true)
            } else {
                stopActiveWindow()
            }
            refreshStatus(
                if (enabled) LanSyncStateKind.LISTENING else LanSyncStateKind.DISABLED
            )
        }
    }

    fun onSyncScreenResumed() {
        uiSettingsActive = true
        scope.launch {
            val snap = peerStore.loadSnapshot() ?: return@launch
            if (snap.syncEnabled) {
                startActiveWindow(forceSync = true)
            } else {
                refreshStatus(LanSyncStateKind.DISABLED)
            }
        }
    }

    fun onSyncScreenPaused() {
        uiSettingsActive = false
        scope.launch {
            if (!peerStore.isSyncEnabled() || peerStore.listPeers().isEmpty()) {
                stopActiveWindow()
            } else {
                scheduleBurstStop(UI_GRACE_STOP_MS)
            }
        }
    }

    fun onLocalPrefsUpdated(nextPrefs: TapwingPrefs) {
        if (applyingRemotePrefs.get()) return
        scope.launch {
            val snap = peerStore.loadSnapshot() ?: return@launch
            val nextStates = SyncStateEngine.recordLocalChanges(
                currentState = snap.fieldStates,
                nextPrefs = nextPrefs,
                localDeviceId = snap.identity.deviceId
            )
            peerStore.updateFieldStates(nextStates)
            if (snap.syncEnabled && snap.peers.isNotEmpty() && hasLocalNetwork()) {
                startBurstSync(CHANGE_BURST_MS)
            }
        }
    }

    fun onImeOpenedIfThrottled() {
        val nowElapsed = SystemClock.elapsedRealtime()
        if (lastImeCatchupElapsedMs >= 0L && nowElapsed - lastImeCatchupElapsedMs < IME_SYNC_COOLDOWN_MS) {
            return
        }
        lastImeCatchupElapsedMs = nowElapsed
        scope.launch {
            val snap = peerStore.loadSnapshot() ?: return@launch
            if (!snap.syncEnabled || snap.peers.isEmpty() || !hasLocalNetwork()) return@launch
            startBurstSync(IME_BURST_MS)
        }
    }

    fun generateQrPairingOffer() {
        scope.launch {
            val snap = peerStore.loadSnapshot() ?: return@launch
            if (!snap.syncEnabled) {
                peerStore.setSyncEnabled(true)
            }
            if (!hasLocalNetwork()) {
                refreshStatus(LanSyncStateKind.NO_LOCAL_NETWORK)
                return@launch
            }
            val port = transport.start(0)
            startNsdAdvertising(snap.identity)
            val offer = transport.publishPairingOffer(SyncPairingPayload.DEFAULT_TTL_MS)
            val host = findLocalLanIpv4()
            if (host.isBlank()) {
                refreshStatus(LanSyncStateKind.NO_LOCAL_NETWORK)
                return@launch
            }
            val payload = SyncPairingPayload(
                version = 1,
                deviceId = snap.identity.deviceId,
                deviceName = snap.identity.deviceName,
                publicKeyB64 = snap.identity.publicKeyB64,
                host = host,
                port = port,
                oneTimeToken = offer.token,
                expiresAtEpochMs = offer.expiresAtEpochMs
            )
            refreshStatus(LanSyncStateKind.LISTENING, pairingPayload = payload)
        }
    }

    fun pairFromUri(rawUri: String, onResult: (Result<String>) -> Unit) {
        scope.launch {
            val parsed = SyncPairingPayload.parse(rawUri)
            if (parsed == null) {
                onResult(Result.failure(IllegalArgumentException("Ungültiger Pairing-QR-Code")))
                return@launch
            }
            val snap = peerStore.loadSnapshot()
            if (snap == null) {
                onResult(Result.failure(IllegalStateException("Gerät noch gesperrt")))
                return@launch
            }
            if (!snap.syncEnabled) {
                peerStore.setSyncEnabled(true)
            }
            val port = transport.start(0)
            val res = transport.pairWithRemote(parsed, snap.identity, port)
            res.fold(
                onSuccess = { peer ->
                    peerStore.upsertPeer(peer)
                    val currentPrefs = runCatching { prefsRepo.prefsFlow.first() }.getOrDefault(TapwingPrefs())
                    if (snap.fieldStates.isEmpty()) {
                        peerStore.updateFieldStates(
                            SyncStateEngine.initializeFromPrefs(currentPrefs, snap.identity.deviceId)
                        )
                    }
                    refreshStatus(LanSyncStateKind.LISTENING)
                    triggerImmediateSyncWithPeer(peer.deviceId)
                    onResult(Result.success(peer.deviceName))
                },
                onFailure = { err ->
                    refreshStatus(LanSyncStateKind.PEER_UNREACHABLE, detail = err.message.orEmpty())
                    onResult(Result.failure(err))
                }
            )
        }
    }

    fun syncNow() {
        scope.launch {
            val snap = peerStore.loadSnapshot() ?: return@launch
            if (!snap.syncEnabled) return@launch
            if (!hasLocalNetwork()) {
                refreshStatus(LanSyncStateKind.NO_LOCAL_NETWORK)
                return@launch
            }
            startActiveWindow(forceSync = true)
        }
    }

    fun unpairPeer(deviceId: String) {
        scope.launch {
            val snap = peerStore.loadSnapshot() ?: return@launch
            val target = snap.peers.firstOrNull { it.deviceId == deviceId }
            peerStore.removePeer(deviceId)
            if (target != null && target.lastHost.isNotBlank() && target.lastPort > 0) {
                transport.notifyUnpair(target, target.lastHost, target.lastPort, snap.identity)
            }
            refreshStatus(if (snap.syncEnabled) LanSyncStateKind.IDLE else LanSyncStateKind.DISABLED)
        }
    }

    fun unpairAll() {
        scope.launch {
            val snap = peerStore.loadSnapshot() ?: return@launch
            snap.peers.forEach { target ->
                if (target.lastHost.isNotBlank() && target.lastPort > 0) {
                    transport.notifyUnpair(target, target.lastHost, target.lastPort, snap.identity)
                }
            }
            peerStore.clearAllPeers()
            transport.clearPairingOffer()
            refreshStatus(if (snap.syncEnabled) LanSyncStateKind.IDLE else LanSyncStateKind.DISABLED)
        }
    }

    fun stopActiveWindow() {
        burstStopJob?.cancel()
        burstStopJob = null
        stopNsdDiscovery()
        stopNsdAdvertising()
        transport.stop()
        scope.launch {
            val enabled = peerStore.isSyncEnabled()
            refreshStatus(if (enabled) LanSyncStateKind.IDLE else LanSyncStateKind.DISABLED)
        }
    }

    private fun startBurstSync(durationMs: Long) {
        startActiveWindow(forceSync = true)
        scheduleBurstStop(durationMs)
    }

    private fun scheduleBurstStop(durationMs: Long) {
        burstStopJob?.cancel()
        burstStopJob = scope.launch {
            delay(durationMs)
            if (!uiSettingsActive && transport.currentPairingOffer() == null) {
                stopActiveWindow()
            }
        }
    }

    private fun startActiveWindow(forceSync: Boolean) {
        val snap = peerStore.loadSnapshot() ?: return
        if (!snap.syncEnabled) return
        if (!hasLocalNetwork()) {
            refreshStatus(LanSyncStateKind.NO_LOCAL_NETWORK)
            return
        }
        transport.start(0)
        startNsdAdvertising(snap.identity)
        startNsdDiscovery()
        refreshStatus(LanSyncStateKind.LISTENING)
        if (forceSync && snap.peers.isNotEmpty()) {
            syncAllKnownPeers()
        }
    }

    private fun syncAllKnownPeers() {
        val snap = peerStore.loadSnapshot() ?: return
        if (snap.peers.isEmpty()) return
        refreshStatus(LanSyncStateKind.SYNCING)
        var anyReachable = false
        var latestSyncMs = _status.value.lastSyncEpochMs
        var totalApplied = 0
        for (peer in snap.peers) {
            if (peer.lastHost.isBlank() || peer.lastPort !in 1..65535) continue
            val synced = exchangeWithPeer(peer, peer.lastHost, peer.lastPort)
            if (synced >= 0) {
                anyReachable = true
                latestSyncMs = maxOf(latestSyncMs, System.currentTimeMillis())
                totalApplied += synced
            }
        }
        refreshStatus(
            kind = if (anyReachable) LanSyncStateKind.SYNCED else LanSyncStateKind.PEER_UNREACHABLE,
            lastSyncMs = latestSyncMs,
            appliedChanges = totalApplied
        )
    }

    private fun triggerImmediateSyncWithPeer(peerId: String) {
        val snap = peerStore.loadSnapshot() ?: return
        val peer = snap.peers.firstOrNull { it.deviceId == peerId } ?: return
        if (peer.lastHost.isBlank() || peer.lastPort !in 1..65535) return
        val applied = exchangeWithPeer(peer, peer.lastHost, peer.lastPort)
        if (applied >= 0) {
            refreshStatus(LanSyncStateKind.SYNCED, lastSyncMs = System.currentTimeMillis(), appliedChanges = applied)
        }
    }

    private fun exchangeWithPeer(peer: PairedSyncPeer, host: String, port: Int): Int {
        val snap = peerStore.loadSnapshot() ?: return -1
        val basePrefs = runCatching {
            kotlinx.coroutines.runBlocking { prefsRepo.prefsFlow.first() }
        }.getOrDefault(TapwingPrefs())
        val localState = snap.fieldStates.ifEmpty {
            SyncStateEngine.initializeFromPrefs(basePrefs, snap.identity.deviceId)
        }
        val listenPort = transport.listeningPort
        val remoteState = transport.syncWithPeer(peer, host, port, snap.identity, listenPort, localState)
            .getOrNull() ?: return -1

        val merged = SyncStateEngine.mergeRemote(localState, remoteState, basePrefs)
        peerStore.updateFieldStates(merged.mergedState)
        val now = System.currentTimeMillis()
        peerStore.markPeerSynced(peer.deviceId, host, port, now)
        if (merged.appliedRemoteFields > 0) {
            applyMergedPrefsSafely(merged.mergedPrefs)
        }
        return merged.appliedRemoteFields
    }

    private fun applyMergedPrefsSafely(mergedPrefs: TapwingPrefs) {
        scope.launch {
            applyingRemotePrefs.set(true)
            try {
                prefsRepo.update { current ->
                    mergedPrefs.copy(
                        personalProfile = current.personalProfile,
                        snippetUserName = current.snippetUserName,
                        snippetUserEmail = current.snippetUserEmail,
                        consentedCloudProviders = current.consentedCloudProviders
                    )
                }
            } finally {
                applyingRemotePrefs.set(false)
            }
        }
    }

    private fun startNsdAdvertising(identity: LocalSyncIdentity) {
        val mgr = nsdManager ?: return
        val port = transport.listeningPort
        if (port <= 0 || registrationListener != null) return
        val desiredName = "$SERVICE_PREFIX${identity.deviceId.take(8)}"
        val serviceInfo = NsdServiceInfo().apply {
            serviceName = desiredName
            serviceType = SERVICE_TYPE
            setPort(port)
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {
                registeredServiceName = info.serviceName
            }
            override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                registrationListener = null
            }
            override fun onServiceUnregistered(info: NsdServiceInfo) {
                registeredServiceName = null
            }
            override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) = Unit
        }
        registrationListener = listener
        runCatching { mgr.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, listener) }
            .onFailure { registrationListener = null }
    }

    private fun stopNsdAdvertising() {
        val mgr = nsdManager ?: return
        val listener = registrationListener ?: return
        registrationListener = null
        runCatching { mgr.unregisterService(listener) }
    }

    private fun startNsdDiscovery() {
        val mgr = nsdManager ?: return
        if (discoveryListener != null) return
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) = Unit
            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                val name = serviceInfo.serviceName.orEmpty()
                if (!name.startsWith(SERVICE_PREFIX) || name == registeredServiceName) return
                resolveDiscoveredService(serviceInfo)
            }
            override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                discoveryListener = null
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                discoveryListener = null
            }
        }
        discoveryListener = listener
        runCatching { mgr.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }
            .onFailure { discoveryListener = null }
    }

    private fun stopNsdDiscovery() {
        val mgr = nsdManager ?: return
        val listener = discoveryListener ?: return
        discoveryListener = null
        runCatching { mgr.stopServiceDiscovery(listener) }
    }

    private fun resolveDiscoveredService(serviceInfo: NsdServiceInfo) {
        val mgr = nsdManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            var callbackRef: NsdManager.ServiceInfoCallback? = null
            val cb = object : NsdManager.ServiceInfoCallback {
                override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) = Unit
                override fun onServiceUpdated(updated: NsdServiceInfo) {
                    val host = updated.hostAddresses.firstOrNull { LanSyncTransport.isPrivateLanOrLoopback(it) }
                        ?: return
                    val port = updated.port
                    onPeerEndpointDiscovered(updated.serviceName.orEmpty(), host.hostAddress.orEmpty(), port)
                    callbackRef?.let { ref -> runCatching { mgr.unregisterServiceInfoCallback(ref) } }
                }
                override fun onServiceLost() = Unit
                override fun onServiceInfoCallbackUnregistered() = Unit
            }
            callbackRef = cb
            runCatching { mgr.registerServiceInfoCallback(serviceInfo, nsdExecutor, cb) }
        } else {
            @Suppress("DEPRECATION")
            runCatching {
                mgr.resolveService(
                    serviceInfo,
                    object : NsdManager.ResolveListener {
                        override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = Unit
                        override fun onServiceResolved(resolved: NsdServiceInfo) {
                            @Suppress("DEPRECATION")
                            val host = resolved.host ?: return
                            if (!LanSyncTransport.isPrivateLanOrLoopback(host)) return
                            onPeerEndpointDiscovered(resolved.serviceName.orEmpty(), host.hostAddress.orEmpty(), resolved.port)
                        }
                    }
                )
            }
        }
    }

    private fun onPeerEndpointDiscovered(serviceName: String, host: String, port: Int) {
        if (host.isBlank() || port !in 1..65535) return
        val prefix = serviceName.removePrefix(SERVICE_PREFIX)
        scope.launch {
            val snap = peerStore.loadSnapshot() ?: return@launch
            if (!snap.syncEnabled) return@launch
            val match = snap.peers.firstOrNull { it.deviceId.startsWith(prefix) } ?: return@launch
            peerStore.updatePeerEndpoint(match.deviceId, host, port, System.currentTimeMillis())
            val applied = exchangeWithPeer(match, host, port)
            if (applied >= 0) {
                refreshStatus(LanSyncStateKind.SYNCED, lastSyncMs = System.currentTimeMillis(), appliedChanges = applied)
            }
        }
    }

    private fun refreshStatus(
        kind: LanSyncStateKind,
        lastSyncMs: Long = _status.value.lastSyncEpochMs,
        appliedChanges: Int = _status.value.lastAppliedChanges,
        pairingPayload: SyncPairingPayload? = null,
        detail: String = ""
    ) {
        val snap = peerStore.loadSnapshot()
        val offer = transport.currentPairingOffer()
        val resolvedPayload = pairingPayload ?: _status.value.activePairingPayload?.takeIf { offer != null }
        val maxPeerSync = snap?.peers?.maxOfOrNull { it.lastSyncMs } ?: 0L
        _status.value = LanSyncUiStatus(
            syncEnabled = snap?.syncEnabled ?: false,
            stateKind = kind,
            localDeviceName = snap?.identity?.deviceName.orEmpty(),
            localHost = findLocalLanIpv4(),
            listeningPort = transport.listeningPort,
            peers = snap?.peers.orEmpty(),
            activePairingPayload = resolvedPayload,
            lastSyncEpochMs = maxOf(lastSyncMs, maxPeerSync),
            lastAppliedChanges = appliedChanges,
            statusDetail = detail
        )
    }

    private fun hasLocalNetwork(): Boolean {
        val cm = runCatching { appContext.getSystemService(ConnectivityManager::class.java) }.getOrNull()
        val active = cm?.activeNetwork ?: return findLocalLanIpv4().isNotBlank()
        val caps = cm.getNetworkCapabilities(active) ?: return findLocalLanIpv4().isNotBlank()
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
            findLocalLanIpv4().isNotBlank()
    }

    private fun findLocalLanIpv4(): String = runCatching {
        val interfaces = NetworkInterface.getNetworkInterfaces() ?: return ""
        var fallbackSiteLocal = ""
        while (interfaces.hasMoreElements()) {
            val iface = interfaces.nextElement()
            if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
            val addrs = iface.inetAddresses
            while (addrs.hasMoreElements()) {
                val addr: InetAddress = addrs.nextElement()
                if (!addr.isLoopbackAddress && addr is Inet4Address && addr.isSiteLocalAddress) {
                    val host = addr.hostAddress.orEmpty()
                    if (iface.name.startsWith("wlan") || iface.name.startsWith("eth")) {
                        return host
                    }
                    if (fallbackSiteLocal.isEmpty()) fallbackSiteLocal = host
                }
            }
        }
        fallbackSiteLocal
    }.getOrDefault("")

    companion object {
        private const val SERVICE_TYPE = "_tapwingsync._tcp."
        private const val SERVICE_PREFIX = "tapwing-"
        private const val CHANGE_BURST_MS = 12_000L
        private const val IME_BURST_MS = 8_000L
        private const val UI_GRACE_STOP_MS = 20_000L
        private const val IME_SYNC_COOLDOWN_MS = 5L * 60L * 1000L

        @SuppressLint("StaticFieldLeak")
        @Volatile
        private var instance: LanSyncManager? = null

        fun getInstance(context: Context): LanSyncManager {
            val appCtx = context.applicationContext
            return instance ?: synchronized(this) {
                instance ?: LanSyncManager(appCtx).also { instance = it }
            }
        }
    }
}
