package com.household.alert.ui.widget

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.household.alert.DingApplication
import com.household.alert.R
import com.household.alert.protocol.HistoryAlert
import com.household.alert.ui.compose.LiquidGlassColors
import com.household.alert.ui.compose.LiquidGlassTheme
import com.household.alert.ui.compose.liquidGlassSurface
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Lightweight transparent floating voice-recording overlay launched directly
 * from the 4x5 Glance home screen widget's Mic button.
 */
class VoiceRecordOverlayActivity : ComponentActivity() {

    private var hasPermissionState by mutableStateOf(false)

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasPermissionState = granted
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val peerId = intent.getStringExtra("target_peer_id").orEmpty()
        val peerName = intent.getStringExtra("target_peer_name") ?: "Member"
        val peerAddr = intent.getStringExtra("target_peer_addr").orEmpty()
        val peerPort = intent.getIntExtra("target_peer_port", 8080)
        val isSelf = intent.getBooleanExtra("is_self", false)

        hasPermissionState = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasPermissionState) {
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }

        val app = application as DingApplication

        setContent {
            val cfgState by app.dataStore.configFlow.collectAsStateWithLifecycle(initialValue = null)
            LiquidGlassTheme(accentTint = cfgState?.settings?.accentTint ?: "blue") {
                val scope = rememberCoroutineScope()
                val amplitude by app.audioRecorder.amplitude.collectAsStateWithLifecycle()
                var isRecording by remember { mutableStateOf(false) }
                var isSending by remember { mutableStateOf(false) }
                var seconds by remember { mutableIntStateOf(0) }
                var errorText by remember { mutableStateOf<String?>(null) }

                fun stopAndSend() {
                    if (!isRecording || isSending) return
                    val (wavBytes, durationMs) = app.audioRecorder.stopRecording()
                    isRecording = false
                    if (wavBytes.size <= 44) {
                        finish()
                        return
                    }
                    isSending = true
                    scope.launch {
                        val cfg = app.dataStore.loadConfig()
                        val b64 = Base64.encodeToString(wavBytes, Base64.NO_WRAP)
                        if (isSelf) {
                            app.audioPlayback.playAudioBytes(wavBytes, "wav", cfg.settings.volume)
                            app.dataStore.appendHistory(
                                HistoryAlert(
                                    id = UUID.randomUUID().toString(),
                                    senderId = cfg.selfPeer.peerId,
                                    senderName = "${cfg.selfPeer.peerName} (Self)",
                                    type = "voice",
                                    label = "Voice Note",
                                    audioData = b64
                                )
                            )
                            DingGlanceWidget.refreshAll(applicationContext)
                            finish()
                        } else {
                            val res = app.peerClient.sendVoiceClip(
                                targetPeerId = peerId,
                                targetAddr = peerAddr,
                                targetPort = peerPort,
                                senderId = cfg.selfPeer.peerId,
                                senderName = cfg.selfPeer.peerName,
                                wavBytes = wavBytes,
                                durationMs = durationMs,
                                houseId = cfg.house?.houseId
                            )
                            res.onSuccess {
                                app.dataStore.appendHistory(
                                    HistoryAlert(
                                        id = UUID.randomUUID().toString(),
                                        senderId = cfg.selfPeer.peerId,
                                        senderName = "To $peerName",
                                        type = "voice",
                                        label = "Voice Note",
                                        audioData = b64
                                    )
                                )
                                DingGlanceWidget.refreshAll(applicationContext)
                                finish()
                            }.onFailure { err ->
                                isSending = false
                                errorText = err.message ?: "Could not reach $peerName"
                            }
                        }
                    }
                }

                // Auto-start recording when opened with permission
                LaunchedEffect(hasPermissionState) {
                    if (hasPermissionState && !isRecording && !isSending) {
                        if (app.audioRecorder.startRecording()) {
                            isRecording = true
                        }
                    }
                }

                LaunchedEffect(isRecording) {
                    seconds = 0
                    while (isActive && isRecording) {
                        delay(1000L)
                        seconds += 1
                        if (seconds >= 20) {
                            stopAndSend()
                            break
                        }
                    }
                }

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            app.audioRecorder.stopRecording()
                            finish()
                        }
                        .padding(24.dp)
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {}
                            .liquidGlassSurface(cornerRadius = 26.dp, strong = true)
                            .padding(20.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column {
                                Text(
                                    text = if (isSelf) "Self-Test Voice Note" else "Voice Note to $peerName",
                                    color = LiquidGlassColors.TextPrimary,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = when {
                                        isSending -> "Sending over Wi-Fi..."
                                        isRecording -> "Recording • 00:${seconds.toString().padStart(2, '0')}"
                                        !hasPermissionState -> "Microphone permission needed"
                                        else -> "Tap mic to record"
                                    },
                                    color = if (isRecording) LiquidGlassColors.AccentRedLight else LiquidGlassColors.TextSecondary,
                                    fontSize = 12.sp
                                )
                            }

                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(Color(0x22FFFFFF))
                                    .clickable {
                                        app.audioRecorder.stopRecording()
                                        finish()
                                    }
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Cancel",
                                    tint = LiquidGlassColors.TextSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        Spacer(Modifier.height(18.dp))

                        // Live Glass Waveform Visualizer
                        OverlayWaveform(amplitude = if (isRecording) amplitude else 0.08f)

                        Spacer(Modifier.height(18.dp))

                        if (!errorText.isNullOrBlank()) {
                            Text(
                                text = errorText!!,
                                color = LiquidGlassColors.AccentRedLight,
                                fontSize = 12.sp,
                                modifier = Modifier.padding(bottom = 10.dp)
                            )
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(46.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(Color(0x1EFFFFFF))
                                    .border(1.dp, Color(0x30FFFFFF), RoundedCornerShape(999.dp))
                                    .clickable {
                                        app.audioRecorder.stopRecording()
                                        finish()
                                    }
                            ) {
                                Text(
                                    text = "Cancel",
                                    color = LiquidGlassColors.TextPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }

                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .weight(1.4f)
                                    .height(46.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(
                                        if (isRecording) LiquidGlassColors.DangerPillBrush
                                        else LiquidGlassColors.PrimaryPillBrush
                                    )
                                    .border(1.dp, Color(0x55FFFFFF), RoundedCornerShape(999.dp))
                                    .clickable(enabled = !isSending) {
                                        if (!hasPermissionState) {
                                            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                        } else if (isRecording) {
                                            stopAndSend()
                                        } else if (app.audioRecorder.startRecording()) {
                                            isRecording = true
                                        }
                                    }
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_mic),
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = if (isSending) "Sending..." else if (isRecording) "Stop & Send" else "Start",
                                        color = Color.White,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        (application as DingApplication).audioRecorder.stopRecording()
        super.onDestroy()
    }
}

@Composable
private fun OverlayWaveform(amplitude: Float) {
    val weights = listOf(0.35f, 0.55f, 0.85f, 1.0f, 0.7f, 0.95f, 0.6f, 0.8f, 0.45f, 0.9f, 0.5f, 0.35f)
    Row(
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.height(44.dp)
    ) {
        weights.forEach { w ->
            val targetH = (8f + (amplitude * w * 34f)).dp
            val animH by animateDpAsState(targetValue = targetH, label = "bar")
            Box(
                modifier = Modifier
                    .width(5.dp)
                    .height(animH)
                    .clip(RoundedCornerShape(999.dp))
                    .background(LiquidGlassColors.AccentBlueLight)
            )
        }
    }
}
