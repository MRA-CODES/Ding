package com.household.alert.ui.compose.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import com.household.alert.protocol.CustomAlert
import com.household.alert.ui.compose.LocalGlassStyle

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
    val pillShape = RoundedCornerShape(999.dp)

    Box(modifier = modifier) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .height(38.dp)
                .clip(pillShape)
                .background(
                    Brush.verticalGradient(
                        listOf(style.accent.light, style.accent.primary, style.accent.deep)
                    )
                )
                .border(1.dp, Color(0x55FFFFFF), pillShape)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clickable(onClick = onDefaultAlertClick)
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
                    .clickable(onClick = onToggleDropdown)
                    .padding(start = 5.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)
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
