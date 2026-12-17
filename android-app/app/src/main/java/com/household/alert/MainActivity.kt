package com.household.alert

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.household.alert.service.DiscoveryForegroundService
import com.household.alert.ui.compose.FloatingGlassNavBar
import com.household.alert.ui.compose.LiquidGlassBackdrop
import com.household.alert.ui.compose.LiquidGlassTheme
import com.household.alert.ui.compose.MainNavTab
import com.household.alert.ui.compose.components.TutorialOverlay
import com.household.alert.ui.compose.screens.MainScreen
import com.household.alert.ui.compose.screens.ManageScreen
import com.household.alert.ui.compose.screens.OnboardingScreen
import com.household.alert.ui.compose.screens.SettingsScreen
import com.household.alert.ui.viewmodel.HouseViewModel

class MainActivity : ComponentActivity() {
    private val viewModel: HouseViewModel by viewModels()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        DiscoveryForegroundService.start(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestNeededPermissions()
        DiscoveryForegroundService.start(this)

        setContent {
            val state by viewModel.uiState.collectAsStateWithLifecycle()
            val lifecycleOwner = LocalLifecycleOwner.current

            DisposableEffect(lifecycleOwner) {
                val observer = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_RESUME) {
                        viewModel.onAppForegrounded()
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
            }

            LiquidGlassTheme(
                glassBlur = state.glassBlur,
                glassTransparency = state.glassTransparency,
                accentTint = state.accentTint,
                glassStyle = state.glassStyle
            ) {
                var selectedTab by remember { mutableStateOf(MainNavTab.HOME) }
                var alertsSubTab by remember { mutableStateOf("alerts") }
                val tutorialTargets = remember { mutableStateMapOf<String, Rect>() }

                when {
                    !state.isInitialized -> Unit
                    state.houseId == null -> {
                        OnboardingScreen(
                            state = state,
                            onRescan = { viewModel.scanWifiAndPeers() },
                            onCreateHouse = { name, pin, device ->
                                viewModel.createHouse(name, pin, device)
                            },
                            onJoinHouse = { pin, device, houseId ->
                                viewModel.joinHouse(pin, device, houseId)
                            },
                            onSwitchSavedHouse = { id ->
                                viewModel.switchHouse(id)
                            }
                        )
                    }
                    else -> {
                        LiquidGlassBackdrop {
                            Box(modifier = Modifier.fillMaxSize()) {
                                // Column separates content strictly ABOVE FloatingGlassNavBar so OEM/Realme bars never overlap Recent Alerts
                                Column(modifier = Modifier.fillMaxSize()) {
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxWidth()
                                    ) {
                                        Crossfade(
                                            targetState = selectedTab,
                                            label = "mainTabTransition"
                                        ) { tab ->
                                            when (tab) {
                                                MainNavTab.HOME -> {
                                                    MainScreen(
                                                        state = state,
                                                        onOpenNewAlert = {
                                                            alertsSubTab = "alerts"
                                                            selectedTab = MainNavTab.ALERTS
                                                        },
                                                        onUnmuteClick = {
                                                            viewModel.updateBehaviorSettings(muted = false)
                                                        },
                                                        onSwitchHouse = { id -> viewModel.switchHouse(id) },
                                                        onAddAnotherHouse = { viewModel.addAnotherHouse() },
                                                        onForgetSavedHouse = { id -> viewModel.forgetSavedHouse(id) },
                                                        onDingAll = { viewModel.sendDingAll() },
                                                        onUrgentAll = { viewModel.sendUrgentAll() },
                                                        onQuickPersonDing = { viewModel.sendQuickPersonAlert() },
                                                        onStopUrgentRing = { viewModel.stopUrgentRing() },
                                                        onMicPressStart = { peerId ->
                                                            ensureMicPermissionThenRecord(peerId)
                                                        },
                                                        onMicPressEnd = { peer ->
                                                            viewModel.stopVoiceRecordingAndSend(peer)
                                                        },
                                                        onDefaultAlert = { peer -> viewModel.sendDefaultAlert(peer) },
                                                        onCustomAlert = { peer, alertId -> viewModel.sendCustomAlert(peer, alertId) },
                                                        onReplayAlert = { alert -> viewModel.replayAlert(alert) },
                                                        onReportTutorialTarget = { key, rect ->
                                                            tutorialTargets[key] = rect
                                                        }
                                                    )
                                                }
                                                MainNavTab.ALERTS -> {
                                                    ManageScreen(
                                                        state = state,
                                                        initialTab = alertsSubTab,
                                                        onRenamePeer = { id, newName -> viewModel.renamePeer(id, newName) },
                                                        onTogglePeerAdmin = { id -> viewModel.togglePeerAdmin(id) },
                                                        onRemovePeer = { id -> viewModel.removePeer(id) },
                                                        onRefreshPeers = { viewModel.refreshPeers() },
                                                        onToggleRecordCustom = {
                                                            ensureMicPermissionForCustomRecorder()
                                                        },
                                                        onPreviewDraftCustom = { viewModel.previewDraftCustomAlert() },
                                                        onSaveDraftCustom = { name -> viewModel.saveDraftCustomAlert(name) },
                                                        onPlayCustomAlert = { alert -> viewModel.playCustomAlertPreview(alert) },
                                                        onDeleteCustomAlert = { alertId -> viewModel.deleteCustomAlert(alertId) },
                                                        onPlayPreset = { preset -> viewModel.playPresetPreview(preset) },
                                                        onAddPresetToLibrary = { preset -> viewModel.savePresetAsCustomAlert(preset) },
                                                        onReplayAlert = { alert -> viewModel.replayAlert(alert) },
                                                        onClearHistory = { viewModel.clearHistory() }
                                                    )
                                                }
                                                MainNavTab.SETTINGS -> {
                                                    SettingsScreen(
                                                        state = state,
                                                        onUpdateSelfName = { newName -> viewModel.updateSelfName(newName) },
                                                        onRenameHouse = { newHouse -> viewModel.renameHouse(newHouse) },
                                                        onVolumeChange = { vol -> viewModel.setVolume(vol) },
                                                        onTestSound = { viewModel.testSound() },
                                                        onBehaviorChange = { autoPlay, muted, showNotifs, showOffline ->
                                                            viewModel.updateBehaviorSettings(
                                                                autoPlay = autoPlay,
                                                                muted = muted,
                                                                showNotifications = showNotifs,
                                                                showOfflineMembers = showOffline
                                                            )
                                                        },
                                                        onWidgetGlassChange = { blur, transp, accent, compact, glassStyle ->
                                                            viewModel.updateAppearance(blur, transp, accent, compact, glassStyle)
                                                        },
                                                        onSetPinnedQuickPeer = { id -> viewModel.setPinnedQuickPeer(id) },
                                                        onSwitchHouse = { id -> viewModel.switchHouse(id) },
                                                        onAddAnotherHouse = { viewModel.addAnotherHouse() },
                                                        onForgetSavedHouse = { id -> viewModel.forgetSavedHouse(id) },
                                                        onShowTutorial = {
                                                            selectedTab = MainNavTab.HOME
                                                            viewModel.openTutorial()
                                                        },
                                                        onChangePin = { newPin -> viewModel.changePin(newPin) },
                                                        onRefreshPeers = { viewModel.refreshPeers() },
                                                        onLeaveHouse = { viewModel.leaveHouse() }
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    FloatingGlassNavBar(
                                        selectedTab = selectedTab,
                                        onSelectTab = { tab ->
                                            viewModel.clearBanner()
                                            selectedTab = tab
                                        }
                                    )
                                }

                                if (state.showTutorialOverlay) {
                                    TutorialOverlay(
                                        targetRects = tutorialTargets,
                                        onDismiss = { viewModel.completeTutorial() }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun ensureMicPermissionThenRecord(peerId: String) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            viewModel.startVoiceRecording(peerId)
        } else {
            permissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
        }
    }

    private fun ensureMicPermissionForCustomRecorder() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            viewModel.toggleCustomAlertRecording()
        } else {
            permissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
        }
    }

    private fun requestNeededPermissions() {
        val perms = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (perms.isNotEmpty()) {
            permissionLauncher.launch(perms.toTypedArray())
        }
    }
}
