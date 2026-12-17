package com.household.alert.messaging

import android.util.Base64
import android.util.Log
import com.household.alert.audio.AudioPlaybackManager
import com.household.alert.crypto.PinCrypto
import com.household.alert.protocol.CustomAlert
import com.household.alert.protocol.HandshakeRequest
import com.household.alert.protocol.HandshakeResponse
import com.household.alert.protocol.HistoryAlert
import com.household.alert.protocol.PeerInfo
import com.household.alert.protocol.ProtocolConstants
import com.household.alert.protocol.WsMessage
import com.household.alert.storage.JsonDataStore
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.cio.CIOApplicationEngine
import io.ktor.server.engine.ApplicationEngine
import io.ktor.server.engine.embeddedServer
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.request.receiveText
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.pingPeriod
import io.ktor.server.websocket.timeout
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Embedded HTTP + WebSocket Server on port 8080 (Ktor CIO) matching
 * `windows-widget/src/messaging/mod.rs` endpoints:
 * - GET  /health
 * - POST /handshake
 * - POST /alert
 * - GET  /peers
 * - GET  /alerts
 * - WS   /ws?peer_id=<uuid>
 */
class HttpServer(
    private val dataStore: JsonDataStore,
    private val audioPlayback: AudioPlaybackManager,
    private val onIncomingAlert: suspend (HistoryAlert) -> Unit,
    private val onHouseSynced: suspend () -> Unit = {},
    private val onPeerActivity: suspend (peerId: String, srcIp: String) -> Unit = { _, _ -> }
) {
    companion object {
        private const val TAG = "DingHttpServer"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = ProtocolConstants.json
    private var engine: ApplicationEngine? = null
    private val activeWsSessions = ConcurrentHashMap<String, io.ktor.websocket.WebSocketSession>()

    fun start(port: Int = ProtocolConstants.API_PORT) {
        if (engine != null) return

        scope.launch {
            runCatching {
                val server = embeddedServer(CIO, port = port, host = "0.0.0.0") {
                    install(ContentNegotiation) {
                        json(this@HttpServer.json)
                    }
                    install(WebSockets) {
                        pingPeriod = Duration.ofSeconds(15)
                        timeout = Duration.ofSeconds(30)
                        maxFrameSize = Long.MAX_VALUE
                        masking = false
                    }
                    routing {
                        get("/health") {
                            call.respondText("OK")
                        }

                        post("/handshake") {
                            val body = call.receiveText()
                            val req = runCatching {
                                this@HttpServer.json.decodeFromString(HandshakeRequest.serializer(), body)
                            }.getOrNull()
                            if (req == null) {
                                call.respond(HttpStatusCode.BadRequest, "Invalid handshake payload")
                                return@post
                            }
                            val resp = handleHandshake(req)
                            call.respond(resp)
                        }

                        post("/alert") {
                            val body = call.receiveText()
                            val msg = runCatching {
                                this@HttpServer.json.decodeFromString(WsMessage.serializer(), body)
                            }.getOrNull()
                            if (msg == null) {
                                call.respond(HttpStatusCode.BadRequest, "Invalid alert payload")
                                return@post
                            }
                            val remoteIp = runCatching { call.request.local.remoteHost }.getOrDefault("")
                            scope.launch { handleIncomingMessage(msg, remoteIp) }
                            call.respondText("OK")
                        }

                        post("/house-update") {
                            val body = call.receiveText()
                            val sync = runCatching {
                                this@HttpServer.json.decodeFromString(WsMessage.HouseSync.serializer(), body)
                            }.getOrNull()
                            if (sync == null) {
                                call.respond(HttpStatusCode.BadRequest, "Invalid house sync payload")
                                return@post
                            }
                            val applied = dataStore.applyRemoteHouseSync(sync)
                            if (applied != null) {
                                scope.launch { onHouseSynced() }
                            }
                            call.respondText("OK")
                        }

                        get("/peers") {
                            val cfg = dataStore.loadConfig()
                            val peers = cfg.knownPeers.values.map { p ->
                                PeerInfo(
                                    peerId = p.peerId,
                                    peerName = p.peerName,
                                    peerType = p.peerType,
                                    apiPort = p.apiPort,
                                    wsPort = p.wsPort,
                                    lastSeen = p.lastSeen,
                                    isOnline = true,
                                    isSelf = false
                                )
                            }
                            call.respond(peers)
                        }

                        get("/alerts") {
                            val cfg = dataStore.loadConfig()
                            val alerts: List<CustomAlert> = cfg.customAlerts.values.toList()
                            call.respond(alerts)
                        }

                        webSocket("/ws") {
                            val peerId = call.request.queryParameters["peer_id"]
                            if (!peerId.isNullOrBlank()) {
                                activeWsSessions[peerId] = this
                            }
                            try {
                                for (frame in incoming) {
                                    if (frame is Frame.Text) {
                                        val msg = runCatching {
                                            this@HttpServer.json.decodeFromString(WsMessage.serializer(), frame.readText())
                                        }.getOrNull()
                                        if (msg != null) {
                                            scope.launch { handleIncomingMessage(msg) }
                                        }
                                    }
                                }
                            } finally {
                                if (!peerId.isNullOrBlank()) {
                                    activeWsSessions.remove(peerId)
                                }
                            }
                        }
                    }
                }
                engine = server
                server.start(wait = false)
                Log.i(TAG, "HTTP/WS server listening on 0.0.0.0:$port")
            }.onFailure { err ->
                Log.e(TAG, "Failed to start HTTP server on $port", err)
            }
        }
    }

    fun stop() {
        runCatching { (engine as? CIOApplicationEngine)?.stop(200, 500) }
        runCatching { engine?.stop(200, 500) }
        engine = null
    }

    suspend fun trySendOverActiveWs(peerId: String, msg: WsMessage): Boolean {
        val session = activeWsSessions[peerId] ?: return false
        return runCatching {
            val payload = json.encodeToString(WsMessage.serializer(), msg)
            session.send(Frame.Text(payload))
            true
        }.getOrElse {
            activeWsSessions.remove(peerId)
            false
        }
    }

    private suspend fun handleHandshake(req: HandshakeRequest): HandshakeResponse {
        val cfg = dataStore.loadConfig()
        val house = cfg.house ?: return HandshakeResponse(
            success = false,
            error = "No house configured"
        )

        if (!req.houseId.equals(house.houseId, ignoreCase = true)) {
            return HandshakeResponse(
                success = false,
                error = "Invalid house ID"
            )
        }

        if (!req.pinHash.equals(house.pinHash, ignoreCase = true)) {
            return HandshakeResponse(
                success = false,
                error = "Invalid PIN"
            )
        }

        val members = cfg.knownPeers.values.map { p ->
            PeerInfo(
                peerId = p.peerId,
                peerName = p.peerName,
                peerType = p.peerType,
                apiPort = p.apiPort,
                wsPort = p.wsPort,
                lastSeen = p.lastSeen,
                isOnline = true,
                isSelf = false
            )
        } + PeerInfo(
            peerId = cfg.selfPeer.peerId,
            peerName = cfg.selfPeer.peerName,
            peerType = cfg.selfPeer.peerType,
            apiPort = cfg.selfPeer.apiPort,
            wsPort = cfg.selfPeer.wsPort,
            lastSeen = Instant.now().toString(),
            isOnline = true,
            isSelf = false
        )

        return HandshakeResponse(
            success = true,
            sessionToken = PinCrypto.generateSessionToken(),
            houseName = house.houseName,
            ownerPeerId = house.ownerPeerId.takeIf { it.isNotBlank() },
            adminPeerIds = house.adminPeerIds,
            members = members,
            customAlerts = cfg.customAlerts
        )
    }

    private suspend fun handleIncomingMessage(msg: WsMessage, remoteIp: String = "") {
        val cfg = dataStore.loadConfig()
        val house = cfg.house ?: return
        val volume = cfg.settings.volume

        when (msg) {
            is WsMessage.Alert -> {
                if (msg.houseId != null && !msg.houseId.equals(house.houseId, ignoreCase = true)) {
                    Log.w(TAG, "Ignoring alert from mismatched house ${msg.houseId}")
                    return
                }
                if (msg.senderId != cfg.selfPeer.peerId && !cfg.knownPeers.containsKey(msg.senderId)) {
                    Log.w(TAG, "Ignoring alert from non-member peer ${msg.senderId}")
                    return
                }
                if (msg.senderId != cfg.selfPeer.peerId) {
                    onPeerActivity(msg.senderId, remoteIp)
                }

                val isUrgent = msg.urgent || msg.alertId == "urgent_10s"
                val shouldPlay = cfg.settings.autoPlay && !cfg.settings.muted && volume > 0f
                if (shouldPlay) {
                    runCatching {
                        when {
                            isUrgent -> audioPlayback.playUrgent10sAlert(volume)
                            msg.audioData.isEmpty() -> audioPlayback.playDefaultDing(volume)
                            else -> audioPlayback.playAudioBytes(msg.audioData, msg.format.name.lowercase(), volume)
                        }
                    }
                }
                val historyItem = HistoryAlert(
                    id = UUID.randomUUID().toString(),
                    senderId = msg.senderId,
                    senderName = msg.senderName,
                    type = if (isUrgent) "urgent" else "sound",
                    label = if (isUrgent) "Emergency" else msg.alertName,
                    timestamp = msg.timestamp,
                    audioData = if (msg.audioData.isEmpty()) null else Base64.encodeToString(msg.audioData, Base64.NO_WRAP)
                )
                dataStore.appendHistory(historyItem)
                onIncomingAlert(historyItem)
            }

            is WsMessage.VoiceClip -> {
                if (msg.houseId != null && !msg.houseId.equals(house.houseId, ignoreCase = true)) {
                    Log.w(TAG, "Ignoring voice clip from mismatched house ${msg.houseId}")
                    return
                }
                if (msg.senderId != cfg.selfPeer.peerId && !cfg.knownPeers.containsKey(msg.senderId)) {
                    Log.w(TAG, "Ignoring voice clip from non-member peer ${msg.senderId}")
                    return
                }
                if (msg.senderId != cfg.selfPeer.peerId) {
                    onPeerActivity(msg.senderId, remoteIp)
                }
                val shouldPlay = cfg.settings.autoPlay && !cfg.settings.muted && volume > 0f
                if (shouldPlay && msg.audioData.isNotEmpty()) {
                    runCatching {
                        audioPlayback.playAudioBytes(msg.audioData, msg.format.name.lowercase(), volume)
                    }
                }
                val historyItem = HistoryAlert(
                    id = UUID.randomUUID().toString(),
                    senderId = msg.senderId,
                    senderName = msg.senderName,
                    type = "voice",
                    label = "Voice Note",
                    timestamp = msg.timestamp,
                    audioData = Base64.encodeToString(msg.audioData, Base64.NO_WRAP)
                )
                dataStore.appendHistory(historyItem)
                onIncomingAlert(historyItem)
            }

            is WsMessage.HouseSync -> {
                val applied = dataStore.applyRemoteHouseSync(msg)
                if (applied != null) {
                    onHouseSynced()
                }
            }

            else -> Unit
        }
    }
}
