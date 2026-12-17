package com.household.alert.ui.widget

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.widget.RemoteViews
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.Action
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.AndroidRemoteViews
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.lazy.items
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.ContentScale
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.state.GlanceStateDefinition
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.household.alert.DingApplication
import com.household.alert.MainActivity
import com.household.alert.R
import com.household.alert.audio.AudioPlaybackManager
import com.household.alert.messaging.PeerClient
import com.household.alert.protocol.AudioFormat
import com.household.alert.protocol.CustomAlert
import com.household.alert.protocol.HistoryAlert
import com.household.alert.protocol.PeerType
import com.household.alert.storage.JsonDataStore
import com.household.alert.ui.compose.AccentPreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant
import java.util.UUID
import kotlin.math.roundToInt

/**
 * 4x5 Apple Liquid Glass Jetpack Glance Home Screen Widget.
 * Layout:
 * 1. Top Bar: "Ding", House Name, Online Member Count Badge.
 * 2. Middle Scrollable Member List (LazyColumn with defaultWeight):
 *    - [Left] Live dot + Name (+ "YOU" badge for self)
 *    - [Middle] Circular glass Mic button -> floating VoiceRecordOverlayActivity
 *    - [Right] Split pill: Default Sound Alert ("Ding") | Expand Arrow (toggles Custom Alerts drawer below card)
 * 3. Separate Bottom "Recent Alerts" Bar:
 *    - Pinned outside LazyColumn so it never overlaps member controls
 *    - Shows 1-2 latest alerts (Sender -> Alert Name, relative time) with 1-tap Replay
 */
class DingGlanceWidget : GlanceAppWidget() {

    override val stateDefinition: GlanceStateDefinition<*> = PreferencesGlanceStateDefinition

    companion object {
        val KEY_PEER_ID = ActionParameters.Key<String>("peer_id")
        val KEY_PEER_ADDR = ActionParameters.Key<String>("peer_addr")
        val KEY_PEER_PORT = ActionParameters.Key<Int>("peer_port")
        val KEY_PEER_NAME = ActionParameters.Key<String>("peer_name")
        val KEY_IS_SELF = ActionParameters.Key<Boolean>("is_self")
        val KEY_ALERT_ID = ActionParameters.Key<String>("alert_id")
        val KEY_CUSTOM_ALERT_ID = ActionParameters.Key<String>("custom_alert_id")
        val KEY_CUSTOM_ALERT_NAME = ActionParameters.Key<String>("custom_alert_name")
        val PREF_EXPANDED_PEER_ID = stringPreferencesKey("widget_expanded_peer_id")

        suspend fun refreshAll(context: Context) {
            runCatching { DingGlanceWidget().updateAll(context) }
        }
    }

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.applicationContext as DingApplication
        val initialConfig = app.dataStore.loadConfig()
        val initialHistory = app.dataStore.loadHistory()
        val initialLivePeers = app.discoveryService.getDiscoveredPeersSnapshot()

        provideContent {
            val prefs = currentState<Preferences>()
            val expandedPeerId = prefs[PREF_EXPANDED_PEER_ID]
            val config by app.dataStore.configFlow.collectAsState(initial = initialConfig)
            val history by app.dataStore.historyFlow.collectAsState(initial = initialHistory)
            val livePeerList by app.discoveryService.discoveredPeers.collectAsState(initial = initialLivePeers)
            val livePeers = livePeerList.associateBy { it.peerId }

            val members = buildList {
                // Self card first so user can always self-test from widget
                add(
                    WidgetPeerItem(
                        peerId = config.selfPeer.peerId,
                        peerName = config.selfPeer.peerName,
                        peerType = PeerType.ANDROID,
                        isOnline = true,
                        isSelf = true,
                        apiAddr = app.discoveryService.getLocalIpv4Address(),
                        apiPort = config.selfPeer.apiPort
                    )
                )
                config.knownPeers.values.forEach { p ->
                    val live = livePeers[p.peerId]
                    add(
                        WidgetPeerItem(
                            peerId = p.peerId,
                            peerName = p.peerName,
                            peerType = p.peerType,
                            isOnline = live != null,
                            isSelf = false,
                            apiAddr = live?.apiAddr ?: p.apiAddr,
                            apiPort = live?.apiPort ?: p.apiPort
                        )
                    )
                }
            }

            // Combine user custom alerts + built-in presets (Dinner Ready, Come Here, Urgent)
            val userAlertItems = config.customAlerts.values.map {
                WidgetCustomAlertItem(id = it.id, name = it.name)
            }
            val userNames = userAlertItems.map { it.name.lowercase() }.toSet()
            val presetItems = AudioPlaybackManager.BUILT_IN_PRESETS
                .filter { it.name.lowercase() !in userNames }
                .map { WidgetCustomAlertItem(id = it.id, name = it.name) }
            val customAlertList = userAlertItems + presetItems

            val accent = AccentPreset.fromId(config.settings.accentTint)
            val darkness = config.settings.glassTransparency.coerceIn(0.15f, 0.92f)
            val frost = config.settings.glassBlur.coerceIn(0f, 1f)
            val compact = config.settings.widgetCompact
            val glassStyle = config.settings.glassStyle
            val accentPrimaryArgb = accent.primary.toArgb()
            val backdropBitmap = remember(darkness, frost, accentPrimaryArgb, glassStyle) {
                renderLiquidGlassBackdrop(
                    darkness = darkness,
                    frost = frost,
                    accentColor = accentPrimaryArgb,
                    glassStyle = glassStyle
                )
            }

            val quickPeerId = JsonDataStore.resolveQuickTargetPeerId(config, members.map { it.peerId })
            val quickTarget = quickPeerId?.let { tid -> members.firstOrNull { it.peerId == tid } }

            WidgetContent(
                context = context,
                houseName = config.house?.houseName,
                members = members,
                quickTarget = quickTarget,
                expandedPeerId = expandedPeerId,
                customAlerts = customAlertList,
                recentAlerts = history.take(2),
                backdropBitmap = backdropBitmap,
                darkness = darkness,
                frost = frost,
                compact = compact,
                glassStyle = glassStyle,
                accentPrimary = accent.primary,
                accentLight = accent.light
            )
        }
    }
}

private fun renderLiquidGlassBackdrop(
    darkness: Float,
    frost: Float,
    accentColor: Int,
    glassStyle: String
): Bitmap {
    // Keep ARGB_8888 bitmap compact (~288 KB) so RemoteViews stays well under Android's 1 MB Binder IPC cap
    val width = 240
    val height = 300
    val corner = 17f
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val rect = RectF(2f, 2f, width - 2f, height - 2f)
    val r = android.graphics.Color.red(accentColor)
    val g = android.graphics.Color.green(accentColor)
    val b = android.graphics.Color.blue(accentColor)

    if (glassStyle == "clear_glow") {
        // Ultra-transparent clear interior with subtle diagonal sheen + glowing colored border reflection
        val clearPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.argb(26, 10, 14, 22)
        }
        canvas.drawRoundRect(rect, corner, corner, clearPaint)

        // Diagonal specular reflection sweep
        val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, width.toFloat(), height.toFloat(),
                intArrayOf(
                    android.graphics.Color.argb(56, 255, 255, 255),
                    android.graphics.Color.argb(14, r, g, b),
                    android.graphics.Color.argb(4, 255, 255, 255),
                    android.graphics.Color.argb(22, r, g, b)
                ),
                floatArrayOf(0f, 0.28f, 0.65f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRoundRect(rect, corner, corner, sheenPaint)

        // Outer soft colored glow stroke clipped safely inside bounds
        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 5.5f
            shader = LinearGradient(
                0f, 0f, width.toFloat(), height.toFloat(),
                intArrayOf(
                    android.graphics.Color.argb(125, r, g, b),
                    android.graphics.Color.argb(70, 255, 255, 255),
                    android.graphics.Color.argb(110, r, g, b)
                ),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRoundRect(RectF(3.5f, 3.5f, width - 3.5f, height - 3.5f), corner - 1f, corner - 1f, haloPaint)

        // Crisp 1.8px reflective neon-white rim
        val crispRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.8f
            shader = LinearGradient(
                0f, 0f, width.toFloat(), height.toFloat(),
                intArrayOf(
                    android.graphics.Color.argb(220, 255, 255, 255),
                    android.graphics.Color.argb(215, r, g, b),
                    android.graphics.Color.argb(145, r, g, b)
                ),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRoundRect(rect, corner, corner, crispRimPaint)
        return bitmap
    }

    // Base translucent obsidian glass controlled by darkness slider
    val baseAlpha = (darkness.coerceIn(0.15f, 0.92f) * 230f).roundToInt().coerceIn(28, 224)
    val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.argb(baseAlpha, 11, 14, 20)
    }
    canvas.drawRoundRect(rect, corner, corner, basePaint)

    // Frosted diagonal glass sheen controlled by frost slider
    if (frost > 0.01f) {
        val topWhite = (14 + frost * 44f).roundToInt().coerceIn(0, 72)
        val midWhite = (4 + frost * 14f).roundToInt().coerceIn(0, 26)
        val botBlack = (10 + frost * 22f).roundToInt().coerceIn(0, 44)
        val frostPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, width.toFloat(), height.toFloat(),
                intArrayOf(
                    android.graphics.Color.argb(topWhite, 255, 255, 255),
                    android.graphics.Color.argb(midWhite, 255, 255, 255),
                    android.graphics.Color.argb(botBlack, 0, 0, 0)
                ),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRoundRect(rect, corner, corner, frostPaint)

        // Subtle ambient refraction glow in top-left corner using user's accent color
        val glowAlpha = (frost * 34f).roundToInt().coerceIn(0, 45)
        val glowColor = android.graphics.Color.argb(glowAlpha, r, g, b)
        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                width * 0.16f,
                height * 0.10f,
                width * 0.72f,
                intArrayOf(glowColor, android.graphics.Color.TRANSPARENT),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.save()
        val clipPath = android.graphics.Path().apply { addRoundRect(rect, corner, corner, android.graphics.Path.Direction.CW) }
        canvas.clipPath(clipPath)
        canvas.drawRoundRect(rect, corner, corner, glowPaint)
        canvas.restore()
    }

    // Continuous 1dp specular rim stroke around all 4 rounded corners
    val rimStart = (44 + frost * 96f).roundToInt().coerceIn(36, 150)
    val rimMid = (16 + frost * 28f).roundToInt().coerceIn(14, 52)
    val rimEnd = (26 + frost * 44f).roundToInt().coerceIn(22, 84)
    val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.4f
        shader = LinearGradient(
            0f, 0f, width.toFloat(), height.toFloat(),
            intArrayOf(
                android.graphics.Color.argb(rimStart, 255, 255, 255),
                android.graphics.Color.argb(rimMid, 255, 255, 255),
                android.graphics.Color.argb(rimEnd, 255, 255, 255)
            ),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )
    }
    canvas.drawRoundRect(rect, corner, corner, rimPaint)

    return bitmap
}

@Composable
private fun WidgetSquareActionTile(
    title: String,
    subtitle: String,
    bgColor: Color,
    height: Dp,
    action: Action,
    modifier: GlanceModifier = GlanceModifier
) {
    Column(
        verticalAlignment = Alignment.CenterVertically,
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .height(height)
            .cornerRadius(12.dp)
            .background(ColorProvider(bgColor))
            .clickable(action)
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        Text(
            text = title,
            style = TextStyle(
                color = ColorProvider(Color.White),
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold
            ),
            maxLines = 1
        )
        Spacer(GlanceModifier.height(2.dp))
        Text(
            text = subtitle,
            style = TextStyle(
                color = ColorProvider(Color(0xA6FFFFFF)),
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Normal
            ),
            maxLines = 1
        )
    }
}

private data class WidgetPeerItem(
    val peerId: String,
    val peerName: String,
    val peerType: PeerType,
    val isOnline: Boolean,
    val isSelf: Boolean,
    val apiAddr: String,
    val apiPort: Int
)

private data class WidgetCustomAlertItem(
    val id: String,
    val name: String
)

@Composable
private fun WidgetContent(
    context: Context,
    houseName: String?,
    members: List<WidgetPeerItem>,
    quickTarget: WidgetPeerItem?,
    expandedPeerId: String?,
    customAlerts: List<WidgetCustomAlertItem>,
    recentAlerts: List<HistoryAlert>,
    backdropBitmap: Bitmap,
    darkness: Float,
    frost: Float,
    compact: Boolean,
    glassStyle: String,
    accentPrimary: Color,
    accentLight: Color
) {
    val openAppIntent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
    }
    val onlineCount = members.count { it.isOnline }
    val isClearGlow = glassStyle == "clear_glow"
    val cardAlpha = if (isClearGlow) {
        0.09f
    } else {
        (0.055f + frost * 0.085f + darkness * 0.025f).coerceIn(0.05f, 0.17f)
    }
    val cardBgColor = Color.White.copy(alpha = cardAlpha)
    val tileBgColor = Color.White.copy(alpha = if (isClearGlow) 0.11f else (cardAlpha + 0.05f).coerceAtMost(0.22f))
    val outerPad = if (compact) 12.dp else 14.dp
    val sectionGap = if (compact) 5.dp else 6.dp
    val tileHeight = if (compact) 68.dp else 74.dp

    Box(
        modifier = GlanceModifier
            .fillMaxSize()
            .cornerRadius(24.dp)
    ) {
        Image(
            provider = ImageProvider(backdropBitmap),
            contentDescription = null,
            contentScale = ContentScale.FillBounds,
            modifier = GlanceModifier.fillMaxSize()
        )

        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .padding(outerPad)
        ) {
            // 1. 2x2 UPPER SECTION:
            //    Row 1: [B1: Ding All Square] | [Big Clock / Formatted Date / Ding • House + Online Count]
            //    Row 2: [Emergency Square]    | [Direct Ding Square]
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = GlanceModifier.fillMaxWidth()
            ) {
                if (!houseName.isNullOrBlank()) {
                    WidgetSquareActionTile(
                        title = "Ding All",
                        subtitle = "Everyone",
                        bgColor = tileBgColor,
                        height = tileHeight,
                        action = actionRunCallback<SendDingAllAction>(),
                        modifier = GlanceModifier.defaultWeight()
                    )
                } else {
                    WidgetSquareActionTile(
                        title = "Setup Ding",
                        subtitle = "Join or create",
                        bgColor = tileBgColor,
                        height = tileHeight,
                        action = actionStartActivity(openAppIntent),
                        modifier = GlanceModifier.defaultWeight()
                    )
                }

                Spacer(GlanceModifier.width(7.dp))

                // Top-Right 3 lines: Big Clock, Formatted Date, Ding • HouseName + X/Y online
                Column(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = GlanceModifier
                        .defaultWeight()
                        .height(tileHeight)
                        .cornerRadius(12.dp)
                        .background(ColorProvider(cardBgColor))
                        .clickable(actionStartActivity(openAppIntent))
                        .padding(horizontal = 9.dp, vertical = 4.dp)
                ) {
                    AndroidRemoteViews(
                        remoteViews = RemoteViews(context.packageName, R.layout.widget_clock_bar),
                        modifier = GlanceModifier.fillMaxWidth()
                    )
                    Spacer(GlanceModifier.height(2.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = GlanceModifier.fillMaxWidth()
                    ) {
                        Text(
                            text = if (houseName.isNullOrBlank()) "Ding • Setup" else "Ding • $houseName",
                            style = TextStyle(
                                color = ColorProvider(Color(0xE8FFFFFF)),
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            modifier = GlanceModifier.defaultWeight(),
                            maxLines = 1
                        )
                        Spacer(GlanceModifier.width(4.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = GlanceModifier
                                .cornerRadius(999.dp)
                                .background(ColorProvider(Color.White.copy(alpha = 0.14f)))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Box(
                                modifier = GlanceModifier
                                    .size(5.dp)
                                    .cornerRadius(999.dp)
                                    .background(
                                        ColorProvider(
                                            if (houseName.isNullOrBlank()) Color(0xFF8E8E93) else Color(0xFF30D158)
                                        )
                                    )
                            ) {}
                            Spacer(GlanceModifier.width(3.dp))
                            Text(
                                text = if (houseName.isNullOrBlank()) "0" else "$onlineCount/${members.size}",
                                style = TextStyle(
                                    color = ColorProvider(Color.White),
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.Bold
                                ),
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            if (!houseName.isNullOrBlank()) {
                Spacer(GlanceModifier.height(sectionGap))

                val row2Height = if (compact) 48.dp else 54.dp
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = GlanceModifier.fillMaxWidth()
                ) {
                    WidgetSquareActionTile(
                        title = "Emergency",
                        subtitle = "House alarm",
                        bgColor = tileBgColor,
                        height = row2Height,
                        action = actionRunCallback<SendUrgentAllAction>(),
                        modifier = GlanceModifier.defaultWeight()
                    )

                    Spacer(GlanceModifier.width(7.dp))

                    val quickParams = if (quickTarget != null) {
                        actionParametersOf(
                            DingGlanceWidget.KEY_PEER_ID to quickTarget.peerId,
                            DingGlanceWidget.KEY_PEER_ADDR to quickTarget.apiAddr,
                            DingGlanceWidget.KEY_PEER_PORT to quickTarget.apiPort,
                            DingGlanceWidget.KEY_PEER_NAME to quickTarget.peerName,
                            DingGlanceWidget.KEY_IS_SELF to false
                        )
                    } else {
                        val selfMember = members.firstOrNull { it.isSelf }
                        actionParametersOf(
                            DingGlanceWidget.KEY_PEER_ID to (selfMember?.peerId ?: ""),
                            DingGlanceWidget.KEY_PEER_ADDR to "",
                            DingGlanceWidget.KEY_PEER_PORT to 8080,
                            DingGlanceWidget.KEY_PEER_NAME to "Self",
                            DingGlanceWidget.KEY_IS_SELF to true
                        )
                    }
                    WidgetSquareActionTile(
                        title = "Direct Ding",
                        subtitle = if (quickTarget != null) "To ${quickTarget.peerName}" else "Test self",
                        bgColor = tileBgColor,
                        height = row2Height,
                        action = actionRunCallback<SendDefaultAlertAction>(quickParams),
                        modifier = GlanceModifier.defaultWeight()
                    )
                }
            }

            Spacer(GlanceModifier.height(sectionGap))

            // 3. MIDDLE SCROLLABLE MEMBER LIST (Dedicated space via defaultWeight)
            if (houseName.isNullOrBlank()) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = GlanceModifier
                        .fillMaxWidth()
                        .defaultWeight()
                        .cornerRadius(18.dp)
                        .background(ColorProvider(cardBgColor))
                        .clickable(actionStartActivity(openAppIntent))
                        .padding(16.dp)
                ) {
                    Text(
                        text = "Tap to create or join a household on Wi-Fi",
                        style = TextStyle(
                            color = ColorProvider(Color(0xD6FFFFFF)),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    )
                }
            } else {
                LazyColumn(
                    modifier = GlanceModifier
                        .fillMaxWidth()
                        .defaultWeight()
                ) {
                    items(members, itemId = { it.peerId.hashCode().toLong() }) { peer ->
                        Column(modifier = GlanceModifier.fillMaxWidth()) {
                            WidgetMemberCard(
                                context = context,
                                peer = peer,
                                isExpanded = expandedPeerId == peer.peerId,
                                customAlerts = customAlerts,
                                cardBgColor = cardBgColor,
                                compact = compact,
                                accentPrimary = accentPrimary,
                                accentLight = accentLight
                            )
                            Spacer(GlanceModifier.height(if (compact) 5.dp else 7.dp))
                        }
                    }
                }
            }

            Spacer(GlanceModifier.height(sectionGap))

            // 3. SEPARATE BOTTOM "RECENT ALERTS" BAR
            WidgetRecentAlertsBar(
                recentAlerts = recentAlerts,
                cardBgColor = cardBgColor,
                accentLight = accentLight,
                compact = compact
            )
        }
    }
}

@Composable
private fun WidgetMemberCard(
    context: Context,
    peer: WidgetPeerItem,
    isExpanded: Boolean,
    customAlerts: List<WidgetCustomAlertItem>,
    cardBgColor: Color,
    compact: Boolean,
    accentPrimary: Color,
    accentLight: Color
) {
    val overlayIntent = Intent(context, VoiceRecordOverlayActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        putExtra("target_peer_id", peer.peerId)
        putExtra("target_peer_name", peer.peerName)
        putExtra("target_peer_addr", peer.apiAddr)
        putExtra("target_peer_port", peer.apiPort)
        putExtra("is_self", peer.isSelf)
    }

    Column(
        modifier = GlanceModifier
            .fillMaxWidth()
            .cornerRadius(16.dp)
            .background(ColorProvider(cardBgColor))
            .padding(horizontal = 10.dp, vertical = if (compact) 6.dp else 8.dp)
    ) {
        // Main One-Line Card Row: [Status + Name] [Mic] [Split Ding | Arrow]
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = GlanceModifier.fillMaxWidth()
        ) {
            // Left: Live status dot + Member Name + YOU badge
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = GlanceModifier.defaultWeight()
            ) {
                Box(
                    modifier = GlanceModifier
                        .size(8.dp)
                        .cornerRadius(999.dp)
                        .background(
                            ColorProvider(
                                if (peer.isOnline) Color(0xFF30D158) else Color(0xFF8E8E93)
                            )
                        )
                ) {}
                Spacer(GlanceModifier.width(7.dp))
                Text(
                    text = peer.peerName,
                    style = TextStyle(
                        color = ColorProvider(Color.White),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    modifier = GlanceModifier.defaultWeight(),
                    maxLines = 1
                )
                if (peer.isSelf) {
                    Spacer(GlanceModifier.width(5.dp))
                    Box(
                        modifier = GlanceModifier
                            .cornerRadius(999.dp)
                            .background(ColorProvider(accentPrimary.copy(alpha = 0.85f)))
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    ) {
                        Text(
                            text = "YOU",
                            style = TextStyle(
                                color = ColorProvider(Color.White),
                                fontSize = 8.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            maxLines = 1
                        )
                    }
                }
            }

            Spacer(GlanceModifier.width(6.dp))

            // Middle: Circular Glass Mic Button -> VoiceRecordOverlayActivity
            Box(
                contentAlignment = Alignment.Center,
                modifier = GlanceModifier
                    .size(32.dp)
                    .cornerRadius(999.dp)
                    .background(ColorProvider(Color(0x22FFFFFF)))
                    .clickable(actionStartActivity(overlayIntent))
            ) {
                Image(
                    provider = ImageProvider(R.drawable.ic_mic),
                    contentDescription = "Record voice note",
                    colorFilter = ColorFilter.tint(ColorProvider(Color.White)),
                    modifier = GlanceModifier.size(16.dp)
                )
            }

            Spacer(GlanceModifier.width(6.dp))

            // Right: Split Pill [ Default Ding | Expand Arrow ]
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = GlanceModifier
                    .cornerRadius(999.dp)
                    .background(ColorProvider(accentPrimary))
            ) {
                // Left half: Default Sound Alert
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = GlanceModifier
                        .clickable(
                            actionRunCallback<SendDefaultAlertAction>(
                                actionParametersOf(
                                    DingGlanceWidget.KEY_PEER_ID to peer.peerId,
                                    DingGlanceWidget.KEY_PEER_ADDR to peer.apiAddr,
                                    DingGlanceWidget.KEY_PEER_PORT to peer.apiPort,
                                    DingGlanceWidget.KEY_PEER_NAME to peer.peerName,
                                    DingGlanceWidget.KEY_IS_SELF to peer.isSelf
                                )
                            )
                        )
                        .padding(start = 9.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
                ) {
                    Image(
                        provider = ImageProvider(R.drawable.ic_bell_active),
                        contentDescription = "Send default ding",
                        colorFilter = ColorFilter.tint(ColorProvider(Color.White)),
                        modifier = GlanceModifier.size(13.dp)
                    )
                    Spacer(GlanceModifier.width(4.dp))
                    Text(
                        text = if (peer.isSelf) "Test" else "Ding",
                        style = TextStyle(
                            color = ColorProvider(Color.White),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    )
                }

                // Hairline divider
                Box(
                    modifier = GlanceModifier
                        .width(1.dp)
                        .height(16.dp)
                        .background(ColorProvider(Color(0x45FFFFFF)))
                ) {}

                // Right half: Custom Alerts Drawer Toggle
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = GlanceModifier
                        .width(34.dp)
                        .height(30.dp)
                        .clickable(
                            actionRunCallback<ToggleMemberAlertsAction>(
                                actionParametersOf(DingGlanceWidget.KEY_PEER_ID to peer.peerId)
                            )
                        )
                ) {
                    Image(
                        provider = ImageProvider(
                            if (isExpanded) R.drawable.ic_arrow_up else R.drawable.ic_arrow_down
                        ),
                        contentDescription = "Toggle custom alerts",
                        colorFilter = ColorFilter.tint(ColorProvider(Color.White)),
                        modifier = GlanceModifier.size(16.dp)
                    )
                }
            }
        }

        // Expandable Custom Sound/Voice Alerts Drawer directly below this member's card
        if (isExpanded && customAlerts.isNotEmpty()) {
            Spacer(GlanceModifier.height(7.dp))
            Box(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(ColorProvider(Color(0x22FFFFFF)))
            ) {}
            Spacer(GlanceModifier.height(6.dp))

            Column(modifier = GlanceModifier.fillMaxWidth()) {
                customAlerts.take(5).forEach { alert ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = GlanceModifier
                            .fillMaxWidth()
                            .cornerRadius(10.dp)
                            .background(ColorProvider(Color(0x16FFFFFF)))
                            .clickable(
                                actionRunCallback<SendCustomAlertAction>(
                                    actionParametersOf(
                                        DingGlanceWidget.KEY_PEER_ID to peer.peerId,
                                        DingGlanceWidget.KEY_PEER_ADDR to peer.apiAddr,
                                        DingGlanceWidget.KEY_PEER_PORT to peer.apiPort,
                                        DingGlanceWidget.KEY_PEER_NAME to peer.peerName,
                                        DingGlanceWidget.KEY_IS_SELF to peer.isSelf,
                                        DingGlanceWidget.KEY_CUSTOM_ALERT_ID to alert.id,
                                        DingGlanceWidget.KEY_CUSTOM_ALERT_NAME to alert.name
                                    )
                                )
                            )
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Image(
                            provider = ImageProvider(R.drawable.ic_bell_active),
                            contentDescription = null,
                            colorFilter = ColorFilter.tint(ColorProvider(accentLight)),
                            modifier = GlanceModifier.size(12.dp)
                        )
                        Spacer(GlanceModifier.width(7.dp))
                        Text(
                            text = alert.name,
                            style = TextStyle(
                                color = ColorProvider(Color.White),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            modifier = GlanceModifier.defaultWeight(),
                            maxLines = 1
                        )
                        Text(
                            text = "Send",
                            style = TextStyle(
                                color = ColorProvider(accentLight),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                        )
                    }
                    Spacer(GlanceModifier.height(4.dp))
                }
            }
        }
    }
}

@Composable
private fun WidgetRecentAlertsBar(
    recentAlerts: List<HistoryAlert>,
    cardBgColor: Color,
    accentLight: Color,
    compact: Boolean
) {
    Column(
        modifier = GlanceModifier
            .fillMaxWidth()
            .cornerRadius(12.dp)
            .background(ColorProvider(cardBgColor))
            .padding(horizontal = 10.dp, vertical = if (compact) 5.dp else 7.dp)
    ) {
        if (recentAlerts.isEmpty()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = GlanceModifier.fillMaxWidth()
            ) {
                Image(
                    provider = ImageProvider(R.drawable.ic_bell_active),
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(ColorProvider(Color(0x70FFFFFF))),
                    modifier = GlanceModifier.size(12.dp)
                )
                Spacer(GlanceModifier.width(6.dp))
                Text(
                    text = "Recent Alerts • None yet",
                    style = TextStyle(
                        color = ColorProvider(Color(0x88FFFFFF)),
                        fontSize = 11.sp
                    )
                )
            }
        } else {
            recentAlerts.forEachIndexed { idx, alert ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = GlanceModifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = GlanceModifier
                            .size(6.dp)
                            .cornerRadius(999.dp)
                            .background(
                                ColorProvider(
                                    if (alert.type == "voice") Color(0xFFBF5AF2) else Color(0xFF30D158)
                                )
                            )
                    ) {}
                    Spacer(GlanceModifier.width(6.dp))
                    Text(
                        text = "${alert.senderName} → ${alert.label}",
                        style = TextStyle(
                            color = ColorProvider(Color(0xECFFFFFF)),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        modifier = GlanceModifier.defaultWeight(),
                        maxLines = 1
                    )
                    Spacer(GlanceModifier.width(6.dp))
                    Text(
                        text = formatRelativeTime(alert.timestamp),
                        style = TextStyle(
                            color = ColorProvider(Color(0x88FFFFFF)),
                            fontSize = 10.sp
                        )
                    )
                    Spacer(GlanceModifier.width(6.dp))
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = GlanceModifier
                            .size(22.dp)
                            .cornerRadius(999.dp)
                            .background(ColorProvider(Color(0x28FFFFFF)))
                            .clickable(
                                actionRunCallback<ReplayAlertAction>(
                                    actionParametersOf(DingGlanceWidget.KEY_ALERT_ID to alert.id)
                                )
                            )
                    ) {
                        Image(
                            provider = ImageProvider(R.drawable.ic_replay),
                            contentDescription = "Replay alert",
                            colorFilter = ColorFilter.tint(ColorProvider(accentLight)),
                            modifier = GlanceModifier.size(12.dp)
                        )
                    }
                }
                if (idx == 0 && recentAlerts.size > 1) {
                    Spacer(GlanceModifier.height(4.dp))
                }
            }
        }
    }
}

private fun formatRelativeTime(isoTimestamp: String): String {
    val parsed = runCatching { Instant.parse(isoTimestamp) }.getOrNull() ?: return "now"
    val mins = Duration.between(parsed, Instant.now()).toMinutes().coerceAtLeast(0)
    return when {
        mins < 1 -> "now"
        mins < 60 -> "${mins}m"
        mins < 1440 -> "${mins / 60}h"
        else -> "${mins / 1440}d"
    }
}

class ToggleMemberAlertsAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        val peerId = parameters[DingGlanceWidget.KEY_PEER_ID] ?: return
        updateAppWidgetState(context, PreferencesGlanceStateDefinition, glanceId) { prefs ->
            prefs.toMutablePreferences().apply {
                val current = this[DingGlanceWidget.PREF_EXPANDED_PEER_ID]
                if (current == peerId) {
                    remove(DingGlanceWidget.PREF_EXPANDED_PEER_ID)
                } else {
                    this[DingGlanceWidget.PREF_EXPANDED_PEER_ID] = peerId
                }
            }
        }
        DingGlanceWidget().update(context, glanceId)
    }
}

class SendDefaultAlertAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        val peerId = parameters[DingGlanceWidget.KEY_PEER_ID] ?: return
        val peerAddr = parameters[DingGlanceWidget.KEY_PEER_ADDR].orEmpty()
        val peerPort = parameters[DingGlanceWidget.KEY_PEER_PORT] ?: 8080
        val peerName = parameters[DingGlanceWidget.KEY_PEER_NAME] ?: "Member"
        val isSelf = parameters[DingGlanceWidget.KEY_IS_SELF] ?: false

        val app = context.applicationContext as DingApplication
        val cfg = app.dataStore.loadConfig()

        if (isSelf) {
            runCatching { app.audioPlayback.playDefaultDing(cfg.settings.volume) }
            app.dataStore.appendHistory(
                HistoryAlert(
                    id = UUID.randomUUID().toString(),
                    senderId = cfg.selfPeer.peerId,
                    senderName = "${cfg.selfPeer.peerName} (Self)",
                    type = "sound",
                    label = "Default Ding"
                )
            )
            DingGlanceWidget.refreshAll(context)
            return
        }

        val result = app.peerClient.sendDefaultAlert(
            targetPeerId = peerId,
            targetAddr = peerAddr,
            targetPort = peerPort,
            senderId = cfg.selfPeer.peerId,
            senderName = cfg.selfPeer.peerName,
            houseId = cfg.house?.houseId
        )
        if (result.isSuccess) {
            app.dataStore.incrementPeerDingCount(peerId)
            app.dataStore.appendHistory(
                HistoryAlert(
                    id = UUID.randomUUID().toString(),
                    senderId = cfg.selfPeer.peerId,
                    senderName = "To $peerName",
                    type = "sound",
                    label = "Default Ding"
                )
            )
            app.requestWidgetRefresh()
        } else {
            val friendly = PeerClient.friendlyError(result.exceptionOrNull(), peerName)
            showWidgetToast(context, friendly)
        }
    }
}

class SendDingAllAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        val app = context.applicationContext as DingApplication
        val cfg = app.dataStore.loadConfig()
        val liveById = app.discoveryService.getDiscoveredPeersSnapshot().associateBy { it.peerId }
        val knownList = cfg.knownPeers.values.filter { it.peerId != cfg.selfPeer.peerId }
        if (knownList.isEmpty()) {
            showWidgetToast(context, "No other household devices yet")
            return
        }
        val targets = knownList.filter { liveById.containsKey(it.peerId) }.ifEmpty { knownList }
        val succeeded = coroutineScope {
            targets.map { p ->
                async {
                    val live = liveById[p.peerId]
                    app.peerClient.sendDefaultAlert(
                        targetPeerId = p.peerId,
                        targetAddr = live?.apiAddr ?: p.apiAddr,
                        targetPort = live?.apiPort ?: p.apiPort,
                        senderId = cfg.selfPeer.peerId,
                        senderName = cfg.selfPeer.peerName,
                        houseId = cfg.house?.houseId
                    )
                }
            }.awaitAll().count { it.isSuccess }
        }
        if (succeeded > 0) {
            app.dataStore.appendHistory(
                HistoryAlert(
                    id = UUID.randomUUID().toString(),
                    senderId = cfg.selfPeer.peerId,
                    senderName = "To All ($succeeded)",
                    type = "sound",
                    label = "Ding All"
                )
            )
            app.requestWidgetRefresh()
        } else {
            showWidgetToast(context, "All household devices are offline")
        }
    }
}

class SendUrgentAllAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        val app = context.applicationContext as DingApplication
        app.triggerEmergencyBroadcast { msg, _ ->
            showWidgetToast(context, msg)
        }
    }
}

private fun showWidgetToast(context: Context, message: String) {
    Handler(Looper.getMainLooper()).post {
        Toast.makeText(context.applicationContext, message, Toast.LENGTH_SHORT).show()
    }
}

class SendCustomAlertAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        val peerId = parameters[DingGlanceWidget.KEY_PEER_ID] ?: return
        val peerAddr = parameters[DingGlanceWidget.KEY_PEER_ADDR].orEmpty()
        val peerPort = parameters[DingGlanceWidget.KEY_PEER_PORT] ?: 8080
        val peerName = parameters[DingGlanceWidget.KEY_PEER_NAME] ?: "Member"
        val isSelf = parameters[DingGlanceWidget.KEY_IS_SELF] ?: false
        val alertId = parameters[DingGlanceWidget.KEY_CUSTOM_ALERT_ID] ?: return

        val app = context.applicationContext as DingApplication
        val cfg = app.dataStore.loadConfig()
        val alert = cfg.customAlerts[alertId]
            ?: AudioPlaybackManager.BUILT_IN_PRESETS.firstOrNull { it.id == alertId }?.let { preset ->
                CustomAlert(
                    id = preset.id,
                    name = preset.name,
                    audioData = preset.wavBytes(),
                    format = AudioFormat.WAV,
                    createdBy = cfg.selfPeer.peerId
                )
            }
            ?: return

        if (isSelf) {
            runCatching {
                app.audioPlayback.playAudioBytes(alert.audioData, alert.format.name.lowercase(), cfg.settings.volume)
            }
            app.dataStore.appendHistory(
                HistoryAlert(
                    id = UUID.randomUUID().toString(),
                    senderId = cfg.selfPeer.peerId,
                    senderName = "${cfg.selfPeer.peerName} (Self)",
                    type = "sound",
                    label = alert.name,
                    audioData = Base64.encodeToString(alert.audioData, Base64.NO_WRAP)
                )
            )
            updateAppWidgetState(context, PreferencesGlanceStateDefinition, glanceId) { prefs ->
                prefs.toMutablePreferences().apply {
                    remove(DingGlanceWidget.PREF_EXPANDED_PEER_ID)
                }
            }
            DingGlanceWidget().update(context, glanceId)
            return
        }

        val result = app.peerClient.sendCustomAlert(
            targetPeerId = peerId,
            targetAddr = peerAddr,
            targetPort = peerPort,
            senderId = cfg.selfPeer.peerId,
            senderName = cfg.selfPeer.peerName,
            alert = alert,
            houseId = cfg.house?.houseId
        )
        if (result.isSuccess) {
            app.dataStore.incrementPeerDingCount(peerId)
            app.dataStore.appendHistory(
                HistoryAlert(
                    id = UUID.randomUUID().toString(),
                    senderId = cfg.selfPeer.peerId,
                    senderName = "To $peerName",
                    type = "sound",
                    label = alert.name,
                    audioData = Base64.encodeToString(alert.audioData, Base64.NO_WRAP)
                )
            )
            updateAppWidgetState(context, PreferencesGlanceStateDefinition, glanceId) { prefs ->
                prefs.toMutablePreferences().apply {
                    remove(DingGlanceWidget.PREF_EXPANDED_PEER_ID)
                }
            }
            DingGlanceWidget().update(context, glanceId)
        } else {
            showWidgetToast(context, PeerClient.friendlyError(result.exceptionOrNull(), peerName))
        }
    }
}

class ReplayAlertAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        val alertId = parameters[DingGlanceWidget.KEY_ALERT_ID] ?: return
        val app = context.applicationContext as DingApplication
        val cfg = app.dataStore.loadConfig()
        val item = app.dataStore.loadHistory().firstOrNull { it.id == alertId } ?: return
        withContext(Dispatchers.IO) {
            val b64 = item.audioData
            if (!b64.isNullOrBlank()) {
                val bytes = runCatching { Base64.decode(b64, Base64.DEFAULT) }.getOrNull()
                if (bytes != null && bytes.isNotEmpty()) {
                    app.audioPlayback.playAudioBytes(bytes, "wav", cfg.settings.volume)
                    return@withContext
                }
            }
            app.audioPlayback.playDefaultDing(cfg.settings.volume)
        }
    }
}

class DingGlanceWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = DingGlanceWidget()
}
