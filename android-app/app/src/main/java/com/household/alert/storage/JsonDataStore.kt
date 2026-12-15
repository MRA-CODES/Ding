package com.household.alert.storage

import android.content.Context
import android.os.Build
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.household.alert.crypto.PinCrypto
import com.household.alert.protocol.AppConfig
import com.household.alert.protocol.CustomAlert
import com.household.alert.protocol.DiscoveredPeer
import com.household.alert.protocol.HistoryAlert
import com.household.alert.protocol.HouseConfig
import com.household.alert.protocol.PeerConfig
import com.household.alert.protocol.PeerType
import com.household.alert.protocol.ProtocolConstants
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.util.UUID

private val Context.dingDataStore: DataStore<Preferences> by preferencesDataStore(name = "ding_prefs")

class JsonDataStore(private val context: Context) {
    private val mutex = Mutex()
    private val json = ProtocolConstants.json

    companion object {
        private val KEY_CONFIG = stringPreferencesKey("app_config_json")
        private val KEY_HISTORY = stringPreferencesKey("alert_history_json")
        private val KEY_PLAIN_PIN = stringPreferencesKey("house_pin_cache")
        private val KEY_WIDGET_EXPANDED_PEER = stringPreferencesKey("widget_expanded_peer_id")
    }

    private fun defaultConfig(): AppConfig {
        val peerId = UUID.randomUUID().toString()
        val deviceModel = (Build.MODEL ?: "Android").take(20).ifBlank { "Android Phone" }
        return AppConfig(
            house = null,
            selfPeer = PeerConfig(
                peerId = peerId,
                peerName = deviceModel,
                peerType = PeerType.ANDROID,
                apiPort = ProtocolConstants.API_PORT,
                wsPort = ProtocolConstants.WS_PORT,
                apiAddr = "0.0.0.0",
                lastSeen = Instant.now().toString()
            ),
            knownPeers = emptyMap(),
            customAlerts = emptyMap()
        )
    }

    val configFlow: Flow<AppConfig> = context.dingDataStore.data.map { prefs ->
        val raw = prefs[KEY_CONFIG]
        if (raw.isNullOrBlank()) {
            defaultConfig()
        } else {
            runCatching { json.decodeFromString<AppConfig>(raw) }.getOrElse { defaultConfig() }
        }
    }

    private fun sanitizeHistory(rawList: List<HistoryAlert>): List<HistoryAlert> {
        val seenIds = HashSet<String>(rawList.size)
        return rawList.mapIndexed { idx, item ->
            val cleanId = item.id.trim()
            if (cleanId.isBlank() || !seenIds.add(cleanId)) {
                val unique = "${cleanId.ifBlank { "alert" }}_${idx}_${item.timestamp.hashCode()}"
                val resolved = if (seenIds.add(unique)) unique else UUID.randomUUID().toString()
                item.copy(id = resolved)
            } else {
                item
            }
        }
    }

    val historyFlow: Flow<List<HistoryAlert>> = context.dingDataStore.data.map { prefs ->
        val raw = prefs[KEY_HISTORY]
        if (raw.isNullOrBlank()) {
            emptyList()
        } else {
            val decoded = runCatching { json.decodeFromString<List<HistoryAlert>>(raw) }.getOrElse { emptyList() }
            sanitizeHistory(decoded)
        }
    }

    suspend fun loadConfig(): AppConfig = mutex.withLock {
        val prefs = context.dingDataStore.data.first()
        val raw = prefs[KEY_CONFIG]
        if (raw.isNullOrBlank()) {
            val created = defaultConfig()
            context.dingDataStore.edit {
                it[KEY_CONFIG] = json.encodeToString(AppConfig.serializer(), created)
            }
            created
        } else {
            runCatching { json.decodeFromString<AppConfig>(raw) }.getOrElse { defaultConfig() }
        }
    }

    suspend fun saveConfig(config: AppConfig) = mutex.withLock {
        context.dingDataStore.edit {
            it[KEY_CONFIG] = json.encodeToString(AppConfig.serializer(), config)
        }
    }

    suspend fun loadPin(): String {
        return context.dingDataStore.data.first()[KEY_PLAIN_PIN].orEmpty()
    }

    suspend fun createHouse(houseName: String, pin: String, deviceName: String): AppConfig {
        val current = loadConfig()
        val houseId = UUID.randomUUID().toString()
        val salt = PinCrypto.uuidToBytes(houseId)
        val pinHash = PinCrypto.hashPin(pin, houseId, salt)
        val now = Instant.now().toString()

        val updated = current.copy(
            house = HouseConfig(
                houseId = houseId,
                houseName = houseName.trim(),
                pinHash = pinHash,
                pinSalt = salt,
                createdAt = now,
                updatedAt = now
            ),
            selfPeer = current.selfPeer.copy(
                peerName = deviceName.trim(),
                lastSeen = now
            )
        )
        saveConfig(updated)
        context.dingDataStore.edit { it[KEY_PLAIN_PIN] = pin }
        return updated
    }

    suspend fun saveJoinedHouse(
        houseId: String,
        houseName: String,
        pin: String,
        deviceName: String,
        peers: List<DiscoveredPeer>,
        remoteCustomAlerts: Map<String, CustomAlert>
    ): AppConfig {
        val current = loadConfig()
        val salt = PinCrypto.uuidToBytes(houseId)
        val pinHash = PinCrypto.hashPin(pin, houseId, salt)
        val now = Instant.now().toString()

        val mergedPeers = current.knownPeers.toMutableMap()
        for (p in peers) {
            if (p.peerId != current.selfPeer.peerId) {
                mergedPeers[p.peerId] = PeerConfig(
                    peerId = p.peerId,
                    peerName = p.peerName,
                    peerType = p.peerType,
                    apiPort = p.apiPort,
                    wsPort = p.wsPort,
                    apiAddr = p.apiAddr,
                    lastSeen = p.lastSeen
                )
            }
        }

        val updated = current.copy(
            house = HouseConfig(
                houseId = houseId,
                houseName = houseName,
                pinHash = pinHash,
                pinSalt = salt,
                createdAt = now,
                updatedAt = now
            ),
            selfPeer = current.selfPeer.copy(
                peerName = deviceName.trim(),
                lastSeen = now
            ),
            knownPeers = mergedPeers,
            customAlerts = current.customAlerts + remoteCustomAlerts
        )
        saveConfig(updated)
        context.dingDataStore.edit { it[KEY_PLAIN_PIN] = pin }
        return updated
    }

    suspend fun upsertPeer(peer: PeerConfig) {
        val current = loadConfig()
        if (peer.peerId == current.selfPeer.peerId) return
        val updatedPeers = current.knownPeers.toMutableMap()
        val existing = updatedPeers[peer.peerId]
        // Preserve locally renamed peer name if user customized it, unless blank
        val resolvedName = existing?.peerName?.takeIf { it.isNotBlank() } ?: peer.peerName
        updatedPeers[peer.peerId] = peer.copy(peerName = resolvedName)
        saveConfig(current.copy(knownPeers = updatedPeers))
    }

    suspend fun renamePeer(peerId: String, name: String) {
        val current = loadConfig()
        val existing = current.knownPeers[peerId] ?: return
        val updatedPeers = current.knownPeers.toMutableMap()
        updatedPeers[peerId] = existing.copy(peerName = name.trim())
        saveConfig(current.copy(knownPeers = updatedPeers))
    }

    suspend fun updateSelfName(name: String) {
        val current = loadConfig()
        saveConfig(
            current.copy(
                selfPeer = current.selfPeer.copy(
                    peerName = name.trim(),
                    lastSeen = Instant.now().toString()
                )
            )
        )
    }

    suspend fun setVolume(volume: Float) {
        val current = loadConfig()
        saveConfig(
            current.copy(
                settings = current.settings.copy(volume = volume.coerceIn(0f, 1f))
            )
        )
    }

    suspend fun updateAppearance(
        glassBlur: Float? = null,
        glassTransparency: Float? = null,
        accentTint: String? = null,
        widgetCompact: Boolean? = null
    ) {
        val current = loadConfig()
        saveConfig(
            current.copy(
                settings = current.settings.copy(
                    glassBlur = glassBlur?.coerceIn(0f, 1f) ?: current.settings.glassBlur,
                    glassTransparency = glassTransparency?.coerceIn(0.15f, 0.92f) ?: current.settings.glassTransparency,
                    accentTint = accentTint ?: current.settings.accentTint,
                    widgetCompact = widgetCompact ?: current.settings.widgetCompact
                )
            )
        )
    }

    suspend fun updateBehaviorSettings(
        autoPlay: Boolean? = null,
        muted: Boolean? = null,
        showNotifications: Boolean? = null,
        showOfflineMembers: Boolean? = null
    ) {
        val current = loadConfig()
        saveConfig(
            current.copy(
                settings = current.settings.copy(
                    autoPlay = autoPlay ?: current.settings.autoPlay,
                    muted = muted ?: current.settings.muted,
                    showNotifications = showNotifications ?: current.settings.showNotifications,
                    showOfflineMembers = showOfflineMembers ?: current.settings.showOfflineMembers
                )
            )
        )
    }

    suspend fun renameHouse(houseName: String) {
        val trimmed = houseName.trim()
        if (trimmed.isEmpty()) return
        val current = loadConfig()
        val house = current.house ?: return
        saveConfig(
            current.copy(
                house = house.copy(
                    houseName = trimmed,
                    updatedAt = Instant.now().toString()
                )
            )
        )
    }

    suspend fun removePeer(peerId: String) {
        val current = loadConfig()
        val updatedPeers = current.knownPeers.toMutableMap()
        updatedPeers.remove(peerId)
        saveConfig(current.copy(knownPeers = updatedPeers))
    }

    suspend fun getWidgetExpandedPeerId(): String? {
        return context.dingDataStore.data.first()[KEY_WIDGET_EXPANDED_PEER]
    }

    suspend fun toggleWidgetExpandedPeerId(peerId: String) {
        context.dingDataStore.edit { prefs ->
            val current = prefs[KEY_WIDGET_EXPANDED_PEER]
            if (current == peerId) {
                prefs.remove(KEY_WIDGET_EXPANDED_PEER)
            } else {
                prefs[KEY_WIDGET_EXPANDED_PEER] = peerId
            }
        }
    }

    suspend fun changePin(newPin: String) {
        val current = loadConfig()
        val house = current.house ?: return
        val salt = PinCrypto.uuidToBytes(house.houseId)
        val newHash = PinCrypto.hashPin(newPin, house.houseId, salt)
        saveConfig(
            current.copy(
                house = house.copy(
                    pinHash = newHash,
                    pinSalt = salt,
                    updatedAt = Instant.now().toString()
                )
            )
        )
        context.dingDataStore.edit { it[KEY_PLAIN_PIN] = newPin }
    }

    suspend fun addCustomAlert(alert: CustomAlert) {
        val current = loadConfig()
        val updated = current.customAlerts.toMutableMap()
        updated[alert.id] = alert
        saveConfig(current.copy(customAlerts = updated))
    }

    suspend fun deleteCustomAlert(alertId: String) {
        val current = loadConfig()
        val updated = current.customAlerts.toMutableMap()
        updated.remove(alertId)
        saveConfig(current.copy(customAlerts = updated))
    }

    suspend fun leaveHouse() {
        val current = loadConfig()
        saveConfig(
            current.copy(
                house = null,
                knownPeers = emptyMap(),
                customAlerts = emptyMap()
            )
        )
        context.dingDataStore.edit {
            it.remove(KEY_PLAIN_PIN)
            it.remove(KEY_HISTORY)
        }
    }

    suspend fun loadHistory(): List<HistoryAlert> {
        val raw = context.dingDataStore.data.first()[KEY_HISTORY] ?: return emptyList()
        val decoded = runCatching { json.decodeFromString<List<HistoryAlert>>(raw) }.getOrElse { emptyList() }
        val sanitized = sanitizeHistory(decoded)
        if (sanitized != decoded) {
            context.dingDataStore.edit {
                it[KEY_HISTORY] = json.encodeToString(
                    kotlinx.serialization.builtins.ListSerializer(HistoryAlert.serializer()),
                    sanitized
                )
            }
        }
        return sanitized
    }

    suspend fun appendHistory(alert: HistoryAlert) {
        val current = loadHistory().toMutableList()
        val safeAlert = if (alert.id.isBlank() || current.any { it.id == alert.id }) {
            alert.copy(id = UUID.randomUUID().toString())
        } else {
            alert
        }
        current.add(0, safeAlert)
        val trimmed = current.take(20)
        context.dingDataStore.edit {
            it[KEY_HISTORY] = json.encodeToString(
                kotlinx.serialization.builtins.ListSerializer(HistoryAlert.serializer()),
                trimmed
            )
        }
    }

    suspend fun clearHistory() {
        context.dingDataStore.edit {
            it[KEY_HISTORY] = "[]"
        }
    }
}
