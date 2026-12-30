package com.box.bridge.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Terminal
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.box.bridge.BuildConfig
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
import com.box.bridge.ui.glass.GlassCircle
import com.box.bridge.ui.glass.GlassPill
import com.box.bridge.ui.glass.GlassSettings
import com.box.bridge.ui.glass.GlassStage
import com.box.bridge.ui.glass.Squircle
import com.box.bridge.ui.glass.Wallpaper
import com.box.bridge.ui.glass.artefactGlass
import com.box.bridge.ui.glass.concentricRadius
import com.box.bridge.ui.glass.middleTruncate
import com.box.bridge.ui.glass.rememberFeel
import com.box.bridge.ui.glass.riseIn
import com.box.bridge.ui.theme.Candy
import com.box.bridge.ui.theme.ClearType
import com.box.bridge.ui.theme.ExpressiveMonoFontFamily
import com.box.bridge.ui.theme.clear
import com.box.bridge.update.BridgeUpdater
import kotlinx.coroutines.launch

@Composable
fun BridgeAppScreen() {
    val context = LocalContext.current
    val state by BridgeState.state.collectAsState()
    val shellStatus by ShellEngine.status.collectAsState()
    val updateState by BridgeUpdater.state.collectAsState()
    val scope = rememberCoroutineScope()
    val feel = rememberFeel()
    var showSettings by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        BridgeUpdater.checkForUpdates(context, silent = true)
    }

    val c = clear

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
                        bottom = 120.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    val availableUpdate = updateState.available
                    if (availableUpdate != null) {
                        item(key = "update_card") {
                            StudioCard(
                                modifier = Modifier.riseIn(delayMs = 0),
                            ) {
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
                                    Spacer(Modifier.height(10.dp))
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

                    item(key = "endpoint_card") {
                        StudioCard(
                            modifier = Modifier.riseIn(delayMs = 0),
                        ) {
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
                                    active = state.running && state.publicUrl != null,
                                    color = if (state.running) Candy.Mint else c.inkSoft,
                                )
                            }
                            Spacer(Modifier.height(10.dp))
                            val displayUrl = state.publicUrl ?: state.localUrl
                            Text(
                                text = displayUrl,
                                style = ClearType.Caption.copy(fontFamily = ExpressiveMonoFontFamily, fontFeatureSettings = "tnum, zero"),
                                color = if (state.publicUrl != null) c.ink else c.inkSoft,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                GlassPill(
                                    label = "Copy MCP URL",
                                    icon = Icons.Rounded.ContentCopy,
                                    tint = if (state.publicUrl != null) Candy.Sky else Color.Unspecified,
                                    enabled = state.publicUrl != null,
                                    onClick = {
                                        val url = state.publicUrl ?: return@GlassPill
                                        copyToClipboard(context, "Box Bridge MCP URL", url)
                                    },
                                )
                                Text(
                                    text = "${state.totalRequests} calls",
                                    style = ClearType.Caption.copy(fontFeatureSettings = "tnum, zero"),
                                    color = c.inkSoft,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }

                    item(key = "shell_card") {
                        val ready = shellStatus == ShellStatus.SHIZUKU_READY || shellStatus == ShellStatus.ROOT_READY
                        StudioCard(
                            modifier = Modifier.riseIn(delayMs = 45),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "PRIVILEGED SHELL",
                                        style = ClearType.Eyebrow,
                                        color = c.inkSoft,
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = shellStatus.label,
                                        style = ClearType.Title,
                                        color = c.ink,
                                    )
                                }
                                Icon(
                                    imageVector = if (ready) Icons.Rounded.CheckCircle else Icons.Rounded.Security,
                                    contentDescription = null,
                                    tint = if (ready) Candy.Mint else Candy.Tangerine,
                                    modifier = Modifier.size(26.dp),
                                )
                            }
                            if (!ready) {
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    text = "Authorize Shizuku once so Gemini can silently install APKs, launch Box, and read logcat with zero laptop.",
                                    style = ClearType.Caption,
                                    color = c.inkSoft,
                                )
                                Spacer(Modifier.height(12.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    GlassPill(
                                        label = if (shellStatus == ShellStatus.NEEDS_PERMISSION) "Allow Shizuku" else "Open Shizuku",
                                        tint = Candy.Sky,
                                        onClick = {
                                            if (shellStatus == ShellStatus.NEEDS_PERMISSION) {
                                                ShellEngine.requestShizukuPermission()
                                            } else {
                                                openShizukuOrDevOptions(context)
                                            }
                                        },
                                    )
                                    GlassPill(
                                        label = "Refresh",
                                        icon = Icons.Rounded.Refresh,
                                        onClick = { ShellEngine.refreshStatus() },
                                    )
                                }
                            }
                        }
                    }

                    item(key = "tools_card") {
                        StudioCard(
                            modifier = Modifier.riseIn(delayMs = 90),
                        ) {
                            val toolNames = listOf(
                                "bridge_doctor",
                                "run_sequence",
                                "ui_elements",
                                "tap_element",
                                "wait_for_ui",
                                "screenshot",
                                "device_full_telemetry",
                                "get_crashes",
                                "run_perf_trace",
                                "gguf_info",
                                "file_list",
                                "file_read",
                                "install_apk_from_url",
                                "launch_app",
                                "force_stop_app",
                                "read_logcat",
                                "clear_logcat",
                                "ui_dump",
                                "input_action",
                                "device_info",
                                "run_shell",
                            )
                            Text(
                                text = "EXPOSED MCP TOOLS (${toolNames.size})",
                                style = ClearType.Eyebrow,
                                color = c.inkSoft,
                            )
                            Spacer(Modifier.height(10.dp))
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                toolNames.chunked(2).forEach { pair ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        pair.forEach { tool ->
                                            val hits = state.toolHits[tool] ?: 0
                                            val innerShape = Squircle(concentricRadius(24.dp, 16.dp))
                                            Row(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .clip(innerShape)
                                                    .background(c.ink.copy(alpha = 0.05f))
                                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text(
                                                    text = middleTruncate(tool, 16),
                                                    style = ClearType.Caption.copy(fontFeatureSettings = "tnum, zero"),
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

                    item(key = "logs_header") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp),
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
                                    text = "LIVE TELEMETRY",
                                    style = ClearType.Eyebrow,
                                    color = c.inkSoft,
                                )
                            }
                            if (state.logs.isNotEmpty()) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteSweep,
                                    contentDescription = "Clear logs",
                                    tint = c.inkSoft,
                                    modifier = Modifier
                                        .size(20.dp)
                                        .clickable {
                                            feel(Feel.Tick)
                                            BridgeState.clearLogs()
                                        },
                                )
                            }
                        }
                    }

                    if (state.logs.isEmpty()) {
                        item(key = "logs_empty") {
                            StudioCard {
                                Text(
                                    text = "Tap Start Bridge below to launch the MCP server and instant HTTPS tunnel.",
                                    style = ClearType.Caption,
                                    color = c.inkSoft,
                                )
                            }
                        }
                    } else {
                        items(state.logs.take(40)) { entry ->
                            LogRow(entry)
                        }
                    }
                }
            }
        },
        chrome = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(104.dp)
                    .background(
                        Brush.verticalGradient(
                            0.0f to c.desk.copy(alpha = 0.88f),
                            0.55f to c.desk.copy(alpha = 0.42f),
                            1.0f to Color.Transparent,
                        )
                    ),
            )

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
                            .background(if (state.running) Candy.Mint else c.inkSoft),
                    )
                    Text(
                        text = "Box Bridge",
                        style = ClearType.BodyStrong,
                        color = c.ink,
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
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val primaryTint = if (state.running) Candy.Tomato else Candy.Sky
                    Row(
                        modifier = Modifier
                            .clip(Capsule)
                            .background(primaryTint)
                            .clickable {
                                feel(if (state.running) Feel.ToggleOff else Feel.ToggleOn)
                                if (state.running) {
                                    BridgeForegroundService.stop(context)
                                } else {
                                    BridgeForegroundService.start(context)
                                }
                            }
                            .padding(horizontal = 20.dp, vertical = 12.dp),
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

                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .clickable {
                                feel(Feel.Tap)
                                val url = state.publicUrl ?: state.localUrl
                                copyToClipboard(context, "Box Bridge MCP URL", url)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = "Copy MCP URL",
                            tint = c.ink,
                            modifier = Modifier.size(20.dp),
                        )
                    }

                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .clickable {
                                feel(Feel.Tap)
                                ShellEngine.requestShizukuPermission()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Security,
                            contentDescription = "Authorize Shizuku",
                            tint = c.ink,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }

            if (showSettings) {
                SettingsOverlay(
                    context = context,
                    onClose = { showSettings = false },
                )
            }
        },
    )
}

@Composable
private fun StudioCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val c = clear
    val shape = Squircle(24.dp)
    val bg = if (c.dark) {
        Brush.verticalGradient(listOf(Color(0xFF171B23), Color(0xFF11141B)))
    } else {
        Brush.verticalGradient(listOf(Color(0xEBFFFFFF), Color(0xE0F3F5F8)))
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
            .background(if (entry.isError) Candy.Tomato.copy(alpha = 0.12f) else c.ink.copy(alpha = 0.04f))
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

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.56f))
            .clickable { onClose() },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .clip(Squircle(28.dp))
                .background(if (c.dark) Color(0xF0141820) else Color(0xF0F8FAFC))
                .border(0.75.dp, c.rim, Squircle(28.dp))
                .clickable(enabled = false) {}
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Bridge Settings", style = ClearType.Headline, color = c.ink)

            Text("TUNNEL MODE", style = ClearType.Eyebrow, color = c.inkSoft)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TunnelMode.entries.forEach { m ->
                    val selected = mode == m
                    val pillLabel = when (m) {
                        TunnelMode.PINGGY -> "Pinggy"
                        TunnelMode.NAMED -> "CF Named"
                        TunnelMode.QUICK -> "CF Quick"
                    }
                    GlassPill(
                        label = pillLabel,
                        tint = if (selected) Candy.Sky else Color.Unspecified,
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
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = c.ink,
                        unfocusedTextColor = c.ink,
                    ),
                )
                OutlinedTextField(
                    value = customUrl,
                    onValueChange = { customUrl = it },
                    label = { Text("Permanent URL (https://bridge.yourdomain.com)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = c.ink,
                        unfocusedTextColor = c.ink,
                    ),
                )
            }

            OutlinedTextField(
                value = bearer,
                onValueChange = { bearer = it },
                label = { Text("Optional Bearer Secret (blank = open)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = c.ink,
                    unfocusedTextColor = c.ink,
                ),
            )

            Text("ARTEFACT GLASS", style = ClearType.Eyebrow, color = c.inkSoft)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    ArtefactGlassStyle.Crystal to "Crystal",
                    ArtefactGlassStyle.Frosted to "Frosted",
                    ArtefactGlassStyle.Lite to "Lite",
                ).forEach { (style, label) ->
                    GlassPill(
                        label = label,
                        tint = if (GlassSettings.style == style) Candy.Sky else Color.Unspecified,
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
                    GlassPill(
                        label = label,
                        tint = if (GlassSettings.wallpaper == wp) Candy.Grape else Color.Unspecified,
                        onClick = { GlassSettings.updateWallpaper(context, wp) },
                    )
                }
            }

            val settingsUpdateState by BridgeUpdater.state.collectAsState()
            val settingsScope = rememberCoroutineScope()
            Text(
                text = "APP UPDATES (v${BuildConfig.VERSION_NAME} b${BuildConfig.VERSION_CODE})",
                style = ClearType.Eyebrow,
                color = c.inkSoft,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlassPill(
                    label = when {
                        settingsUpdateState.checking -> "Checking..."
                        settingsUpdateState.available != null -> "Install v${settingsUpdateState.available!!.versionName}"
                        else -> "Check Updates"
                    },
                    icon = Icons.Rounded.SystemUpdate,
                    tint = if (settingsUpdateState.available != null) Candy.Mint else Color.Unspecified,
                    enabled = !settingsUpdateState.checking && !settingsUpdateState.installing,
                    onClick = {
                        feel(Feel.Tap)
                        settingsScope.launch {
                            if (settingsUpdateState.available != null) {
                                BridgeUpdater.downloadAndInstall(context)
                            } else {
                                BridgeUpdater.checkForUpdates(context, silent = false)
                            }
                        }
                    },
                )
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

            Spacer(Modifier.height(4.dp))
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
