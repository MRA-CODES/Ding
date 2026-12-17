package com.household.alert.ui.compose.components

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.household.alert.ui.compose.LiquidGlassColors
import com.household.alert.ui.compose.LiquidGlassPillButton
import com.household.alert.ui.compose.LocalGlassStyle
import com.household.alert.ui.widget.DingGlanceWidgetReceiver
import kotlin.math.roundToInt

private data class TutorialStep(
    val title: String,
    val body: String,
    val targetKey: String?,
    val highlightTip: String? = null
)

private val TUTORIAL_STEPS = listOf(
    TutorialStep(
        title = "Quick Household Actions",
        body = "Tap Ding All to ring every other household device on Wi-Fi at once, or tap Direct Ding to ping your chosen favorite person in one tap.",
        targetKey = "quick_buttons",
        highlightTip = "You can pick your Direct Ding person anytime in Settings."
    ),
    TutorialStep(
        title = "Voice Notes & Custom Chimes",
        body = "Hold the mic button next to any member to record and send a quick voice note, tap Ding for an instant sound alert, or expand the arrow for custom presets.",
        targetKey = "member_controls"
    ),
    TutorialStep(
        title = "Switch Between Houses",
        body = "Tap your house badge anytime to switch smoothly between up to 3 saved Wi-Fi households (like Home, Work, or Studio) without re-joining every day.",
        targetKey = "house_switcher"
    ),
    TutorialStep(
        title = "Add the 4×5 Home Widget",
        body = "Pin Ding directly to your Android home screen so you get a clean clock, instant household controls, and live member buttons without opening the app.",
        targetKey = null,
        highlightTip = "Recommended widget size: 4×5 on your home screen."
    )
)

@Composable
fun TutorialOverlay(
    targetRects: Map<String, Rect> = emptyMap(),
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val style = LocalGlassStyle.current
    val context = LocalContext.current
    val density = LocalDensity.current
    var stepIndex by remember { mutableIntStateOf(0) }
    val step = TUTORIAL_STEPS[stepIndex]
    val isLast = stepIndex == TUTORIAL_STEPS.lastIndex
    val isWidgetStep = step.targetKey == null

    val rawTarget = step.targetKey?.let { targetRects[it] }
    val hasTarget = rawTarget != null && rawTarget.width > 12f && rawTarget.height > 12f

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            )
    ) {
        val fullWidthPx = with(density) { maxWidth.toPx() }
        val fullHeightPx = with(density) { maxHeight.toPx() }
        val padPx = with(density) { 8.dp.toPx() }
        val cardApproxHeightPx = with(density) { 275.dp.toPx() }
        val marginPx = with(density) { 16.dp.toPx() }
        val gapPx = with(density) { 36.dp.toPx() }

        val spotlightRect = remember(rawTarget, hasTarget, fullWidthPx, fullHeightPx) {
            if (!hasTarget || rawTarget == null) null
            else Rect(
                left = (rawTarget.left - padPx).coerceAtLeast(8f),
                top = (rawTarget.top - padPx).coerceAtLeast(8f),
                right = (rawTarget.right + padPx).coerceAtMost(fullWidthPx - 8f),
                bottom = (rawTarget.bottom + padPx).coerceAtMost(fullHeightPx - 8f)
            )
        }

        // Decide whether card goes BELOW or ABOVE the highlighted region
        val placeCardBelow = remember(spotlightRect, fullHeightPx) {
            if (spotlightRect == null) true
            else (fullHeightPx - spotlightRect.bottom) >= cardApproxHeightPx + gapPx
        }

        val cardTopPx = remember(spotlightRect, placeCardBelow, fullHeightPx) {
            if (spotlightRect == null) {
                ((fullHeightPx - cardApproxHeightPx) * 0.48f).coerceAtLeast(marginPx)
            } else if (placeCardBelow) {
                (spotlightRect.bottom + gapPx).coerceAtMost(fullHeightPx - cardApproxHeightPx - marginPx)
            } else {
                (spotlightRect.top - gapPx - cardApproxHeightPx).coerceAtLeast(marginPx)
            }
        }

        // 1. Even-odd darkened scrim + glowing cutout border + pointer arrow to real UI target
        Canvas(modifier = Modifier.fillMaxSize()) {
            val scrimPath = Path().apply {
                fillType = PathFillType.EvenOdd
                addRect(Rect(0f, 0f, size.width, size.height))
                if (spotlightRect != null) {
                    val corner = CornerRadius(22.dp.toPx(), 22.dp.toPx())
                    addRoundRect(RoundRect(spotlightRect, corner))
                }
            }
            drawPath(path = scrimPath, color = Color(0xBC05070C))

            if (spotlightRect != null) {
                val corner = CornerRadius(22.dp.toPx(), 22.dp.toPx())
                // Soft outer accent halo around highlighted UI element
                drawRoundRect(
                    color = style.accent.primary.copy(alpha = 0.28f),
                    topLeft = spotlightRect.topLeft,
                    size = spotlightRect.size,
                    cornerRadius = corner,
                    style = Stroke(width = 7.dp.toPx())
                )
                // Crisp bright pointer rim around highlighted UI element
                drawRoundRect(
                    brush = Brush.linearGradient(
                        listOf(Color.White.copy(alpha = 0.9f), style.accent.light)
                    ),
                    topLeft = spotlightRect.topLeft,
                    size = spotlightRect.size,
                    cornerRadius = corner,
                    style = Stroke(width = 2.dp.toPx())
                )

                // Directional pointer arrow from card edge straight toward highlighted UI bounds
                val targetX = spotlightRect.center.x.coerceIn(size.width * 0.16f, size.width * 0.84f)
                val arrowTipY = if (placeCardBelow) spotlightRect.bottom + 4f else spotlightRect.top - 4f
                val arrowStartY = if (placeCardBelow) {
                    (cardTopPx - 6f).coerceAtLeast(arrowTipY + 14.dp.toPx())
                } else {
                    (cardTopPx + cardApproxHeightPx + 6f).coerceAtMost(arrowTipY - 14.dp.toPx())
                }

                drawLine(
                    color = style.accent.light,
                    start = Offset(targetX, arrowStartY),
                    end = Offset(targetX, arrowTipY),
                    strokeWidth = 3.dp.toPx(),
                    cap = StrokeCap.Round
                )

                val headSize = 8.dp.toPx()
                val dir = if (placeCardBelow) 1f else -1f
                drawLine(
                    color = style.accent.light,
                    start = Offset(targetX, arrowTipY),
                    end = Offset(targetX - headSize, arrowTipY + dir * headSize),
                    strokeWidth = 3.dp.toPx(),
                    cap = StrokeCap.Round
                )
                drawLine(
                    color = style.accent.light,
                    start = Offset(targetX, arrowTipY),
                    end = Offset(targetX + headSize, arrowTipY + dir * headSize),
                    strokeWidth = 3.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }
        }

        // 2. Positioned Tutorial Card
        val cardModifier = if (spotlightRect == null) {
            Modifier
                .align(Alignment.Center)
                .padding(horizontal = 20.dp)
                .fillMaxWidth()
        } else {
            Modifier
                .offset { IntOffset(0, cardTopPx.roundToInt()) }
                .padding(horizontal = 20.dp)
                .fillMaxWidth()
        }

        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = cardModifier
                .clip(RoundedCornerShape(26.dp))
                .background(
                    Brush.linearGradient(
                        listOf(Color(0xF0151A26), Color(0xEC0D111A))
                    )
                )
                .border(
                    1.2.dp,
                    Brush.linearGradient(listOf(Color(0x66FFFFFF), style.accent.light.copy(alpha = 0.55f))),
                    RoundedCornerShape(26.dp)
                )
                .padding(18.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "QUICK GUIDE • ${stepIndex + 1}/${TUTORIAL_STEPS.size}",
                    color = style.accent.light,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0x18FFFFFF))
                        .clickable(onClick = onDismiss)
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Skip tutorial",
                        tint = LiquidGlassColors.TextSecondary,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text("Skip", color = LiquidGlassColors.TextSecondary, fontSize = 11.sp)
                }
            }

            Text(
                text = step.title,
                color = Color.White,
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold
            )

            Text(
                text = step.body,
                color = LiquidGlassColors.TextSecondary,
                fontSize = 13.5.sp,
                lineHeight = 19.sp
            )

            if (!step.highlightTip.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(style.accent.primary.copy(alpha = 0.16f))
                        .border(1.dp, style.accent.light.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 9.dp)
                ) {
                    Text(
                        text = step.highlightTip,
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            if (isWidgetStep) {
                val awm = remember { AppWidgetManager.getInstance(context) }
                if (awm.isRequestPinAppWidgetSupported) {
                    LiquidGlassPillButton(
                        text = "Add 4×5 Widget Now",
                        isPrimary = false,
                        onClick = {
                            val provider = ComponentName(context, DingGlanceWidgetReceiver::class.java)
                            val callbackIntent = Intent(context, DingGlanceWidgetReceiver::class.java)
                            val pending = PendingIntent.getBroadcast(
                                context,
                                9001,
                                callbackIntent,
                                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                            )
                            runCatching { awm.requestPinAppWidget(provider, null, pending) }
                            onDismiss()
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.fillMaxWidth()
            ) {
                TUTORIAL_STEPS.indices.forEach { idx ->
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 3.dp)
                            .size(width = if (idx == stepIndex) 18.dp else 6.dp, height = 6.dp)
                            .clip(CircleShape)
                            .background(if (idx == stepIndex) style.accent.light else Color(0x40FFFFFF))
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (stepIndex > 0) {
                    LiquidGlassPillButton(
                        text = "Back",
                        isPrimary = false,
                        onClick = { stepIndex -= 1 },
                        modifier = Modifier.weight(1f)
                    )
                }
                LiquidGlassPillButton(
                    text = if (isLast) "Done" else "Next",
                    isPrimary = true,
                    onClick = {
                        if (isLast) onDismiss() else stepIndex += 1
                    },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}
