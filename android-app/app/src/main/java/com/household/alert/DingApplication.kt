package com.household.alert

import android.app.Application
import com.household.alert.audio.AudioPlaybackManager
import com.household.alert.audio.AudioRecorder
import com.household.alert.discovery.UdpDiscoveryService
import com.household.alert.messaging.HttpServer
import com.household.alert.messaging.PeerClient
import com.household.alert.protocol.HistoryAlert
import com.household.alert.service.DiscoveryForegroundService
import com.household.alert.storage.JsonDataStore
import com.household.alert.ui.widget.DingGlanceWidget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import java.util.UUID

class DingApplication : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var dataStore: JsonDataStore
        private set
    lateinit var audioPlayback: AudioPlaybackManager
        private set
    lateinit var audioRecorder: AudioRecorder
        private set
    lateinit var discoveryService: UdpDiscoveryService
        private set
    lateinit var httpServer: HttpServer
        private set
    lateinit var peerClient: PeerClient
        private set

    private val _incomingAlerts = MutableSharedFlow<HistoryAlert>(extraBufferCapacity = 16)
    val incomingAlerts = _incomingAlerts.asSharedFlow()

    @Volatile
    private var networkingStarted = false

    private var widgetRefreshJob: Job? = null
    private val emergencyQueueLock = Any()
    private var emergencyWorkerActive = false
    private var emergencyQueuedCount = 0

    fun triggerEmergencyBroadcast(onStatus: (message: String, isError: Boolean) -> Unit) {
        val queuedPosition: Int? = synchronized(emergencyQueueLock) {
            if (emergencyWorkerActive) {
                if (emergencyQueuedCount < 3) {
                    emergencyQueuedCount += 1
                    emergencyQueuedCount
                } else {
                    -1
                }
            } else {
                emergencyWorkerActive = true
                null
            }
        }

        if (queuedPosition != null) {
            if (queuedPosition > 0) {
                onStatus("Emergency queued ($queuedPosition next after current finishes)", false)
            }
            return
        }

        appScope.launch {
            try {
                while (true) {
                    val sentOk = sendSingleEmergencyBurst(onStatus)
                    if (!sentOk) {
                        synchronized(emergencyQueueLock) { emergencyQueuedCount = 0 }
                        break
                    }
                    // Wait for current 10s ring window before dispatching the next queued Emergency
                    delay(10_200L)
                    val shouldContinue = synchronized(emergencyQueueLock) {
                        if (emergencyQueuedCount > 0) {
                            emergencyQueuedCount -= 1
                            true
                        } else {
                            emergencyWorkerActive = false
                            false
                        }
                    }
                    if (!shouldContinue) break
                }
            } finally {
                synchronized(emergencyQueueLock) {
                    emergencyQueuedCount = 0
                    emergencyWorkerActive = false
                }
            }
        }
    }

    private suspend fun sendSingleEmergencyBurst(onStatus: (String, Boolean) -> Unit): Boolean {
        val cfg = dataStore.loadConfig()
        val liveById = discoveryService.getDiscoveredPeersSnapshot().associateBy { it.peerId }
        val knownList = cfg.knownPeers.values.filter { it.peerId != cfg.selfPeer.peerId }
        if (knownList.isEmpty()) {
            onStatus("No other household devices yet", false)
            return false
        }
        val targets = knownList.filter { liveById.containsKey(it.peerId) }.ifEmpty { knownList }
        val succeeded = coroutineScope {
            targets.map { p ->
                async {
                    val live = liveById[p.peerId]
                    peerClient.sendUrgentAlert(
                        targetPeerId = p.peerId,
                        targetAddr = live?.apiAddr ?: p.apiAddr,
                        targetPort = live?.apiPort ?: p.apiPort,
                        senderId = cfg.selfPeer.peerId,
                        senderName = cfg.selfPeer.peerName,
                        houseId = cfg.house?.houseId
                    )
                }
            }.awaitAll().count { it.isSuccess }
        }
        return if (succeeded > 0) {
            dataStore.appendHistory(
                HistoryAlert(
                    id = UUID.randomUUID().toString(),
                    senderId = cfg.selfPeer.peerId,
                    senderName = "To All ($succeeded)",
                    type = "urgent",
                    label = "Emergency"
                )
            )
            requestWidgetRefresh()
            val offlineCount = targets.size - succeeded
            val suffix = if (offlineCount > 0) " · $offlineCount offline" else ""
            onStatus("Emergency sent to $succeeded device${if (succeeded > 1) "s" else ""}$suffix", false)
            true
        } else {
            onStatus("All household devices are currently offline", true)
            false
        }
    }

    fun requestWidgetRefresh() {
        widgetRefreshJob?.cancel()
        widgetRefreshJob = appScope.launch {
            delay(120L)
            DingGlanceWidget.refreshAll(this@DingApplication)
        }
    }

    override fun onCreate() {
        super.onCreate()
        dataStore = JsonDataStore(this)
        audioPlayback = AudioPlaybackManager(this)
        audioRecorder = AudioRecorder()

        httpServer = HttpServer(
            dataStore = dataStore,
            audioPlayback = audioPlayback,
            onIncomingAlert = { alert ->
                _incomingAlerts.emit(alert)
                val cfg = dataStore.loadConfig()
                if (cfg.settings.showNotifications && !cfg.settings.muted) {
                    DiscoveryForegroundService.postIncomingAlertNotification(this@DingApplication, alert)
                }
                requestWidgetRefresh()
            },
            onHouseSynced = {
                requestWidgetRefresh()
            },
            onPeerActivity = { peerId, srcIp ->
                discoveryService.markPeerAliveFromTraffic(peerId, srcIp)
            }
        )
        peerClient = PeerClient(httpServer)
        discoveryService = UdpDiscoveryService(
            context = this,
            dataStore = dataStore,
            onPeersChanged = {
                requestWidgetRefresh()
            }
        )
    }

    @Synchronized
    fun ensureNetworkingStarted() {
        if (networkingStarted) return
        networkingStarted = true
        appScope.launch {
            httpServer.start()
            discoveryService.start()
        }
    }
}
