@file:OptIn(ExperimentalSerializationApi::class)

package com.household.alert.protocol

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonClassDiscriminator
import java.time.Instant

object ProtocolConstants {
    const val DISCOVERY_PORT: Int = 54321
    const val DISCOVERY_BROADCAST_ADDR: String = "255.255.255.255"
    const val API_PORT: Int = 8080
    const val WS_PORT: Int = 8081
    const val PROTOCOL_VERSION: Int = 1
    const val HEARTBEAT_INTERVAL_MS: Long = 5_000L
    const val PEER_STALE_TIMEOUT_MS: Long = 16_000L
    const val MAX_SAVED_HOUSES: Int = 3

    val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        classDiscriminator = "type"
    }
}

/**
 * Matches Rust `serde_json` serialization of `Vec<u8>` as a JSON array of unsigned bytes [0..255].
 */
object UnsignedByteArraySerializer : KSerializer<ByteArray> {
    private val delegate = ListSerializer(Int.serializer())
    override val descriptor: SerialDescriptor = delegate.descriptor

    override fun serialize(encoder: Encoder, value: ByteArray) {
        val list = ArrayList<Int>(value.size)
        for (b in value) {
            list.add(b.toInt() and 0xFF)
        }
        encoder.encodeSerializableValue(delegate, list)
    }

    override fun deserialize(decoder: Decoder): ByteArray {
        val list = decoder.decodeSerializableValue(delegate)
        val out = ByteArray(list.size)
        for (i in list.indices) {
            out[i] = (list[i] and 0xFF).toByte()
        }
        return out
    }
}

@Serializable
enum class PeerType {
    @SerialName("windows")
    WINDOWS,
    @SerialName("android")
    ANDROID,
    @SerialName("unknown")
    UNKNOWN
}

@Serializable
enum class AudioFormat {
    @SerialName("opus")
    OPUS,
    @SerialName("wav")
    WAV,
    @SerialName("mp3")
    MP3,
    @SerialName("ogg")
    OGG
}

@Serializable
enum class ThemeMode {
    @SerialName("light")
    LIGHT,
    @SerialName("dark")
    DARK,
    @SerialName("system")
    SYSTEM
}

@Serializable
@JsonClassDiscriminator("type")
sealed class DiscoveryMessage {
    @Serializable
    @SerialName("DISCOVER")
    data class Discover(
        @SerialName("peer_id") val peerId: String,
        @SerialName("peer_name") val peerName: String,
        @SerialName("peer_type") val peerType: PeerType = PeerType.ANDROID,
        @SerialName("api_port") val apiPort: Int = ProtocolConstants.API_PORT,
        @SerialName("ws_port") val wsPort: Int = ProtocolConstants.WS_PORT,
        val timestamp: String = Instant.now().toString()
    ) : DiscoveryMessage()

    @Serializable
    @SerialName("ANNOUNCE")
    data class Announce(
        @SerialName("house_id") val houseId: String,
        @SerialName("house_name") val houseName: String,
        @SerialName("peer_id") val peerId: String,
        @SerialName("peer_name") val peerName: String,
        @SerialName("peer_type") val peerType: PeerType = PeerType.ANDROID,
        @SerialName("api_port") val apiPort: Int = ProtocolConstants.API_PORT,
        @SerialName("ws_port") val wsPort: Int = ProtocolConstants.WS_PORT,
        @SerialName("member_count") val memberCount: Int = 1,
        @SerialName("owner_peer_id") val ownerPeerId: String? = null,
        @SerialName("admin_peer_ids") val adminPeerIds: List<String> = emptyList(),
        val timestamp: String = Instant.now().toString()
    ) : DiscoveryMessage()

    @Serializable
    @SerialName("HEARTBEAT")
    data class Heartbeat(
        @SerialName("house_id") val houseId: String,
        @SerialName("peer_id") val peerId: String,
        @SerialName("peer_name") val peerName: String,
        val timestamp: String = Instant.now().toString()
    ) : DiscoveryMessage()

    @Serializable
    @SerialName("GOODBYE")
    data class Goodbye(
        @SerialName("house_id") val houseId: String,
        @SerialName("peer_id") val peerId: String,
        val timestamp: String = Instant.now().toString()
    ) : DiscoveryMessage()
}

@Serializable
data class HandshakeRequest(
    @SerialName("house_id") val houseId: String,
    @SerialName("peer_id") val peerId: String,
    @SerialName("peer_name") val peerName: String,
    @SerialName("peer_type") val peerType: PeerType = PeerType.ANDROID,
    @SerialName("pin_hash") val pinHash: String,
    val timestamp: String = Instant.now().toString(),
    val nonce: String
)

@Serializable
data class HandshakeResponse(
    val success: Boolean,
    @SerialName("session_token") val sessionToken: String? = null,
    @SerialName("house_name") val houseName: String? = null,
    @SerialName("owner_peer_id") val ownerPeerId: String? = null,
    @SerialName("admin_peer_ids") val adminPeerIds: List<String> = emptyList(),
    val members: List<PeerInfo> = emptyList(),
    @SerialName("custom_alerts") val customAlerts: Map<String, CustomAlert> = emptyMap(),
    val error: String? = null
)

@Serializable
data class PeerInfo(
    @SerialName("peer_id") val peerId: String,
    @SerialName("peer_name") val peerName: String,
    @SerialName("peer_type") val peerType: PeerType = PeerType.UNKNOWN,
    @SerialName("api_port") val apiPort: Int = ProtocolConstants.API_PORT,
    @SerialName("ws_port") val wsPort: Int = ProtocolConstants.WS_PORT,
    @SerialName("last_seen") val lastSeen: String = Instant.now().toString(),
    @SerialName("is_online") val isOnline: Boolean = true,
    @SerialName("is_self") val isSelf: Boolean = false
)

@Serializable
data class DiscoveredPeer(
    val peerId: String,
    val peerName: String,
    val peerType: PeerType,
    val apiPort: Int,
    val wsPort: Int,
    val apiAddr: String,
    val lastSeen: String,
    val houseId: String,
    val houseName: String,
    val ownerPeerId: String? = null,
    val adminPeerIds: List<String> = emptyList()
)

enum class HouseRole(val label: String) {
    OWNER("Owner"),
    ADMIN("Admin"),
    MEMBER("Member")
}

@Serializable
data class CustomAlert(
    val id: String,
    val name: String,
    @Serializable(with = UnsignedByteArraySerializer::class)
    @SerialName("audio_data") val audioData: ByteArray,
    val format: AudioFormat = AudioFormat.WAV,
    @SerialName("created_at") val createdAt: String = Instant.now().toString(),
    @SerialName("created_by") val createdBy: String
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CustomAlert) return false
        return id == other.id && name == other.name && audioData.contentEquals(other.audioData)
    }

    override fun hashCode(): Int = id.hashCode() * 31 + audioData.contentHashCode()
}

@Serializable
@JsonClassDiscriminator("type")
sealed class WsMessage {
    @Serializable
    @SerialName("peer_joined")
    data class PeerJoined(val peer: PeerInfo) : WsMessage()

    @Serializable
    @SerialName("peer_left")
    data class PeerLeft(@SerialName("peer_id") val peerId: String) : WsMessage()

    @Serializable
    @SerialName("peer_updated")
    data class PeerUpdated(val peer: PeerInfo) : WsMessage()

    @Serializable
    @SerialName("alert")
    data class Alert(
        @SerialName("alert_id") val alertId: String,
        @SerialName("alert_name") val alertName: String,
        @Serializable(with = UnsignedByteArraySerializer::class)
        @SerialName("audio_data") val audioData: ByteArray,
        val format: AudioFormat = AudioFormat.WAV,
        @SerialName("sender_id") val senderId: String,
        @SerialName("sender_name") val senderName: String,
        @SerialName("house_id") val houseId: String? = null,
        val urgent: Boolean = false,
        @SerialName("duration_ms") val durationMs: Int = 0,
        val timestamp: String = Instant.now().toString(),
        val nonce: String
    ) : WsMessage() {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Alert) return false
            return alertId == other.alertId && nonce == other.nonce
        }

        override fun hashCode(): Int = alertId.hashCode() * 31 + nonce.hashCode()
    }

    @Serializable
    @SerialName("voice_clip")
    data class VoiceClip(
        @SerialName("clip_id") val clipId: String,
        @Serializable(with = UnsignedByteArraySerializer::class)
        @SerialName("audio_data") val audioData: ByteArray,
        val format: AudioFormat = AudioFormat.WAV,
        @SerialName("duration_ms") val durationMs: Int = 0,
        @SerialName("sender_id") val senderId: String,
        @SerialName("sender_name") val senderName: String,
        @SerialName("house_id") val houseId: String? = null,
        val timestamp: String = Instant.now().toString(),
        val nonce: String
    ) : WsMessage() {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is VoiceClip) return false
            return clipId == other.clipId && nonce == other.nonce
        }

        override fun hashCode(): Int = clipId.hashCode() * 31 + nonce.hashCode()
    }

    @Serializable
    @SerialName("ping")
    data class Ping(val timestamp: String = Instant.now().toString()) : WsMessage()

    @Serializable
    @SerialName("pong")
    data class Pong(val timestamp: String = Instant.now().toString()) : WsMessage()

    @Serializable
    @SerialName("ack")
    data class Ack(@SerialName("message_id") val messageId: String) : WsMessage()

    @Serializable
    @SerialName("settings_updated")
    data class SettingsUpdated(val key: String, val value: String) : WsMessage()

    @Serializable
    @SerialName("house_sync")
    data class HouseSync(
        @SerialName("house_id") val houseId: String,
        @SerialName("house_name") val houseName: String,
        @SerialName("owner_peer_id") val ownerPeerId: String,
        @SerialName("admin_peer_ids") val adminPeerIds: List<String> = emptyList(),
        @SerialName("pin_hash") val pinHash: String? = null,
        @SerialName("plain_pin") val plainPin: String? = null,
        @SerialName("sender_id") val senderId: String,
        val timestamp: String = Instant.now().toString()
    ) : WsMessage()
}

@Serializable
data class HouseConfig(
    @SerialName("house_id") val houseId: String,
    @SerialName("house_name") val houseName: String,
    @SerialName("pin_hash") val pinHash: String,
    @Serializable(with = UnsignedByteArraySerializer::class)
    @SerialName("pin_salt") val pinSalt: ByteArray,
    @SerialName("owner_peer_id") val ownerPeerId: String = "",
    @SerialName("admin_peer_ids") val adminPeerIds: List<String> = emptyList(),
    @SerialName("created_at") val createdAt: String = Instant.now().toString(),
    @SerialName("updated_at") val updatedAt: String = Instant.now().toString()
) {
    fun roleFor(peerId: String): HouseRole = when {
        ownerPeerId.isBlank() -> HouseRole.OWNER // Legacy house backward-compat
        peerId == ownerPeerId -> HouseRole.OWNER
        adminPeerIds.contains(peerId) -> HouseRole.ADMIN
        else -> HouseRole.MEMBER
    }

    fun canEditHouse(peerId: String): Boolean {
        val role = roleFor(peerId)
        return role == HouseRole.OWNER || role == HouseRole.ADMIN
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is HouseConfig) return false
        return houseId == other.houseId &&
            houseName == other.houseName &&
            pinHash == other.pinHash &&
            ownerPeerId == other.ownerPeerId &&
            adminPeerIds == other.adminPeerIds
    }

    override fun hashCode(): Int = houseId.hashCode()
}

@Serializable
data class PeerConfig(
    @SerialName("peer_id") val peerId: String,
    @SerialName("peer_name") val peerName: String,
    @SerialName("peer_type") val peerType: PeerType = PeerType.ANDROID,
    @SerialName("api_port") val apiPort: Int = ProtocolConstants.API_PORT,
    @SerialName("ws_port") val wsPort: Int = ProtocolConstants.WS_PORT,
    @SerialName("api_addr") val apiAddr: String = "",
    @SerialName("last_seen") val lastSeen: String = Instant.now().toString()
)

@Serializable
data class SavedHouseProfile(
    val house: HouseConfig,
    @SerialName("plain_pin") val plainPin: String = "",
    @SerialName("known_peers") val knownPeers: Map<String, PeerConfig> = emptyMap(),
    @SerialName("custom_alerts") val customAlerts: Map<String, CustomAlert> = emptyMap(),
    @SerialName("last_used_at") val lastUsedAt: String = Instant.now().toString()
)

@Serializable
data class UserSettings(
    val volume: Float = 0.85f,
    @SerialName("auto_play") val autoPlay: Boolean = true,
    @SerialName("show_notifications") val showNotifications: Boolean = true,
    @SerialName("startup_minimized") val startupMinimized: Boolean = false,
    val theme: ThemeMode = ThemeMode.DARK,
    val language: String = "en",
    @SerialName("glass_blur") val glassBlur: Float = 0.65f,
    @SerialName("glass_transparency") val glassTransparency: Float = 0.52f,
    @SerialName("accent_tint") val accentTint: String = "blue",
    @SerialName("glass_style") val glassStyle: String = "frosted", // "frosted" | "clear_glow"
    val muted: Boolean = false,
    @SerialName("widget_compact") val widgetCompact: Boolean = false,
    @SerialName("show_offline_members") val showOfflineMembers: Boolean = true,
    @SerialName("pinned_quick_peer_id") val pinnedQuickPeerId: String? = null,
    @SerialName("tutorial_completed") val tutorialCompleted: Boolean = false
)

@Serializable
data class AppConfig(
    val house: HouseConfig? = null,
    @SerialName("self_peer") val selfPeer: PeerConfig,
    @SerialName("known_peers") val knownPeers: Map<String, PeerConfig> = emptyMap(),
    @SerialName("custom_alerts") val customAlerts: Map<String, CustomAlert> = emptyMap(),
    val settings: UserSettings = UserSettings(),
    @SerialName("saved_houses") val savedHouses: List<SavedHouseProfile> = emptyList(),
    @SerialName("peer_ding_counts") val peerDingCounts: Map<String, Int> = emptyMap()
)

@Serializable
data class HistoryAlert(
    val id: String,
    @SerialName("sender_id") val senderId: String,
    @SerialName("sender_name") val senderName: String,
    val type: String, // "voice" | "sound"
    val label: String,
    val timestamp: String = Instant.now().toString(),
    @SerialName("audio_data") val audioData: String? = null // Base64 for local replay only
)
