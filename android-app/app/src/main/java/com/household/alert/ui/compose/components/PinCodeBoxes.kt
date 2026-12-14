package com.household.alert.ui.compose.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.household.alert.R
import com.household.alert.ui.compose.LiquidGlassColors
import com.household.alert.ui.compose.LocalGlassStyle

/**
 * Visual 4-digit PIN boxes backed by a single hidden numeric BasicTextField for seamless keyboard entry.
 */
@Composable
fun PinCodeBoxes(
    pin: String,
    onPinChange: (String) -> Unit,
    showPin: Boolean,
    onToggleShowPin: () -> Unit,
    onGeneratePin: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val style = LocalGlassStyle.current

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Box(modifier = Modifier.weight(1f)) {
            BasicTextField(
                value = pin,
                onValueChange = { input ->
                    onPinChange(input.filter { it.isDigit() }.take(4))
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                cursorBrush = SolidColor(Color.Transparent),
                textStyle = TextStyle(color = Color.Transparent, fontSize = 1.sp),
                decorationBox = {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        for (index in 0 until 4) {
                            val ch = pin.getOrNull(index)
                            val isActive = index == pin.length && pin.length < 4
                            val display = when {
                                ch == null -> ""
                                showPin -> ch.toString()
                                else -> "•"
                            }
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(50.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color(0x4205070C))
                                    .border(
                                        width = if (isActive) 1.5.dp else 1.dp,
                                        color = if (isActive) style.accent.light else Color(0x33FFFFFF),
                                        shape = RoundedCornerShape(14.dp)
                                    )
                            ) {
                                Text(
                                    text = display,
                                    color = LiquidGlassColors.TextPrimary,
                                    fontSize = if (showPin) 18.sp else 22.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )
        }

        IconButton(
            onClick = onToggleShowPin,
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0x1CFFFFFF))
                .border(1.dp, Color(0x2EFFFFFF), RoundedCornerShape(14.dp))
        ) {
            Icon(
                painter = painterResource(if (showPin) R.drawable.ic_visibility_off else R.drawable.ic_visibility),
                contentDescription = if (showPin) "Hide PIN" else "Show PIN",
                tint = LiquidGlassColors.TextSecondary,
                modifier = Modifier.size(18.dp)
            )
        }

        if (onGeneratePin != null) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .height(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(LiquidGlassColors.GlassPillBrush)
                    .border(1.dp, Color(0x36FFFFFF), RoundedCornerShape(14.dp))
                    .clickable(onClick = onGeneratePin)
                    .padding(horizontal = 12.dp)
            ) {
                Text(
                    text = "Random",
                    color = LiquidGlassColors.TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}
