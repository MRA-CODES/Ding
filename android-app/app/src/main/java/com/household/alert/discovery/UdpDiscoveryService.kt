package com.household.alert.discovery

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.util.Log
import com.household.alert.protocol.DiscoveredPeer
import com.household.alert.protocol.DiscoveryMessage
import com.household.alert.protocol.PeerConfig
import com.household.alert.protocol.PeerType
import com.household.alert.protocol.ProtocolConstants
import com.household.alert.storage.JsonDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * Local-LAN UDP Broadcast Discovery Service on port 54321.
 * Exact wire-protocol match with `windows-widget/src/discovery/udp_listener.rs`.
 */
class UdpDiscoveryService(
    private val context: Context,
    private val dataStore: JsonDataStore,
    private val onPeersChanged: suspend () -> Unit
) {
    companion object {
        private const val TAG = "UdpDiscoveryService"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = ProtocolConstants.json
    private val discoveredMap = ConcurrentHashMap<String, DiscoveredPeer>()
    private val lastSeenMillisMap = ConcurrentHashMap<String, Long>()

    private val _discoveredPeers = MutableStateFlow<List<DiscoveredPeer>>(emptyList())
    val discoveredPeers: StateFlow<List<DiscoveredPeer>> = _discoveredPeers.asStateFlow()

    private var socket: DatagramSocket? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var connectivityManager: ConnectivityManager? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var listenerJob: Job? = null
    private var announcerJob: Job? = null
    private var burstJob: Job? = null

    fun start() {
        if (listenerJob?.isActive == true) return

        val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        runCatching {
            multicastLock = wifiManager?.createMulticastLock("ding_udp_discovery")?.apply {
                setReferenceCounted(false)
                acquire()
            }
            @Suppress("DEPRECATION")
            val mode = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wifiManager?.createWifiLock(mode, "ding_wifi_presence")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }

        registerNetworkCallback()

        runCatching {
            socket = DatagramSocket(null).apply {
                reuseAddress = true
                broadcast = true
                soTimeout = 1000
                bind(InetSocketAddress("0.0.0.0", ProtocolConstants.DISCOVERY_PORT))
            }
        }.onFailure { err ->
            Log.w(TAG, "Failed to bind UDP port ${ProtocolConstants.DISCOVERY_PORT}, trying ephemeral", err)
            runCatching {
                socket = DatagramSocket().apply {
                    broadcast = true
                    soTimeout = 1000
                }
            }
        }

        listenerJob = scope.launch {
            val buf = ByteArray(4096)
            while (isActive) {
                val sock = socket ?: break
                try {
                    val packet = DatagramPacket(buf, buf.size)
                    sock.receive(packet)
                    val payload = String(packet.data, 0, packet.length, Charsets.UTF_8)
                    val srcAddr = packet.address?.hostAddress ?: continue
                    val srcPort = packet.port
                    handleIncomingPacket(payload, srcAddr, srcPort)
                } catch (_: java.net.SocketTimeoutException) {
                    // Normal timeout loop
                } catch (e: Exception) {
                    if (isActive) {
                        Log.w(TAG, "UDP receive error: ${e.message}")
                        delay(200)
                    }
                }
            }
        }

        announcerJob = scope.launch {
            triggerPresenceBurst()
            while (isActive) {
                delay(ProtocolConstants.HEARTBEAT_INTERVAL_MS)
                pruneStalePeers()
                announce()
            }
        }
    }

    private fun registerNetworkCallback() {
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        connectivityManager = cm
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                Log.d(TAG, "Wi-Fi available — sending presence burst")
                triggerPresenceBurst()
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                triggerPresenceBurst()
            }

            override fun onLost(network: Network) {
                Log.d(TAG, "Wi-Fi lost — clearing live peer states")
                clearDiscoveredPeers()
                scope.launch { onPeersChanged() }
            }
        }
        networkCallback = cb
        runCatching { cm.registerNetworkCallback(request, cb) }
    }

    fun triggerPresenceBurst() {
        burstJob?.cancel()
        burstJob = scope.launch {
            repeat(3) { idx ->
                announce()
                broadcastDiscoverOnce()
                if (idx < 2) delay(350L)
            }
        }
    }

    private suspend fun broadcastDiscoverOnce() = withContext(Dispatchers.IO) {
        val cfg = dataStore.loadConfig()
        val discover = DiscoveryMessage.Discover(
            peerId = cfg.selfPeer.peerId,
            peerName = cfg.selfPeer.peerName,
            peerType = PeerType.ANDROID,
            apiPort = cfg.selfPeer.apiPort,
            wsPort = cfg.selfPeer.wsPort,
            timestamp = Instant.now().toString()
        )
        sendBroadcast(json.encodeToString(DiscoveryMessage.serializer(), discover))
    }

    private suspend fun pruneStalePeers() {
        val now = System.currentTimeMillis()
        val expired = lastSeenMillisMap.entries
            .filter { now - it.value > ProtocolConstants.PEER_STALE_TIMEOUT_MS }
            .map { it.key }
        if (expired.isEmpty()) return

        var changed = false
        for (peerId in expired) {
            lastSeenMillisMap.remove(peerId)
            if (discoveredMap.remove(peerId) != null) {
                changed = true
            }
        }
        if (changed) {
            _discoveredPeers.value = discoveredMap.values.toList()
            onPeersChanged()
        }
    }

    fun stop() {
        scope.launch { sendGoodbye() }
        networkCallback?.let { cb -> runCatching { connectivityManager?.unregisterNetworkCallback(cb) } }
        networkCallback = null
        burstJob?.cancel()
        listenerJob?.cancel()
        announcerJob?.cancel()
        runCatching { socket?.close() }
        socket = null
        runCatching {
            if (multicastLock?.isHeld == true) multicastLock?.release()
        }
        runCatching {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        }
        multicastLock = null
        wifiLock = null
    }

    suspend fun discoverPeers(timeoutMs: Long = 1600L): List<DiscoveredPeer> = withContext(Dispatchers.IO) {
        broadcastDiscoverOnce()
        announce()
        delay(timeoutMs)
        discoveredMap.values.toList()
    }

    suspend fun announce() = withContext(Dispatchers.IO) {
        val cfg = dataStore.loadConfig()
        val house = cfg.house ?: return@withContext
        val announce = DiscoveryMessage.Announce(
            houseId = house.houseId,
            houseName = house.houseName,
            peerId = cfg.selfPeer.peerId,
            peerName = cfg.selfPeer.peerName,
            peerType = PeerType.ANDROID,
            apiPort = cfg.selfPeer.apiPort,
            wsPort = cfg.selfPeer.wsPort,
            memberCount = cfg.knownPeers.size + 1,
            ownerPeerId = house.ownerPeerId.takeIf { it.isNotBlank() },
            adminPeerIds = house.adminPeerIds,
            timestamp = Instant.now().toString()
        )
        sendBroadcast(json.encodeToString(DiscoveryMessage.serializer(), announce))
    }

    suspend fun sendGoodbye() = withContext(Dispatchers.IO) {
        val cfg = dataStore.loadConfig()
        val house = cfg.house ?: return@withContext
        val goodbye = DiscoveryMessage.Goodbye(
            houseId = house.houseId,
            peerId = cfg.selfPeer.peerId,
            timestamp = Instant.now().toString()
        )
        sendBroadcast(json.encodeToString(DiscoveryMessage.serializer(), goodbye))
    }

    fun clearDiscoveredPeers() {
        lastSeenMillisMap.clear()
        discoveredMap.clear()
        _discoveredPeers.value = emptyList()
    }

    suspend fun markPeerAliveFromTraffic(peerId: String, srcIp: String) {
        val cfg = dataStore.loadConfig()
        val house = cfg.house ?: return
        val known = cfg.knownPeers[peerId] ?: return
        val now = Instant.now().toString()
        val wasOffline = !discoveredMap.containsKey(peerId)
        lastSeenMillisMap[peerId] = System.currentTimeMillis()
        discoveredMap[peerId] = DiscoveredPeer(
            peerId = peerId,
            peerName = known.peerName,
            peerType = known.peerType,
            apiPort = known.apiPort,
            wsPort = known.wsPort,
            apiAddr = srcIp.ifBlank { known.apiAddr },
            lastSeen = now,
            houseId = house.houseId,
            houseName = house.houseName,
            ownerPeerId = house.ownerPeerId,
            adminPeerIds = house.adminPeerIds
        )
        _discoveredPeers.value = discoveredMap.values.toList()
        if (wasOffline) {
            onPeersChanged()
        }
    }

    fun getDiscoveredPeersSnapshot(): List<DiscoveredPeer> = discoveredMap.values.toList()

    fun getCurrentWifiLabel(): String {
        val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val info = runCatching { wifiManager?.connectionInfo }.getOrNull()
        val ssid = info?.ssid?.trim('"')
        return if (!ssid.isNullOrBlank() && ssid != "<unknown ssid>") ssid else "Home Wi-Fi"
    }

    fun getLocalIpv4Address(): String {
        return runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { !it.isLoopback && it.isUp }
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { it is Inet4Address && !it.isLoopbackAddress && it.isSiteLocalAddress }
                ?.hostAddress
        }.getOrNull() ?: "127.0.0.1"
    }

    private suspend fun handleIncomingPacket(rawJson: String, srcIp: String, srcPort: Int) {
        val msg = runCatching {
            json.decodeFromString(DiscoveryMessage.serializer(), rawJson)
        }.getOrNull() ?: return

        val cfg = dataStore.loadConfig()

        when (msg) {
            is DiscoveryMessage.Discover -> {
                if (msg.peerId == cfg.selfPeer.peerId) return
                val house = cfg.house ?: return
                val announce = DiscoveryMessage.Announce(
                    houseId = house.houseId,
                    houseName = house.houseName,
                    peerId = cfg.selfPeer.peerId,
                    peerName = cfg.selfPeer.peerName,
                    peerType = PeerType.ANDROID,
                    apiPort = cfg.selfPeer.apiPort,
                    wsPort = cfg.selfPeer.wsPort,
                    memberCount = cfg.knownPeers.size + 1,
                    ownerPeerId = house.ownerPeerId.takeIf { it.isNotBlank() },
                    adminPeerIds = house.adminPeerIds,
                    timestamp = Instant.now().toString()
                )
                val bytes = json.encodeToString(DiscoveryMessage.serializer(), announce).toByteArray(Charsets.UTF_8)
                runCatching {
                    val replyAddr = InetAddress.getByName(srcIp)
                    socket?.send(DatagramPacket(bytes, bytes.size, replyAddr, srcPort))
                    if (srcPort != ProtocolConstants.DISCOVERY_PORT) {
                        socket?.send(DatagramPacket(bytes, bytes.size, replyAddr, ProtocolConstants.DISCOVERY_PORT))
                    }
                }
            }

            is DiscoveryMessage.Announce -> {
                if (msg.peerId == cfg.selfPeer.peerId) return
                if (cfg.house != null && msg.houseId != cfg.house.houseId) {
                    if (cfg.knownPeers.containsKey(msg.peerId)) {
                        dataStore.removePeer(msg.peerId)
                        lastSeenMillisMap.remove(msg.peerId)
                        discoveredMap.remove(msg.peerId)
                        _discoveredPeers.value = discoveredMap.values.toList()
                        onPeersChanged()
                    }
                    return
                }

                val now = Instant.now().toString()
                val previous = discoveredMap[msg.peerId]
                val wasKnownOnline = previous != null && previous.apiAddr == srcIp && previous.houseName == msg.houseName
                val peer = DiscoveredPeer(
                    peerId = msg.peerId,
                    peerName = msg.peerName,
                    peerType = msg.peerType,
                    apiPort = msg.apiPort,
                    wsPort = msg.wsPort,
                    apiAddr = srcIp,
                    lastSeen = now,
                    houseId = msg.houseId,
                    houseName = msg.houseName,
                    ownerPeerId = msg.ownerPeerId,
                    adminPeerIds = msg.adminPeerIds
                )
                lastSeenMillisMap[msg.peerId] = System.currentTimeMillis()
                discoveredMap[msg.peerId] = peer
                _discoveredPeers.value = discoveredMap.values.toList()

                if (cfg.house != null) {
                    val knownPeer = cfg.knownPeers[peer.peerId]
                    val ipOrPortChanged = knownPeer == null || knownPeer.apiAddr != srcIp || knownPeer.apiPort != peer.apiPort
                    if (ipOrPortChanged) {
                        dataStore.upsertPeer(
                            PeerConfig(
                                peerId = peer.peerId,
                                peerName = peer.peerName,
                                peerType = peer.peerType,
                                apiPort = peer.apiPort,
                                wsPort = peer.wsPort,
                                apiAddr = srcIp,
                                lastSeen = now
                            )
                        )
                    }
                    // Keep owner/admin/house name synced if announced by owner or admin
                    val msgFromAuthority = !msg.ownerPeerId.isNullOrBlank() && (
                        msg.peerId == msg.ownerPeerId || msg.adminPeerIds.contains(msg.peerId)
                    )
                    if (msgFromAuthority && (
                            cfg.house.houseName != msg.houseName ||
                                (cfg.house.ownerPeerId.isBlank() && !msg.ownerPeerId.isNullOrBlank()) ||
                                cfg.house.adminPeerIds != msg.adminPeerIds
                            )
                    ) {
                        dataStore.applyRemoteHouseSync(
                            com.household.alert.protocol.WsMessage.HouseSync(
                                houseId = msg.houseId,
                                houseName = msg.houseName,
                                ownerPeerId = msg.ownerPeerId.orEmpty(),
                                adminPeerIds = msg.adminPeerIds,
                                senderId = msg.peerId
                            )
                        )
                    }
                    if (!wasKnownOnline) {
                        onPeersChanged()
                    }
                }
            }

            is DiscoveryMessage.Heartbeat -> {
                val house = cfg.house ?: return
                if (msg.houseId != house.houseId || msg.peerId == cfg.selfPeer.peerId) return
                val existing = discoveredMap[msg.peerId]
                val now = Instant.now().toString()
                lastSeenMillisMap[msg.peerId] = System.currentTimeMillis()
                if (existing != null) {
                    discoveredMap[msg.peerId] = existing.copy(apiAddr = srcIp, lastSeen = now)
                    _discoveredPeers.value = discoveredMap.values.toList()
                } else {
                    // Resurrect previously offline known peer immediately
                    val known = cfg.knownPeers[msg.peerId]
                    discoveredMap[msg.peerId] = DiscoveredPeer(
                        peerId = msg.peerId,
                        peerName = known?.peerName ?: msg.peerName,
                        peerType = known?.peerType ?: PeerType.UNKNOWN,
                        apiPort = known?.apiPort ?: ProtocolConstants.API_PORT,
                        wsPort = known?.wsPort ?: ProtocolConstants.WS_PORT,
                        apiAddr = srcIp,
                        lastSeen = now,
                        houseId = house.houseId,
                        houseName = house.houseName,
                        ownerPeerId = house.ownerPeerId,
                        adminPeerIds = house.adminPeerIds
                    )
                    _discoveredPeers.value = discoveredMap.values.toList()
                    onPeersChanged()
                }
            }

            is DiscoveryMessage.Goodbye -> {
                val house = cfg.house ?: return
                if (msg.houseId != house.houseId) return
                lastSeenMillisMap.remove(msg.peerId)
                discoveredMap.remove(msg.peerId)
                _discoveredPeers.value = discoveredMap.values.toList()
                if (cfg.knownPeers.containsKey(msg.peerId)) {
                    dataStore.removePeer(msg.peerId)
                }
                onPeersChanged()
            }
        }
    }

    private fun sendBroadcast(payload: String) {
        val sock = socket ?: return
        val bytes = payload.toByteArray(Charsets.UTF_8)

        val targets = linkedSetOf(ProtocolConstants.DISCOVERY_BROADCAST_ADDR)
        runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { !it.isLoopback && it.isUp }
                .flatMap { it.interfaceAddresses }
                .mapNotNull { it.broadcast?.hostAddress }
                .forEach { targets.add(it) }
        }

        for (target in targets) {
            runCatching {
                val addr = InetAddress.getByName(target)
                sock.send(DatagramPacket(bytes, bytes.size, addr, ProtocolConstants.DISCOVERY_PORT))
            }
        }
    }
}
