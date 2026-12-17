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
import com.household.alert.protocol.SavedHouseProfile
import com.household.alert.protocol.WsMessage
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

    @Volatile
    private var cachedConfig: AppConfig? = null

    @Volatile
    private var cachedPin: String? = null

    companion object {
        private val KEY_CONFIG = stringPreferencesKey("app_config_json")
        private val KEY_HISTORY = stringPreferencesKey("alert_history_json")
        private val KEY_PLAIN_PIN = stringPreferencesKey("house_pin_cache")
        private val KEY_WIDGET_EXPANDED_PEER = stringPreferencesKey("widget_expanded_peer_id")

        fun resolveQuickTargetPeerId(config: AppConfig, candidatePeerIds: List<String>): String? {
            val others = candidatePeerIds.filter { it != config.selfPeer.peerId }
            if (others.isEmpty()) return null

            val pinned = config.settings.pinnedQuickPeerId
            if (!pinned.isNullOrBlank()) {
                return others.firstOrNull { it == pinned } ?: pinned
            }

            // Never explicitly set -> pick the most-dinged person, else first available peer
            return others.maxByOrNull { config.peerDingCounts[it] ?: 0 } ?: others.firstOrNull()
        }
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

    suspend fun loadConfig(): AppConfig {
        cachedConfig?.let { return it }
        return mutex.withLock {
            cachedConfig?.let { return it }
            val prefs = context.dingDataStore.data.first()
            val raw = prefs[KEY_CONFIG]
            val loaded = if (raw.isNullOrBlank()) {
                val created = defaultConfig()
                context.dingDataStore.edit {
                    it[KEY_CONFIG] = json.encodeToString(AppConfig.serializer(), created)
                }
                created
            } else {
                runCatching { json.decodeFromString<AppConfig>(raw) }.getOrElse { defaultConfig() }
            }
            cachedConfig = loaded
            loaded
        }
    }

    suspend fun saveConfig(config: AppConfig) = mutex.withLock {
        cachedConfig = config
        context.dingDataStore.edit {
            it[KEY_CONFIG] = json.encodeToString(AppConfig.serializer(), config)
        }
    }

    suspend fun loadPin(): String {
        cachedPin?.let { return it }
        val loaded = context.dingDataStore.data.first()[KEY_PLAIN_PIN].orEmpty()
        cachedPin = loaded
        return loaded
    }

    private fun mergeIntoSavedHouses(
        config: AppConfig,
        plainPin: String,
        now: String = Instant.now().toString()
    ): List<SavedHouseProfile> {
        val active = config.house ?: return config.savedHouses.take(ProtocolConstants.MAX_SAVED_HOUSES)
        val entry = SavedHouseProfile(
            house = active,
            plainPin = plainPin,
            knownPeers = config.knownPeers,
            customAlerts = config.customAlerts,
            lastUsedAt = now
        )
        val others = config.savedHouses.filterNot { it.house.houseId == active.houseId }
        return (listOf(entry) + others).take(ProtocolConstants.MAX_SAVED_HOUSES)
    }

    suspend fun createHouse(houseName: String, pin: String, deviceName: String): AppConfig {
        val current = loadConfig()
        val prevPin = loadPin()
        val withArchived = current.copy(savedHouses = mergeIntoSavedHouses(current, prevPin))

        val houseId = UUID.randomUUID().toString()
        val salt = PinCrypto.uuidToBytes(houseId)
        val pinHash = PinCrypto.hashPin(pin, houseId, salt)
        val now = Instant.now().toString()
        val newHouse = HouseConfig(
            houseId = houseId,
            houseName = houseName.trim(),
            pinHash = pinHash,
            pinSalt = salt,
            ownerPeerId = current.selfPeer.peerId,
            adminPeerIds = listOf(current.selfPeer.peerId),
            createdAt = now,
            updatedAt = now
        )

        val draft = withArchived.copy(
            house = newHouse,
            selfPeer = current.selfPeer.copy(
                peerName = deviceName.trim(),
                lastSeen = now
            ),
            knownPeers = emptyMap(),
            settings = current.settings.copy(pinnedQuickPeerId = null)
        )
        val updated = draft.copy(savedHouses = mergeIntoSavedHouses(draft, pin, now))
        saveConfig(updated)
        cachedPin = pin
        context.dingDataStore.edit { it[KEY_PLAIN_PIN] = pin }
        return updated
    }

    suspend fun saveJoinedHouse(
        houseId: String,
        houseName: String,
        pin: String,
        deviceName: String,
        peers: List<DiscoveredPeer>,
        remoteCustomAlerts: Map<String, CustomAlert>,
        ownerPeerId: String? = null,
        adminPeerIds: List<String> = emptyList()
    ): AppConfig {
        val current = loadConfig()
        val prevPin = loadPin()
        val archived = mergeIntoSavedHouses(current, prevPin)

        val salt = PinCrypto.uuidToBytes(houseId)
        val pinHash = PinCrypto.hashPin(pin, houseId, salt)
        val now = Instant.now().toString()
        val existingSaved = archived.firstOrNull { it.house.houseId == houseId }

        val mergedPeers = existingSaved?.knownPeers?.toMutableMap() ?: mutableMapOf()
        for (p in peers) {
            if (p.peerId != current.selfPeer.peerId) {
                mergedPeers[p.peerId] = PeerConfig(
                    peerId = p.peerId,
                    peerName = mergedPeers[p.peerId]?.peerName?.takeIf { it.isNotBlank() } ?: p.peerName,
                    peerType = p.peerType,
                    apiPort = p.apiPort,
                    wsPort = p.wsPort,
                    apiAddr = p.apiAddr,
                    lastSeen = p.lastSeen
                )
            }
        }

        val resolvedOwner = ownerPeerId?.takeIf { it.isNotBlank() }
            ?: existingSaved?.house?.ownerPeerId.orEmpty()
        val resolvedAdmins = if (adminPeerIds.isNotEmpty()) {
            adminPeerIds
        } else {
            existingSaved?.house?.adminPeerIds ?: emptyList()
        }

        val joinedHouse = HouseConfig(
            houseId = houseId,
            houseName = houseName,
            pinHash = pinHash,
            pinSalt = salt,
            ownerPeerId = resolvedOwner,
            adminPeerIds = resolvedAdmins,
            createdAt = existingSaved?.house?.createdAt ?: now,
            updatedAt = now
        )
        val draft = current.copy(
            house = joinedHouse,
            selfPeer = current.selfPeer.copy(
                peerName = deviceName.trim(),
                lastSeen = now
            ),
            knownPeers = mergedPeers,
            customAlerts = (existingSaved?.customAlerts ?: current.customAlerts) + remoteCustomAlerts,
            savedHouses = archived,
            settings = current.settings.copy(pinnedQuickPeerId = null)
        )
        val updated = draft.copy(savedHouses = mergeIntoSavedHouses(draft, pin, now))
        saveConfig(updated)
        cachedPin = pin
        context.dingDataStore.edit { it[KEY_PLAIN_PIN] = pin }
        return updated
    }

    suspend fun prepareAddAnotherHouse() {
        val current = loadConfig()
        val prevPin = loadPin()
        val archived = mergeIntoSavedHouses(current, prevPin)
        saveConfig(
            current.copy(
                house = null,
                knownPeers = emptyMap(),
                savedHouses = archived,
                settings = current.settings.copy(pinnedQuickPeerId = null)
            )
        )
        cachedPin = ""
        context.dingDataStore.edit { it.remove(KEY_PLAIN_PIN) }
    }

    suspend fun switchHouse(houseId: String): Pair<AppConfig, String>? {
        val current = loadConfig()
        val prevPin = loadPin()
        val now = Instant.now().toString()
        val allSaved = mergeIntoSavedHouses(current, prevPin, now)
        val target = allSaved.firstOrNull { it.house.houseId == houseId } ?: return null

        val remaining = allSaved.filterNot { it.house.houseId == houseId }
        val reordered = (listOf(target.copy(lastUsedAt = now)) + remaining)
            .take(ProtocolConstants.MAX_SAVED_HOUSES)

        val updated = current.copy(
            house = target.house,
            knownPeers = target.knownPeers,
            customAlerts = if (target.customAlerts.isNotEmpty()) target.customAlerts else current.customAlerts,
            savedHouses = reordered,
            settings = current.settings.copy(pinnedQuickPeerId = null)
        )
        saveConfig(updated)
        cachedPin = target.plainPin
        context.dingDataStore.edit { it[KEY_PLAIN_PIN] = target.plainPin }
        return updated to target.plainPin
    }

    suspend fun forgetSavedHouse(houseId: String): AppConfig {
        val current = loadConfig()
        val remaining = current.savedHouses.filterNot { it.house.houseId == houseId }
        return if (current.house?.houseId == houseId) {
            val next = remaining.firstOrNull()
            if (next != null) {
                val updated = current.copy(
                    house = next.house,
                    knownPeers = next.knownPeers,
                    customAlerts = next.customAlerts,
                    savedHouses = remaining,
                    settings = current.settings.copy(pinnedQuickPeerId = null)
                )
                saveConfig(updated)
                cachedPin = next.plainPin
                context.dingDataStore.edit { it[KEY_PLAIN_PIN] = next.plainPin }
                updated
            } else {
                val updated = current.copy(
                    house = null,
                    knownPeers = emptyMap(),
                    savedHouses = emptyList(),
                    settings = current.settings.copy(pinnedQuickPeerId = null)
                )
                saveConfig(updated)
                cachedPin = ""
                context.dingDataStore.edit { it.remove(KEY_PLAIN_PIN) }
                updated
            }
        } else {
            val updated = current.copy(savedHouses = remaining)
            saveConfig(updated)
            updated
        }
    }

    suspend fun upsertPeer(peer: PeerConfig) {
        val current = loadConfig()
        if (peer.peerId == current.selfPeer.peerId) return
        val updatedPeers = current.knownPeers.toMutableMap()
        val existing = updatedPeers[peer.peerId]
        // Preserve locally renamed peer name if user customized it, unless blank
        val resolvedName = existing?.peerName?.takeIf { it.isNotBlank() } ?: peer.peerName
        updatedPeers[peer.peerId] = peer.copy(peerName = resolvedName)
        val draft = current.copy(knownPeers = updatedPeers)
        val pin = loadPin()
        saveConfig(draft.copy(savedHouses = mergeIntoSavedHouses(draft, pin)))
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
        widgetCompact: Boolean? = null,
        glassStyle: String? = null
    ) {
        val current = loadConfig()
        saveConfig(
            current.copy(
                settings = current.settings.copy(
                    glassBlur = glassBlur?.coerceIn(0f, 1f) ?: current.settings.glassBlur,
                    glassTransparency = glassTransparency?.coerceIn(0.15f, 0.92f) ?: current.settings.glassTransparency,
                    accentTint = accentTint ?: current.settings.accentTint,
                    widgetCompact = widgetCompact ?: current.settings.widgetCompact,
                    glassStyle = glassStyle ?: current.settings.glassStyle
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

    suspend fun renameHouse(houseName: String): AppConfig? {
        val trimmed = houseName.trim()
        if (trimmed.isEmpty()) return null
        val current = loadConfig()
        val house = current.house ?: return null
        if (!house.canEditHouse(current.selfPeer.peerId)) return null
        val draft = current.copy(
            house = house.copy(
                houseName = trimmed,
                updatedAt = Instant.now().toString()
            )
        )
        val updated = draft.copy(savedHouses = mergeIntoSavedHouses(draft, loadPin()))
        saveConfig(updated)
        return updated
    }

    suspend fun togglePeerAdmin(targetPeerId: String): AppConfig? {
        val current = loadConfig()
        val house = current.house ?: return null
        if (house.ownerPeerId.isNotBlank() && house.ownerPeerId != current.selfPeer.peerId) return null
        if (targetPeerId == current.selfPeer.peerId || targetPeerId == house.ownerPeerId) return null

        val admins = house.adminPeerIds.toMutableList()
        if (admins.contains(targetPeerId)) {
            admins.remove(targetPeerId)
        } else {
            admins.add(targetPeerId)
        }
        val draft = current.copy(
            house = house.copy(
                adminPeerIds = admins,
                updatedAt = Instant.now().toString()
            )
        )
        val updated = draft.copy(savedHouses = mergeIntoSavedHouses(draft, loadPin()))
        saveConfig(updated)
        return updated
    }

    suspend fun applyRemoteHouseSync(sync: WsMessage.HouseSync): AppConfig? {
        val current = loadConfig()
        val house = current.house ?: return null
        if (!house.houseId.equals(sync.houseId, ignoreCase = true)) return null

        // Enforce owner/admin check if known
        val allowed = house.ownerPeerId.isBlank() ||
            sync.senderId == house.ownerPeerId ||
            house.adminPeerIds.contains(sync.senderId) ||
            sync.senderId == sync.ownerPeerId
        if (!allowed) return null

        val updatedHouse = house.copy(
            houseName = sync.houseName.trim().ifBlank { house.houseName },
            ownerPeerId = sync.ownerPeerId.ifBlank { house.ownerPeerId },
            adminPeerIds = sync.adminPeerIds,
            pinHash = sync.pinHash ?: house.pinHash,
            updatedAt = Instant.now().toString()
        )
        val newPin = sync.plainPin?.takeIf { it.length == 4 } ?: loadPin()
        val draft = current.copy(house = updatedHouse)
        val updated = draft.copy(savedHouses = mergeIntoSavedHouses(draft, newPin))
        saveConfig(updated)
        if (!sync.plainPin.isNullOrBlank() && sync.plainPin.length == 4) {
            cachedPin = sync.plainPin
            context.dingDataStore.edit { it[KEY_PLAIN_PIN] = sync.plainPin }
        }
        return updated
    }

    suspend fun setPinnedQuickPeer(peerId: String?) {
        val current = loadConfig()
        saveConfig(
            current.copy(
                settings = current.settings.copy(pinnedQuickPeerId = peerId?.takeIf { it.isNotBlank() })
            )
        )
    }

    suspend fun incrementPeerDingCount(peerId: String) {
        val current = loadConfig()
        if (peerId.isBlank() || peerId == current.selfPeer.peerId) return
        val counts = current.peerDingCounts.toMutableMap()
        counts[peerId] = (counts[peerId] ?: 0) + 1
        saveConfig(current.copy(peerDingCounts = counts))
    }

    suspend fun setTutorialCompleted(completed: Boolean) {
        val current = loadConfig()
        saveConfig(
            current.copy(
                settings = current.settings.copy(tutorialCompleted = completed)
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

    suspend fun changePin(newPin: String): AppConfig? {
        val current = loadConfig()
        val house = current.house ?: return null
        if (!house.canEditHouse(current.selfPeer.peerId)) return null
        val salt = PinCrypto.uuidToBytes(house.houseId)
        val newHash = PinCrypto.hashPin(newPin, house.houseId, salt)
        val draft = current.copy(
            house = house.copy(
                pinHash = newHash,
                pinSalt = salt,
                updatedAt = Instant.now().toString()
            )
        )
        val updated = draft.copy(savedHouses = mergeIntoSavedHouses(draft, newPin))
        saveConfig(updated)
        cachedPin = newPin
        context.dingDataStore.edit { it[KEY_PLAIN_PIN] = newPin }
        return updated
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
        val activeId = current.house?.houseId
        val remaining = if (activeId != null) {
            current.savedHouses.filterNot { it.house.houseId == activeId }
        } else {
            current.savedHouses
        }
        saveConfig(
            current.copy(
                house = null,
                knownPeers = emptyMap(),
                customAlerts = emptyMap(),
                savedHouses = remaining,
                settings = current.settings.copy(pinnedQuickPeerId = null)
            )
        )
        cachedPin = ""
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
        // Cap at 20 history rows and retain embedded audio only for newest 10 entries to save storage
        val trimmed = current.take(20).mapIndexed { idx, item ->
            if (idx >= 10 && item.audioData != null) item.copy(audioData = null) else item
        }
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
