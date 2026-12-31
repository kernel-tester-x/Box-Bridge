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
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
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

private enum class BridgeTab(val label: String) {
    OVERVIEW("Overview"),
    TOOLS("Tools"),
    LOGS("Telemetry"),
}

private data class ToolCategory(
    val title: String,
    val tools: List<String>,
)

private val ToolCategories = listOf(
    ToolCategory(
        title = "UI & VISION",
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
    ToolCategory(
        title = "DEVICE & TELEMETRY",
        tools = listOf(
            "bridge_doctor",
            "device_full_telemetry",
            "device_info",
            "run_perf_trace",
            "get_crashes",
            "gguf_info",
        ),
    ),
    ToolCategory(
        title = "APPS, FILES & SHELL",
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

private val TotalToolCount = ToolCategories.sumOf { it.tools.size }

@Composable
fun BridgeAppScreen() {
    val context = LocalContext.current
    val state by BridgeState.state.collectAsState()
    val shellStatus by ShellEngine.status.collectAsState()
    val updateState by BridgeUpdater.state.collectAsState()
    val scope = rememberCoroutineScope()
    val feel = rememberFeel()

    var activeTab by remember { mutableStateOf(BridgeTab.OVERVIEW) }
    var showSettings by remember { mutableStateOf(false) }
    var copiedRecently by remember { mutableStateOf(false) }
    var a11yConnected by remember { mutableStateOf(BridgeAccessibilityService.isConnected) }
    var enablingA11y by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        BridgeUpdater.checkForUpdates(context, silent = true)
    }

    // Lightweight status sync for the 10ms Accessibility Engine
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
                        top = 92.dp,
                        bottom = 124.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    // Segmented Tab Strip (high-contrast monochrome DeskChips)
                    item(key = "tab_strip") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            BridgeTab.entries.forEach { tab ->
                                val chipLabel = when (tab) {
                                    BridgeTab.OVERVIEW -> tab.label
                                    BridgeTab.TOOLS -> "${tab.label} ($TotalToolCount)"
                                    BridgeTab.LOGS -> if (state.logs.isEmpty()) tab.label else "${tab.label} (${state.logs.size})"
                                }
                                GlassChip(
                                    label = chipLabel,
                                    selected = activeTab == tab,
                                    onClick = { activeTab = tab },
                                )
                            }
                        }
                    }

                    when (activeTab) {
                        BridgeTab.OVERVIEW -> {
                            // 0. Smart Delta Update Banner (only when newer build exists)
                            val availableUpdate = updateState.available
                            if (availableUpdate != null) {
                                item(key = "update_card") {
                                    StudioCard(modifier = Modifier.riseIn(delayMs = 0)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = if (updateState.canUseDelta) "SMART DELTA PATCH" else "UPDATE AVAILABLE",
                                                style = ClearType.Eyebrow,
                                                color = Candy.Mint,
                                            )
                                            StatusDotPill(
                                                text = "v${availableUpdate.versionName} (b${availableUpdate.versionCode})",
                                                active = true,
                                                color = Candy.Mint,
                                            )
                                        }
                                        Spacer(Modifier.height(6.dp))
                                        Text(
                                            text = updateState.statusText.ifBlank { "Tap below to patch Box Bridge in-place." },
                                            style = ClearType.Caption,
                                            color = c.inkSoft,
                                        )
                                        if (updateState.installing) {
                                            Spacer(Modifier.height(10.dp))
                                            LinearProgressIndicator(
                                                progress = { updateState.progress.coerceIn(0f, 1f) },
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(6.dp)
                                                    .clip(Capsule),
                                                color = Candy.Mint,
                                                trackColor = c.ink.copy(alpha = 0.12f),
                                            )
                                        } else {
                                            Spacer(Modifier.height(12.dp))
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

                            // 1. Hero Endpoint & KPI Card
                            item(key = "hero_endpoint") {
                                val innerShape = Squircle(concentricRadius(24.dp, 16.dp))
                                val displayUrl = state.publicUrl ?: state.localUrl
                                val isLive = state.running && state.publicUrl != null

                                StudioCard(modifier = Modifier.riseIn(delayMs = 0)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = "MCP ENDPOINT",
                                            style = ClearType.Eyebrow,
                                            color = c.inkSoft,
                                        )
                                        StatusDotPill(
                                            text = if (state.running) state.tunnelStatus else "Offline",
                                            active = isLive,
                                            color = if (isLive) Candy.Mint else if (state.starting) Candy.Tangerine else c.inkSoft,
                                        )
                                    }

                                    Spacer(Modifier.height(12.dp))

                                    // Concentric Monospace Endpoint Box (tappable to copy)
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(innerShape)
                                            .background(c.ink.copy(alpha = if (c.dark) 0.06f else 0.045f))
                                            .border(0.75.dp, c.line, innerShape)
                                            .clickable(enabled = state.publicUrl != null) {
                                                val url = state.publicUrl ?: return@clickable
                                                feel(Feel.Confirm)
                                                copyToClipboard(context, "Box Bridge MCP URL", url)
                                                copiedRecently = true
                                            }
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
                                            color = if (isLive) c.ink else c.inkSoft,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Spacer(Modifier.width(10.dp))
                                        Icon(
                                            imageVector = if (copiedRecently) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                                            contentDescription = "Copy MCP URL",
                                            tint = if (copiedRecently) Candy.Mint else if (isLive) Candy.Sky else c.inkFaint,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }

                                    Spacer(Modifier.height(12.dp))

                                    // Concentric 3-Stat KPI Strip (tabular numerals)
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        KpiTile(
                                            label = "CALLS",
                                            value = "${state.totalRequests}",
                                            accent = if (state.totalRequests > 0) Candy.Sky else c.ink,
                                            modifier = Modifier.weight(1f),
                                        )
                                        KpiTile(
                                            label = "TOOLS",
                                            value = "$TotalToolCount",
                                            accent = c.ink,
                                            modifier = Modifier.weight(1f),
                                        )
                                        KpiTile(
                                            label = "TUNNEL",
                                            value = when (state.tunnelMode) {
                                                TunnelMode.PINGGY -> "Pinggy"
                                                TunnelMode.NAMED -> "CF Named"
                                                TunnelMode.QUICK -> "CF Quick"
                                            },
                                            accent = if (isLive) Candy.Mint else c.inkSoft,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                            }

                            // 2. System Readiness Card (Shizuku + 10ms Accessibility Engine)
                            item(key = "readiness_card") {
                                StudioCard(modifier = Modifier.riseIn(delayMs = 45)) {
                                    Text(
                                        text = "SYSTEM ENGINES",
                                        style = ClearType.Eyebrow,
                                        color = c.inkSoft,
                                    )
                                    Spacer(Modifier.height(12.dp))

                                    // Row 1: Privileged Shell
                                    ReadinessRow(
                                        icon = Icons.Rounded.Security,
                                        title = "Privileged Shell",
                                        subtitle = shellStatus.label,
                                        ready = shellReady,
                                        actionLabel = when {
                                            shellReady -> null
                                            shellStatus == ShellStatus.NEEDS_PERMISSION -> "Allow"
                                            else -> "Open"
                                        },
                                        onAction = {
                                            if (shellStatus == ShellStatus.NEEDS_PERMISSION) {
                                                ShellEngine.requestShizukuPermission()
                                            } else {
                                                openShizukuOrDevOptions(context)
                                            }
                                        },
                                    )

                                    HorizontalDivider(
                                        modifier = Modifier.padding(vertical = 12.dp),
                                        thickness = 0.75.dp,
                                        color = c.line,
                                    )

                                    // Row 2: 10ms Accessibility Fast UI Engine
                                    ReadinessRow(
                                        icon = Icons.Rounded.AccessibilityNew,
                                        title = "Fast UI Engine",
                                        subtitle = when {
                                            a11yConnected -> "Connected · 10ms in-process"
                                            enablingA11y -> "Enabling via Shizuku..."
                                            else -> "Standby · tap Enable for 10ms UI"
                                        },
                                        ready = a11yConnected,
                                        actionLabel = if (a11yConnected || enablingA11y) null else "Enable",
                                        onAction = {
                                            if (shellReady) {
                                                enablingA11y = true
                                                scope.launch {
                                                    val ok = BridgeAccessibilityService.ensureEnabledViaShizuku()
                                                    a11yConnected = ok || BridgeAccessibilityService.isConnected
                                                    enablingA11y = false
                                                    if (!a11yConnected) {
                                                        openAccessibilitySettings(context)
                                                    }
                                                }
                                            } else {
                                                openAccessibilitySettings(context)
                                            }
                                        },
                                    )
                                }
                            }

                            // 3. Recent Telemetry Preview
                            item(key = "recent_logs") {
                                StudioCard(modifier = Modifier.riseIn(delayMs = 90)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(
                                                imageVector = Icons.Rounded.Terminal,
                                                contentDescription = null,
                                                tint = c.inkSoft,
                                                modifier = Modifier.size(16.dp),
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text(
                                                text = "RECENT ACTIVITY",
                                                style = ClearType.Eyebrow,
                                                color = c.inkSoft,
                                            )
                                        }
                                        if (state.logs.isNotEmpty()) {
                                            Box(
                                                modifier = Modifier
                                                    .height(36.dp)
                                                    .clip(Capsule)
                                                    .clickable {
                                                        feel(Feel.Tick)
                                                        activeTab = BridgeTab.LOGS
                                                    }
                                                    .padding(horizontal = 10.dp),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Text(
                                                    text = "View all (${state.logs.size})",
                                                    style = ClearType.Caption.copy(fontWeight = FontWeight.SemiBold),
                                                    color = Candy.Sky,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                )
                                            }
                                        }
                                    }

                                    Spacer(Modifier.height(10.dp))

                                    if (state.logs.isEmpty()) {
                                        Text(
                                            text = "Tap Start Bridge below to launch the local MCP server and instant HTTPS tunnel.",
                                            style = ClearType.Caption,
                                            color = c.inkSoft,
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

                        BridgeTab.TOOLS -> {
                            ToolCategories.forEachIndexed { idx, category ->
                                item(key = "cat_${category.title}") {
                                    StudioCard(modifier = Modifier.riseIn(delayMs = idx * 35)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = category.title,
                                                style = ClearType.Eyebrow,
                                                color = c.inkSoft,
                                            )
                                            Text(
                                                text = "${category.tools.size}",
                                                style = ClearType.Caption.copy(fontFeatureSettings = "tnum, zero"),
                                                color = c.inkFaint,
                                            )
                                        }
                                        Spacer(Modifier.height(10.dp))
                                        val innerShape = Squircle(concentricRadius(24.dp, 16.dp))
                                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            category.tools.chunked(2).forEach { pair ->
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
                                                                .background(c.ink.copy(alpha = if (c.dark) 0.055f else 0.04f))
                                                                .padding(horizontal = 10.dp, vertical = 9.dp),
                                                            horizontalArrangement = Arrangement.SpaceBetween,
                                                            verticalAlignment = Alignment.CenterVertically,
                                                        ) {
                                                            Text(
                                                                text = middleTruncate(tool, 16),
                                                                style = ClearType.Caption.copy(
                                                                    fontFamily = ExpressiveMonoFontFamily,
                                                                    fontFeatureSettings = "tnum, zero",
                                                                ),
                                                                color = c.ink,
                                                                maxLines = 1,
                                                                softWrap = false,
                                                            )
                                                            if (hits > 0) {
                                                                Text(
                                                                    text = "$hits",
                                                                    style = ClearType.Caption.copy(
                                                                        fontWeight = FontWeight.SemiBold,
                                                                        fontFeatureSettings = "tnum, zero",
                                                                    ),
                                                                    color = Candy.Sky,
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

                        BridgeTab.LOGS -> {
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
                                item(key = "logs_empty_tab") {
                                    StudioCard {
                                        Text(
                                            text = "No telemetry events yet. Start the bridge to stream MCP requests and tunnel logs in real time.",
                                            style = ClearType.Caption,
                                            color = c.inkSoft,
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
            // Eased 5-stop scroll edge scrim over status bar (Apple HIG Scroll Edge Effect)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(104.dp)
                    .background(
                        Brush.verticalGradient(
                            0.00f to c.desk.copy(alpha = 0.88f),
                            0.28f to c.desk.copy(alpha = 0.64f),
                            0.56f to c.desk.copy(alpha = 0.30f),
                            0.82f to c.desk.copy(alpha = 0.08f),
                            1.00f to Color.Transparent,
                        ),
                    ),
            )

            // Floating Top Refractive Glass Chrome
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .artefactGlass(
                            shape = Capsule,
                            wash = c.glass,
                            blur = 10.dp,
                            lensHeight = 12.dp,
                            lensAmount = 18.dp,
                        )
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    state.running && state.publicUrl != null -> Candy.Mint
                                    state.starting -> Candy.Tangerine
                                    else -> c.inkFaint
                                },
                            ),
                    )
                    Text(
                        text = "Box Bridge",
                        style = ClearType.BodyStrong,
                        color = c.ink,
                        maxLines = 1,
                        softWrap = false,
                    )
                    Text(
                        text = "v${BuildConfig.VERSION_NAME}",
                        style = ClearType.Caption.copy(fontFeatureSettings = "tnum, zero"),
                        color = c.inkSoft,
                        maxLines = 1,
                        softWrap = false,
                    )
                }

                GlassCircle(
                    icon = Icons.Rounded.Settings,
                    contentDescription = "Settings",
                    onClick = { showSettings = !showSettings },
                )
            }

            // Floating Bottom Refractive Glass Dock (Apple HIG: 1 prominent tinted CTA + monochrome glyphs)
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
                            lensHeight = 14.dp,
                            lensAmount = 22.dp,
                        )
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Primary CTA inside dock (clean solid fill, spring press physics, never glass-on-glass)
                    val primaryTint = if (state.running) Candy.Tomato else Candy.Sky
                    val ctaInteraction = remember { MutableInteractionSource() }
                    val ctaPressed by ctaInteraction.collectIsPressedAsState()
                    val ctaScale by animateFloatAsState(
                        targetValue = if (ctaPressed) 0.95f else 1f,
                        animationSpec = GlassMotion.shape(),
                        label = "dockCtaScale",
                    )

                    Row(
                        modifier = Modifier
                            .height(44.dp)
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
                            .padding(horizontal = 20.dp),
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

                    // 44dp Copy Endpoint Glyph Button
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

                    // 44dp Refresh / Shizuku Status Button
                    DockGlyphButton(
                        icon = Icons.Rounded.Refresh,
                        contentDescription = "Refresh engine status",
                        tint = c.ink,
                        onClick = {
                            ShellEngine.refreshStatus()
                            a11yConnected = BridgeAccessibilityService.isConnected
                        },
                    )
                }
            }

            // Animated Refractive Glass Settings Sheet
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
            .size(44.dp)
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
private fun KpiTile(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val c = clear
    val innerShape = Squircle(concentricRadius(24.dp, 16.dp))
    Column(
        modifier = modifier
            .clip(innerShape)
            .background(c.ink.copy(alpha = if (c.dark) 0.05f else 0.04f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = label,
            style = ClearType.Caption,
            color = c.inkFaint,
            maxLines = 1,
            softWrap = false,
        )
        Text(
            text = value,
            style = ClearType.BodyStrong.copy(fontFeatureSettings = "tnum, zero"),
            color = accent,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ReadinessRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    ready: Boolean,
    actionLabel: String?,
    onAction: () -> Unit,
) {
    val c = clear
    val feel = rememberFeel()
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(Squircle(12.dp))
                .background((if (ready) Candy.Mint else Candy.Tangerine).copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (ready) Candy.Mint else Candy.Tangerine,
                modifier = Modifier.size(20.dp),
            )
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = ClearType.BodyStrong,
                color = c.ink,
                maxLines = 1,
                softWrap = false,
            )
            Text(
                text = subtitle,
                style = ClearType.Caption,
                color = c.inkSoft,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (actionLabel != null) {
            Box(
                modifier = Modifier
                    .height(36.dp)
                    .clip(Capsule)
                    .background(Candy.Sky.copy(alpha = 0.16f))
                    .clickable(
                        role = Role.Button,
                        onClick = {
                            feel(Feel.Tap)
                            onAction()
                        },
                    )
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = actionLabel,
                    style = ClearType.Caption.copy(fontWeight = FontWeight.SemiBold),
                    color = Candy.Sky,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        } else {
            Icon(
                imageVector = Icons.Rounded.CheckCircle,
                contentDescription = "Ready",
                tint = Candy.Mint,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
private fun StudioCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val c = clear
    val shape = Squircle(24.dp)
    val bg = if (c.clean) {
        Brush.verticalGradient(listOf(c.solidPanel, c.solidPanel))
    } else if (c.dark) {
        Brush.verticalGradient(listOf(Color(0xD8151D30), Color(0xCC0F1524)))
    } else {
        Brush.verticalGradient(listOf(Color(0xEBFFFFFF), Color(0xE0F3F6FB)))
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bg)
            .border(0.75.dp, c.rim, shape)
            .padding(16.dp),
    ) {
        content()
    }
}

@Composable
private fun StatusDotPill(text: String, active: Boolean, color: Color) {
    val c = clear
    Row(
        modifier = Modifier
            .clip(Capsule)
            .background(color.copy(alpha = if (active) 0.16f else 0.10f))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(color),
        )
        Text(
            text = text,
            style = ClearType.Caption,
            color = if (active) color else c.inkSoft,
            maxLines = 1,
            softWrap = false,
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
            .background(if (entry.isError) Candy.Tomato.copy(alpha = 0.12f) else c.ink.copy(alpha = if (c.dark) 0.05f else 0.04f))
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

    val sheetShape = Squircle(28.dp)
    val fieldShape = Squircle(concentricRadius(28.dp, 14.dp))

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.48f))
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
            // Header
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

            // Tunnel Mode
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

            // Liquid Glass Controls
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
                    Wallpaper.Minimal to "Minimal",
                    Wallpaper.Aurora to "Aurora",
                    Wallpaper.Liquid to "Liquid",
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

            // In-App Smart Delta Updates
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

            // Save & Close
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
