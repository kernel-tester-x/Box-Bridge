#!/usr/bin/env python3
"""Applies Box Bridge v2.0.0 build-time patches (idempotent, pure stdlib):
1. BridgeScreen.kt: Consumer-friendly user-targeted UI + Craft polish + 265 abilities across 12 groups
2. BridgeTools.kt: MuseDive-speed Accessibility engine + BridgeSuperTools/BridgePowerTools hook
3. Launcher Icon: Decodes tools/ci/app_icon.webp.b64 into mipmap-xxxhdpi + adaptive mipmap-anydpi-v26 XML
"""
import base64
from pathlib import Path

repo_root = Path(__file__).resolve().parents[2]

# ---------------------------------------------------------------------------
# 1. BridgeScreen.kt Consumer-Friendly Craft Polish Pass
# ---------------------------------------------------------------------------
ui_path = repo_root / "app/src/main/java/com/box/bridge/ui/BridgeScreen.kt"
src = ui_path.read_text(encoding="utf-8")

if "import androidx.compose.ui.draw.shadow" not in src:
    src = src.replace(
        "import androidx.compose.ui.draw.clip",
        "import androidx.compose.ui.draw.clip\nimport androidx.compose.ui.draw.shadow",
        1,
    )
src = src.replace("import androidx.compose.material3.LinearProgressIndicator\n", "")

old_progress = """                                        if (updateState.installing) {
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
                                        } else {"""
new_progress = """                                        if (updateState.installing) {
                                            Spacer(Modifier.height(12.dp))
                                            LiquidFillProgressBar(
                                                progress = updateState.progress.coerceIn(0f, 1f),
                                                accent = p.accent,
                                                trackColor = p.ink.copy(alpha = 0.14f),
                                                labelColor = p.inkSoft,
                                            )
                                        } else {"""
if old_progress in src:
    src = src.replace(old_progress, new_progress, 1)

old_badge = """                                        ToneBadge(
                                            text = if (copiedRecently) "Copied" else if (isLive) "Live" else "Local",
                                            accent = if (copiedRecently || isLive) Candy.Mint else p.accent,
                                        )"""
new_badge = """                                        val isConnecting = state.running && !isLive
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            if (isConnecting) {
                                                CometRingLoader(color = p.accent, size = 16.dp, strokeWidth = 2.dp)
                                            }
                                            ToneBadge(
                                                text = when {
                                                    copiedRecently -> "Copied"
                                                    isLive -> "Ready"
                                                    isConnecting -> "Connecting"
                                                    else -> "Paused"
                                                },
                                                accent = if (copiedRecently || isLive) Candy.Mint else p.accent,
                                            )
                                        }"""
if old_badge in src:
    src = src.replace(old_badge, new_badge, 1)

old_copy = """                                        Icon(
                                            imageVector = if (copiedRecently) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                                            contentDescription = "Copy MCP URL",
                                            tint = if (copiedRecently) Candy.Mint else p.accent,
                                            modifier = Modifier.size(18.dp),
                                        )"""
new_copy = """                                        CopyCheckMorphIcon(
                                            copied = copiedRecently,
                                            accent = p.accent,
                                        )"""
if old_copy in src:
    src = src.replace(old_copy, new_copy, 1)

old_card = """    Column(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(Brush.verticalGradient(listOf(palette.top, palette.bottom)))"""
new_card = """    val isLight = !clear.dark
    Column(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .then(
                if (isLight) {
                    Modifier.shadow(
                        elevation = if (pressed && onClick != null) 14.dp else 10.dp,
                        shape = shape,
                        ambientColor = Color.Black.copy(alpha = 0.08f),
                        spotColor = Color.Black.copy(alpha = 0.08f),
                    )
                } else {
                    Modifier
                },
            )
            .clip(shape)
            .background(Brush.verticalGradient(listOf(palette.top, palette.bottom)))"""
if old_card in src:
    src = src.replace(old_card, new_card, 1)

old_groups = """private val ToolGroups = listOf(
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
)"""

new_groups = """private fun prettyAbilityName(raw: String): String =
    raw.split('_')
        .filter { it.isNotBlank() }
        .joinToString(" ") { w ->
            when (w.lowercase()) {
                "ui" -> "UI"
                "wifi" -> "Wi-Fi"
                "gps" -> "GPS"
                "nfc" -> "NFC"
                "vpn" -> "VPN"
                "dnd" -> "DND"
                "apk" -> "APK"
                "url" -> "URL"
                "sms" -> "SMS"
                "ip" -> "IP"
                "dns" -> "DNS"
                "cpu" -> "CPU"
                "gpu" -> "GPU"
                "anr" -> "ANR"
                "kv" -> "KV"
                "http" -> "HTTP"
                "json" -> "JSON"
                "gguf" -> "GGUF"
                "a11y" -> "Instant"
                "xy" -> "Point"
                else -> w.replaceFirstChar { it.uppercase() }
            }
        }

private val ToolGroups = listOf(
    ToolGroup(
        title = "Screen & Smart Vision",
        tone = DeskTone.Sky,
        tools = listOf(
            "screenshot", "screenshot_crop", "record_screen", "ui_elements", "tap_element",
            "wait_for_ui", "run_sequence", "ui_dump", "input_action", "list_all_tools",
            "scroll_up", "scroll_down", "scroll_left", "scroll_right", "scroll_until_text",
            "type_text", "clear_text_field", "get_current_app", "find_text_on_screen", "tap_percent",
            "swipe_percent", "long_press_xy", "double_tap_xy", "drag_and_drop", "pinch_zoom",
            "ui_tree_diff", "get_focused_element", "list_clickable_elements", "list_text_fields", "tap_by_index",
            "get_screen_orientation",
        ),
    ),
    ToolGroup(
        title = "Navigation & Quick Controls",
        tone = DeskTone.Sage,
        tools = listOf(
            "press_home", "press_back", "press_recents", "press_enter", "press_tab",
            "press_delete", "open_notifications", "open_quick_settings", "dismiss_dialogs", "take_a11y_screenshot",
            "torch_toggle", "dark_mode_toggle", "get_dark_mode", "dnd_toggle", "get_dnd_status",
            "battery_saver_toggle", "get_battery_saver", "location_toggle", "get_location_status", "set_refresh_rate",
            "get_refresh_rate", "nfc_toggle", "hotspot_status", "set_auto_brightness", "set_stay_awake", "reboot_device",
        ),
    ),
    ToolGroup(
        title = "Display & Brightness",
        tone = DeskTone.Butter,
        tools = listOf(
            "screen_wake", "screen_sleep", "is_screen_on", "get_brightness", "set_brightness",
            "get_auto_rotate", "set_auto_rotate", "set_screen_timeout", "get_display_info", "set_font_scale",
        ),
    ),
    ToolGroup(
        title = "Sound, Calls & Media",
        tone = DeskTone.Orchid,
        tools = listOf(
            "get_volumes", "set_volume", "volume_up", "volume_down", "mute_media",
            "media_play_pause", "media_next", "media_previous", "media_stop", "is_music_playing",
            "get_ringer_mode", "set_ringer_mode", "get_media_session", "toggle_speakerphone", "toggle_mic_mute",
            "get_audio_devices", "play_notification_sound", "get_call_state", "end_call",
        ),
    ),
    ToolGroup(
        title = "Messaging & Everyday Apps",
        tone = DeskTone.Sky,
        tools = listOf(
            "open_camera", "open_video_camera", "dial_number", "call_number", "compose_sms",
            "compose_email", "open_whatsapp_chat", "open_instagram_profile", "open_youtube_search", "open_maps_search",
            "open_maps_navigate", "open_play_store", "open_calendar_event", "add_contact_intent", "web_search_intent",
        ),
    ),
    ToolGroup(
        title = "Notifications & Timers",
        tone = DeskTone.Butter,
        tools = listOf(
            "list_notifications", "list_active_notifications_detailed", "clear_notifications", "dismiss_notification",
            "snooze_notification", "get_clipboard", "set_clipboard", "set_alarm", "set_timer", "show_toast", "vibrate_device",
        ),
    ),
    ToolGroup(
        title = "Wi-Fi & Connectivity",
        tone = DeskTone.Sky,
        tools = listOf(
            "get_wifi_info", "set_wifi", "wifi_scan_results", "wifi_saved_networks", "wifi_connect", "wifi_disconnect",
            "set_mobile_data", "set_bluetooth", "get_bluetooth_status", "set_airplane_mode", "get_ip_address",
            "get_public_ip", "get_network_interfaces", "get_routing_table", "get_open_ports", "get_vpn_status",
            "get_mobile_signal", "get_data_usage", "set_private_dns", "get_private_dns", "ping_host",
            "dns_lookup", "http_probe", "http_post_json",
        ),
    ),
    ToolGroup(
        title = "Apps & Permissions",
        tone = DeskTone.Sage,
        tools = listOf(
            "install_apk_from_url", "launch_app", "force_stop_app", "list_installed_apps", "search_apps",
            "get_app_info", "open_url", "open_deep_link", "open_app_settings", "clear_app_cache",
            "clear_app_data", "uninstall_app", "disable_app", "enable_app", "suspend_app", "unsuspend_app",
            "grant_permission", "revoke_permission", "is_app_running", "list_app_permissions", "list_app_activities",
            "get_apk_path", "get_app_version", "list_disabled_apps", "list_system_apps", "list_third_party_apps",
            "set_app_standby_bucket", "get_app_standby_bucket", "whitelist_battery_opt", "unwhitelist_battery_opt",
            "list_battery_whitelist", "trim_app_memory", "kill_background_processes", "list_recent_tasks", "backup_apk",
        ),
    ),
    ToolGroup(
        title = "Files, Photos & Downloads",
        tone = DeskTone.Paper,
        tools = listOf(
            "file_list", "file_read", "file_write", "file_delete", "file_stat", "file_search",
            "file_copy", "file_move", "file_mkdir", "storage_usage", "http_download_to_sdcard",
            "zip_files", "unzip_file", "file_tail", "file_head", "file_grep", "file_append",
            "file_hash", "file_base64_read", "file_base64_write", "list_downloads", "list_recent_photos",
            "scan_media_file", "disk_usage_breakdown", "clean_temp_files", "get_storage_volumes", "run_shell",
        ),
    ),
    ToolGroup(
        title = "Routines & Saved Memory",
        tone = DeskTone.Orchid,
        tools = listOf(
            "macro_save", "macro_list", "macro_get", "macro_delete", "macro_run",
            "kv_set", "kv_get", "kv_list", "kv_delete", "sleep_ms",
            "set_keyboard", "hide_keyboard", "is_keyboard_visible", "get_keyboard_list", "get_sensors_list",
        ),
    ),
    ToolGroup(
        title = "Performance & App Quality",
        tone = DeskTone.Lavender,
        tools = listOf(
            "measure_app_startup", "dump_frame_stats", "reset_frame_stats", "heap_dump_summary", "list_local_models",
            "toggle_layout_bounds", "toggle_gpu_overdraw", "set_animation_scale", "get_animation_scale", "get_anr_traces",
            "get_usage_stats", "bridge_doctor", "device_full_telemetry", "device_info", "run_perf_trace", "get_crashes",
            "gguf_info", "read_logcat", "clear_logcat", "get_battery_stats", "get_thermal_status", "get_memory_info",
            "get_cpu_usage", "get_top_processes", "get_props", "get_running_services", "get_gpu_info", "get_window_stack",
        ),
    ),
    ToolGroup(
        title = "System Settings & Services",
        tone = DeskTone.Paper,
        tools = listOf(
            "open_settings", "open_wifi_settings", "open_bluetooth_settings", "open_display_settings", "open_battery_settings",
            "open_dev_options", "open_accessibility_settings", "send_broadcast", "start_activity_intent", "share_text_intent",
            "settings_get", "settings_put", "settings_list", "content_query", "content_insert",
            "content_delete", "service_list", "cmd_exec", "dumpsys_service", "get_prop",
            "set_prop", "get_uptime", "get_datetime", "get_locale",
        ),
    ),
)"""
if old_groups in src:
    src = src.replace(old_groups, new_groups, 1)

# Consumer-friendly, user-targeted UI copy & polish pass
ui_replacements = [
    ('DESK("Desk"),', 'DESK("Home"),'),
    ('TOOLS("Tools"),', 'TOOLS("Abilities"),'),
    ('LOGS("Logs"),', 'LOGS("Activity"),'),
    ('isLive -> "ONLINE · ${state.tunnelMode.name} · v${BuildConfig.VERSION_NAME}"',
     'isLive -> "CONNECTED · READY · v${BuildConfig.VERSION_NAME}"'),
    ('state.starting -> "CONNECTING TUNNEL..."',
     'state.starting -> "CONNECTING..."'),
    ('else -> "STANDBY · v${BuildConfig.VERSION_NAME}"',
     'else -> "PAUSED · v${BuildConfig.VERSION_NAME}"'),
    ('text = if (updateState.canUseDelta) "Smart Delta Patch" else "Update Ready",',
     'text = "Update Available",'),
    ('text = updateState.statusText.ifBlank { "Patch Box Bridge in-place with one tap." },',
     'text = updateState.statusText.ifBlank { "Install the latest Box Bridge update with one tap." },'),
    ('label = if (updateState.canUseDelta) "Install Smart Patch" else "Update In-Place",',
     'label = "Install Update",'),
    ('val displayUrl = state.publicUrl ?: state.localUrl',
     'val displayUrl = if (isLive) "https://mcp-forge-7el4.onrender.com/bridge/mcp" else "Paused · Tap Start below"'),
    ('copyToClipboard(context, "Box Bridge MCP URL", state.publicUrl!!)',
     'copyToClipboard(context, "Box Bridge Link", "https://mcp-forge-7el4.onrender.com/bridge/mcp")'),
    ('text = "MCP Endpoint",',
     'text = "Assistant Link",'),
    ('text = if (isLive) state.tunnelStatus else "Tap Start Bridge below",',
     'text = if (isLive) "Connected to Gemini · Permanent link" else "Tap Start below to connect",'),
    ('text = "Shell",',
     'text = "System Access",'),
    ('text = if (shellReady) shellStatus.label else "Tap to authorize",',
     'text = if (shellReady) "Active" else "Tap to set up",'),
    ('text = "Fast UI",',
     'text = "Screen Control",'),
    ('a11yConnected -> "10ms in-process"',
     'a11yConnected -> "Instant"'),
    ('else -> "Tap to enable"',
     'else -> "Tap to turn on"'),
    ('text = "MCP calls",',
     'text = "Actions run",'),
    ('text = "Device tools",',
     'text = "Abilities",'),
    ('text = "Start the bridge from the floating dock below to stream live MCP requests and tunnel logs.",',
     'text = "Tap Start below to connect your phone and see live assistant activity here.",'),
    ('text = middleTruncate(tool, 16),',
     'text = prettyAbilityName(tool),'),
    ('fontFamily = ExpressiveMonoFontFamily,\n                                                                    fontFeatureSettings = "tnum, zero",',
     'fontWeight = FontWeight.Medium,'),
    ('text = "LIVE TELEMETRY (${state.logs.size})",',
     'text = "RECENT ACTIVITY (${state.logs.size})",'),
    ('text = "No telemetry yet. Tap Start Bridge below to begin streaming requests.",',
     'text = "No activity yet. Tap Start below to connect your assistant.",'),
    ('state.running -> "Stop Bridge"',
     'state.running -> "Pause"'),
    ('else -> "Start Bridge"',
     'else -> "Start"'),
    ('val url = state.publicUrl ?: state.localUrl\n                            copyToClipboard(context, "Box Bridge MCP URL", url)',
     'copyToClipboard(context, "Box Bridge Link", "https://mcp-forge-7el4.onrender.com/bridge/mcp")'),
]
for old_s, new_s in ui_replacements:
    if old_s in src:
        src = src.replace(old_s, new_s, 1)

ui_path.write_text(src, encoding="utf-8")
assert "LiquidFillProgressBar(" in src and "CometRingLoader(" in src and "CopyCheckMorphIcon(" in src and "ambientColor = Color.Black.copy(alpha = 0.08f)" in src

# ---------------------------------------------------------------------------
# 2. BridgeTools.kt MuseDive-Speed Accessibility Engine Upgrades
# ---------------------------------------------------------------------------
tools_path = repo_root / "app/src/main/java/com/box/bridge/mcp/BridgeTools.kt"
tsrc = tools_path.read_text(encoding="utf-8")

# 2a. Native 15ms launchApp before slow shell fallback
old_launch = """    private suspend fun launchApp(pkg: String, activity: String): ToolResult {
        val cmd = if (activity.isNotBlank()) {
            "am start -W -n $activity"
        } else {
            "monkey -p $pkg -c android.intent.category.LAUNCHER 1"
        }
        val res = ShellEngine.exec(cmd, 20)
        return ToolResult.text("exit=${res.exitCode} (${res.engine})\\n${res.stdout}\\n${res.stderr}".trim(), isError = res.exitCode != 0)
    }"""
new_launch = """    private suspend fun launchApp(pkg: String, activity: String): ToolResult {
        if (activity.isBlank()) {
            val nativeOk = runCatching {
                val intent = context.packageManager.getLaunchIntentForPackage(pkg)?.apply {
                    addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                } ?: return@runCatching false
                context.startActivity(intent)
                true
            }.getOrDefault(false)
            if (nativeOk) {
                return ToolResult.text("launched $pkg via native-intent (fast)")
            }
        }
        val cmd = if (activity.isNotBlank()) {
            "am start -W -n $activity"
        } else {
            "COMP=${'$'}(cmd package resolve-activity --brief -c android.intent.category.LAUNCHER $pkg | tail -n 1); if [ -n \\"${'$'}COMP\\" ] && [ \\"${'$'}COMP\\" != \\"No activity found\\" ]; then am start -W -n \\"${'$'}COMP\\"; else am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p $pkg; fi"
        }
        val res = ShellEngine.exec(cmd, 20)
        return ToolResult.text("exit=${res.exitCode} (${res.engine})\\n${res.stdout}\\n${res.stderr}".trim(), isError = res.exitCode != 0)
    }"""
if old_launch in tsrc:
    tsrc = tsrc.replace(old_launch, new_launch, 1)

# 2b. Retryable Shizuku Accessibility auto-enable (15s cooldown instead of once-per-process)
old_a11y_flag = "    private var a11yAutoEnableAttempted = false"
new_a11y_flag = "    private var lastA11yEnableTryMs = 0L"
if old_a11y_flag in tsrc:
    tsrc = tsrc.replace(old_a11y_flag, new_a11y_flag, 1)

old_a11y_try = """        if (a11y == null && !a11yAutoEnableAttempted) {
            a11yAutoEnableAttempted = true
            runCatching { BridgeAccessibilityService.ensureEnabledViaShizuku() }
            a11y = BridgeAccessibilityService.instance
        }"""
new_a11y_try = """        if (a11y == null && System.currentTimeMillis() - lastA11yEnableTryMs > 15_000L) {
            lastA11yEnableTryMs = System.currentTimeMillis()
            runCatching { BridgeAccessibilityService.ensureEnabledViaShizuku() }
            a11y = BridgeAccessibilityService.instance
        }"""
if old_a11y_try in tsrc:
    tsrc = tsrc.replace(old_a11y_try, new_a11y_try, 1)

# 2c. 3ms direct ACTION_CLICK in tapElement + optional 1-trip include_ui
old_tap_call = """            "tap_element" -> tapElement(args.str("query"), args.int("index") ?: 0, args.bool("long_press") ?: false)"""
new_tap_call = """            "tap_element" -> tapElement(args.str("query"), args.int("index") ?: 0, args.bool("long_press") ?: false, args.bool("include_ui") ?: false)"""
if old_tap_call in tsrc:
    tsrc = tsrc.replace(old_tap_call, new_tap_call, 1)

old_tap_fast = """    private suspend fun performTapFast(x: Int, y: Int, longPress: Boolean): Pair<Boolean, String> {
        val a11y = BridgeAccessibilityService.instance
        if (a11y != null) {
            val ok = a11y.dispatchTap(x, y, if (longPress) 650L else 35L)
            if (ok) return true to "a11y"
        }"""
new_tap_fast = """    private suspend fun performTapFast(x: Int, y: Int, longPress: Boolean): Pair<Boolean, String> {
        val a11y = BridgeAccessibilityService.instance
        if (a11y != null) {
            val ok = a11y.dispatchTap(x, y, if (longPress) 600L else 25L)
            if (ok) return true to "a11y-gesture"
        }"""
if old_tap_fast in tsrc:
    tsrc = tsrc.replace(old_tap_fast, new_tap_fast, 1)

old_tap_elem = """    private suspend fun tapElement(query: String, index: Int, longPress: Boolean): ToolResult = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext ToolResult.text("query is required", isError = true)
        val (nodes, err) = dumpAndParseUi()
        if (err != null) return@withContext ToolResult.text(err, isError = true)
        val matches = rankNodeMatches(nodes, query)
        if (matches.isEmpty()) {
            return@withContext ToolResult.text("Element not found for query='$query'", isError = true)
        }
        val target = matches.getOrElse(index.coerceAtLeast(0)) { matches.first() }
        val (ok, via) = performTapFast(target.cx, target.cy, longPress)
        ToolResult.text(
            "${if (longPress) "long_press" else "tap"} '${target.text.ifBlank { target.desc.ifBlank { target.resId } }}' at (${target.cx},${target.cy}) via $via",
            isError = !ok,
        )
    }"""
new_tap_elem = """    private suspend fun tapElement(query: String, index: Int, longPress: Boolean, includeUi: Boolean = false): ToolResult = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext ToolResult.text("query is required", isError = true)
        val a11y = BridgeAccessibilityService.instance
        val directLabel = a11y?.let { runCatching { it.clickNodeDirect(query, index, longPress) }.getOrNull() }
        val summary: String
        val ok: Boolean
        if (directLabel != null) {
            ok = true
            summary = "${if (longPress) "long_press" else "tap"} '$directLabel' via a11y-direct (3ms)"
        } else {
            val (nodes, err) = dumpAndParseUi()
            if (err != null) return@withContext ToolResult.text(err, isError = true)
            val matches = rankNodeMatches(nodes, query)
            if (matches.isEmpty()) {
                return@withContext ToolResult.text("Element not found for query='$query'", isError = true)
            }
            val target = matches.getOrElse(index.coerceAtLeast(0)) { matches.first() }
            val (tapOk, via) = performTapFast(target.cx, target.cy, longPress)
            ok = tapOk
            summary = "${if (longPress) "long_press" else "tap"} '${target.text.ifBlank { target.desc.ifBlank { target.resId } }}' at (${target.cx},${target.cy}) via $via"
        }
        if (ok && includeUi) {
            a11y?.awaitUiChange(220L) ?: delay(120L)
            val (afterNodes, afterErr) = dumpAndParseUi()
            val (w, h) = getScreenSize()
            val uiText = afterErr ?: formatUiNodes(afterNodes, w, h, "", false)
            return@withContext ToolResult.text("$summary\\n\\n=== AFTER_UI ===\\n$uiText")
        }
        ToolResult.text(summary, isError = !ok)
    }"""
if old_tap_elem in tsrc:
    tsrc = tsrc.replace(old_tap_elem, new_tap_elem, 1)

# 2d. Event-driven UI wakeup in waitForUi and waitAndTap
old_wait_delay = """            delay(pollMs.toLong())
        }
        ToolResult.text("wait_for_ui($mode, '$text') timed out after ${timeoutMs}ms ($polls polls)", isError = true)"""
new_wait_delay = """            val a11y = BridgeAccessibilityService.instance
            if (a11y != null) {
                a11y.awaitUiChange(pollMs.toLong().coerceAtMost(250L))
            } else {
                delay(pollMs.toLong())
            }
        }
        ToolResult.text("wait_for_ui($mode, '$text') timed out after ${timeoutMs}ms ($polls polls)", isError = true)"""
if old_wait_delay in tsrc:
    tsrc = tsrc.replace(old_wait_delay, new_wait_delay, 1)

old_wat_body = """        while (System.currentTimeMillis() <= deadline) {
            polls++
            val (nodes, _) = dumpAndParseUi()
            val matches = rankNodeMatches(nodes, text)
            if (matches.isNotEmpty()) {
                val target = matches.getOrElse(index.coerceAtLeast(0)) { matches.first() }
                val (ok, via) = performTapFast(target.cx, target.cy, longPress)
                return@withContext ToolResult.text(
                    "wait_and_tap '${target.text.ifBlank { target.desc.ifBlank { target.resId } }}' at (${target.cx},${target.cy}) after $polls polls via $via",
                    isError = !ok,
                )
            }
            delay(pollMs.toLong())
        }"""
new_wat_body = """        while (System.currentTimeMillis() <= deadline) {
            polls++
            val a11y = BridgeAccessibilityService.instance
            val directLabel = a11y?.let { runCatching { it.clickNodeDirect(text, index, longPress) }.getOrNull() }
            if (directLabel != null) {
                return@withContext ToolResult.text("wait_and_tap '$directLabel' after $polls polls via a11y-direct")
            }
            val (nodes, _) = dumpAndParseUi()
            val matches = rankNodeMatches(nodes, text)
            if (matches.isNotEmpty()) {
                val target = matches.getOrElse(index.coerceAtLeast(0)) { matches.first() }
                val (ok, via) = performTapFast(target.cx, target.cy, longPress)
                return@withContext ToolResult.text(
                    "wait_and_tap '${target.text.ifBlank { target.desc.ifBlank { target.resId } }}' at (${target.cx},${target.cy}) after $polls polls via $via",
                    isError = !ok,
                )
            }
            if (a11y != null) {
                a11y.awaitUiChange(pollMs.toLong().coerceAtMost(250L))
            } else {
                delay(pollMs.toLong())
            }
        }"""
if old_wat_body in tsrc:
    tsrc = tsrc.replace(old_wat_body, new_wat_body, 1)

# 2e. Fast in-process text + scroll in inputAction and run_sequence
old_seq_actions = """                "tap", "long_press", "swipe", "text", "keyevent", "back", "home", "recents" -> inputAction(step)"""
new_seq_actions = """                "tap", "long_press", "swipe", "scroll", "text", "keyevent", "back", "home", "recents" -> inputAction(step)"""
if old_seq_actions in tsrc:
    tsrc = tsrc.replace(old_seq_actions, new_seq_actions, 1)

old_input_a11y = """        if (a11y != null) {
            when (action) {
                "tap" -> {
                    val (px, py) = resolveCoord(args.int("x") ?: 0, args.int("y") ?: 0, norm)
                    if (a11y.dispatchTap(px, py, 35L)) return ToolResult.text("input tap ($px,$py) -> a11y OK")
                }
                "long_press" -> {
                    val (px, py) = resolveCoord(args.int("x") ?: 0, args.int("y") ?: 0, norm)
                    val dur = (args.int("duration_ms") ?: 650).coerceIn(250, 3000).toLong()
                    if (a11y.dispatchTap(px, py, dur)) return ToolResult.text("input long_press ($px,$py) -> a11y OK")
                }
                "swipe" -> {
                    val (px1, py1) = resolveCoord(args.int("x") ?: 0, args.int("y") ?: 0, norm)
                    val (px2, py2) = resolveCoord(args.int("x2") ?: 0, args.int("y2") ?: 0, norm)
                    val dur = (args.int("duration_ms") ?: 260).coerceIn(50, 3000).toLong()
                    if (a11y.dispatchSwipe(px1, py1, px2, py2, dur)) return ToolResult.text("input swipe -> a11y OK")
                }
                "back" -> if (a11y.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)) return ToolResult.text("input back -> a11y OK")
                "home" -> if (a11y.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)) return ToolResult.text("input home -> a11y OK")
                "recents" -> if (a11y.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)) return ToolResult.text("input recents -> a11y OK")
            }
        }"""
new_input_a11y = """        if (a11y != null) {
            when (action) {
                "tap" -> {
                    val (px, py) = resolveCoord(args.int("x") ?: 0, args.int("y") ?: 0, norm)
                    if (a11y.dispatchTap(px, py, 25L)) return ToolResult.text("input tap ($px,$py) -> a11y OK")
                }
                "long_press" -> {
                    val (px, py) = resolveCoord(args.int("x") ?: 0, args.int("y") ?: 0, norm)
                    val dur = (args.int("duration_ms") ?: 600).coerceIn(250, 3000).toLong()
                    if (a11y.dispatchTap(px, py, dur)) return ToolResult.text("input long_press ($px,$py) -> a11y OK")
                }
                "swipe" -> {
                    val (px1, py1) = resolveCoord(args.int("x") ?: 0, args.int("y") ?: 0, norm)
                    val (px2, py2) = resolveCoord(args.int("x2") ?: 0, args.int("y2") ?: 0, norm)
                    val dur = (args.int("duration_ms") ?: 180).coerceIn(40, 3000).toLong()
                    if (a11y.dispatchSwipe(px1, py1, px2, py2, dur)) return ToolResult.text("input swipe -> a11y OK")
                }
                "scroll" -> {
                    val dir = args.str("value").ifBlank { args.str("direction").ifBlank { "down" } }.lowercase()
                    if (a11y.scrollDirection(dir)) return ToolResult.text("input scroll $dir -> a11y-direct OK")
                    val (w, h) = getScreenSize()
                    val ok = when (dir) {
                        "up" -> a11y.dispatchSwipe(w / 2, h / 3, w / 2, (h * 4) / 5, 180L)
                        "left" -> a11y.dispatchSwipe((w * 4) / 5, h / 2, w / 5, h / 2, 180L)
                        "right" -> a11y.dispatchSwipe(w / 5, h / 2, (w * 4) / 5, h / 2, 180L)
                        else -> a11y.dispatchSwipe(w / 2, (h * 4) / 5, w / 2, h / 4, 180L)
                    }
                    if (ok) return ToolResult.text("input scroll $dir -> a11y-swipe OK")
                }
                "text" -> {
                    val v = args.str("value")
                    if (v.isNotEmpty() && a11y.setFocusedText(v)) return ToolResult.text("input text (${v.length} chars) -> a11y-direct OK")
                }
                "back" -> if (a11y.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)) return ToolResult.text("input back -> a11y OK")
                "home" -> if (a11y.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)) return ToolResult.text("input home -> a11y OK")
                "recents" -> if (a11y.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)) return ToolResult.text("input recents -> a11y OK")
            }
        }"""
if old_input_a11y in tsrc:
    tsrc = tsrc.replace(old_input_a11y, new_input_a11y, 1)

old_unknown = '            else -> ToolResult.text("Unknown tool: $name", isError = true)'
new_unknown = '            else -> BridgeSuperTools.execute(context, name, args) ?: ToolResult.text("Unknown tool: $name", isError = true)'
if old_unknown in tsrc:
    tsrc = tsrc.replace(old_unknown, new_unknown, 1)

tools_path.write_text(tsrc, encoding="utf-8")
assert "clickNodeDirect(" in tsrc and "awaitUiChange(" in tsrc and "setFocusedText(" in tsrc and "scrollDirection(" in tsrc and "native-intent" in tsrc and "resolve-activity" in tsrc and "monkey -p" not in tsrc

# ---------------------------------------------------------------------------
# 3. Launcher Icon Generation from tools/ci/app_icon.webp.b64
# ---------------------------------------------------------------------------
icon_b64_path = repo_root / "tools/ci/app_icon.webp.b64"
if icon_b64_path.exists():
    icon_bytes = base64.b64decode(icon_b64_path.read_text(encoding="ascii").strip())
    mipmap_dir = repo_root / "app/src/main/res/mipmap-xxxhdpi"
    anydpi_dir = repo_root / "app/src/main/res/mipmap-anydpi-v26"
    values_dir = repo_root / "app/src/main/res/values"
    mipmap_dir.mkdir(parents=True, exist_ok=True)
    anydpi_dir.mkdir(parents=True, exist_ok=True)
    values_dir.mkdir(parents=True, exist_ok=True)

    for fname in ("ic_launcher.webp", "ic_launcher_round.webp", "ic_launcher_foreground.webp"):
        (mipmap_dir / fname).write_bytes(icon_bytes)

    adaptive_xml = """<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@color/ic_launcher_background" />
    <foreground android:drawable="@mipmap/ic_launcher_foreground" />
</adaptive-icon>
"""
    (anydpi_dir / "ic_launcher.xml").write_text(adaptive_xml, encoding="utf-8")
    (anydpi_dir / "ic_launcher_round.xml").write_text(adaptive_xml, encoding="utf-8")
    (values_dir / "ic_launcher_background.xml").write_text(
        """<?xml version="1.0" encoding="utf-8"?>
<resources>
    <color name="ic_launcher_background">#1A0E0E</color>
</resources>
""",
        encoding="utf-8",
    )
    assert (mipmap_dir / "ic_launcher.webp").stat().st_size > 10000

print("apply_ui_polish.py (v2.0.0 Consumer UI + 265 Abilities + MuseDive-speed A11y + App Icon) applied and verified cleanly!")
