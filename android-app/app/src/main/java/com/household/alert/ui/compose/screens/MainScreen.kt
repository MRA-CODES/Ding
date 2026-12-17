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
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.household.alert.R
import com.household.alert.protocol.HistoryAlert
import com.household.alert.protocol.ProtocolConstants
import com.household.alert.ui.compose.LiquidGlassColors
import com.household.alert.ui.compose.LiquidGlassPillButton
import com.household.alert.ui.compose.LocalGlassStyle
import com.household.alert.ui.compose.components.MemberCard
import com.household.alert.ui.compose.liquidGlassSurface
import com.household.alert.ui.viewmodel.HouseUiState
import com.household.alert.ui.viewmodel.UiPeer
import kotlinx.coroutines.delay
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val CLOCK_TIME_FORMAT = DateTimeFormatter.ofPattern("hh:mm a", Locale.US)
private val CLOCK_DATE_FORMAT = DateTimeFormatter.ofPattern("dd/MM/yyyy • EEE", Locale.US)

@Composable
fun MainScreen(
    state: HouseUiState,
    onOpenNewAlert: () -> Unit,
    onUnmuteClick: () -> Unit,
    onSwitchHouse: (String) -> Unit,
    onAddAnotherHouse: () -> Unit,
    onForgetSavedHouse: (String) -> Unit,
    onDingAll: () -> Unit,
    onUrgentAll: () -> Unit,
    onQuickPersonDing: () -> Unit,
    onStopUrgentRing: () -> Unit,
    onMicPressStart: (String) -> Unit,
    onMicPressEnd: (UiPeer) -> Unit,
    onDefaultAlert: (UiPeer) -> Unit,
    onCustomAlert: (UiPeer, String) -> Unit,
    onReplayAlert: (HistoryAlert) -> Unit,
    onReportTutorialTarget: (String, Rect) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier
) {
    val style = LocalGlassStyle.current
    val haptics = LocalHapticFeedback.current
    val onlineCount = state.peers.count { it.isOnline }
    var showHouseSwitcher by remember { mutableStateOf(false) }

    var clockTick by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            clockTick = System.currentTimeMillis()
            delay(15_000L)
        }
    }
    val nowDateTime = remember(clockTick) { LocalDateTime.now() }
    val formattedTime = remember(nowDateTime) { nowDateTime.format(CLOCK_TIME_FORMAT) }
    val formattedDateDay = remember(nowDateTime) { nowDateTime.format(CLOCK_DATE_FORMAT) }

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 6.dp)
        ) {
            // 1. 2x2 UPPER SECTION (Matches sketch layout):
            //    Row 1: [B1: Ding All Square] | [Big Clock / Formatted Date / Ding • House + X/Y]
            //    Row 2: [Emergency Square]    | [Direct Ding Square]
            val quickTargetName = state.quickTargetPeer?.peerName ?: "Self Test"
            val otherDevicesCount = (state.peers.size - 1).coerceAtLeast(0)

            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .onGloballyPositioned { coords ->
                        onReportTutorialTarget("quick_buttons", coords.boundsInRoot())
                    }
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    // B1: Ding All Square Glass Button
                    QuickActionTile(
                        title = "Ding All",
                        subtitle = if (otherDevicesCount == 0) "No other devices" else "Ring $otherDevicesCount devices",
                        icon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_bell_active),
                                contentDescription = null,
                                tint = style.accent.light,
                                modifier = Modifier.size(20.dp)
                            )
                        },
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onDingAll()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(106.dp)
                    )

                    // Top-Right 3 lines: Big Clock, Formatted Date, Ding • HouseName + Online Count + (+)
                    Column(
                        verticalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .weight(1f)
                            .height(106.dp)
                            .liquidGlassSurface(cornerRadius = 20.dp, strong = true)
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Text(
                            text = formattedTime,
                            color = LiquidGlassColors.TextPrimary,
                            fontSize = 25.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                        Text(
                            text = formattedDateDay,
                            color = LiquidGlassColors.TextSecondary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .weight(1f)
                                    .onGloballyPositioned { coords ->
                                        onReportTutorialTarget("house_switcher", coords.boundsInRoot())
                                    }
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(Color(0x18FFFFFF))
                                    .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(999.dp))
                                    .clickable { showHouseSwitcher = true }
                                    .padding(horizontal = 7.dp, vertical = 4.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(LiquidGlassColors.AccentGreen)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = "Ding • ${state.houseName.ifBlank { "Home" }}",
                                    color = LiquidGlassColors.TextPrimary,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                Spacer(Modifier.width(3.dp))
                                Text(
                                    text = "$onlineCount/${state.peers.size}",
                                    color = LiquidGlassColors.TextSecondary,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                            }

                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .background(Color(0x20FFFFFF))
                                    .border(1.dp, Color(0x32FFFFFF), CircleShape)
                                    .clickable(onClick = onOpenNewAlert)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Add,
                                    contentDescription = "New custom alert",
                                    tint = Color.White,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                    }
                }

                // Row 2: Two Equal Glass Square Buttons (Emergency & Direct Ding)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    QuickActionTile(
                        title = "Emergency",
                        subtitle = "House alarm",
                        icon = {
                            Icon(
                                imageVector = Icons.Rounded.Warning,
                                contentDescription = null,
                                tint = LiquidGlassColors.TextPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onUrgentAll()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(82.dp)
                    )

                    QuickActionTile(
                        title = "Direct Ding",
                        subtitle = if (state.quickTargetPeer != null) "To $quickTargetName" else "Test self",
                        icon = {
                            Icon(
                                imageVector = Icons.Rounded.Person,
                                contentDescription = null,
                                tint = style.accent.light,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onQuickPersonDing()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(82.dp)
                    )
                }
            }

            if (state.muted) {
                Spacer(Modifier.height(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlassSurface(cornerRadius = 14.dp)
                        .padding(horizontal = 12.dp, vertical = 7.dp)
                ) {
                    Text(
                        text = "Incoming alerts are currently muted",
                        color = LiquidGlassColors.AccentRedLight,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "Unmute",
                        color = Color.White,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(LiquidGlassColors.AccentRed.copy(alpha = 0.25f))
                            .clickable(onClick = onUnmuteClick)
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            if (state.isUrgentPlaying) {
                Spacer(Modifier.height(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(LiquidGlassColors.AccentRed.copy(alpha = 0.28f))
                        .border(1.dp, LiquidGlassColors.AccentRedLight.copy(alpha = 0.65f), RoundedCornerShape(16.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = "Emergency alert ringing",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    LiquidGlassPillButton(
                        text = "Stop Ring",
                        isPrimary = false,
                        isDanger = true,
                        onClick = onStopUrgentRing
                    )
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

            Spacer(Modifier.height(10.dp))

            // 3. SCROLLABLE MEMBER LIST
            val allAlerts = state.customAlerts.values.toList()
            val visiblePeers = if (state.showOfflineMembers) {
                state.peers
            } else {
                state.peers.filter { it.isSelf || it.isOnline }
            }
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(9.dp),
                contentPadding = PaddingValues(bottom = 8.dp),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .onGloballyPositioned { coords ->
                        onReportTutorialTarget("member_controls", coords.boundsInRoot())
                    }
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

            Spacer(Modifier.height(6.dp))

            // 4. COMPACT RECENT ALERTS STRIP (Always cleanly above Bottom NavBar)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlassSurface(cornerRadius = 18.dp)
                    .padding(horizontal = 12.dp, vertical = 9.dp)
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
                        fontSize = 11.5.sp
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
                                    tint = when (alert.type) {
                                        "urgent" -> LiquidGlassColors.AccentRedLight
                                        "voice" -> LiquidGlassColors.AccentPurple
                                        else -> LiquidGlassColors.AccentGreen
                                    },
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

        // Google-Account-Style Saved House Switcher Modal
        if (showHouseSwitcher) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xAA04060A))
                    .clickable { showHouseSwitcher = false }
                    .padding(22.dp)
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlassSurface(cornerRadius = 24.dp, strong = true)
                        .background(Color(0xE00C1018), RoundedCornerShape(24.dp))
                        .clickable(enabled = true) {}
                        .padding(18.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column {
                            Text(
                                text = "Switch Household",
                                color = LiquidGlassColors.TextPrimary,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Remembered up to ${ProtocolConstants.MAX_SAVED_HOUSES} Wi-Fi places",
                                color = LiquidGlassColors.TextMuted,
                                fontSize = 11.5.sp
                            )
                        }
                        IconButton(onClick = { showHouseSwitcher = false }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Close", tint = LiquidGlassColors.TextSecondary)
                        }
                    }

                    state.savedHouses.forEach { profile ->
                        val isActive = profile.house.houseId == state.houseId
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (isActive) style.accent.primary.copy(alpha = 0.20f) else Color(0x14FFFFFF))
                                .border(
                                    1.dp,
                                    if (isActive) style.accent.light.copy(alpha = 0.55f) else Color(0x22FFFFFF),
                                    RoundedCornerShape(16.dp)
                                )
                                .clickable {
                                    showHouseSwitcher = false
                                    if (!isActive) onSwitchHouse(profile.house.houseId)
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = profile.house.houseName,
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${profile.house.roleFor(state.selfPeerId).label} • ${profile.knownPeers.size + 1} members",
                                    color = LiquidGlassColors.TextMuted,
                                    fontSize = 11.sp
                                )
                            }
                            if (isActive) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = "Active",
                                    tint = style.accent.light,
                                    modifier = Modifier.size(20.dp)
                                )
                            } else {
                                Text(
                                    text = "Forget",
                                    color = LiquidGlassColors.AccentRedLight,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .clickable { onForgetSavedHouse(profile.house.houseId) }
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    LiquidGlassPillButton(
                        text = if (state.savedHouses.size >= ProtocolConstants.MAX_SAVED_HOUSES) {
                            "+ Add House (replaces oldest)"
                        } else {
                            "+ Join / Create Another House"
                        },
                        isPrimary = false,
                        onClick = {
                            showHouseSwitcher = false
                            onAddAnotherHouse()
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

@Composable
private fun QuickActionTile(
    title: String,
    subtitle: String,
    icon: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .liquidGlassSurface(cornerRadius = 20.dp, strong = true)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(Color(0x18FFFFFF))
        ) {
            icon()
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = title,
            color = LiquidGlassColors.TextPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = subtitle,
            color = LiquidGlassColors.TextMuted,
            fontSize = 10.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
