package com.household.alert.discovery

import android.content.Context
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

    private val _discoveredPeers = MutableStateFlow<List<DiscoveredPeer>>(emptyList())
    val discoveredPeers: StateFlow<List<DiscoveredPeer>> = _discoveredPeers.asStateFlow()

    private var socket: DatagramSocket? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var listenerJob: Job? = null
    private var announcerJob: Job? = null

    fun start() {
        if (listenerJob?.isActive == true) return

        val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        runCatching {
            multicastLock = wifiManager?.createMulticastLock("ding_udp_discovery")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        }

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
            announce()
            while (isActive) {
                delay(ProtocolConstants.HEARTBEAT_INTERVAL_MS)
                announce()
            }
        }
    }

    fun stop() {
        scope.launch { sendGoodbye() }
        listenerJob?.cancel()
        announcerJob?.cancel()
        runCatching { socket?.close() }
        socket = null
        runCatching {
            if (multicastLock?.isHeld == true) multicastLock?.release()
        }
        multicastLock = null
    }

    suspend fun discoverPeers(timeoutMs: Long = 2000L): List<DiscoveredPeer> = withContext(Dispatchers.IO) {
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
        discoveredMap.clear()
        _discoveredPeers.value = emptyList()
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
                    timestamp = Instant.now().toString()
                )
                val bytes = json.encodeToString(DiscoveryMessage.serializer(), announce).toByteArray(Charsets.UTF_8)
                runCatching {
                    val replyAddr = InetAddress.getByName(srcIp)
                    socket?.send(DatagramPacket(bytes, bytes.size, replyAddr, srcPort))
                    // Also send to standard discovery port in case peer listens on 54321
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
                        discoveredMap.remove(msg.peerId)
                        _discoveredPeers.value = discoveredMap.values.toList()
                        onPeersChanged()
                    }
                    return
                }

                val now = Instant.now().toString()
                val peer = DiscoveredPeer(
                    peerId = msg.peerId,
                    peerName = msg.peerName,
                    peerType = msg.peerType,
                    apiPort = msg.apiPort,
                    wsPort = msg.wsPort,
                    apiAddr = srcIp,
                    lastSeen = now,
                    houseId = msg.houseId,
                    houseName = msg.houseName
                )
                discoveredMap[msg.peerId] = peer
                _discoveredPeers.value = discoveredMap.values.toList()

                if (cfg.house != null) {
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
                    onPeersChanged()
                }
            }

            is DiscoveryMessage.Heartbeat -> {
                val house = cfg.house ?: return
                if (msg.houseId != house.houseId || msg.peerId == cfg.selfPeer.peerId) return
                val existing = discoveredMap[msg.peerId]
                val now = Instant.now().toString()
                if (existing != null) {
                    discoveredMap[msg.peerId] = existing.copy(lastSeen = now)
                    _discoveredPeers.value = discoveredMap.values.toList()
                }
                onPeersChanged()
            }

            is DiscoveryMessage.Goodbye -> {
                val house = cfg.house ?: return
                if (msg.houseId != house.houseId) return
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
