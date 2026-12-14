package com.household.alert.ui.compose.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.household.alert.R
import com.household.alert.ui.compose.LiquidGlassBackdrop
import com.household.alert.ui.compose.LiquidGlassColors
import com.household.alert.ui.compose.LiquidGlassPillButton
import com.household.alert.ui.compose.LocalGlassStyle
import com.household.alert.ui.compose.components.PinCodeBoxes
import com.household.alert.ui.compose.liquidGlassSurface
import com.household.alert.ui.viewmodel.HouseUiState
import kotlin.random.Random

@Composable
fun OnboardingScreen(
    state: HouseUiState,
    onRescan: () -> Unit,
    onCreateHouse: (houseName: String, pin: String, deviceName: String) -> Unit,
    onJoinHouse: (pin: String, deviceName: String) -> Unit
) {
    val style = LocalGlassStyle.current
    var mode by remember { mutableStateOf("create") }
    var houseName by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var deviceName by remember { mutableStateOf(state.selfName.ifBlank { "My Phone" }) }
    var showPin by remember { mutableStateOf(false) }

    LaunchedEffect(state.discoveredPeers.size) {
        if (state.discoveredPeers.isNotEmpty()) {
            mode = "join"
        }
    }

    LaunchedEffect(Unit) {
        onRescan()
    }

    LiquidGlassBackdrop {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp)
                .verticalScroll(rememberScrollState())
        ) {
            // Top Bar
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(Brush.linearGradient(listOf(style.accent.light, style.accent.deep)))
                            .border(1.dp, Color(0x55FFFFFF), RoundedCornerShape(11.dp))
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_bell_active),
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = "Ding",
                        color = LiquidGlassColors.TextPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color(0x18FFFFFF))
                            .border(1.dp, Color(0x28FFFFFF), RoundedCornerShape(999.dp))
                            .clickable(onClick = onRescan)
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Rescan",
                                tint = LiquidGlassColors.TextSecondary,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("Scan", color = LiquidGlassColors.TextSecondary, fontSize = 12.sp)
                        }
                    }

                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(style.accent.primary.copy(alpha = 0.22f))
                            .border(1.dp, style.accent.light.copy(alpha = 0.5f), RoundedCornerShape(999.dp))
                            .clickable { mode = if (mode == "create") "join" else "create" }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = if (mode == "create") "Join House" else "Create New",
                            color = style.accent.light,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            // Clean Wi-Fi Status Card
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlassSurface(cornerRadius = 18.dp)
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(style.accent.primary.copy(alpha = 0.22f))
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_wifi),
                            contentDescription = null,
                            tint = style.accent.light,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            text = state.wifiName,
                            color = LiquidGlassColors.TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (state.isScanning) "Scanning local Wi-Fi peers..."
                            else if (state.discoveredPeers.isNotEmpty()) "${state.discoveredPeers.size} active device(s) found"
                            else "Ready for P2P household setup",
                            color = LiquidGlassColors.TextSecondary,
                            fontSize = 11.5.sp
                        )
                    }
                }

                if (state.isScanning) {
                    CircularProgressIndicator(
                        color = style.accent.light,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp)
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(LiquidGlassColors.AccentGreen)
                    )
                }
            }

            Spacer(Modifier.height(16.dp))

            // Auto-Discovered Family Members Card (Join mode)
            if (mode == "join") {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlassSurface(cornerRadius = 20.dp)
                        .padding(16.dp)
                ) {
                    Text(
                        text = "ACTIVE ON WI-FI",
                        color = LiquidGlassColors.TextMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp
                    )
                    if (state.discoveredPeers.isEmpty()) {
                        Text(
                            text = "No houses detected yet. Tap Scan above or switch to Create New.",
                            color = LiquidGlassColors.TextSecondary,
                            fontSize = 12.5.sp
                        )
                    } else {
                        state.discoveredPeers.forEach { peer ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color(0x14FFFFFF))
                                    .border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(14.dp))
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                            ) {
                                Column {
                                    Text(
                                        text = peer.peerName,
                                        color = LiquidGlassColors.TextPrimary,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "${peer.houseName} • ${peer.peerType.name.lowercase()}",
                                        color = LiquidGlassColors.TextMuted,
                                        fontSize = 11.5.sp
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .size(9.dp)
                                        .clip(CircleShape)
                                        .background(LiquidGlassColors.AccentGreen)
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }

            // Create / Join Form Glass Card
            Column(
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlassSurface(cornerRadius = 24.dp, strong = true)
                    .padding(20.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Home,
                        contentDescription = null,
                        tint = style.accent.light,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (mode == "create") "Create Your House" else "Join Existing House",
                        color = LiquidGlassColors.TextPrimary,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                val fieldColors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = style.accent.light,
                    unfocusedBorderColor = Color(0x2EFFFFFF),
                    focusedTextColor = LiquidGlassColors.TextPrimary,
                    unfocusedTextColor = LiquidGlassColors.TextPrimary,
                    focusedLabelColor = style.accent.light,
                    unfocusedLabelColor = LiquidGlassColors.TextSecondary,
                    focusedContainerColor = Color(0x3805070C),
                    unfocusedContainerColor = Color(0x2805070C)
                )

                if (mode == "create") {
                    OutlinedTextField(
                        value = houseName,
                        onValueChange = { if (it.length <= 30) houseName = it },
                        label = { Text("House Name") },
                        placeholder = { Text("e.g., Smith Family") },
                        singleLine = true,
                        colors = fieldColors,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "4-Digit House PIN",
                        color = LiquidGlassColors.TextSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                    PinCodeBoxes(
                        pin = pin,
                        onPinChange = { pin = it },
                        showPin = showPin,
                        onToggleShowPin = { showPin = !showPin },
                        onGeneratePin = if (mode == "create") {
                            { pin = Random.nextInt(1000, 10000).toString() }
                        } else null
                    )
                }

                OutlinedTextField(
                    value = deviceName,
                    onValueChange = { if (it.length <= 30) deviceName = it },
                    label = { Text("Your Device Name") },
                    placeholder = { Text("e.g., John's Phone") },
                    singleLine = true,
                    colors = fieldColors,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                if (!state.error.isNullOrBlank()) {
                    Text(
                        text = state.error,
                        color = LiquidGlassColors.AccentRedLight,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                LiquidGlassPillButton(
                    text = when {
                        state.isBusy -> "Connecting..."
                        mode == "create" -> "Create House"
                        else -> "Join House"
                    },
                    enabled = !state.isBusy,
                    onClick = {
                        if (mode == "create") {
                            onCreateHouse(houseName, pin, deviceName)
                        } else {
                            onJoinHouse(pin, deviceName)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}
