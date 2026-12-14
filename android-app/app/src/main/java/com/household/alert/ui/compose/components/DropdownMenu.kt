package com.household.alert.ui.compose.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.household.alert.audio.AudioPlaybackManager
import com.household.alert.protocol.CustomAlert
import com.household.alert.ui.compose.LiquidGlassColors
import com.household.alert.ui.compose.LocalGlassStyle

@Composable
fun CustomAlertDropdownMenu(
    expanded: Boolean,
    customAlerts: List<CustomAlert>,
    onDismiss: () -> Unit,
    onSelect: (String) -> Unit
) {
    val style = LocalGlassStyle.current
    val customNames = customAlerts.map { it.name.lowercase() }.toSet()
    val presets = AudioPlaybackManager.BUILT_IN_PRESETS.filter { it.name.lowercase() !in customNames }

    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = Modifier
            .background(Color(0xF2121723), RoundedCornerShape(16.dp))
            .border(1.dp, Color(0x38FFFFFF), RoundedCornerShape(16.dp))
    ) {
        customAlerts.forEach { alert ->
            DropdownMenuItem(
                text = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Notifications,
                            contentDescription = null,
                            tint = style.accent.light,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = alert.name,
                            color = LiquidGlassColors.TextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                },
                onClick = {
                    onDismiss()
                    onSelect(alert.id)
                }
            )
        }

        if (customAlerts.isNotEmpty() && presets.isNotEmpty()) {
            HorizontalDivider(color = Color(0x1FFFFFFF))
        }

        presets.forEach { preset ->
            DropdownMenuItem(
                text = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 2.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Notifications,
                            contentDescription = null,
                            tint = LiquidGlassColors.TextSecondary,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = preset.name,
                            color = LiquidGlassColors.TextSecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                },
                onClick = {
                    onDismiss()
                    onSelect(preset.id)
                }
            )
        }
    }
}
