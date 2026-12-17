package com.household.alert.ui.compose.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.household.alert.protocol.CustomAlert
import com.household.alert.protocol.HouseRole
import com.household.alert.protocol.PeerType
import com.household.alert.ui.compose.LiquidGlassColors
import com.household.alert.ui.compose.LocalGlassStyle
import com.household.alert.ui.compose.liquidGlassSurface
import com.household.alert.ui.viewmodel.UiPeer

@Composable
fun MemberCard(
    peer: UiPeer,
    customAlerts: List<CustomAlert>,
    isRecording: Boolean,
    onMicPressStart: () -> Unit,
    onMicPressEnd: () -> Unit,
    onDefaultAlertClick: () -> Unit,
    onCustomAlertClick: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val style = LocalGlassStyle.current
    var dropdownExpanded by remember { mutableStateOf(false) }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = modifier
            .fillMaxWidth()
            .liquidGlassSurface(cornerRadius = 20.dp)
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f)
        ) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .then(
                        if (peer.isOnline) {
                            Modifier.shadow(
                                8.dp,
                                CircleShape,
                                ambientColor = LiquidGlassColors.AccentGreen,
                                spotColor = LiquidGlassColors.AccentGreen
                            )
                        } else Modifier
                    )
                    .clip(CircleShape)
                    .background(if (peer.isOnline) LiquidGlassColors.AccentGreen else LiquidGlassColors.OfflineGray)
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = peer.peerName,
                        color = LiquidGlassColors.TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (peer.isSelf) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "YOU",
                            color = Color.White,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(style.accent.primary)
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Text(
                    text = buildString {
                        if (peer.role != HouseRole.MEMBER) {
                            append(peer.role.label)
                            append(" • ")
                        }
                        append(if (peer.peerType == PeerType.WINDOWS) "Windows PC" else "Android")
                        append(" • ")
                        append(if (peer.isOnline) "Online" else "Offline")
                    },
                    color = LiquidGlassColors.TextMuted,
                    fontSize = 11.sp
                )
            }
        }

        Spacer(Modifier.width(8.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            MicButton(
                isRecording = isRecording,
                onPressStart = onMicPressStart,
                onPressEnd = onMicPressEnd
            )

            AlertButton(
                label = if (peer.isSelf) "Test Self" else "Ding",
                customAlerts = customAlerts,
                dropdownExpanded = dropdownExpanded,
                onToggleDropdown = { dropdownExpanded = !dropdownExpanded },
                onDismissDropdown = { dropdownExpanded = false },
                onDefaultAlertClick = onDefaultAlertClick,
                onCustomAlertClick = onCustomAlertClick
            )
        }
    }
}
