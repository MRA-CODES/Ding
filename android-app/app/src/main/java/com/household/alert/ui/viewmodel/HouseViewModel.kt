package com.household.alert.ui.viewmodel

import android.app.Application
import android.util.Base64
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.household.alert.DingApplication
import com.household.alert.audio.AudioPlaybackManager
import com.household.alert.protocol.AudioFormat
import com.household.alert.protocol.CustomAlert
import com.household.alert.protocol.DiscoveredPeer
import com.household.alert.protocol.HistoryAlert
import com.household.alert.protocol.PeerType
import com.household.alert.ui.widget.DingGlanceWidget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Instant
import java.util.UUID

data class UiPeer(
    val peerId: String,
    val peerName: String,
    val peerType: PeerType,
    val isOnline: Boolean,
    val isSelf: Boolean,
    val apiAddr: String,
    val apiPort: Int,
    val lastSeen: String
)

data class HouseUiState(
    val isInitialized: Boolean = false,
    val houseId: String? = null,
    val houseName: String = "",
    val pin: String = "",
    val selfPeerId: String = "",
    val selfName: String = "",
    val volume: Float = 0.85f,
    val autoPlay: Boolean = true,
    val muted: Boolean = false,
    val showNotifications: Boolean = true,
    val showOfflineMembers: Boolean = true,
    val widgetCompact: Boolean = false,
    val glassBlur: Float = 0.65f,
    val glassTransparency: Float = 0.52f,
    val accentTint: String = "blue",
    val peers: List<UiPeer> = emptyList(),
    val discoveredPeers: List<DiscoveredPeer> = emptyList(),
    val customAlerts: Map<String, CustomAlert> = emptyMap(),
    val alertHistory: List<HistoryAlert> = emptyList(),
    val recordingPeerId: String? = null,
    val recordingAmplitude: Float = 0f,
    val isRecordingCustomAlert: Boolean = false,
    val customRecordingSeconds: Int = 0,
    val hasDraftCustomAudio: Boolean = false,
    val wifiName: String = "Home Wi-Fi",
    val isScanning: Boolean = false,
    val isBusy: Boolean = false,
    val error: String? = null,
    val statusBanner: String? = null
)

class HouseViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as DingApplication
    private val dataStore = app.dataStore
    private val discovery = app.discoveryService
    private val peerClient = app.peerClient
    private val audioPlayback = app.audioPlayback
    private val audioRecorder = app.audioRecorder

    private val localTransient = MutableStateFlow(TransientState())
    private val _uiState = MutableStateFlow(HouseUiState())
    val uiState: StateFlow<HouseUiState> = _uiState.asStateFlow()

    private var draftCustomWavBytes: ByteArray = ByteArray(0)
    private var customTimerJob: Job? = null

    private data class TransientState(
        val pin: String = "",
        val recordingPeerId: String? = null,
        val isRecordingCustomAlert: Boolean = false,
        val customRecordingSeconds: Int = 0,
        val hasDraftCustomAudio: Boolean = false,
        val wifiName: String = "Home Wi-Fi",
        val isScanning: Boolean = false,
        val isBusy: Boolean = false,
        val error: String? = null,
        val statusBanner: String? = null
    )

    init {
        app.ensureNetworkingStarted()

        viewModelScope.launch {
            val cachedPin = dataStore.loadPin()
            val wifiLabel = discovery.getCurrentWifiLabel()
            localTransient.update { it.copy(pin = cachedPin, wifiName = wifiLabel) }
        }

        viewModelScope.launch {
            combine(
                dataStore.configFlow,
                dataStore.historyFlow,
                discovery.discoveredPeers,
                audioRecorder.amplitude,
                localTransient
            ) { cfg, history, liveDiscovered, amp, transient ->
                val liveById = liveDiscovered.associateBy { it.peerId }
                val peerList = buildList {
                    add(
                        UiPeer(
                            peerId = cfg.selfPeer.peerId,
                            peerName = cfg.selfPeer.peerName,
                            peerType = PeerType.ANDROID,
                            isOnline = true,
                            isSelf = true,
                            apiAddr = discovery.getLocalIpv4Address(),
                            apiPort = cfg.selfPeer.apiPort,
                            lastSeen = Instant.now().toString()
                        )
                    )
                    cfg.knownPeers.values.forEach { known ->
                        val live = liveById[known.peerId]
                        add(
                            UiPeer(
                                peerId = known.peerId,
                                peerName = known.peerName,
                                peerType = known.peerType,
                                isOnline = live != null,
                                isSelf = false,
                                apiAddr = live?.apiAddr ?: known.apiAddr,
                                apiPort = live?.apiPort ?: known.apiPort,
                                lastSeen = live?.lastSeen ?: known.lastSeen
                            )
                        )
                    }
                    liveDiscovered
                        .filter { d ->
                            cfg.house != null &&
                                d.houseId == cfg.house.houseId &&
                                d.peerId != cfg.selfPeer.peerId &&
                                !cfg.knownPeers.containsKey(d.peerId)
                        }
                        .forEach { d ->
                            add(
                                UiPeer(
                                    peerId = d.peerId,
                                    peerName = d.peerName,
                                    peerType = d.peerType,
                                    isOnline = true,
                                    isSelf = false,
                                    apiAddr = d.apiAddr,
                                    apiPort = d.apiPort,
                                    lastSeen = d.lastSeen
                                )
                            )
                        }
                }

                HouseUiState(
                    isInitialized = true,
                    houseId = cfg.house?.houseId,
                    houseName = cfg.house?.houseName.orEmpty(),
                    pin = transient.pin,
                    selfPeerId = cfg.selfPeer.peerId,
                    selfName = cfg.selfPeer.peerName,
                    volume = cfg.settings.volume,
                    autoPlay = cfg.settings.autoPlay,
                    muted = cfg.settings.muted,
                    showNotifications = cfg.settings.showNotifications,
                    showOfflineMembers = cfg.settings.showOfflineMembers,
                    widgetCompact = cfg.settings.widgetCompact,
                    glassBlur = cfg.settings.glassBlur,
                    glassTransparency = cfg.settings.glassTransparency,
                    accentTint = cfg.settings.accentTint,
                    peers = peerList,
                    discoveredPeers = liveDiscovered,
                    customAlerts = cfg.customAlerts,
                    alertHistory = history,
                    recordingPeerId = transient.recordingPeerId,
                    recordingAmplitude = amp,
                    isRecordingCustomAlert = transient.isRecordingCustomAlert,
                    customRecordingSeconds = transient.customRecordingSeconds,
                    hasDraftCustomAudio = transient.hasDraftCustomAudio,
                    wifiName = transient.wifiName,
                    isScanning = transient.isScanning,
                    isBusy = transient.isBusy,
                    error = transient.error,
                    statusBanner = transient.statusBanner
                )
            }.collect { merged ->
                _uiState.value = merged
            }
        }
    }

    fun clearBanner() {
        localTransient.update { it.copy(error = null, statusBanner = null) }
    }

    fun scanWifiAndPeers() {
        viewModelScope.launch {
            localTransient.update {
                it.copy(
                    isScanning = true,
                    error = null,
                    wifiName = discovery.getCurrentWifiLabel()
                )
            }
            discovery.discoverPeers(timeoutMs = 2000L)
            localTransient.update { it.copy(isScanning = false) }
        }
    }

    fun createHouse(houseName: String, pin: String, deviceName: String) {
        if (houseName.isBlank() || pin.length != 4 || deviceName.isBlank()) {
            localTransient.update { it.copy(error = "Enter a house name, 4-digit PIN, and device name.") }
            return
        }
        viewModelScope.launch {
            localTransient.update { it.copy(isBusy = true, error = null) }
            runCatching {
                dataStore.createHouse(houseName, pin, deviceName)
                discovery.announce()
                DingGlanceWidget.refreshAll(app)
            }.onSuccess {
                localTransient.update { it.copy(isBusy = false, pin = pin, error = null) }
            }.onFailure { err ->
                localTransient.update { it.copy(isBusy = false, error = err.message ?: "Failed to create house") }
            }
        }
    }

    fun joinHouse(pin: String, deviceName: String) {
        if (pin.length != 4 || deviceName.isBlank()) {
            localTransient.update { it.copy(error = "Enter the 4-digit PIN and your device name.") }
            return
        }
        viewModelScope.launch {
            localTransient.update { it.copy(isBusy = true, error = null) }
            var candidates = discovery.getDiscoveredPeersSnapshot()
            if (candidates.isEmpty()) {
                candidates = discovery.discoverPeers(1800L)
            }
            val target = candidates.firstOrNull()
            if (target == null) {
                localTransient.update {
                    it.copy(isBusy = false, error = "No household devices found on Wi-Fi. Rescan or create a new house.")
                }
                return@launch
            }

            val cfg = dataStore.loadConfig()
            val handshakeResult = peerClient.handshake(
                target = target,
                selfPeerId = cfg.selfPeer.peerId,
                deviceName = deviceName.trim(),
                pin = pin
            )

            handshakeResult.onSuccess { resp ->
                if (!resp.success) {
                    localTransient.update {
                        it.copy(isBusy = false, error = resp.error ?: "Invalid PIN")
                    }
                    return@onSuccess
                }
                val sameHousePeers = candidates.filter { it.houseId == target.houseId }
                dataStore.saveJoinedHouse(
                    houseId = target.houseId,
                    houseName = resp.houseName ?: target.houseName,
                    pin = pin,
                    deviceName = deviceName,
                    peers = sameHousePeers,
                    remoteCustomAlerts = resp.customAlerts
                )
                discovery.announce()
                DingGlanceWidget.refreshAll(app)
                localTransient.update { it.copy(isBusy = false, pin = pin, error = null) }
            }.onFailure { err ->
                localTransient.update {
                    it.copy(isBusy = false, error = err.message ?: "Failed to connect to peer")
                }
            }
        }
    }

    fun sendDefaultAlert(targetPeer: UiPeer) {
        viewModelScope.launch {
            val cfg = dataStore.loadConfig()
            if (targetPeer.isSelf) {
                audioPlayback.playDefaultDing(cfg.settings.volume)
                dataStore.appendHistory(
                    HistoryAlert(
                        id = UUID.randomUUID().toString(),
                        senderId = cfg.selfPeer.peerId,
                        senderName = "${cfg.selfPeer.peerName} (Self)",
                        type = "sound",
                        label = "Default Ding"
                    )
                )
                DingGlanceWidget.refreshAll(app)
                localTransient.update { it.copy(statusBanner = "Played self-test ding", error = null) }
                return@launch
            }

            val result = peerClient.sendDefaultAlert(
                targetPeerId = targetPeer.peerId,
                targetAddr = targetPeer.apiAddr,
                targetPort = targetPeer.apiPort,
                senderId = cfg.selfPeer.peerId,
                senderName = cfg.selfPeer.peerName,
                houseId = cfg.house?.houseId
            )
            result.onSuccess {
                dataStore.appendHistory(
                    HistoryAlert(
                        id = UUID.randomUUID().toString(),
                        senderId = cfg.selfPeer.peerId,
                        senderName = "To ${targetPeer.peerName}",
                        type = "sound",
                        label = "Default Ding"
                    )
                )
                DingGlanceWidget.refreshAll(app)
                localTransient.update { it.copy(statusBanner = "Sent ding to ${targetPeer.peerName}", error = null) }
            }.onFailure { err ->
                localTransient.update { it.copy(error = err.message ?: "Could not reach ${targetPeer.peerName}") }
            }
        }
    }

    fun sendCustomAlert(targetPeer: UiPeer, alertId: String) {
        viewModelScope.launch {
            val cfg = dataStore.loadConfig()
            val alert = cfg.customAlerts[alertId]
                ?: AudioPlaybackManager.BUILT_IN_PRESETS.firstOrNull { it.id == alertId }?.let { preset ->
                    CustomAlert(
                        id = preset.id,
                        name = preset.name,
                        audioData = preset.wavBytes(),
                        format = AudioFormat.WAV,
                        createdBy = cfg.selfPeer.peerId
                    )
                }
                ?: return@launch

            if (targetPeer.isSelf) {
                audioPlayback.playAudioBytes(alert.audioData, alert.format.name.lowercase(), cfg.settings.volume)
                dataStore.appendHistory(
                    HistoryAlert(
                        id = UUID.randomUUID().toString(),
                        senderId = cfg.selfPeer.peerId,
                        senderName = "${cfg.selfPeer.peerName} (Self)",
                        type = "sound",
                        label = alert.name,
                        audioData = Base64.encodeToString(alert.audioData, Base64.NO_WRAP)
                    )
                )
                DingGlanceWidget.refreshAll(app)
                localTransient.update { it.copy(statusBanner = "Played \"${alert.name}\"", error = null) }
                return@launch
            }

            val result = peerClient.sendCustomAlert(
                targetPeerId = targetPeer.peerId,
                targetAddr = targetPeer.apiAddr,
                targetPort = targetPeer.apiPort,
                senderId = cfg.selfPeer.peerId,
                senderName = cfg.selfPeer.peerName,
                alert = alert,
                houseId = cfg.house?.houseId
            )
            result.onSuccess {
                dataStore.appendHistory(
                    HistoryAlert(
                        id = UUID.randomUUID().toString(),
                        senderId = cfg.selfPeer.peerId,
                        senderName = "To ${targetPeer.peerName}",
                        type = "sound",
                        label = alert.name,
                        audioData = Base64.encodeToString(alert.audioData, Base64.NO_WRAP)
                    )
                )
                DingGlanceWidget.refreshAll(app)
                localTransient.update { it.copy(statusBanner = "Sent \"${alert.name}\" to ${targetPeer.peerName}", error = null) }
            }.onFailure { err ->
                localTransient.update { it.copy(error = err.message ?: "Could not reach ${targetPeer.peerName}") }
            }
        }
    }

    fun startVoiceRecording(targetPeerId: String) {
        if (audioRecorder.isRecording) return
        val started = audioRecorder.startRecording()
        if (started) {
            localTransient.update { it.copy(recordingPeerId = targetPeerId, error = null) }
        } else {
            localTransient.update { it.copy(error = "Microphone permission required to record voice alerts.") }
        }
    }

    fun stopVoiceRecordingAndSend(targetPeer: UiPeer) {
        if (!audioRecorder.isRecording) return
        val (wavBytes, durationMs) = audioRecorder.stopRecording()
        localTransient.update { it.copy(recordingPeerId = null) }

        if (wavBytes.size <= 44) {
            localTransient.update { it.copy(statusBanner = "Hold mic to record a voice note", error = null) }
            return
        }

        viewModelScope.launch {
            val cfg = dataStore.loadConfig()
            val b64 = Base64.encodeToString(wavBytes, Base64.NO_WRAP)

            if (targetPeer.isSelf) {
                audioPlayback.playAudioBytes(wavBytes, "wav", cfg.settings.volume)
                dataStore.appendHistory(
                    HistoryAlert(
                        id = UUID.randomUUID().toString(),
                        senderId = cfg.selfPeer.peerId,
                        senderName = "${cfg.selfPeer.peerName} (Self)",
                        type = "voice",
                        label = "Voice Note",
                        audioData = b64
                    )
                )
                DingGlanceWidget.refreshAll(app)
                localTransient.update { it.copy(statusBanner = "Played self-test voice note", error = null) }
                return@launch
            }

            val result = peerClient.sendVoiceClip(
                targetPeerId = targetPeer.peerId,
                targetAddr = targetPeer.apiAddr,
                targetPort = targetPeer.apiPort,
                senderId = cfg.selfPeer.peerId,
                senderName = cfg.selfPeer.peerName,
                wavBytes = wavBytes,
                durationMs = durationMs,
                houseId = cfg.house?.houseId
            )
            result.onSuccess {
                dataStore.appendHistory(
                    HistoryAlert(
                        id = UUID.randomUUID().toString(),
                        senderId = cfg.selfPeer.peerId,
                        senderName = "To ${targetPeer.peerName}",
                        type = "voice",
                        label = "Voice Note",
                        audioData = b64
                    )
                )
                DingGlanceWidget.refreshAll(app)
                localTransient.update { it.copy(statusBanner = "Sent voice note to ${targetPeer.peerName}", error = null) }
            }.onFailure { err ->
                localTransient.update { it.copy(error = err.message ?: "Failed to send voice clip") }
            }
        }
    }

    // Built-in ManageScreen Custom Alert Recorder
    fun toggleCustomAlertRecording() {
        if (localTransient.value.isRecordingCustomAlert) {
            stopCustomAlertRecording()
        } else {
            startCustomAlertRecording()
        }
    }

    private fun startCustomAlertRecording() {
        if (audioRecorder.isRecording) return
        val started = audioRecorder.startRecording()
        if (!started) {
            localTransient.update { it.copy(error = "Microphone permission required.") }
            return
        }
        draftCustomWavBytes = ByteArray(0)
        localTransient.update {
            it.copy(
                isRecordingCustomAlert = true,
                customRecordingSeconds = 0,
                hasDraftCustomAudio = false,
                error = null
            )
        }
        customTimerJob?.cancel()
        customTimerJob = viewModelScope.launch {
            while (isActive && localTransient.value.isRecordingCustomAlert) {
                delay(1000L)
                val next = localTransient.value.customRecordingSeconds + 1
                localTransient.update { it.copy(customRecordingSeconds = next) }
                if (next >= 15) {
                    stopCustomAlertRecording()
                    break
                }
            }
        }
    }

    fun stopCustomAlertRecording() {
        customTimerJob?.cancel()
        customTimerJob = null
        val (wavBytes, _) = audioRecorder.stopRecording()
        draftCustomWavBytes = wavBytes
        localTransient.update {
            it.copy(
                isRecordingCustomAlert = false,
                hasDraftCustomAudio = wavBytes.size > 44
            )
        }
    }

    fun previewDraftCustomAlert() {
        if (draftCustomWavBytes.size <= 44) return
        viewModelScope.launch(Dispatchers.IO) {
            audioPlayback.playAudioBytes(draftCustomWavBytes, "wav", _uiState.value.volume)
        }
    }

    fun saveDraftCustomAlert(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || draftCustomWavBytes.size <= 44) {
            localTransient.update { it.copy(error = "Enter an alert name and record audio first.") }
            return
        }
        val bytesToSave = draftCustomWavBytes
        draftCustomWavBytes = ByteArray(0)
        localTransient.update { it.copy(hasDraftCustomAudio = false, customRecordingSeconds = 0) }
        addCustomAlert(trimmed, bytesToSave, AudioFormat.WAV)
        localTransient.update { it.copy(statusBanner = "Saved custom alert \"$trimmed\"") }
    }

    fun playCustomAlertPreview(alert: CustomAlert) {
        viewModelScope.launch(Dispatchers.IO) {
            audioPlayback.playAudioBytes(alert.audioData, alert.format.name.lowercase(), _uiState.value.volume)
        }
    }

    fun playPresetPreview(preset: AudioPlaybackManager.BuiltInPreset) {
        viewModelScope.launch(Dispatchers.IO) {
            audioPlayback.playAudioBytes(preset.wavBytes(), "wav", _uiState.value.volume)
        }
    }

    fun savePresetAsCustomAlert(preset: AudioPlaybackManager.BuiltInPreset) {
        addCustomAlert(preset.name, preset.wavBytes(), AudioFormat.WAV)
        localTransient.update { it.copy(statusBanner = "Added \"${preset.name}\" to custom alerts") }
    }

    fun replayAlert(alert: HistoryAlert) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val vol = _uiState.value.volume
                val b64 = alert.audioData
                if (!b64.isNullOrBlank()) {
                    val bytes = runCatching { Base64.decode(b64, Base64.DEFAULT) }.getOrNull()
                    if (bytes != null && bytes.isNotEmpty()) {
                        audioPlayback.playAudioBytes(bytes, "wav", vol)
                        return@runCatching
                    }
                }
                audioPlayback.playDefaultDing(vol)
            }.onFailure { err ->
                localTransient.update { it.copy(error = err.message ?: "Unable to replay alert") }
            }
        }
    }

    fun addCustomAlert(name: String, audioBytes: ByteArray, format: AudioFormat) {
        if (name.isBlank() || audioBytes.isEmpty()) return
        viewModelScope.launch {
            val cfg = dataStore.loadConfig()
            val alert = CustomAlert(
                id = UUID.randomUUID().toString(),
                name = name.trim(),
                audioData = audioBytes,
                format = format,
                createdBy = cfg.selfPeer.peerId
            )
            dataStore.addCustomAlert(alert)
            DingGlanceWidget.refreshAll(app)
        }
    }

    fun deleteCustomAlert(alertId: String) {
        viewModelScope.launch {
            dataStore.deleteCustomAlert(alertId)
            DingGlanceWidget.refreshAll(app)
        }
    }

    fun renamePeer(peerId: String, newName: String) {
        if (newName.isBlank()) return
        viewModelScope.launch {
            dataStore.renamePeer(peerId, newName)
            DingGlanceWidget.refreshAll(app)
        }
    }

    fun removePeer(peerId: String) {
        viewModelScope.launch {
            dataStore.removePeer(peerId)
            DingGlanceWidget.refreshAll(app)
            localTransient.update { it.copy(statusBanner = "Member removed") }
        }
    }

    fun updateSelfName(newName: String) {
        if (newName.isBlank()) return
        viewModelScope.launch {
            dataStore.updateSelfName(newName)
            discovery.announce()
            DingGlanceWidget.refreshAll(app)
            localTransient.update { it.copy(statusBanner = "Device name updated") }
        }
    }

    fun setVolume(volume: Float) {
        viewModelScope.launch { dataStore.setVolume(volume) }
    }

    fun testSound() {
        viewModelScope.launch(Dispatchers.IO) {
            audioPlayback.playDefaultDing(_uiState.value.volume)
        }
    }

    fun updateBehaviorSettings(
        autoPlay: Boolean? = null,
        muted: Boolean? = null,
        showNotifications: Boolean? = null,
        showOfflineMembers: Boolean? = null
    ) {
        viewModelScope.launch {
            dataStore.updateBehaviorSettings(
                autoPlay = autoPlay,
                muted = muted,
                showNotifications = showNotifications,
                showOfflineMembers = showOfflineMembers
            )
        }
    }

    fun renameHouse(newName: String) {
        if (newName.isBlank()) return
        viewModelScope.launch {
            dataStore.renameHouse(newName)
            discovery.announce()
            DingGlanceWidget.refreshAll(app)
            localTransient.update { it.copy(statusBanner = "House name updated") }
        }
    }

    fun refreshPeers() {
        viewModelScope.launch {
            localTransient.update { it.copy(isScanning = true, error = null) }
            discovery.announce()
            discovery.discoverPeers(timeoutMs = 1800L)
            DingGlanceWidget.refreshAll(app)
            val onlineCount = _uiState.value.peers.count { it.isOnline }
            localTransient.update {
                it.copy(
                    isScanning = false,
                    statusBanner = "LAN scanned · $onlineCount online"
                )
            }
        }
    }

    fun updateAppearance(
        glassBlur: Float? = null,
        glassTransparency: Float? = null,
        accentTint: String? = null,
        widgetCompact: Boolean? = null
    ) {
        viewModelScope.launch {
            dataStore.updateAppearance(glassBlur, glassTransparency, accentTint, widgetCompact)
            DingGlanceWidget.refreshAll(app)
        }
    }

    fun changePin(newPin: String) {
        if (newPin.length != 4 || newPin.any { !it.isDigit() }) return
        viewModelScope.launch {
            dataStore.changePin(newPin)
            localTransient.update { it.copy(pin = newPin, statusBanner = "House PIN updated") }
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            dataStore.clearHistory()
            DingGlanceWidget.refreshAll(app)
        }
    }

    fun leaveHouse() {
        viewModelScope.launch {
            runCatching { discovery.sendGoodbye() }
            discovery.clearDiscoveredPeers()
            dataStore.leaveHouse()
            localTransient.update { it.copy(pin = "", error = null, statusBanner = null) }
            DingGlanceWidget.refreshAll(app)
        }
    }
}
