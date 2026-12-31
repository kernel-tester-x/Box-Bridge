package com.box.bridge.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.box.bridge.BuildConfig
import com.box.bridge.service.BridgeAccessibilityService
import com.box.bridge.service.BridgeForegroundService
import com.box.bridge.service.BridgeLogEntry
import com.box.bridge.service.BridgePrefs
import com.box.bridge.service.BridgeState
import com.box.bridge.service.TunnelMode
import com.box.bridge.shell.ShellEngine
import com.box.bridge.shell.ShellStatus
import com.box.bridge.ui.glass.ArtefactGlassStyle
import com.box.bridge.ui.glass.Capsule
import com.box.bridge.ui.glass.Feel
import com.box.bridge.ui.glass.Fluid
import com.box.bridge.ui.glass.GlassChip
import com.box.bridge.ui.glass.GlassCircle
import com.box.bridge.ui.glass.GlassMotion
import com.box.bridge.ui.glass.GlassPill
import com.box.bridge.ui.glass.GlassSettings
import com.box.bridge.ui.glass.GlassStage
import com.box.bridge.ui.glass.GlassToggle
import com.box.bridge.ui.glass.Squircle
import com.box.bridge.ui.glass.Wallpaper
import com.box.bridge.ui.glass.artefactGlass
import com.box.bridge.ui.glass.concentricRadius
import com.box.bridge.ui.glass.middleTruncate
import com.box.bridge.ui.glass.rememberFeel
import com.box.bridge.ui.glass.riseIn
import com.box.bridge.ui.theme.Candy
import com.box.bridge.ui.theme.ClearAppearance
import com.box.bridge.ui.theme.ClearType
import com.box.bridge.ui.theme.ExpressiveMonoFontFamily
import com.box.bridge.ui.theme.clear
import com.box.bridge.update.BridgeUpdater
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Authentic Artefact Desk Card Tones:
 * Light mode = airy editorial pastels with deep slate ink.
 * Dark mode = saturated jewel tones with luminous pale ink (matching ArtefactApp/Artefact DarkTones).
 */
private enum class DeskTone {
    Sky,
    Sage,
    Lavender,
    Butter,
    Orchid,
    Paper,
}

private data class DeskPalette(
    val top: Color,
    val bottom: Color,
    val accent: Color,
    val ink: Color,
    val inkSoft: Color,
    val rim: Color,
)

@Composable
private fun deskPalette(tone: DeskTone): DeskPalette {
    val c = clear
    if (c.clean) {
        return DeskPalette(
            top = c.solidPanel,
            bottom = c.solidPanel,
            accent = when (tone) {
                DeskTone.Sky -> Candy.Sky
                DeskTone.Sage -> Candy.Mint
                DeskTone.Lavender -> Candy.Grape
                DeskTone.Butter -> Candy.Tangerine
                DeskTone.Orchid -> Candy.Bubblegum
                DeskTone.Paper -> c.inkSoft
            },
            ink = c.ink,
            inkSoft = c.inkSoft,
            rim = c.line,
        )
    }
    return if (c.dark) {
        when (tone) {
            DeskTone.Sky -> DeskPalette(
                top = Color(0xFF102A4C),
                bottom = Color(0xFF0A1B33),
                accent = Color(0xFF60A5FA),
                ink = Color(0xFFF0F7FF),
                inkSoft = Color(0xFFB3D2F7),
                rim = Color(0xFF60A5FA).copy(alpha = 0.28f),
            )
            DeskTone.Sage -> DeskPalette(
                top = Color(0xFF0E322C),
                bottom = Color(0xFF09211E),
                accent = Color(0xFF34D399),
                ink = Color(0xFFECFDF5),
                inkSoft = Color(0xFFA7F3D0),
                rim = Color(0xFF34D399).copy(alpha = 0.26f),
            )
            DeskTone.Lavender -> DeskPalette(
                top = Color(0xFF231D4B),
                bottom = Color(0xFF171334),
                accent = Color(0xFFA78BFA),
                ink = Color(0xFFF5F3FF),
                inkSoft = Color(0xFFDDD6FE),
                rim = Color(0xFFA78BFA).copy(alpha = 0.28f),
            )
            DeskTone.Butter -> DeskPalette(
                top = Color(0xFF3B2B10),
                bottom = Color(0xFF261B0A),
                accent = Color(0xFFFBBF24),
                ink = Color(0xFFFFFBEB),
                inkSoft = Color(0xFFFDE68A),
                rim = Color(0xFFFBBF24).copy(alpha = 0.26f),
            )
            DeskTone.Orchid -> DeskPalette(
                top = Color(0xFF3B1836),
                bottom = Color(0xFF260F24),
                accent = Color(0xFFF472B6),
                ink = Color(0xFFFDF2F8),
                inkSoft = Color(0xFFFBCFE8),
                rim = Color(0xFFF472B6).copy(alpha = 0.26f),
            )
            DeskTone.Paper -> DeskPalette(
                top = Color(0xE0161D2F),
                bottom = Color(0xD4101624),
                accent = Color(0xFF94A3B8),
                ink = Color(0xFFF1F5F9),
                inkSoft = Color(0xFF94A3B8),
                rim = Color.White.copy(alpha = 0.14f),
            )
        }
    } else {
        when (tone) {
            DeskTone.Sky -> DeskPalette(
                top = Color(0xFFE5F1FF),
                bottom = Color(0xFFD4E7FF),
                accent = Color(0xFF0066CC),
                ink = Color(0xFF0B2545),
                inkSoft = Color(0xFF2B4C7E),
                rim = Color.White.copy(alpha = 0.80f),
            )
            DeskTone.Sage -> DeskPalette(
                top = Color(0xFFE2F7EE),
                bottom = Color(0xFFCFF0E2),
                accent = Color(0xFF047857),
                ink = Color(0xFF063226),
                inkSoft = Color(0xFF225C4B),
                rim = Color.White.copy(alpha = 0.80f),
            )
            DeskTone.Lavender -> DeskPalette(
                top = Color(0xFFEEEAFF),
                bottom = Color(0xFFE0D7FF),
                accent = Color(0xFF5B21B6),
                ink = Color(0xFF1F1247),
                inkSoft = Color(0xFF4B3A82),
                rim = Color.White.copy(alpha = 0.80f),
            )
            DeskTone.Butter -> DeskPalette(
                top = Color(0xFFFFF5D6),
                bottom = Color(0xFFFFEAB5),
                accent = Color(0xFFB45309),
                ink = Color(0xFF3E2204),
                inkSoft = Color(0xFF784A12),
                rim = Color.White.copy(alpha = 0.80f),
            )
            DeskTone.Orchid -> DeskPalette(
                top = Color(0xFFFFE8F3),
                bottom = Color(0xFFFCD6E8),
                accent = Color(0xFFBE185D),
                ink = Color(0xFF440B27),
                inkSoft = Color(0xFF832A54),
                rim = Color.White.copy(alpha = 0.80f),
            )
            DeskTone.Paper -> DeskPalette(
                top = Color(0xF0FFFFFF),
                bottom = Color(0xE8F3F6FB),
                accent = Color(0xFF475569),
                ink = Color(0xFF0F172A),
                inkSoft = Color(0xFF475569),
                rim = Color.White.copy(alpha = 0.85f),
            )
        }
    }
}

private enum class BridgeShelf(val label: String) {
    DESK("Desk"),
    TOOLS("Tools"),
    LOGS("Logs"),
}

private data class ToolGroup(
    val title: String,
    val tone: DeskTone,
    val tools: List<String>,
)

private val ToolGroups = listOf(
    ToolGroup(
        title = "UI & Vision",
        tone = DeskTone.Sky,
        tools = listOf(
            "screenshot",
            "ui_elements",
            "tap_element",
            "wait_for_ui",
            "run_sequence",
            "ui_dump",
            "input_action",
        ),
    ),
    ToolGroup(
        title = "Device & Telemetry",
        tone = DeskTone.Lavender,
        tools = listOf(
            "bridge_doctor",
            "device_full_telemetry",
            "device_info",
            "run_perf_trace",
            "get_crashes",
            "gguf_info",
        ),
    ),
    ToolGroup(
        title = "Apps, Files & Shell",
        tone = DeskTone.Sage,
        tools = listOf(
            "install_apk_from_url",
            "launch_app",
            "force_stop_app",
            "read_logcat",
            "clear_logcat",
            "file_list",
            "file_read",
            "run_shell",
        ),
    ),
)

private val TotalToolCount = ToolGroups.sumOf { it.tools.size }

@Composable
fun BridgeAppScreen() {
    val context = LocalContext.current
    val state by BridgeState.state.collectAsState()
    val shellStatus by ShellEngine.status.collectAsState()
    val updateState by BridgeUpdater.state.collectAsState()
    val scope = rememberCoroutineScope()
    val feel = rememberFeel()

    var activeShelf by remember { mutableStateOf(BridgeShelf.DESK) }
    var showSettings by remember { mutableStateOf(false) }
    var copiedRecently by remember { mutableStateOf(false) }
    var a11yConnected by remember { mutableStateOf(BridgeAccessibilityService.isConnected) }
    var enablingA11y by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        BridgeUpdater.checkForUpdates(context, silent = true)
    }

    LaunchedEffect(state.running, shellStatus) {
        a11yConnected = BridgeAccessibilityService.isConnected
    }

    LaunchedEffect(copiedRecently) {
        if (copiedRecently) {
            delay(1600)
            copiedRecently = false
        }
    }

    val c = clear
    val shellReady = shellStatus == ShellStatus.SHIZUKU_READY || shellStatus == ShellStatus.ROOT_READY
    val isLive = state.running && state.publicUrl != null

    GlassStage(
        wallpaper = GlassSettings.wallpaper,
        content = {
            Scaffold(
                containerColor = Color.Transparent,
            ) { innerPadding ->
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    contentPadding = PaddingValues(
                        start = 18.dp,
                        end = 18.dp,
                        top = 78.dp,
                        bottom = 128.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    // Editorial Artefact Desk Title (airy grotesque headline right on the canvas)
                    item(key = "desk_title") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 6.dp, bottom = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(
                                            when {
                                                isLive -> Candy.Mint
                                                state.starting -> Candy.Tangerine
                                                else -> c.inkFaint
                                            },
                                        ),
                                )
                                Text(
                                    text = when {
                                        isLive -> "ONLINE · ${state.tunnelMode.name} · v${BuildConfig.VERSION_NAME}"
                                        state.starting -> "CONNECTING TUNNEL..."
                                        else -> "STANDBY · v${BuildConfig.VERSION_NAME}"
                                    },
                                    style = ClearType.Eyebrow,
                                    color = if (isLive) Candy.Mint else c.inkSoft,
                                )
                            }
                            Text(
                                text = "Box Bridge",
                                style = ClearType.Headline.copy(
                                    fontSize = 36.sp,
                                    lineHeight = 42.sp,
                                    letterSpacing = (-0.8).sp,
                                ),
                                color = c.hero,
                            )
                        }
                    }

                    // Artefact Shelf Filter Chips (monochrome DeskChips)
                    item(key = "shelf_chips") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            BridgeShelf.entries.forEach { shelf ->
                                val chipLabel = when (shelf) {
                                    BridgeShelf.DESK -> shelf.label
                                    BridgeShelf.TOOLS -> "${shelf.label} · $TotalToolCount"
                                    BridgeShelf.LOGS -> if (state.logs.isEmpty()) shelf.label else "${shelf.label} · ${state.logs.size}"
                                }
                                GlassChip(
                                    label = chipLabel,
                                    selected = activeShelf == shelf,
                                    onClick = { activeShelf = shelf },
                                )
                            }
                        }
                    }

                    when (activeShelf) {
                        BridgeShelf.DESK -> {
                            // 0. Smart Delta Patch Card (Mint / Sage Jewel)
                            val availableUpdate = updateState.available
                            if (availableUpdate != null) {
                                item(key = "update_card") {
                                    ArtefactDeskCard(
                                        tone = DeskTone.Sage,
                                        modifier = Modifier.riseIn(delayMs = 0),
                                    ) { p ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = if (updateState.canUseDelta) "Smart Delta Patch" else "Update Ready",
                                                style = ClearType.Title,
                                                color = p.ink,
                                            )
                                            ToneBadge(
                                                text = "v${availableUpdate.versionName}",
                                                accent = p.accent,
                                            )
                                        }
                                        Spacer(Modifier.height(6.dp))
                                        Text(
                                            text = updateState.statusText.ifBlank { "Patch Box Bridge in-place with one tap." },
                                            style = ClearType.Body,
                                            color = p.inkSoft,
                                        )
                                        if (updateState.installing) {
                                            Spacer(Modifier.height(12.dp))
                                            LinearProgressIndicator(
                                                progress = { updateState.progress.coerceIn(0f, 1f) },
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(7.dp)
                                                    .clip(Capsule),
                                                color = p.accent,
                                                trackColor = p.ink.copy(alpha = 0.14f),
                                            )
                                        } else {
                                            Spacer(Modifier.height(14.dp))
                                            GlassPill(
                                                label = if (updateState.canUseDelta) "Install Smart Patch" else "Update In-Place",
                                                icon = Icons.Rounded.SystemUpdate,
                                                tint = Candy.Mint,
                                                onClick = {
                                                    feel(Feel.Confirm)
                                                    scope.launch { BridgeUpdater.downloadAndInstall(context) }
                                                },
                                            )
                                        }
                                        if (updateState.error != null) {
                                            Spacer(Modifier.height(6.dp))
                                            Text(
                                                text = updateState.error ?: "",
                                                style = ClearType.Caption,
                                                color = Candy.Tomato,
                                            )
                                        }
                                    }
                                }
                            }

                            // 1. Hero Endpoint Card (Sky Jewel — Full Width)
                            item(key = "hero_sky") {
                                val innerShape = Squircle(concentricRadius(28.dp, 18.dp))
                                val displayUrl = state.publicUrl ?: state.localUrl

                                ArtefactDeskCard(
                                    tone = DeskTone.Sky,
                                    modifier = Modifier.riseIn(delayMs = 0),
                                    onClick = if (state.publicUrl != null) {
                                        {
                                            feel(Feel.Confirm)
                                            copyToClipboard(context, "Box Bridge MCP URL", state.publicUrl!!)
                                            copiedRecently = true
                                        }
                                    } else {
                                        null
                                    },
                                ) { p ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(38.dp)
                                                    .clip(Squircle(12.dp))
                                                    .background(p.accent.copy(alpha = 0.20f)),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Hub,
                                                    contentDescription = null,
                                                    tint = p.accent,
                                                    modifier = Modifier.size(20.dp),
                                                )
                                            }
                                            Column {
                                                Text(
                                                    text = "MCP Endpoint",
                                                    style = ClearType.Title,
                                                    color = p.ink,
                                                )
                                                Text(
                                                    text = if (isLive) state.tunnelStatus else "Tap Start Bridge below",
                                                    style = ClearType.Caption,
                                                    color = p.inkSoft,
                                                )
                                            }
                                        }
                                        ToneBadge(
                                            text = if (copiedRecently) "Copied" else if (isLive) "Live" else "Local",
                                            accent = if (copiedRecently || isLive) Candy.Mint else p.accent,
                                        )
                                    }

                                    Spacer(Modifier.height(14.dp))

                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(innerShape)
                                            .background(p.ink.copy(alpha = if (c.dark) 0.10f else 0.07f))
                                            .padding(horizontal = 14.dp, vertical = 12.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = displayUrl,
                                            style = ClearType.Caption.copy(
                                                fontFamily = ExpressiveMonoFontFamily,
                                                fontFeatureSettings = "tnum, zero",
                                            ),
                                            color = p.ink,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Spacer(Modifier.width(10.dp))
                                        Icon(
                                            imageVector = if (copiedRecently) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                                            contentDescription = "Copy MCP URL",
                                            tint = if (copiedRecently) Candy.Mint else p.accent,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                            }

                            // 2. Bento Row 1: Privileged Shell (Sage) + Fast UI Engine (Lavender)
                            item(key = "bento_engines") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .riseIn(delayMs = 45),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    // Sage Card — Privileged Shell
                                    ArtefactDeskCard(
                                        tone = DeskTone.Sage,
                                        modifier = Modifier.weight(1f),
                                        onClick = {
                                            feel(Feel.Tap)
                                            if (shellReady) {
                                                ShellEngine.refreshStatus()
                                            } else if (shellStatus == ShellStatus.NEEDS_PERMISSION) {
                                                ShellEngine.requestShizukuPermission()
                                            } else {
                                                openShizukuOrDevOptions(context)
                                            }
                                        },
                                    ) { p ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(36.dp)
                                                    .clip(Squircle(12.dp))
                                                    .background(p.accent.copy(alpha = 0.20f)),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.Security,
                                                    contentDescription = null,
                                                    tint = p.accent,
                                                    modifier = Modifier.size(19.dp),
                                                )
                                            }
                                            if (shellReady) {
                                                Icon(
                                                    imageVector = Icons.Rounded.CheckCircle,
                                                    contentDescription = "Ready",
                                                    tint = p.accent,
                                                    modifier = Modifier.size(20.dp),
                                                )
                                            }
                                        }
                                        Spacer(Modifier.height(14.dp))
                                        Text(
                                            text = "Shell",
                                            style = ClearType.Title,
                                            color = p.ink,
                                            maxLines = 1,
                                        )
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            text = if (shellReady) shellStatus.label else "Tap to authorize",
                                            style = ClearType.Caption,
                                            color = p.inkSoft,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }

                                    // Lavender Card — 10ms Fast UI Engine
                                    ArtefactDeskCard(
                                        tone = DeskTone.Lavender,
                                        modifier = Modifier.weight(1f),
                                        onClick = {
                                            feel(Feel.Tap)
                                            if (!a11yConnected && !enablingA11y) {
                                                if (shellReady) {
                                                    enablingA11y = true
                                                    scope.launch {
                                                        val ok = BridgeAccessibilityService.ensureEnabledViaShizuku()
                                                        a11yConnected = ok || BridgeAccessibilityService.isConnected
                                                        enablingA11y = false
                                                        if (!a11yConnected) openAccessibilitySettings(context)
                                                    }
                                                } else {
                                                    openAccessibilitySettings(context)
                                                }
                                            } else {
                                                a11yConnected = BridgeAccessibilityService.isConnected
                                            }
                                        },
                                    ) { p ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(36.dp)
                                                    .clip(Squircle(12.dp))
                                                    .background(p.accent.copy(alpha = 0.20f)),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.AccessibilityNew,
                                                    contentDescription = null,
                                                    tint = p.accent,
                                                    modifier = Modifier.size(19.dp),
                                                )
                                            }
                                            if (a11yConnected) {
                                                Icon(
                                                    imageVector = Icons.Rounded.CheckCircle,
                                                    contentDescription = "Connected",
                                                    tint = p.accent,
                                                    modifier = Modifier.size(20.dp),
                                                )
                                            }
                                        }
                                        Spacer(Modifier.height(14.dp))
                                        Text(
                                            text = "Fast UI",
                                            style = ClearType.Title,
                                            color = p.ink,
                                            maxLines = 1,
                                        )
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            text = when {
                                                a11yConnected -> "10ms in-process"
                                                enablingA11y -> "Enabling..."
                                                else -> "Tap to enable"
                                            },
                                            style = ClearType.Caption,
                                            color = p.inkSoft,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }

                            // 3. Bento Row 2: Live Calls (Butter) + MCP Tools (Orchid)
                            item(key = "bento_metrics") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .riseIn(delayMs = 80),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    // Butter Card — Requests Counter
                                    ArtefactDeskCard(
                                        tone = DeskTone.Butter,
                                        modifier = Modifier.weight(1f),
                                        onClick = {
                                            feel(Feel.Tick)
                                            activeShelf = BridgeShelf.LOGS
                                        },
                                    ) { p ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Bolt,
                                                contentDescription = null,
                                                tint = p.accent,
                                                modifier = Modifier.size(20.dp),
                                            )
                                            Icon(
                                                imageVector = Icons.Rounded.ArrowForward,
                                                contentDescription = null,
                                                tint = p.inkSoft,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                        Spacer(Modifier.height(10.dp))
                                        Text(
                                            text = "${state.totalRequests}",
                                            style = ClearType.Headline.copy(
                                                fontSize = 32.sp,
                                                lineHeight = 36.sp,
                                                fontFeatureSettings = "tnum, zero",
                                            ),
                                            color = p.ink,
                                        )
                                        Text(
                                            text = "MCP calls",
                                            style = ClearType.Caption,
                                            color = p.inkSoft,
                                        )
                                    }

                                    // Orchid Card — Exposed Tools
                                    ArtefactDeskCard(
                                        tone = DeskTone.Orchid,
                                        modifier = Modifier.weight(1f),
                                        onClick = {
                                            feel(Feel.Tick)
                                            activeShelf = BridgeShelf.TOOLS
                                        },
                                    ) { p ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Build,
                                                contentDescription = null,
                                                tint = p.accent,
                                                modifier = Modifier.size(19.dp),
                                            )
                                            Icon(
                                                imageVector = Icons.Rounded.ArrowForward,
                                                contentDescription = null,
                                                tint = p.inkSoft,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        }
                                        Spacer(Modifier.height(10.dp))
                                        Text(
                                            text = "$TotalToolCount",
                                            style = ClearType.Headline.copy(
                                                fontSize = 32.sp,
                                                lineHeight = 36.sp,
                                                fontFeatureSettings = "tnum, zero",
                                            ),
                                            color = p.ink,
                                        )
                                        Text(
                                            text = "Device tools",
                                            style = ClearType.Caption,
                                            color = p.inkSoft,
                                        )
                                    }
                                }
                            }

                            // 4. Recent Activity Card (Paper Tone)
                            item(key = "recent_activity") {
                                ArtefactDeskCard(
                                    tone = DeskTone.Paper,
                                    modifier = Modifier.riseIn(delayMs = 115),
                                    onClick = if (state.logs.isNotEmpty()) {
                                        {
                                            feel(Feel.Tick)
                                            activeShelf = BridgeShelf.LOGS
                                        }
                                    } else {
                                        null
                                    },
                                ) { p ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Terminal,
                                                contentDescription = null,
                                                tint = p.accent,
                                                modifier = Modifier.size(18.dp),
                                            )
                                            Text(
                                                text = "Recent Activity",
                                                style = ClearType.Title,
                                                color = p.ink,
                                            )
                                        }
                                        if (state.logs.isNotEmpty()) {
                                            Text(
                                                text = "View all",
                                                style = ClearType.Label.copy(fontWeight = FontWeight.SemiBold),
                                                color = Candy.Sky,
                                            )
                                        }
                                    }

                                    Spacer(Modifier.height(10.dp))

                                    if (state.logs.isEmpty()) {
                                        Text(
                                            text = "Start the bridge from the floating dock below to stream live MCP requests and tunnel logs.",
                                            style = ClearType.Body,
                                            color = p.inkSoft,
                                        )
                                    } else {
                                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            state.logs.take(3).forEach { entry ->
                                                LogRow(entry)
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        BridgeShelf.TOOLS -> {
                            ToolGroups.forEachIndexed { idx, group ->
                                item(key = "group_${group.title}") {
                                    ArtefactDeskCard(
                                        tone = group.tone,
                                        modifier = Modifier.riseIn(delayMs = idx * 40),
                                    ) { p ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = group.title,
                                                style = ClearType.Title,
                                                color = p.ink,
                                            )
                                            ToneBadge(
                                                text = "${group.tools.size}",
                                                accent = p.accent,
                                            )
                                        }
                                        Spacer(Modifier.height(12.dp))
                                        val innerShape = Squircle(concentricRadius(28.dp, 18.dp))
                                        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                                            group.tools.chunked(2).forEach { pair ->
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                ) {
                                                    pair.forEach { tool ->
                                                        val hits = state.toolHits[tool] ?: 0
                                                        Row(
                                                            modifier = Modifier
                                                                .weight(1f)
                                                                .clip(innerShape)
                                                                .background(p.ink.copy(alpha = if (c.dark) 0.10f else 0.06f))
                                                                .padding(horizontal = 11.dp, vertical = 10.dp),
                                                            horizontalArrangement = Arrangement.SpaceBetween,
                                                            verticalAlignment = Alignment.CenterVertically,
                                                        ) {
                                                            Text(
                                                                text = middleTruncate(tool, 16),
                                                                style = ClearType.Caption.copy(
                                                                    fontFamily = ExpressiveMonoFontFamily,
                                                                    fontFeatureSettings = "tnum, zero",
                                                                ),
                                                                color = p.ink,
                                                                maxLines = 1,
                                                                softWrap = false,
                                                            )
                                                            if (hits > 0) {
                                                                Text(
                                                                    text = "$hits",
                                                                    style = ClearType.Caption.copy(
                                                                        fontWeight = FontWeight.Bold,
                                                                        fontFeatureSettings = "tnum, zero",
                                                                    ),
                                                                    color = p.accent,
                                                                    maxLines = 1,
                                                                    softWrap = false,
                                                                )
                                                            }
                                                        }
                                                    }
                                                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        BridgeShelf.LOGS -> {
                            item(key = "logs_toolbar") {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "LIVE TELEMETRY (${state.logs.size})",
                                        style = ClearType.Eyebrow,
                                        color = c.inkSoft,
                                    )
                                    if (state.logs.isNotEmpty()) {
                                        Box(
                                            modifier = Modifier
                                                .size(44.dp)
                                                .clip(CircleShape)
                                                .clickable(
                                                    role = Role.Button,
                                                    onClick = {
                                                        feel(Feel.Tick)
                                                        BridgeState.clearLogs()
                                                    },
                                                ),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.DeleteSweep,
                                                contentDescription = "Clear logs",
                                                tint = c.inkSoft,
                                                modifier = Modifier.size(20.dp),
                                            )
                                        }
                                    }
                                }
                            }

                            if (state.logs.isEmpty()) {
                                item(key = "logs_empty") {
                                    ArtefactDeskCard(tone = DeskTone.Paper) { p ->
                                        Text(
                                            text = "No telemetry yet. Tap Start Bridge below to begin streaming requests.",
                                            style = ClearType.Body,
                                            color = p.inkSoft,
                                        )
                                    }
                                }
                            } else {
                                items(state.logs.take(80)) { entry ->
                                    LogRow(entry)
                                }
                            }
                        }
                    }
                }
            }
        },
        chrome = {
            // Eased 5-stop top scroll-edge fade over status bar
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(92.dp)
                    .background(
                        Brush.verticalGradient(
                            0.00f to c.desk.copy(alpha = 0.85f),
                            0.28f to c.desk.copy(alpha = 0.58f),
                            0.56f to c.desk.copy(alpha = 0.26f),
                            0.82f to c.desk.copy(alpha = 0.06f),
                            1.00f to Color.Transparent,
                        ),
                    ),
            )

            // Floating Top-Right Refractive Glass Action Circles (Artefact Desk Style)
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlassCircle(
                    icon = Icons.Rounded.Refresh,
                    contentDescription = "Refresh status",
                    onClick = {
                        ShellEngine.refreshStatus()
                        a11yConnected = BridgeAccessibilityService.isConnected
                    },
                )
                GlassCircle(
                    icon = Icons.Rounded.Settings,
                    contentDescription = "Settings",
                    onClick = { showSettings = !showSettings },
                )
            }

            // Floating Bottom Refractive Glass Dock (refracts the jewel bento cards scrolling beneath!)
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
            ) {
                Row(
                    modifier = Modifier
                        .artefactGlass(
                            shape = Capsule,
                            wash = c.capsule,
                            blur = 14.dp,
                            lensHeight = 16.dp,
                            lensAmount = 24.dp,
                        )
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val primaryTint = if (state.running) Candy.Tomato else Candy.Sky
                    val ctaInteraction = remember { MutableInteractionSource() }
                    val ctaPressed by ctaInteraction.collectIsPressedAsState()
                    val ctaScale by animateFloatAsState(
                        targetValue = if (ctaPressed) 0.94f else 1f,
                        animationSpec = GlassMotion.shape(),
                        label = "dockCtaScale",
                    )

                    Row(
                        modifier = Modifier
                            .height(46.dp)
                            .graphicsLayer {
                                scaleX = ctaScale
                                scaleY = ctaScale
                            }
                            .clip(Capsule)
                            .background(primaryTint)
                            .clickable(
                                interactionSource = ctaInteraction,
                                indication = null,
                                role = Role.Button,
                                onClick = {
                                    feel(if (state.running) Feel.ToggleOff else Feel.ToggleOn)
                                    if (state.running) {
                                        BridgeForegroundService.stop(context)
                                    } else {
                                        BridgeForegroundService.start(context)
                                    }
                                },
                            )
                            .padding(horizontal = 22.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = if (state.running) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = when {
                                state.starting -> "Starting..."
                                state.running -> "Stop Bridge"
                                else -> "Start Bridge"
                            },
                            style = ClearType.BodyStrong,
                            color = Color.White,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }

                    DockGlyphButton(
                        icon = if (copiedRecently) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                        contentDescription = "Copy MCP URL",
                        tint = if (copiedRecently) Candy.Mint else c.ink,
                        onClick = {
                            val url = state.publicUrl ?: state.localUrl
                            copyToClipboard(context, "Box Bridge MCP URL", url)
                            copiedRecently = true
                        },
                    )
                }
            }

            // Animated Frosted Liquid Glass Settings Sheet
            AnimatedVisibility(
                visible = showSettings,
                enter = fadeIn(Fluid.fade()) + slideInVertically(Fluid.rise()) { it / 12 },
                exit = fadeOut(Fluid.fade()) + slideOutVertically(Fluid.sheetLeave()) { it / 12 },
            ) {
                SettingsOverlay(
                    context = context,
                    onClose = { showSettings = false },
                )
            }
        },
    )
}

@Composable
private fun ArtefactDeskCard(
    tone: DeskTone,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.(DeskPalette) -> Unit,
) {
    val palette = deskPalette(tone)
    val shape = Squircle(28.dp)
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && onClick != null) 0.965f else 1f,
        animationSpec = GlassMotion.shape(),
        label = "deskCardScale",
    )

    Column(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(Brush.verticalGradient(listOf(palette.top, palette.bottom)))
            .border(1.dp, palette.rim, shape)
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = interaction,
                        indication = null,
                        role = Role.Button,
                        onClick = onClick,
                    )
                } else {
                    Modifier
                },
            )
            .padding(18.dp),
    ) {
        content(palette)
    }
}

@Composable
private fun ToneBadge(text: String, accent: Color) {
    Row(
        modifier = Modifier
            .clip(Capsule)
            .background(accent.copy(alpha = 0.18f))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            style = ClearType.Caption.copy(
                fontWeight = FontWeight.SemiBold,
                fontFeatureSettings = "tnum, zero",
            ),
            color = accent,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun DockGlyphButton(
    icon: ImageVector,
    contentDescription: String,
    tint: Color,
    onClick: () -> Unit,
) {
    val feel = rememberFeel()
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.90f else 1f,
        animationSpec = GlassMotion.shape(),
        label = "dockGlyphScale",
    )
    Box(
        modifier = Modifier
            .size(46.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = {
                    feel(Feel.Tap)
                    onClick()
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun LogRow(entry: BridgeLogEntry) {
    val c = clear
    val shape = Squircle(14.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (entry.isError) Candy.Tomato.copy(alpha = 0.14f) else c.ink.copy(alpha = if (c.dark) 0.06f else 0.05f))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = entry.timestamp,
            style = ClearType.Caption.copy(fontFamily = ExpressiveMonoFontFamily, fontFeatureSettings = "tnum, zero"),
            color = c.inkSoft,
            maxLines = 1,
        )
        Text(
            text = "[${entry.tag}]",
            style = ClearType.Caption.copy(fontFamily = ExpressiveMonoFontFamily, fontFeatureSettings = "tnum, zero"),
            color = if (entry.isError) Candy.Tomato else Candy.Sky,
            maxLines = 1,
        )
        Text(
            text = entry.message,
            style = ClearType.Caption.copy(fontFamily = ExpressiveMonoFontFamily, fontFeatureSettings = "tnum, zero"),
            color = c.ink,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun SettingsOverlay(
    context: Context,
    onClose: () -> Unit,
) {
    val c = clear
    val feel = rememberFeel()
    var mode by remember { mutableStateOf(BridgePrefs.getTunnelMode(context)) }
    var token by remember { mutableStateOf(BridgePrefs.getCloudflareToken(context)) }
    var customUrl by remember { mutableStateOf(BridgePrefs.getCustomPublicUrl(context)) }
    var bearer by remember { mutableStateOf(BridgePrefs.getBearerSecret(context)) }
    val settingsUpdateState by BridgeUpdater.state.collectAsState()
    val settingsScope = rememberCoroutineScope()

    val sheetShape = Squircle(30.dp)
    val fieldShape = Squircle(concentricRadius(30.dp, 16.dp))

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClose,
            )
            .imePadding()
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 16.dp)
                .artefactGlass(
                    shape = sheetShape,
                    wash = c.frost,
                    blur = 18.dp,
                    lensHeight = 14.dp,
                    lensAmount = 22.dp,
                    styleOverride = ArtefactGlassStyle.Frosted,
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Bridge Settings", style = ClearType.Title, color = c.ink)
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onClose),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close",
                        tint = c.inkSoft,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            Text("TUNNEL MODE", style = ClearType.Eyebrow, color = c.inkSoft)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TunnelMode.entries.forEach { m ->
                    val pillLabel = when (m) {
                        TunnelMode.PINGGY -> "Pinggy"
                        TunnelMode.NAMED -> "CF Named"
                        TunnelMode.QUICK -> "CF Quick"
                    }
                    GlassChip(
                        label = pillLabel,
                        selected = mode == m,
                        onClick = {
                            mode = m
                            BridgePrefs.setTunnelMode(context, m)
                        },
                    )
                }
            }

            if (mode == TunnelMode.NAMED) {
                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it },
                    label = { Text("Cloudflare Tunnel Token (eyJ...)") },
                    singleLine = true,
                    shape = fieldShape,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = c.ink,
                        unfocusedTextColor = c.ink,
                        focusedBorderColor = Candy.Sky,
                        unfocusedBorderColor = c.line,
                    ),
                )
                OutlinedTextField(
                    value = customUrl,
                    onValueChange = { customUrl = it },
                    label = { Text("Permanent URL (https://bridge.yourdomain.com)") },
                    singleLine = true,
                    shape = fieldShape,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = c.ink,
                        unfocusedTextColor = c.ink,
                        focusedBorderColor = Candy.Sky,
                        unfocusedBorderColor = c.line,
                    ),
                )
            }

            OutlinedTextField(
                value = bearer,
                onValueChange = { bearer = it },
                label = { Text("Optional Bearer Secret (blank = open)") },
                singleLine = true,
                shape = fieldShape,
                modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = c.ink,
                    unfocusedTextColor = c.ink,
                    focusedBorderColor = Candy.Sky,
                    unfocusedBorderColor = c.line,
                ),
            )

            HorizontalDivider(thickness = 0.75.dp, color = c.line)

            Text("LIQUID GLASS", style = ClearType.Eyebrow, color = c.inkSoft)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    ArtefactGlassStyle.Crystal to "Crystal",
                    ArtefactGlassStyle.Frosted to "Frosted",
                    ArtefactGlassStyle.Lite to "Lite",
                ).forEach { (style, label) ->
                    GlassChip(
                        label = label,
                        selected = GlassSettings.style == style,
                        onClick = { GlassSettings.update(context, style) },
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    Wallpaper.Aurora to "Aurora",
                    Wallpaper.Liquid to "Liquid",
                    Wallpaper.Minimal to "Minimal",
                ).forEach { (wp, label) ->
                    GlassChip(
                        label = label,
                        selected = GlassSettings.wallpaper == wp,
                        onClick = { GlassSettings.updateWallpaper(context, wp) },
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Reduce Transparency", style = ClearType.BodyStrong, color = c.ink)
                    Text("Solid calm panels for maximum contrast", style = ClearType.Caption, color = c.inkSoft)
                }
                GlassToggle(
                    checked = ClearAppearance.clean,
                    onCheckedChange = { ClearAppearance.update(context, it) },
                )
            }

            HorizontalDivider(thickness = 0.75.dp, color = c.line)

            Text(
                text = "APP UPDATES (v${BuildConfig.VERSION_NAME} · b${BuildConfig.VERSION_CODE})",
                style = ClearType.Eyebrow,
                color = c.inkSoft,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (settingsUpdateState.available != null) {
                    GlassPill(
                        label = "Install v${settingsUpdateState.available!!.versionName}",
                        icon = Icons.Rounded.SystemUpdate,
                        tint = Candy.Mint,
                        enabled = !settingsUpdateState.installing,
                        onClick = {
                            feel(Feel.Confirm)
                            settingsScope.launch { BridgeUpdater.downloadAndInstall(context) }
                        },
                    )
                } else {
                    GlassChip(
                        label = if (settingsUpdateState.checking) "Checking..." else "Check Updates",
                        selected = false,
                        onClick = {
                            if (!settingsUpdateState.checking) {
                                settingsScope.launch { BridgeUpdater.checkForUpdates(context, silent = false) }
                            }
                        },
                    )
                }
                if (settingsUpdateState.statusText.isNotBlank()) {
                    Text(
                        text = settingsUpdateState.statusText,
                        style = ClearType.Caption,
                        color = if (settingsUpdateState.error != null) Candy.Tomato else c.inkSoft,
                        maxLines = 2,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                GlassPill(
                    label = "Save & Close",
                    tint = Candy.Sky,
                    onClick = {
                        feel(Feel.Confirm)
                        BridgePrefs.setCloudflareToken(context, token)
                        BridgePrefs.setCustomPublicUrl(context, customUrl)
                        BridgePrefs.setBearerSecret(context, bearer)
                        onClose()
                    },
                )
            }
        }
    }
}

private fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(context, "Copied: $text", Toast.LENGTH_SHORT).show()
}

private fun openShizukuOrDevOptions(context: Context) {
    val shizukuIntent = context.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
    if (shizukuIntent != null) {
        shizukuIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(shizukuIntent)
    } else {
        val devIntent = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(devIntent) }
    }
}

private fun openAccessibilitySettings(context: Context) {
    val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
}
