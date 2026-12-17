package com.household.alert.ui.compose.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.household.alert.R
import com.household.alert.protocol.CustomAlert
import com.household.alert.ui.compose.LocalGlassStyle

private val PillShape = RoundedCornerShape(999.dp)

@Composable
fun AlertButton(
    label: String,
    customAlerts: List<CustomAlert>,
    dropdownExpanded: Boolean,
    onToggleDropdown: () -> Unit,
    onDismissDropdown: () -> Unit,
    onDefaultAlertClick: () -> Unit,
    onCustomAlertClick: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val style = LocalGlassStyle.current
    val haptics = LocalHapticFeedback.current
    val pillBrush = remember(style.accent.id) {
        Brush.verticalGradient(
            listOf(style.accent.light, style.accent.primary, style.accent.deep)
        )
    }
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessHigh),
        label = "alertScale"
    )

    Box(modifier = modifier) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .scale(scale)
                .height(38.dp)
                .clip(PillShape)
                .background(pillBrush)
                .border(1.dp, Color(0x55FFFFFF), PillShape)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clickable(interactionSource = interactionSource, indication = null) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onDefaultAlertClick()
                    }
                    .padding(start = 11.dp, end = 8.dp, top = 7.dp, bottom = 7.dp)
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_bell_active),
                    contentDescription = "Send default alert",
                    tint = Color.White,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = label,
                    color = Color.White,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(18.dp)
                    .background(Color(0x45FFFFFF))
            )

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .clickable {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onToggleDropdown()
                    }
                    .padding(start = 6.dp, end = 9.dp, top = 8.dp, bottom = 8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "Custom alerts",
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        CustomAlertDropdownMenu(
            expanded = dropdownExpanded,
            customAlerts = customAlerts,
            onDismiss = onDismissDropdown,
            onSelect = onCustomAlertClick
        )
    }
}
