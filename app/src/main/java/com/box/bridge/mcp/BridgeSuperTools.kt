package com.box.bridge.mcp

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.os.VibrationEffect
import android.os.VibratorManager
import android.provider.AlarmClock
import android.provider.Settings
import android.widget.Toast
import com.box.bridge.service.BridgeAccessibilityService
import com.box.bridge.shell.ShellEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.io.FileInputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.security.MessageDigest

object BridgeSuperTools {

    private fun JsonObject.str(key: String): String =
        (this[key] as? JsonPrimitive)?.content ?: ""

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.content?.toIntOrNull()

    private fun JsonObject.float(key: String): Float? =
        (this[key] as? JsonPrimitive)?.content?.toFloatOrNull()

    private fun JsonObject.bool(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.content?.lowercase()?.let {
            when (it) {
                "true", "1", "yes", "on" -> true
                "false", "0", "no", "off" -> false
                else -> null
            }
        }

    val ALL_SUPER_TOOL_NAMES: List<String> = listOf(
        // Fast UI & Vision Extras (9)
        "list_all_tools", "scroll_up", "scroll_down", "scroll_left", "scroll_right",
        "type_text", "clear_text_field", "get_current_app", "find_text_on_screen",
        // Navigation & System Keys (10)
        "press_home", "press_back", "press_recents", "press_enter", "press_tab",
        "press_delete", "open_notifications", "open_quick_settings", "dismiss_dialogs", "take_a11y_screenshot",
        // Screen, Display & Power (10)
        "screen_wake", "screen_sleep", "is_screen_on", "get_brightness", "set_brightness",
        "get_auto_rotate", "set_auto_rotate", "set_screen_timeout", "get_display_info", "set_font_scale",
        // Audio, Media & Volume (10)
        "get_volumes", "set_volume", "volume_up", "volume_down", "mute_media",
        "media_play_pause", "media_next", "media_previous", "media_stop", "is_music_playing",
        // Connectivity & Network (10)
        "get_wifi_info", "set_wifi", "set_mobile_data", "set_bluetooth", "get_bluetooth_status",
        "set_airplane_mode", "get_ip_address", "ping_host", "dns_lookup", "http_probe",
        // Apps & Permissions (10)
        "list_installed_apps", "search_apps", "get_app_info", "open_url", "open_deep_link",
        "open_app_settings", "clear_app_cache", "grant_permission", "revoke_permission", "is_app_running",
        // Settings & Intents (10)
        "open_settings", "open_wifi_settings", "open_bluetooth_settings", "open_display_settings", "open_battery_settings",
        "open_dev_options", "open_accessibility_settings", "send_broadcast", "start_activity_intent", "share_text_intent",
        // Files & Storage (8)
        "file_write", "file_delete", "file_stat", "file_search",
        "file_copy", "file_move", "file_mkdir", "storage_usage",
        // Notifications, Clipboard & Alerts (8)
        "list_notifications", "clear_notifications", "get_clipboard", "set_clipboard",
        "set_alarm", "set_timer", "show_toast", "vibrate_device",
        // Diagnostics & System Props (9)
        "get_battery_stats", "get_thermal_status", "get_memory_info", "get_cpu_usage",
        "get_top_processes", "get_props", "get_running_services", "get_gpu_info", "get_window_stack",
    )

    suspend fun execute(context: Context, name: String, args: JsonObject): ToolResult? = withContext(Dispatchers.IO) {
        when (name) {
            // ── Fast UI & Vision Extras ─────────────────────────────────────
            "list_all_tools" -> {
                val combined = ALL_SUPER_TOOL_NAMES + BridgePowerTools.ALL_POWER_TOOL_NAMES
                ToolResult.text(
                    "Core (21) + Super (${ALL_SUPER_TOOL_NAMES.size}) + Power (${BridgePowerTools.ALL_POWER_TOOL_NAMES.size}) = ${21 + combined.size} tools:\n" +
                        combined.joinToString(", "),
                )
            }
            "scroll_up" -> a11yScroll("up")
            "scroll_down" -> a11yScroll("down")
            "scroll_left" -> a11yScroll("left")
            "scroll_right" -> a11yScroll("right")
            "type_text" -> {
                val text = args.str("text").ifBlank { args.str("value") }
                if (text.isEmpty()) return@withContext ToolResult.text("text is required", isError = true)
                val a11y = BridgeAccessibilityService.instance
                if (a11y != null && a11y.setFocusedText(text)) {
                    ToolResult.text("typed ${text.length} chars via a11y-direct (5ms)")
                } else {
                    val escaped = text.replace(" ", "%s").replace("'", "\\'")
                    sh("input text '$escaped'")
                }
            }
            "clear_text_field" -> {
                val a11y = BridgeAccessibilityService.instance
                if (a11y != null && a11y.setFocusedText("")) {
                    ToolResult.text("cleared focused field via a11y-direct")
                } else {
                    sh("input keyevent KEYCODE_CTRL_LEFT KEYCODE_A && input keyevent KEYCODE_DEL")
                }
            }
            "get_current_app" -> sh("dumpsys activity activities | grep -E 'mResumedActivity|topResumedActivity' | head -n 5")
            "find_text_on_screen" -> {
                val query = args.str("query").ifBlank { args.str("text") }
                if (query.isBlank()) return@withContext ToolResult.text("query is required", isError = true)
                val a11y = BridgeAccessibilityService.instance
                    ?: return@withContext ToolResult.text("Accessibility service not connected", isError = true)
                val nodes = a11y.dumpNodes()
                val hits = nodes.filter {
                    it.text.contains(query, ignoreCase = true) ||
                        it.desc.contains(query, ignoreCase = true) ||
                        it.resId.contains(query, ignoreCase = true)
                }
                if (hits.isEmpty()) ToolResult.text("Not found: '$query' (${nodes.size} nodes scanned)")
                else ToolResult.text(hits.joinToString("\n") { "[${it.cx},${it.cy}] text='${it.text}' desc='${it.desc}' id='${it.resId}'" })
            }

            // ── Navigation & System Keys ────────────────────────────────────
            "press_home" -> globalOrKey(AccessibilityService.GLOBAL_ACTION_HOME, "KEYCODE_HOME")
            "press_back" -> globalOrKey(AccessibilityService.GLOBAL_ACTION_BACK, "KEYCODE_BACK")
            "press_recents" -> globalOrKey(AccessibilityService.GLOBAL_ACTION_RECENTS, "KEYCODE_APP_SWITCH")
            "press_enter" -> sh("input keyevent KEYCODE_ENTER")
            "press_tab" -> sh("input keyevent KEYCODE_TAB")
            "press_delete" -> sh("input keyevent KEYCODE_DEL")
            "open_notifications" -> globalOrKey(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS, "cmd statusbar expand-notifications")
            "open_quick_settings" -> globalOrKey(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS, "cmd statusbar expand-settings")
            "dismiss_dialogs" -> globalOrKey(AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE, "cmd statusbar collapse")
            "take_a11y_screenshot" -> globalOrKey(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT, "input keyevent KEYCODE_SYSRQ")

            // ── Screen, Display & Power ─────────────────────────────────────
            "screen_wake" -> sh("input keyevent KEYCODE_WAKEUP")
            "screen_sleep" -> sh("input keyevent KEYCODE_SLEEP")
            "is_screen_on" -> {
                val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
                ToolResult.text("screen_on=${pm.isInteractive}")
            }
            "get_brightness" -> sh("settings get system screen_brightness && settings get system screen_brightness_mode")
            "set_brightness" -> {
                val level = (args.int("level") ?: args.int("value") ?: 128).coerceIn(1, 255)
                sh("settings put system screen_brightness_mode 0 && settings put system screen_brightness $level")
            }
            "get_auto_rotate" -> sh("settings get system accelerometer_rotation")
            "set_auto_rotate" -> {
                val on = if (args.bool("enabled") == true) 1 else 0
                sh("settings put system accelerometer_rotation $on")
            }
            "set_screen_timeout" -> {
                val ms = (args.int("ms") ?: ((args.int("seconds") ?: 60) * 1000)).coerceIn(15_000, 1_800_000)
                sh("settings put system screen_off_timeout $ms")
            }
            "get_display_info" -> sh("wm size && wm density && dumpsys display | grep -E 'mActiveMode|RefreshRate' | head -n 6")
            "set_font_scale" -> {
                val scale = (args.float("scale") ?: 1.0f).coerceIn(0.8f, 1.5f)
                sh("settings put system font_scale $scale")
            }

            // ── Audio, Media & Volume ───────────────────────────────────────
            "get_volumes" -> {
                val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val lines = listOf(
                    "media=${am.getStreamVolume(AudioManager.STREAM_MUSIC)}/${am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)}",
                    "ring=${am.getStreamVolume(AudioManager.STREAM_RING)}/${am.getStreamMaxVolume(AudioManager.STREAM_RING)}",
                    "alarm=${am.getStreamVolume(AudioManager.STREAM_ALARM)}/${am.getStreamMaxVolume(AudioManager.STREAM_ALARM)}",
                    "notif=${am.getStreamVolume(AudioManager.STREAM_NOTIFICATION)}/${am.getStreamMaxVolume(AudioManager.STREAM_NOTIFICATION)}",
                    "call=${am.getStreamVolume(AudioManager.STREAM_VOICE_CALL)}/${am.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL)}",
                )
                ToolResult.text(lines.joinToString("\n"))
            }
            "set_volume" -> {
                val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val stream = parseStream(args.str("stream"))
                val max = am.getStreamMaxVolume(stream)
                val target = (args.int("level") ?: args.int("value") ?: (max / 2)).coerceIn(0, max)
                am.setStreamVolume(stream, target, 0)
                ToolResult.text("volume(${args.str("stream").ifBlank { "media" }})=$target/$max")
            }
            "volume_up" -> {
                val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                am.adjustStreamVolume(parseStream(args.str("stream")), AudioManager.ADJUST_RAISE, 0)
                ToolResult.text("volume raised")
            }
            "volume_down" -> {
                val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                am.adjustStreamVolume(parseStream(args.str("stream")), AudioManager.ADJUST_LOWER, 0)
                ToolResult.text("volume lowered")
            }
            "mute_media" -> {
                val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
                ToolResult.text("media volume muted (0)")
            }
            "media_play_pause" -> sh("input keyevent KEYCODE_MEDIA_PLAY_PAUSE")
            "media_next" -> sh("input keyevent KEYCODE_MEDIA_NEXT")
            "media_previous" -> sh("input keyevent KEYCODE_MEDIA_PREVIOUS")
            "media_stop" -> sh("input keyevent KEYCODE_MEDIA_STOP")
            "is_music_playing" -> {
                val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                ToolResult.text("music_active=${am.isMusicActive}")
            }

            // ── Connectivity & Network ──────────────────────────────────────
            "get_wifi_info" -> sh("cmd wifi status | head -n 25")
            "set_wifi" -> sh("svc wifi ${if (args.bool("enabled") != false) "enable" else "disable"}")
            "set_mobile_data" -> sh("svc data ${if (args.bool("enabled") != false) "enable" else "disable"}")
            "set_bluetooth" -> sh("cmd bluetooth_manager ${if (args.bool("enabled") != false) "enable" else "disable"}")
            "get_bluetooth_status" -> sh("dumpsys bluetooth_manager | grep -E 'enabled:|name:|address:|state:' | head -n 15")
            "set_airplane_mode" -> sh("cmd connectivity airplane-mode ${if (args.bool("enabled") == true) "enable" else "disable"}")
            "get_ip_address" -> sh("ip -brief addr show")
            "ping_host" -> {
                val host = args.str("host").ifBlank { "1.1.1.1" }.replace(Regex("[^a-zA-Z0-9.:-]"), "")
                val count = (args.int("count") ?: 3).coerceIn(1, 6)
                sh("ping -c $count -W 3 $host", 15)
            }
            "dns_lookup" -> {
                val host = args.str("host").ifBlank { "google.com" }
                runCatching {
                    val addrs = InetAddress.getAllByName(host).map { it.hostAddress }
                    ToolResult.text("$host -> ${addrs.joinToString(", ")}")
                }.getOrElse { ToolResult.text("DNS lookup failed: ${it.message}", isError = true) }
            }
            "http_probe" -> {
                val url = args.str("url")
                if (!url.startsWith("http://") && !url.startsWith("https://")) {
                    return@withContext ToolResult.text("http/https url required", isError = true)
                }
                runCatching {
                    val t0 = System.currentTimeMillis()
                    val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = 8_000
                        readTimeout = 8_000
                    }
                    val code = conn.responseCode
                    val ms = System.currentTimeMillis() - t0
                    conn.disconnect()
                    ToolResult.text("HTTP $code (${ms}ms) $url")
                }.getOrElse { ToolResult.text("Probe failed: ${it.message}", isError = true) }
            }

            // ── Apps & Permissions ──────────────────────────────────────────
            "list_installed_apps" -> {
                val thirdParty = args.bool("third_party") != false
                sh(if (thirdParty) "pm list packages -3 | sort" else "pm list packages | sort")
            }
            "search_apps" -> {
                val q = args.str("query").lowercase().replace(Regex("[^a-z0-9._-]"), "")
                if (q.isBlank()) return@withContext ToolResult.text("query required", isError = true)
                sh("pm list packages | grep -i '$q' | sort | head -n 40")
            }
            "get_app_info" -> {
                val pkg = safePkg(args.str("package").ifBlank { args.str("pkg") })
                if (pkg.isBlank()) return@withContext ToolResult.text("package required", isError = true)
                sh("dumpsys package $pkg | grep -E 'versionName|versionCode|firstInstallTime|lastUpdateTime|dataDir|targetSdk' | head -n 20")
            }
            "open_url" -> {
                val url = args.str("url")
                if (url.isBlank()) return@withContext ToolResult.text("url required", isError = true)
                startNativeIntent(context, Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            }
            "open_deep_link" -> {
                val uri = args.str("uri").ifBlank { args.str("url") }
                val pkg = safePkg(args.str("package"))
                if (uri.isBlank()) return@withContext ToolResult.text("uri required", isError = true)
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri)).apply {
                    if (pkg.isNotBlank()) setPackage(pkg)
                }
                startNativeIntent(context, intent)
            }
            "open_app_settings" -> {
                val pkg = safePkg(args.str("package").ifBlank { args.str("pkg") })
                if (pkg.isBlank()) return@withContext ToolResult.text("package required", isError = true)
                startNativeIntent(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg")))
            }
            "clear_app_cache" -> {
                val pkg = safePkg(args.str("package").ifBlank { args.str("pkg") })
                if (pkg.isBlank()) return@withContext ToolResult.text("package required", isError = true)
                sh("rm -rf /sdcard/Android/data/$pkg/cache/* 2>/dev/null; echo 'Cleared external cache for $pkg'")
            }
            "grant_permission" -> {
                val pkg = safePkg(args.str("package"))
                val perm = args.str("permission").replace(Regex("[^a-zA-Z0-9._]"), "")
                if (pkg.isBlank() || perm.isBlank()) return@withContext ToolResult.text("package & permission required", isError = true)
                sh("pm grant $pkg $perm")
            }
            "revoke_permission" -> {
                val pkg = safePkg(args.str("package"))
                val perm = args.str("permission").replace(Regex("[^a-zA-Z0-9._]"), "")
                if (pkg.isBlank() || perm.isBlank()) return@withContext ToolResult.text("package & permission required", isError = true)
                sh("pm revoke $pkg $perm")
            }
            "is_app_running" -> {
                val pkg = safePkg(args.str("package").ifBlank { args.str("pkg") })
                if (pkg.isBlank()) return@withContext ToolResult.text("package required", isError = true)
                sh("pidof $pkg || echo 'not_running'")
            }

            // ── Settings & Intents ──────────────────────────────────────────
            "open_settings" -> startNativeIntent(context, Intent(Settings.ACTION_SETTINGS))
            "open_wifi_settings" -> startNativeIntent(context, Intent(Settings.ACTION_WIFI_SETTINGS))
            "open_bluetooth_settings" -> startNativeIntent(context, Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            "open_display_settings" -> startNativeIntent(context, Intent(Settings.ACTION_DISPLAY_SETTINGS))
            "open_battery_settings" -> startNativeIntent(context, Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS))
            "open_dev_options" -> startNativeIntent(context, Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))
            "open_accessibility_settings" -> startNativeIntent(context, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            "send_broadcast" -> {
                val action = args.str("action").replace(Regex("[^a-zA-Z0-9._-]"), "")
                if (action.isBlank()) return@withContext ToolResult.text("action required", isError = true)
                sh("am broadcast -a $action")
            }
            "start_activity_intent" -> {
                val action = args.str("action")
                val data = args.str("data")
                val pkg = safePkg(args.str("package"))
                if (action.isBlank() && data.isBlank()) return@withContext ToolResult.text("action or data required", isError = true)
                val intent = Intent(action.ifBlank { Intent.ACTION_VIEW }).apply {
                    if (data.isNotBlank()) setData(Uri.parse(data))
                    if (pkg.isNotBlank()) setPackage(pkg)
                }
                startNativeIntent(context, intent)
            }
            "share_text_intent" -> {
                val text = args.str("text")
                if (text.isBlank()) return@withContext ToolResult.text("text required", isError = true)
                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, text)
                }
                startNativeIntent(context, Intent.createChooser(sendIntent, "Share"))
            }

            // ── Files & Storage ─────────────────────────────────────────────
            "file_write" -> {
                val path = args.str("path")
                val content = args.str("content")
                if (path.isBlank()) return@withContext ToolResult.text("path required", isError = true)
                runCatching {
                    val f = File(path)
                    f.parentFile?.mkdirs()
                    f.writeText(content, Charsets.UTF_8)
                    ToolResult.text("Wrote ${content.length} chars to $path")
                }.getOrElse { ToolResult.text("file_write failed: ${it.message}", isError = true) }
            }
            "file_delete" -> {
                val path = args.str("path")
                if (path.isBlank()) return@withContext ToolResult.text("path required", isError = true)
                val ok = runCatching { File(path).delete() }.getOrDefault(false)
                if (ok) ToolResult.text("Deleted $path") else sh("rm -rf '${path.replace("'", "'\\''")}'")
            }
            "file_stat" -> {
                val path = args.str("path")
                if (path.isBlank()) return@withContext ToolResult.text("path required", isError = true)
                val f = File(path)
                if (f.exists()) {
                    val sha = if (f.isFile && f.length() < 25 * 1024 * 1024) sha256(f) else "skip"
                    ToolResult.text("exists=true isDir=${f.isDirectory} size=${f.length()} lastModified=${f.lastModified()} sha256=$sha")
                } else {
                    sh("ls -la '${path.replace("'", "'\\''")}'")
                }
            }
            "file_search" -> {
                val dir = args.str("dir").ifBlank { "/sdcard" }.replace("'", "'\\''")
                val pattern = args.str("pattern").ifBlank { "*" }.replace("'", "'\\''")
                sh("find '$dir' -maxdepth 4 -iname '$pattern' 2>/dev/null | head -n 60")
            }
            "file_copy" -> {
                val src = args.str("src").replace("'", "'\\''")
                val dst = args.str("dst").replace("'", "'\\''")
                if (src.isBlank() || dst.isBlank()) return@withContext ToolResult.text("src & dst required", isError = true)
                sh("cp -r '$src' '$dst'")
            }
            "file_move" -> {
                val src = args.str("src").replace("'", "'\\''")
                val dst = args.str("dst").replace("'", "'\\''")
                if (src.isBlank() || dst.isBlank()) return@withContext ToolResult.text("src & dst required", isError = true)
                sh("mv '$src' '$dst'")
            }
            "file_mkdir" -> {
                val path = args.str("path")
                if (path.isBlank()) return@withContext ToolResult.text("path required", isError = true)
                val ok = runCatching { File(path).mkdirs() }.getOrDefault(false)
                if (ok) ToolResult.text("Created $path") else sh("mkdir -p '${path.replace("'", "'\\''")}'")
            }
            "storage_usage" -> {
                val stat = StatFs(Environment.getDataDirectory().path)
                val totalGb = (stat.blockCountLong * stat.blockSizeLong) / (1024.0 * 1024.0 * 1024.0)
                val freeGb = (stat.availableBlocksLong * stat.blockSizeLong) / (1024.0 * 1024.0 * 1024.0)
                ToolResult.text("Internal Storage: %.2f GB free / %.2f GB total".format(freeGb, totalGb))
            }

            // ── Notifications, Clipboard & Alerts ───────────────────────────
            "list_notifications" -> sh("dumpsys notification --noredact | grep -E 'pkg=|android.title=|android.text=' | head -n 60")
            "clear_notifications" -> sh("service call notification 1")
            "get_clipboard" -> withContext(Dispatchers.Main) {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val txt = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                ToolResult.text(txt.ifEmpty { "(clipboard empty or restricted in background)" })
            }
            "set_clipboard" -> {
                val text = args.str("text")
                withContext(Dispatchers.Main) {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("BoxBridge", text))
                }
                ToolResult.text("Clipboard updated (${text.length} chars)")
            }
            "set_alarm" -> {
                val hour = (args.int("hour") ?: 7).coerceIn(0, 23)
                val minute = (args.int("minute") ?: 0).coerceIn(0, 59)
                val label = args.str("label").ifBlank { "Box Bridge Alarm" }
                val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                    putExtra(AlarmClock.EXTRA_HOUR, hour)
                    putExtra(AlarmClock.EXTRA_MINUTES, minute)
                    putExtra(AlarmClock.EXTRA_MESSAGE, label)
                    putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                }
                startNativeIntent(context, intent)
            }
            "set_timer" -> {
                val seconds = (args.int("seconds") ?: 60).coerceIn(1, 86_400)
                val label = args.str("label").ifBlank { "Box Bridge Timer" }
                val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                    putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                    putExtra(AlarmClock.EXTRA_MESSAGE, label)
                    putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                }
                startNativeIntent(context, intent)
            }
            "show_toast" -> {
                val msg = args.str("message").ifBlank { args.str("text").ifBlank { "Box Bridge" } }
                withContext(Dispatchers.Main) {
                    Toast.makeText(context.applicationContext, msg, Toast.LENGTH_SHORT).show()
                }
                ToolResult.text("Toast shown: $msg")
            }
            "vibrate_device" -> {
                val ms = (args.int("ms") ?: 120).coerceIn(10, 2000).toLong()
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
                ToolResult.text("Vibrated ${ms}ms")
            }

            // ── Diagnostics & System Props ──────────────────────────────────
            "get_battery_stats" -> sh("dumpsys battery")
            "get_thermal_status" -> sh("dumpsys thermalservice | head -n 45")
            "get_memory_info" -> sh("cat /proc/meminfo | head -n 12")
            "get_cpu_usage" -> sh("top -b -n 1 -m 12 | head -n 20")
            "get_top_processes" -> sh("ps -A -o PID,RSS,NAME --sort=-rss | head -n 25")
            "get_props" -> {
                val filter = args.str("filter").replace(Regex("[^a-zA-Z0-9._-]"), "")
                if (filter.isBlank()) sh("getprop | head -n 60") else sh("getprop | grep -i '$filter' | head -n 60")
            }
            "get_running_services" -> sh("dumpsys activity services | grep 'ServiceRecord' | head -n 40")
            "get_gpu_info" -> sh("dumpsys SurfaceFlinger | grep -E 'GLES:|Vulkan|refresh-rate' | head -n 12")
            "get_window_stack" -> sh("dumpsys window windows | grep -E 'Window #|mCurrentFocus|mFocusedApp' | head -n 25")

            else -> BridgePowerTools.execute(context, name, args)
        }
    }

    private suspend fun a11yScroll(dir: String): ToolResult {
        val a11y = BridgeAccessibilityService.instance
        if (a11y != null && a11y.scrollDirection(dir)) {
            return ToolResult.text("scroll $dir -> a11y-direct OK")
        }
        return when (dir) {
            "up" -> sh("input swipe 540 500 540 1600 180")
            "left" -> sh("input swipe 850 1000 200 1000 180")
            "right" -> sh("input swipe 200 1000 850 1000 180")
            else -> sh("input swipe 540 1600 540 500 180")
        }
    }

    private suspend fun globalOrKey(globalAction: Int, fallbackCmd: String): ToolResult {
        val a11y = BridgeAccessibilityService.instance
        if (a11y != null && a11y.performGlobalAction(globalAction)) {
            return ToolResult.text("global action $globalAction -> a11y OK")
        }
        return if (fallbackCmd.startsWith("KEYCODE_")) sh("input keyevent $fallbackCmd") else sh(fallbackCmd)
    }

    private suspend fun sh(cmd: String, timeoutSec: Int = 12): ToolResult {
        val res = ShellEngine.exec(cmd, timeoutSec)
        val out = buildString {
            if (res.stdout.isNotBlank()) append(res.stdout.trim())
            if (res.stderr.isNotBlank()) {
                if (isNotEmpty()) append("\n")
                append(res.stderr.trim())
            }
            if (isEmpty()) append("exit=${res.exitCode} (${res.engine})")
        }
        return ToolResult.text(out.take(12_000), isError = res.exitCode != 0)
    }

    private fun startNativeIntent(context: Context, intent: Intent): ToolResult = runCatching {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        ToolResult.text("Launched intent ${intent.action ?: intent.dataString}")
    }.getOrElse { ToolResult.text("Intent failed: ${it.message}", isError = true) }

    private fun parseStream(name: String): Int = when (name.lowercase()) {
        "ring" -> AudioManager.STREAM_RING
        "alarm" -> AudioManager.STREAM_ALARM
        "notification", "notif" -> AudioManager.STREAM_NOTIFICATION
        "call", "voice" -> AudioManager.STREAM_VOICE_CALL
        else -> AudioManager.STREAM_MUSIC
    }

    private fun safePkg(raw: String): String = raw.replace(Regex("[^a-zA-Z0-9._]"), "")

    private fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(65536)
        FileInputStream(file).use { fis ->
            while (true) {
                val n = fis.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
