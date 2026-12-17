package com.household.alert.messaging

import com.household.alert.crypto.PinCrypto
import com.household.alert.protocol.AudioFormat
import com.household.alert.protocol.CustomAlert
import com.household.alert.protocol.DiscoveredPeer
import com.household.alert.protocol.HandshakeRequest
import com.household.alert.protocol.HandshakeResponse
import com.household.alert.protocol.PeerType
import com.household.alert.protocol.ProtocolConstants
import com.household.alert.protocol.WsMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.Instant
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Outbound HTTP/WebSocket peer communication client matching `windows-widget`.
 */
class PeerClient(private val httpServer: HttpServer) {
    private val json = ProtocolConstants.json
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private val client = OkHttpClient.Builder()
        .connectTimeout(1200, TimeUnit.MILLISECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .writeTimeout(4, TimeUnit.SECONDS)
        .build()

    companion object {
        fun friendlyError(err: Throwable?, deviceName: String? = null): String {
            val label = deviceName?.takeIf { it.isNotBlank() }
            if (err == null) {
                return if (label != null) "$label is offline" else "Device offline"
            }
            val msg = err.message.orEmpty()
            val isNetworkDown = err is ConnectException ||
                err is SocketTimeoutException ||
                err is NoRouteToHostException ||
                err is UnknownHostException ||
                (err is IOException && msg.contains("failed to connect", ignoreCase = true)) ||
                msg.contains("failed to connect", ignoreCase = true) ||
                msg.contains("ECONNREFUSED", ignoreCase = true) ||
                msg.contains("EHOSTUNREACH", ignoreCase = true) ||
                msg.contains("ENETUNREACH", ignoreCase = true) ||
                msg.contains("timed out", ignoreCase = true) ||
                msg.contains("Peer IP address unknown", ignoreCase = true)

            return if (isNetworkDown) {
                if (label != null) "$label is offline" else "Device offline"
            } else {
                msg.ifBlank { if (label != null) "$label is offline" else "Device offline" }
            }
        }
    }

    suspend fun handshake(
        target: DiscoveredPeer,
        selfPeerId: String,
        deviceName: String,
        pin: String
    ): Result<HandshakeResponse> = withContext(Dispatchers.IO) {
        runCatching {
            val pinHash = PinCrypto.hashPin(pin, target.houseId, PinCrypto.uuidToBytes(target.houseId))
            val reqPayload = HandshakeRequest(
                houseId = target.houseId,
                peerId = selfPeerId,
                peerName = deviceName,
                peerType = PeerType.ANDROID,
                pinHash = pinHash,
                timestamp = Instant.now().toString(),
                nonce = UUID.randomUUID().toString()
            )
            val bodyStr = json.encodeToString(HandshakeRequest.serializer(), reqPayload)
            val request = Request.Builder()
                .url("http://${target.apiAddr}:${target.apiPort}/handshake")
                .post(bodyStr.toRequestBody(jsonMediaType))
                .build()

            client.newCall(request).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    error("HTTP ${resp.code}: $raw")
                }
                json.decodeFromString(HandshakeResponse.serializer(), raw)
            }
        }
    }

    suspend fun sendDefaultAlert(
        targetPeerId: String,
        targetAddr: String,
        targetPort: Int,
        senderId: String,
        senderName: String,
        houseId: String? = null
    ): Result<Unit> {
        val msg = WsMessage.Alert(
            alertId = "default",
            alertName = "Default Alert",
            audioData = ByteArray(0),
            format = AudioFormat.WAV,
            senderId = senderId,
            senderName = senderName,
            houseId = houseId,
            urgent = false,
            durationMs = 0,
            timestamp = Instant.now().toString(),
            nonce = UUID.randomUUID().toString()
        )
        return dispatchMessage(targetPeerId, targetAddr, targetPort, msg)
    }

    suspend fun sendUrgentAlert(
        targetPeerId: String,
        targetAddr: String,
        targetPort: Int,
        senderId: String,
        senderName: String,
        houseId: String? = null
    ): Result<Unit> {
        val msg = WsMessage.Alert(
            alertId = "urgent_10s",
            alertName = "Emergency",
            audioData = ByteArray(0),
            format = AudioFormat.WAV,
            senderId = senderId,
            senderName = senderName,
            houseId = houseId,
            urgent = true,
            durationMs = 10_000,
            timestamp = Instant.now().toString(),
            nonce = UUID.randomUUID().toString()
        )
        return dispatchMessage(targetPeerId, targetAddr, targetPort, msg)
    }

    suspend fun sendHouseSync(
        targetAddr: String,
        targetPort: Int,
        sync: WsMessage.HouseSync
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (targetAddr.isBlank()) return@withContext Result.failure(ConnectException("Device offline"))
        runCatching {
            val payload = json.encodeToString(WsMessage.HouseSync.serializer(), sync)
            val request = Request.Builder()
                .url("http://$targetAddr:$targetPort/house-update")
                .post(payload.toRequestBody(jsonMediaType))
                .build()
            client.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    error("HTTP ${resp.code}")
                }
            }
        }
    }

    suspend fun sendCustomAlert(
        targetPeerId: String,
        targetAddr: String,
        targetPort: Int,
        senderId: String,
        senderName: String,
        alert: CustomAlert,
        houseId: String? = null
    ): Result<Unit> {
        val msg = WsMessage.Alert(
            alertId = alert.id,
            alertName = alert.name,
            audioData = alert.audioData,
            format = alert.format,
            senderId = senderId,
            senderName = senderName,
            houseId = houseId,
            timestamp = Instant.now().toString(),
            nonce = UUID.randomUUID().toString()
        )
        return dispatchMessage(targetPeerId, targetAddr, targetPort, msg)
    }

    suspend fun sendVoiceClip(
        targetPeerId: String,
        targetAddr: String,
        targetPort: Int,
        senderId: String,
        senderName: String,
        wavBytes: ByteArray,
        durationMs: Int,
        houseId: String? = null
    ): Result<Unit> {
        val msg = WsMessage.VoiceClip(
            clipId = UUID.randomUUID().toString(),
            audioData = wavBytes,
            format = AudioFormat.WAV,
            durationMs = durationMs,
            senderId = senderId,
            senderName = senderName,
            houseId = houseId,
            timestamp = Instant.now().toString(),
            nonce = UUID.randomUUID().toString()
        )
        return dispatchMessage(targetPeerId, targetAddr, targetPort, msg)
    }

    private suspend fun dispatchMessage(
        targetPeerId: String,
        targetAddr: String,
        targetPort: Int,
        msg: WsMessage
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (httpServer.trySendOverActiveWs(targetPeerId, msg)) {
            return@withContext Result.success(Unit)
        }
        if (targetAddr.isBlank()) {
            return@withContext Result.failure(ConnectException("Device offline"))
        }
        runCatching {
            val payload = json.encodeToString(WsMessage.serializer(), msg)
            val request = Request.Builder()
                .url("http://$targetAddr:$targetPort/alert")
                .post(payload.toRequestBody(jsonMediaType))
                .build()
            client.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    error("Device unreachable (HTTP ${resp.code})")
                }
            }
        }.recoverCatching { err ->
            throw IllegalStateException(friendlyError(err), err)
        }
    }
}
