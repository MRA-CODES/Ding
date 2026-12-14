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
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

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
                if (cfg.settings.showNotifications) {
                    DiscoveryForegroundService.postIncomingAlertNotification(this@DingApplication, alert)
                }
                DingGlanceWidget.refreshAll(this@DingApplication)
            }
        )
        peerClient = PeerClient(httpServer)
        discoveryService = UdpDiscoveryService(
            context = this,
            dataStore = dataStore,
            onPeersChanged = {
                DingGlanceWidget.refreshAll(this@DingApplication)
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
