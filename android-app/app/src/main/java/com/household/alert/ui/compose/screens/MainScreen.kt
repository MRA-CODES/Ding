package com.household.alert.ui.compose.screens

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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.household.alert.R
import com.household.alert.protocol.HistoryAlert
import com.household.alert.ui.compose.LiquidGlassColors
import com.household.alert.ui.compose.LocalGlassStyle
import com.household.alert.ui.compose.components.MemberCard
import com.household.alert.ui.compose.liquidGlassSurface
import com.household.alert.ui.viewmodel.HouseUiState
import com.household.alert.ui.viewmodel.UiPeer

@Composable
fun MainScreen(
    state: HouseUiState,
    onOpenNewAlert: () -> Unit,
    onUnmuteClick: () -> Unit,
    onMicPressStart: (String) -> Unit,
    onMicPressEnd: (UiPeer) -> Unit,
    onDefaultAlert: (UiPeer) -> Unit,
    onCustomAlert: (UiPeer, String) -> Unit,
    onReplayAlert: (HistoryAlert) -> Unit,
    modifier: Modifier = Modifier
) {
    val style = LocalGlassStyle.current
    val onlineCount = state.peers.count { it.isOnline }

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 84.dp)
    ) {
        // Glass Header
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassSurface(cornerRadius = 22.dp, strong = true)
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Ding",
                        color = LiquidGlassColors.TextPrimary,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.width(8.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color(0x1EFFFFFF))
                            .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(999.dp))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(LiquidGlassColors.AccentGreen)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = "$onlineCount/${state.peers.size} online",
                            color = LiquidGlassColors.TextPrimary,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = state.houseName.ifBlank { "My Household" },
                    color = LiquidGlassColors.TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (state.muted) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(LiquidGlassColors.AccentRed.copy(alpha = 0.22f))
                            .border(1.dp, LiquidGlassColors.AccentRedLight.copy(alpha = 0.55f), RoundedCornerShape(999.dp))
                            .clickable(onClick = onUnmuteClick)
                            .padding(horizontal = 10.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = "Muted",
                            color = LiquidGlassColors.AccentRedLight,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(style.accent.primary.copy(alpha = 0.24f))
                        .border(1.dp, style.accent.light.copy(alpha = 0.55f), RoundedCornerShape(999.dp))
                        .clickable(onClick = onOpenNewAlert)
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = "New custom alert",
                        tint = Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "New Alert",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        if (!state.error.isNullOrBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = state.error,
                color = LiquidGlassColors.AccentRedLight,
                fontSize = 12.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlassSurface(cornerRadius = 14.dp)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            )
        } else if (!state.statusBanner.isNullOrBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = state.statusBanner,
                color = LiquidGlassColors.AccentGreen,
                fontSize = 12.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlassSurface(cornerRadius = 14.dp)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            )
        }

        Spacer(Modifier.height(12.dp))

        // Scrollable Member List
        val allAlerts = state.customAlerts.values.toList()
        val visiblePeers = if (state.showOfflineMembers) {
            state.peers
        } else {
            state.peers.filter { it.isSelf || it.isOnline }
        }
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(bottom = 10.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            items(visiblePeers, key = { it.peerId }) { peer ->
                MemberCard(
                    peer = peer,
                    customAlerts = allAlerts,
                    isRecording = state.recordingPeerId == peer.peerId,
                    onMicPressStart = { onMicPressStart(peer.peerId) },
                    onMicPressEnd = { onMicPressEnd(peer) },
                    onDefaultAlertClick = { onDefaultAlert(peer) },
                    onCustomAlertClick = { alertId -> onCustomAlert(peer, alertId) }
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        // Compact Recent Alerts Strip (Always visible)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassSurface(cornerRadius = 18.dp)
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Text(
                text = "RECENT ALERTS",
                color = LiquidGlassColors.TextMuted,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp
            )
            Spacer(Modifier.height(6.dp))
            if (state.alertHistory.isEmpty()) {
                Text(
                    text = "No recent alerts yet. Tap Test Self or Ding to chime.",
                    color = LiquidGlassColors.TextSecondary,
                    fontSize = 12.sp
                )
            } else {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(state.alertHistory.take(5), key = { it.id }) { alert ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .widthIn(max = 185.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(LiquidGlassColors.GlassPillBrush)
                                .border(1.dp, Color(0x2BFFFFFF), RoundedCornerShape(999.dp))
                                .clickable { onReplayAlert(alert) }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                painter = painterResource(
                                    if (alert.type == "voice") R.drawable.ic_mic else R.drawable.ic_bell_active
                                ),
                                contentDescription = null,
                                tint = if (alert.type == "voice") LiquidGlassColors.AccentPurple else LiquidGlassColors.AccentGreen,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Column(modifier = Modifier.weight(1f, fill = false)) {
                                Text(
                                    text = alert.senderName,
                                    color = LiquidGlassColors.TextPrimary,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = alert.label,
                                    color = LiquidGlassColors.TextMuted,
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(Modifier.width(6.dp))
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = "Replay",
                                tint = style.accent.light,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
