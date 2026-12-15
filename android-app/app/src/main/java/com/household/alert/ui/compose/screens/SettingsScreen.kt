package com.household.alert.ui.compose.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.household.alert.ui.compose.AccentPreset
import com.household.alert.ui.compose.LiquidGlassColors
import com.household.alert.ui.compose.LiquidGlassPillButton
import com.household.alert.ui.compose.LocalGlassStyle
import com.household.alert.ui.compose.components.PinCodeBoxes
import com.household.alert.ui.compose.liquidGlassSurface
import com.household.alert.ui.viewmodel.HouseUiState
import kotlin.math.roundToInt
import kotlin.random.Random

@Composable
fun SettingsScreen(
    state: HouseUiState,
    onUpdateSelfName: (String) -> Unit,
    onRenameHouse: (String) -> Unit,
    onVolumeChange: (Float) -> Unit,
    onTestSound: () -> Unit,
    onBehaviorChange: (autoPlay: Boolean?, muted: Boolean?, showNotifications: Boolean?, showOfflineMembers: Boolean?) -> Unit,
    onWidgetGlassChange: (blur: Float, transparency: Float, accent: String, widgetCompact: Boolean) -> Unit,
    onChangePin: (String) -> Unit,
    onRefreshPeers: () -> Unit,
    onLeaveHouse: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val style = LocalGlassStyle.current

    var houseNameInput by remember(state.houseName) { mutableStateOf(state.houseName) }
    var name by remember(state.selfName) { mutableStateOf(state.selfName) }
    var volume by remember(state.volume) { mutableFloatStateOf(state.volume) }
    var blur by remember(state.glassBlur) { mutableFloatStateOf(state.glassBlur) }
    var transparency by remember(state.glassTransparency) { mutableFloatStateOf(state.glassTransparency) }
    var pin by remember(state.pin) { mutableStateOf(state.pin) }
    var showPin by remember { mutableStateOf(false) }
    var confirmLeave by remember { mutableStateOf(false) }

    val powerManager = remember { context.getSystemService(Context.POWER_SERVICE) as? PowerManager }
    val ignoringBattery = remember {
        runCatching { powerManager?.isIgnoringBatteryOptimizations(context.packageName) ?: false }
            .getOrDefault(false)
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 92.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Text(
            text = "Settings",
            color = LiquidGlassColors.TextPrimary,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "Customize Liquid Glass aesthetics, audio, and house security",
            color = LiquidGlassColors.TextSecondary,
            fontSize = 12.sp
        )

        // 1. Home Screen Widget Liquid Glass Customization
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassSurface(cornerRadius = 22.dp, strong = true)
                .padding(16.dp)
        ) {
            Text("HOME WIDGET LIQUID GLASS", color = LiquidGlassColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Text(
                text = "Applies live to your 4×5 Home Screen Widget",
                color = LiquidGlassColors.TextSecondary,
                fontSize = 11.5.sp
            )

            // Live Mini Widget Glass Preview
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                style.accent.deep.copy(alpha = 0.55f),
                                Color(0xFF1A2233),
                                style.accent.primary.copy(alpha = 0.35f)
                            )
                        )
                    )
                    .padding(10.dp)
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xFF0B0E14).copy(alpha = transparency.coerceIn(0.15f, 0.92f)))
                        .border(
                            1.dp,
                            Brush.linearGradient(
                                listOf(
                                    Color.White.copy(alpha = 0.16f + blur * 0.36f),
                                    Color.White.copy(alpha = 0.08f + blur * 0.14f)
                                )
                            ),
                            RoundedCornerShape(16.dp)
                        )
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Widget Preview",
                            color = Color.White,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(style.accent.primary)
                                .padding(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text("Ding", color = Color.White, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.White.copy(alpha = 0.055f + blur * 0.085f))
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = "Frosted glass • ${(transparency * 100).roundToInt()}% opacity",
                            color = LiquidGlassColors.TextSecondary,
                            fontSize = 11.sp
                        )
                    }
                }
            }

            Text(
                text = "Widget Frost & Specular Glow: ${(blur * 100).roundToInt()}%",
                color = LiquidGlassColors.TextPrimary,
                fontSize = 13.sp
            )
            Slider(
                value = blur,
                valueRange = 0f..1f,
                onValueChange = { blur = it },
                onValueChangeFinished = {
                    onWidgetGlassChange(blur, transparency, state.accentTint, state.widgetCompact)
                },
                colors = SliderDefaults.colors(
                    thumbColor = style.accent.light,
                    activeTrackColor = style.accent.primary
                )
            )

            Text(
                text = "Widget Glass Opacity: ${(transparency * 100).roundToInt()}%",
                color = LiquidGlassColors.TextPrimary,
                fontSize = 13.sp
            )
            Slider(
                value = transparency,
                valueRange = 0.15f..0.92f,
                onValueChange = { transparency = it },
                onValueChangeFinished = {
                    onWidgetGlassChange(blur, transparency, state.accentTint, state.widgetCompact)
                },
                colors = SliderDefaults.colors(
                    thumbColor = style.accent.light,
                    activeTrackColor = style.accent.primary
                )
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Compact Widget Layout", color = LiquidGlassColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text("Tighter spacing for more household members", color = LiquidGlassColors.TextMuted, fontSize = 11.5.sp)
                }
                Switch(
                    checked = state.widgetCompact,
                    onCheckedChange = { onWidgetGlassChange(blur, transparency, state.accentTint, it) },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = style.accent.primary
                    )
                )
            }
        }

        // 2. App Theme & Display Preferences
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassSurface(cornerRadius = 20.dp)
                .padding(16.dp)
        ) {
            Text("THEME & PREFERENCES", color = LiquidGlassColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Text("Accent Color (App & Widget)", color = LiquidGlassColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                AccentPreset.entries.forEach { preset ->
                    val selected = preset.id == state.accentTint
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (selected) Color(0x1CFFFFFF) else Color.Transparent)
                            .border(
                                1.dp,
                                if (selected) preset.light else Color(0x18FFFFFF),
                                RoundedCornerShape(14.dp)
                            )
                            .clickable {
                                onWidgetGlassChange(blur, transparency, preset.id, state.widgetCompact)
                            }
                            .padding(vertical = 8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(preset.primary)
                                .border(2.dp, if (selected) Color.White else Color.Transparent, CircleShape)
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = preset.label.split(" ").last(),
                            color = if (selected) Color.White else LiquidGlassColors.TextMuted,
                            fontSize = 10.5.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                        )
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Show Offline Members", color = LiquidGlassColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text("Show unreachable devices on the Home tab", color = LiquidGlassColors.TextMuted, fontSize = 11.5.sp)
                }
                Switch(
                    checked = state.showOfflineMembers,
                    onCheckedChange = { onBehaviorChange(null, null, null, it) },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = style.accent.primary
                    )
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Alert Notifications", color = LiquidGlassColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text("Post notification banner for incoming alerts", color = LiquidGlassColors.TextMuted, fontSize = 11.5.sp)
                }
                Switch(
                    checked = state.showNotifications,
                    onCheckedChange = { onBehaviorChange(null, null, it, null) },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = style.accent.primary
                    )
                )
            }
        }

        // 2. Alert Speaker Volume & Playback
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassSurface(cornerRadius = 20.dp)
                .padding(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    Text("AUDIO & PLAYBACK", color = LiquidGlassColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "${(volume * 100).roundToInt()}%",
                        color = LiquidGlassColors.TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                LiquidGlassPillButton(
                    text = "Test Chime",
                    isPrimary = false,
                    onClick = onTestSound
                )
            }
            Slider(
                value = volume,
                onValueChange = { volume = it },
                onValueChangeFinished = { onVolumeChange(volume) },
                colors = SliderDefaults.colors(
                    thumbColor = style.accent.light,
                    activeTrackColor = style.accent.primary
                )
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Mute / Do Not Disturb", color = LiquidGlassColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text("Silence incoming alerts on this phone", color = LiquidGlassColors.TextMuted, fontSize = 11.5.sp)
                }
                Switch(
                    checked = state.muted,
                    onCheckedChange = { onBehaviorChange(null, it, null, null) },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = LiquidGlassColors.AccentRed
                    )
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Auto-Play Incoming", color = LiquidGlassColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text("Play voice & sound alerts automatically", color = LiquidGlassColors.TextMuted, fontSize = 11.5.sp)
                }
                Switch(
                    checked = state.autoPlay,
                    onCheckedChange = { onBehaviorChange(it, null, null, null) },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = style.accent.primary
                    )
                )
            }
        }

        // 3. Household & Device Identity
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassSurface(cornerRadius = 20.dp)
                .padding(16.dp)
        ) {
            Text("HOUSEHOLD & DEVICE", color = LiquidGlassColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            OutlinedTextField(
                value = houseNameInput,
                onValueChange = { if (it.length <= 30) houseNameInput = it },
                label = { Text("House Name") },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = style.accent.light,
                    unfocusedBorderColor = Color(0x2EFFFFFF),
                    focusedTextColor = LiquidGlassColors.TextPrimary,
                    unfocusedTextColor = LiquidGlassColors.TextPrimary
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )
            LiquidGlassPillButton(
                text = "Save House Name",
                isPrimary = false,
                enabled = houseNameInput.trim().isNotEmpty() && houseNameInput.trim() != state.houseName,
                onClick = { onRenameHouse(houseNameInput) },
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = name,
                onValueChange = { if (it.length <= 30) name = it },
                label = { Text("Your Device Name") },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = style.accent.light,
                    unfocusedBorderColor = Color(0x2EFFFFFF),
                    focusedTextColor = LiquidGlassColors.TextPrimary,
                    unfocusedTextColor = LiquidGlassColors.TextPrimary
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                LiquidGlassPillButton(
                    text = "Save Device",
                    onClick = { onUpdateSelfName(name) },
                    modifier = Modifier.weight(1f)
                )
                LiquidGlassPillButton(
                    text = if (state.isScanning) "Scanning..." else "Scan LAN",
                    isPrimary = false,
                    enabled = !state.isScanning,
                    onClick = onRefreshPeers,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // 4. House PIN Viewer & Updater
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassSurface(cornerRadius = 20.dp)
                .padding(16.dp)
        ) {
            Text("HOUSE PIN", color = LiquidGlassColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            PinCodeBoxes(
                pin = pin,
                onPinChange = { pin = it },
                showPin = showPin,
                onToggleShowPin = { showPin = !showPin },
                onGeneratePin = { pin = Random.nextInt(1000, 10000).toString() }
            )
            LiquidGlassPillButton(
                text = "Update House PIN",
                enabled = pin.length == 4,
                onClick = { onChangePin(pin) },
                modifier = Modifier.fillMaxWidth()
            )
        }

        // 5. Battery Optimization & Background Service Status
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassSurface(cornerRadius = 20.dp)
                .padding(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("BACKGROUND AUDIO SERVICE", color = LiquidGlassColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(LiquidGlassColors.AccentGreen)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text("Active", color = LiquidGlassColors.AccentGreen, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
            Text(
                text = if (ignoringBattery) {
                    "Unrestricted battery mode enabled. Incoming alerts play instantly even when the screen is off."
                } else {
                    "Battery optimization is currently active. Disable optimization for Ding to keep zero-click audio instant in Doze mode."
                },
                color = LiquidGlassColors.TextSecondary,
                fontSize = 12.sp
            )
            LiquidGlassPillButton(
                text = if (ignoringBattery) "Battery Settings" else "Keep Background Audio Instant",
                isPrimary = false,
                onClick = {
                    val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    runCatching { context.startActivity(intent) }.onFailure {
                        val appDetails = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.fromParts("package", context.packageName, null)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        runCatching { context.startActivity(appDetails) }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (!confirmLeave) {
            LiquidGlassPillButton(
                text = "Leave House",
                isPrimary = false,
                isDanger = true,
                onClick = { confirmLeave = true },
                modifier = Modifier.fillMaxWidth()
            )
        } else {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlassSurface(cornerRadius = 20.dp)
                    .padding(16.dp)
            ) {
                Text(
                    text = "Leave \"${state.houseName.ifBlank { "House" }}\" on this phone?",
                    color = LiquidGlassColors.AccentRedLight,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    LiquidGlassPillButton(
                        text = "Cancel",
                        isPrimary = false,
                        onClick = { confirmLeave = false },
                        modifier = Modifier.weight(1f)
                    )
                    LiquidGlassPillButton(
                        text = "Leave House",
                        isPrimary = false,
                        isDanger = true,
                        onClick = {
                            confirmLeave = false
                            onLeaveHouse()
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}
