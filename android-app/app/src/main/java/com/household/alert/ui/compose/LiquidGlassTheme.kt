package com.household.alert.ui.compose

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

enum class AccentPreset(
    val id: String,
    val label: String,
    val primary: Color,
    val light: Color,
    val deep: Color,
    val secondaryOrb: Color
) {
    BLUE(
        id = "blue",
        label = "Electric Blue",
        primary = Color(0xFF0A84FF),
        light = Color(0xFF47A6FF),
        deep = Color(0xFF0062D1),
        secondaryOrb = Color(0xFF5E5CE6)
    ),
    EMERALD(
        id = "emerald",
        label = "Emerald",
        primary = Color(0xFF30D158),
        light = Color(0xFF5AE37D),
        deep = Color(0xFF1EA342),
        secondaryOrb = Color(0xFF0A84FF)
    ),
    VIOLET(
        id = "violet",
        label = "Violet",
        primary = Color(0xFFBF5AF2),
        light = Color(0xFFD688FF),
        deep = Color(0xFF9333EA),
        secondaryOrb = Color(0xFF0A84FF)
    ),
    AMBER(
        id = "amber",
        label = "Amber",
        primary = Color(0xFFFF9F0A),
        light = Color(0xFFFFBC4D),
        deep = Color(0xFFD97706),
        secondaryOrb = Color(0xFFFF453A)
    );

    companion object {
        fun fromId(id: String): AccentPreset = entries.firstOrNull { it.id == id } ?: BLUE
    }
}

@Immutable
data class GlassStyle(
    val blurIntensity: Float = 0.78f,
    val transparency: Float = 0.72f,
    val accent: AccentPreset = AccentPreset.BLUE,
    val glassStyle: String = "frosted"
) {
    val isClearGlow: Boolean get() = glassStyle == "clear_glow"
}

val LocalGlassStyle = staticCompositionLocalOf { GlassStyle() }

object LiquidGlassColors {
    val ObsidianBg = Color(0xFF0B0E14)
    val ObsidianLayer = Color(0xFF101521)

    val AccentBlue = Color(0xFF0A84FF)
    val AccentBlueLight = Color(0xFF47A6FF)
    val AccentBlueDeep = Color(0xFF0062D1)

    val AccentGreen = Color(0xFF30D158)
    val AccentRed = Color(0xFFFF453A)
    val AccentRedLight = Color(0xFFFF6961)
    val AccentPurple = Color(0xFFBF5AF2)
    val AccentAmber = Color(0xFFFF9F0A)
    val OfflineGray = Color(0xFF8E8E93)

    val TextPrimary = Color(0xF5FFFFFF)
    val TextSecondary = Color(0xBAFFFFFF)
    val TextMuted = Color(0x80FFFFFF)

    val SpecularRimTopLeft = Color(0x38FFFFFF) // ~22% white
    val SpecularRimEdge = Color(0x1FFFFFFF)

    val PrimaryPillBrush = Brush.verticalGradient(
        colors = listOf(AccentBlueLight, AccentBlue, AccentBlueDeep)
    )

    val DangerPillBrush = Brush.verticalGradient(
        colors = listOf(AccentRedLight, AccentRed, Color(0xFFD72C22))
    )

    val GlassPillBrush = Brush.verticalGradient(
        colors = listOf(Color(0x28FFFFFF), Color(0x14FFFFFF), Color(0x0DFFFFFF))
    )
}

private val DingDarkColorScheme = darkColorScheme(
    primary = LiquidGlassColors.AccentBlue,
    secondary = LiquidGlassColors.AccentPurple,
    tertiary = LiquidGlassColors.AccentGreen,
    error = LiquidGlassColors.AccentRed,
    background = LiquidGlassColors.ObsidianBg,
    surface = LiquidGlassColors.ObsidianLayer,
    onPrimary = Color.White,
    onBackground = LiquidGlassColors.TextPrimary,
    onSurface = LiquidGlassColors.TextPrimary
)

@Composable
fun LiquidGlassTheme(
    glassBlur: Float = 0.78f,
    glassTransparency: Float = 0.72f,
    accentTint: String = "blue",
    glassStyle: String = "frosted",
    content: @Composable () -> Unit
) {
    val accent = AccentPreset.fromId(accentTint)
    val style = remember(glassBlur, glassTransparency, accent, glassStyle) {
        GlassStyle(
            blurIntensity = glassBlur.coerceIn(0.2f, 1f),
            transparency = glassTransparency.coerceIn(0.25f, 1f),
            accent = accent,
            glassStyle = if (glassStyle == "clear_glow") "clear_glow" else "frosted"
        )
    }

    CompositionLocalProvider(LocalGlassStyle provides style) {
        MaterialTheme(
            colorScheme = DingDarkColorScheme.copy(primary = accent.primary),
            content = content
        )
    }
}

/**
 * Deep #0B0E14 obsidian canvas with subtle Apple Liquid Glass ambient mesh glow orbs.
 */
@Composable
fun LiquidGlassBackdrop(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val style = LocalGlassStyle.current
    val orbAlpha = (0.14f + 0.16f * style.blurIntensity).coerceIn(0.10f, 0.32f)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(LiquidGlassColors.ObsidianBg)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(style.accent.primary.copy(alpha = orbAlpha), Color.Transparent),
                    center = Offset(size.width * 0.18f, size.height * 0.14f),
                    radius = size.width * 0.85f
                ),
                radius = size.width * 0.85f,
                center = Offset(size.width * 0.18f, size.height * 0.14f)
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(style.accent.secondaryOrb.copy(alpha = orbAlpha * 0.85f), Color.Transparent),
                    center = Offset(size.width * 0.88f, size.height * 0.42f),
                    radius = size.width * 0.72f
                ),
                radius = size.width * 0.72f,
                center = Offset(size.width * 0.88f, size.height * 0.42f)
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(style.accent.deep.copy(alpha = orbAlpha * 0.75f), Color.Transparent),
                    center = Offset(size.width * 0.35f, size.height * 0.90f),
                    radius = size.width * 0.80f
                ),
                radius = size.width * 0.80f,
                center = Offset(size.width * 0.35f, size.height * 0.90f)
            )
        }
        content()
    }
}

/**
 * Flagship Apple Liquid Glass card modifier:
 * Layered dark translucent surface + 1dp specular top/left rim + soft inner highlight.
 */
fun Modifier.liquidGlassSurface(
    cornerRadius: Dp = 22.dp,
    strong: Boolean = false
): Modifier = composed {
    val style = LocalGlassStyle.current
    val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }
    val isClearGlow = style.isClearGlow

    val bgBrush = remember(style.transparency, strong, isClearGlow, style.accent) {
        if (isClearGlow) {
            val sheenTop = if (strong) 0.11f else 0.06f
            val sheenMid = if (strong) 0.04f else 0.02f
            Brush.linearGradient(
                colors = listOf(
                    Color.White.copy(alpha = sheenTop),
                    style.accent.light.copy(alpha = sheenMid),
                    Color.White.copy(alpha = 0.01f),
                    style.accent.primary.copy(alpha = sheenMid * 0.8f)
                ),
                start = Offset.Zero,
                end = Offset(720f, 720f)
            )
        } else {
            val baseAlpha = if (strong) {
                0.13f + (1f - style.transparency) * 0.14f
            } else {
                0.07f + (1f - style.transparency) * 0.08f
            }
            val topAlpha = (baseAlpha + 0.06f).coerceAtMost(0.30f)
            val bottomAlpha = (baseAlpha * 0.55f).coerceAtLeast(0.03f)
            Brush.linearGradient(
                colors = listOf(
                    Color.White.copy(alpha = topAlpha),
                    Color.White.copy(alpha = baseAlpha),
                    Color.White.copy(alpha = bottomAlpha)
                ),
                start = Offset.Zero,
                end = Offset(700f, 700f)
            )
        }
    }

    val rimBrush = remember(strong, isClearGlow, style.accent) {
        if (isClearGlow) {
            Brush.linearGradient(
                colors = listOf(
                    Color.White.copy(alpha = if (strong) 0.72f else 0.56f),
                    style.accent.light.copy(alpha = if (strong) 0.82f else 0.65f),
                    style.accent.primary.copy(alpha = if (strong) 0.58f else 0.40f),
                    style.accent.secondaryOrb.copy(alpha = 0.38f)
                ),
                start = Offset.Zero,
                end = Offset(620f, 620f)
            )
        } else {
            Brush.linearGradient(
                colors = listOf(
                    Color.White.copy(alpha = if (strong) 0.30f else 0.22f),
                    Color.White.copy(alpha = 0.10f),
                    Color.White.copy(alpha = 0.04f)
                ),
                start = Offset.Zero,
                end = Offset(550f, 550f)
            )
        }
    }

    val topGlossBrush = remember(isClearGlow, style.accent) {
        if (isClearGlow) {
            Brush.linearGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.22f),
                    style.accent.light.copy(alpha = 0.12f),
                    Color.Transparent
                ),
                start = Offset(0f, 0f),
                end = Offset(260f, 180f)
            )
        } else {
            Brush.verticalGradient(
                colors = listOf(Color(0x2EFFFFFF), Color.Transparent),
                startY = 0f,
                endY = 90f
            )
        }
    }

    val glowRimStroke = remember(isClearGlow, style.accent, strong) {
        if (!isClearGlow) null
        else Brush.linearGradient(
            colors = listOf(
                style.accent.light.copy(alpha = if (strong) 0.26f else 0.18f),
                style.accent.primary.copy(alpha = if (strong) 0.18f else 0.12f),
                style.accent.secondaryOrb.copy(alpha = 0.14f)
            ),
            start = Offset.Zero,
            end = Offset(600f, 600f)
        )
    }

    this
        .clip(shape)
        .background(bgBrush)
        .border(width = if (isClearGlow && strong) 1.3.dp else 1.dp, brush = rimBrush, shape = shape)
        .drawWithContent {
            drawContent()
            val radiusPx = cornerRadius.toPx()
            if (glowRimStroke != null) {
                drawRoundRect(
                    brush = glowRimStroke,
                    cornerRadius = CornerRadius(radiusPx, radiusPx),
                    style = Stroke(width = 4.dp.toPx())
                )
            }
            drawRoundRect(
                brush = topGlossBrush,
                cornerRadius = CornerRadius(radiusPx, radiusPx),
                style = Stroke(width = 1.dp.toPx())
            )
        }
}

@Composable
fun LiquidGlassPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    isPrimary: Boolean = true,
    isDanger: Boolean = false,
    enabled: Boolean = true
) {
    val style = LocalGlassStyle.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) 0.96f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessHigh),
        label = "pillScale"
    )

    val bgBrush = when {
        isDanger -> LiquidGlassColors.DangerPillBrush
        isPrimary -> Brush.verticalGradient(
            listOf(style.accent.light, style.accent.primary, style.accent.deep)
        )
        else -> LiquidGlassColors.GlassPillBrush
    }

    val borderColor = when {
        isDanger -> Color(0x66FFB4AF)
        isPrimary -> style.accent.light.copy(alpha = 0.65f)
        else -> Color(0x36FFFFFF)
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .scale(scale)
            .height(46.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(if (enabled) bgBrush else Brush.verticalGradient(listOf(Color(0x22FFFFFF), Color(0x14FFFFFF))))
            .border(1.dp, borderColor, RoundedCornerShape(999.dp))
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 18.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = if (enabled) 1f else 0.5f),
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(7.dp))
            }
            Text(
                text = text,
                color = Color.White.copy(alpha = if (enabled) 1f else 0.5f),
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

enum class MainNavTab(val label: String, val icon: ImageVector) {
    HOME("Home", Icons.Rounded.Home),
    ALERTS("Alerts & History", Icons.Rounded.Notifications),
    SETTINGS("Settings", Icons.Rounded.Settings)
}

@Composable
fun FloatingGlassNavBar(
    selectedTab: MainNavTab,
    onSelectTab: (MainNavTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val style = LocalGlassStyle.current

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlassSurface(cornerRadius = 999.dp, strong = true)
                .padding(6.dp)
        ) {
            MainNavTab.entries.forEach { tab ->
                val selected = tab == selectedTab
                val interactionSource = remember { MutableInteractionSource() }
                val pressed by interactionSource.collectIsPressedAsState()
                val scale by animateFloatAsState(
                    targetValue = if (pressed) 0.94f else 1f,
                    label = "navScale"
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .weight(1f)
                        .scale(scale)
                        .height(42.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(
                            if (selected) {
                                Brush.verticalGradient(
                                    listOf(
                                        style.accent.light.copy(alpha = 0.90f),
                                        style.accent.primary.copy(alpha = 0.85f)
                                    )
                                )
                            } else {
                                Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent))
                            }
                        )
                        .then(
                            if (selected) {
                                Modifier.border(1.dp, Color(0x4DFFFFFF), RoundedCornerShape(999.dp))
                            } else Modifier
                        )
                        .clickable(
                            interactionSource = interactionSource,
                            indication = null
                        ) { onSelectTab(tab) }
                        .padding(horizontal = 8.dp)
                ) {
                    Icon(
                        imageVector = tab.icon,
                        contentDescription = tab.label,
                        tint = if (selected) Color.White else LiquidGlassColors.TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = if (tab == MainNavTab.ALERTS) "Alerts" else tab.label,
                        color = if (selected) Color.White else LiquidGlassColors.TextSecondary,
                        fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1
                    )
                }
            }
        }
    }
}
