package com.household.alert.ui.compose.screens

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.household.alert.R
import com.household.alert.audio.AudioPlaybackManager
import com.household.alert.protocol.CustomAlert
import com.household.alert.protocol.HistoryAlert
import com.household.alert.protocol.HouseRole
import com.household.alert.ui.compose.LiquidGlassColors
import com.household.alert.ui.compose.LiquidGlassPillButton
import com.household.alert.ui.compose.LocalGlassStyle
import com.household.alert.ui.compose.liquidGlassSurface
import com.household.alert.ui.viewmodel.HouseUiState
import java.time.Duration
import java.time.Instant

@Composable
fun ManageScreen(
    state: HouseUiState,
    initialTab: String = "alerts",
    onRenamePeer: (peerId: String, name: String) -> Unit,
    onTogglePeerAdmin: (peerId: String) -> Unit,
    onRemovePeer: (peerId: String) -> Unit,
    onRefreshPeers: () -> Unit,
    onToggleRecordCustom: () -> Unit,
    onPreviewDraftCustom: () -> Unit,
    onSaveDraftCustom: (name: String) -> Unit,
    onPlayCustomAlert: (CustomAlert) -> Unit,
    onDeleteCustomAlert: (alertId: String) -> Unit,
    onPlayPreset: (AudioPlaybackManager.BuiltInPreset) -> Unit,
    onAddPresetToLibrary: (AudioPlaybackManager.BuiltInPreset) -> Unit,
    onReplayAlert: (HistoryAlert) -> Unit,
    onClearHistory: () -> Unit,
    modifier: Modifier = Modifier
) {
    val style = LocalGlassStyle.current
    var activeTab by remember { mutableStateOf(initialTab) }
    var editingPeerId by remember { mutableStateOf<String?>(null) }
    var editName by remember { mutableStateOf("") }
    var draftAlertName by remember { mutableStateOf("") }

    LaunchedEffect(initialTab) {
        activeTab = initialTab
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 6.dp)
    ) {
        Text(
            text = "Alerts & House",
            color = LiquidGlassColors.TextPrimary,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "Manage members, record voice chimes, and replay history",
            color = LiquidGlassColors.TextSecondary,
            fontSize = 12.sp
        )

        Spacer(Modifier.height(14.dp))

        // Segmented Liquid Glass Pill Tabs
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassSurface(cornerRadius = 999.dp)
                .padding(5.dp)
        ) {
            listOf(
                "members" to "Members (${state.peers.size})",
                "alerts" to "Custom Alerts",
                "history" to "History (${state.alertHistory.size})"
            ).forEach { (key, label) ->
                val selected = activeTab == key
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .height(36.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(
                            if (selected) {
                                Brush.verticalGradient(listOf(style.accent.light, style.accent.primary))
                            } else {
                                Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent))
                            }
                        )
                        .clickable { activeTab = key }
                        .padding(horizontal = 6.dp)
                ) {
                    Text(
                        text = label,
                        color = if (selected) Color.White else LiquidGlassColors.TextSecondary,
                        fontSize = 11.5.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1
                    )
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        when (activeTab) {
            "members" -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp)
                ) {
                    Text(
                        text = "HOUSEHOLD DEVICES",
                        color = LiquidGlassColors.TextMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    LiquidGlassPillButton(
                        text = if (state.isScanning) "Scanning..." else "Scan LAN",
                        isPrimary = false,
                        enabled = !state.isScanning,
                        onClick = onRefreshPeers
                    )
                }
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 12.dp)
                ) {
                    items(state.peers, key = { it.peerId }) { peer ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier
                                .fillMaxWidth()
                                .liquidGlassSurface(cornerRadius = 18.dp)
                                .padding(horizontal = 14.dp, vertical = 12.dp)
                        ) {
                            if (editingPeerId == peer.peerId) {
                                OutlinedTextField(
                                    value = editName,
                                    onValueChange = { editName = it },
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(onClick = {
                                    onRenamePeer(peer.peerId, editName)
                                    editingPeerId = null
                                }) {
                                    Icon(Icons.Rounded.Check, contentDescription = "Save", tint = LiquidGlassColors.AccentGreen)
                                }
                            } else {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(9.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (peer.isOnline) LiquidGlassColors.AccentGreen
                                                else LiquidGlassColors.OfflineGray
                                            )
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Column {
                                        Text(
                                            text = if (peer.isSelf) "${peer.peerName} (You)" else peer.peerName,
                                            color = LiquidGlassColors.TextPrimary,
                                            fontSize = 14.5.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = buildString {
                                                if (peer.role != HouseRole.MEMBER) {
                                                    append(peer.role.label)
                                                    append(" • ")
                                                }
                                                append(peer.peerType.name)
                                                append(" • ")
                                                append(if (peer.isOnline) "Online" else "Offline")
                                            },
                                            color = LiquidGlassColors.TextMuted,
                                            fontSize = 11.5.sp
                                        )
                                    }
                                }
                                if (!peer.isSelf) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (state.selfRole == HouseRole.OWNER) {
                                            val isAdmin = peer.role == HouseRole.ADMIN
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(999.dp))
                                                    .background(
                                                        if (isAdmin) style.accent.primary.copy(alpha = 0.28f)
                                                        else Color(0x18FFFFFF)
                                                    )
                                                    .border(
                                                        1.dp,
                                                        if (isAdmin) style.accent.light.copy(alpha = 0.65f) else Color(0x28FFFFFF),
                                                        RoundedCornerShape(999.dp)
                                                    )
                                                    .clickable { onTogglePeerAdmin(peer.peerId) }
                                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                            ) {
                                                Text(
                                                    text = if (isAdmin) "Admin" else "+ Admin",
                                                    color = if (isAdmin) style.accent.light else LiquidGlassColors.TextSecondary,
                                                    fontSize = 10.5.sp,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            }
                                            Spacer(Modifier.width(4.dp))
                                        }
                                        IconButton(onClick = {
                                            editingPeerId = peer.peerId
                                            editName = peer.peerName
                                        }) {
                                            Icon(Icons.Rounded.Edit, contentDescription = "Rename", tint = LiquidGlassColors.TextSecondary)
                                        }
                                        IconButton(onClick = { onRemovePeer(peer.peerId) }) {
                                            Icon(Icons.Rounded.Delete, contentDescription = "Remove", tint = LiquidGlassColors.AccentRedLight)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            "alerts" -> {
                val customList = state.customAlerts.values.toList()
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 14.dp)
                ) {
                    // Built-in Voice / Sound Recorder Card
                    item {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .liquidGlassSurface(cornerRadius = 22.dp, strong = true)
                                .padding(16.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "Record Custom Voice Alert",
                                    color = LiquidGlassColors.TextPrimary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = if (state.isRecordingCustomAlert) "00:${state.customRecordingSeconds.toString().padStart(2, '0')}"
                                    else if (state.hasDraftCustomAudio) "Ready"
                                    else "Max 15s",
                                    color = if (state.isRecordingCustomAlert) LiquidGlassColors.AccentRedLight else LiquidGlassColors.TextMuted,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }

                            OutlinedTextField(
                                value = draftAlertName,
                                onValueChange = { if (it.length <= 30) draftAlertName = it },
                                label = { Text("Alert Name") },
                                placeholder = { Text("e.g., Dinner Ready, Come Here") },
                                singleLine = true,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = style.accent.light,
                                    unfocusedBorderColor = Color(0x2EFFFFFF),
                                    focusedTextColor = LiquidGlassColors.TextPrimary,
                                    unfocusedTextColor = LiquidGlassColors.TextPrimary,
                                    focusedContainerColor = Color(0x3005070C),
                                    unfocusedContainerColor = Color(0x2005070C)
                                ),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth()
                            )

                            // Live Waveform Visualizer
                            WaveformStrip(
                                amplitude = if (state.isRecordingCustomAlert) state.recordingAmplitude else 0.06f,
                                active = state.isRecordingCustomAlert,
                                accentColor = if (state.isRecordingCustomAlert) LiquidGlassColors.AccentRedLight else style.accent.light
                            )

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .weight(1.3f)
                                        .height(44.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(
                                            if (state.isRecordingCustomAlert) LiquidGlassColors.DangerPillBrush
                                            else LiquidGlassColors.GlassPillBrush
                                        )
                                        .border(1.dp, Color(0x38FFFFFF), RoundedCornerShape(999.dp))
                                        .clickable(onClick = onToggleRecordCustom)
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_mic),
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = when {
                                                state.isRecordingCustomAlert -> "Stop"
                                                state.hasDraftCustomAudio -> "Re-record"
                                                else -> "Record"
                                            },
                                            color = Color.White,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }

                                if (state.hasDraftCustomAudio && !state.isRecordingCustomAlert) {
                                    IconButton(
                                        onClick = onPreviewDraftCustom,
                                        modifier = Modifier
                                            .size(44.dp)
                                            .clip(CircleShape)
                                            .background(Color(0x22FFFFFF))
                                            .border(1.dp, Color(0x32FFFFFF), CircleShape)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.PlayArrow,
                                            contentDescription = "Preview",
                                            tint = Color.White
                                        )
                                    }
                                }

                                LiquidGlassPillButton(
                                    text = "Save",
                                    enabled = !state.isRecordingCustomAlert && state.hasDraftCustomAudio && draftAlertName.isNotBlank(),
                                    onClick = {
                                        onSaveDraftCustom(draftAlertName)
                                        draftAlertName = ""
                                    },
                                    modifier = Modifier.weight(1f).height(44.dp)
                                )
                            }
                        }
                    }

                    // Saved Custom Alerts
                    if (customList.isNotEmpty()) {
                        item {
                            Text(
                                text = "YOUR SAVED ALERTS",
                                color = LiquidGlassColors.TextMuted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.8.sp
                            )
                        }
                        items(customList, key = { it.id }) { alert ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .liquidGlassSurface(cornerRadius = 18.dp)
                                    .padding(horizontal = 14.dp, vertical = 10.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = alert.name,
                                        color = LiquidGlassColors.TextPrimary,
                                        fontSize = 14.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "Custom ${alert.format.name} • ${(alert.audioData.size / 1024)} KB",
                                        color = LiquidGlassColors.TextMuted,
                                        fontSize = 11.sp
                                    )
                                }
                                Row {
                                    IconButton(onClick = { onPlayCustomAlert(alert) }) {
                                        Icon(Icons.Rounded.PlayArrow, contentDescription = "Play", tint = style.accent.light)
                                    }
                                    IconButton(onClick = { onDeleteCustomAlert(alert.id) }) {
                                        Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = LiquidGlassColors.AccentRedLight)
                                    }
                                }
                            }
                        }
                    }

                    // Preset Library
                    item {
                        Text(
                            text = "PRESET CHIME LIBRARY",
                            color = LiquidGlassColors.TextMuted,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp
                        )
                    }
                    items(AudioPlaybackManager.BUILT_IN_PRESETS, key = { it.id }) { preset ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier
                                .fillMaxWidth()
                                .liquidGlassSurface(cornerRadius = 18.dp)
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = preset.name,
                                    color = LiquidGlassColors.TextPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = preset.subtitle,
                                    color = LiquidGlassColors.TextMuted,
                                    fontSize = 11.sp
                                )
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(onClick = { onPlayPreset(preset) }) {
                                    Icon(Icons.Rounded.PlayArrow, contentDescription = "Test", tint = style.accent.light)
                                }
                                IconButton(onClick = { onAddPresetToLibrary(preset) }) {
                                    Icon(Icons.Rounded.Add, contentDescription = "Save preset", tint = LiquidGlassColors.TextPrimary)
                                }
                            }
                        }
                    }
                }
            }

            "history" -> {
                Column(modifier = Modifier.fillMaxSize()) {
                    if (state.alertHistory.isNotEmpty()) {
                        Row(
                            horizontalArrangement = Arrangement.End,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(Color(0x24FF453A))
                                    .border(1.dp, Color(0x45FF453A), RoundedCornerShape(999.dp))
                                    .clickable(onClick = onClearHistory)
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = "Clear All",
                                    color = LiquidGlassColors.AccentRedLight,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }

                    if (state.alertHistory.isEmpty()) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .liquidGlassSurface(cornerRadius = 20.dp)
                                .padding(28.dp)
                        ) {
                            Text(
                                text = "No alerts recorded yet.",
                                color = LiquidGlassColors.TextMuted,
                                fontSize = 13.sp
                            )
                        }
                    } else {
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(bottom = 14.dp)
                        ) {
                            items(state.alertHistory, key = { it.id }) { alert ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .liquidGlassSurface(cornerRadius = 18.dp)
                                        .padding(horizontal = 14.dp, vertical = 10.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = alert.senderName,
                                            color = LiquidGlassColors.TextPrimary,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                text = alert.type.uppercase(),
                                                color = if (alert.type == "voice") LiquidGlassColors.AccentPurple else LiquidGlassColors.AccentGreen,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text(
                                                text = "${alert.label} • ${formatHistoryRelTime(alert.timestamp)}",
                                                color = LiquidGlassColors.TextMuted,
                                                fontSize = 11.sp
                                            )
                                        }
                                    }
                                    IconButton(onClick = { onReplayAlert(alert) }) {
                                        Icon(Icons.Rounded.PlayArrow, contentDescription = "Replay", tint = style.accent.light)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WaveformStrip(
    amplitude: Float,
    active: Boolean,
    accentColor: Color
) {
    val weights = listOf(0.28f, 0.45f, 0.72f, 0.95f, 0.62f, 1.0f, 0.78f, 0.5f, 0.88f, 0.65f, 0.42f, 0.8f, 0.55f, 0.35f)
    Row(
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0x2805070C))
            .padding(horizontal = 12.dp)
    ) {
        weights.forEach { w ->
            val h by animateDpAsState(
                targetValue = if (active) (6f + amplitude * w * 28f).dp else (6f + w * 8f).dp,
                label = "wave"
            )
            Box(
                modifier = Modifier
                    .width(5.dp)
                    .height(h)
                    .clip(RoundedCornerShape(999.dp))
                    .background(accentColor.copy(alpha = if (active) 0.95f else 0.40f))
            )
        }
    }
}

private fun formatHistoryRelTime(isoTimestamp: String): String {
    val parsed = runCatching { Instant.parse(isoTimestamp) }.getOrNull() ?: return "Just now"
    val mins = Duration.between(parsed, Instant.now()).toMinutes().coerceAtLeast(0)
    return when {
        mins < 1 -> "Just now"
        mins < 60 -> "${mins}m ago"
        mins < 1440 -> "${mins / 60}h ago"
        else -> "${mins / 1440}d ago"
    }
}
