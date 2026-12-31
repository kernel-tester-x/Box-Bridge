package com.box.bridge.mcp

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.hardware.Sensor
import android.hardware.SensorManager
import android.hardware.camera2.CameraManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.RingtoneManager
import android.net.Uri
import android.os.Environment
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.MediaStore
import android.util.Base64
import com.box.bridge.service.BridgeAccessibilityService
import com.box.bridge.shell.ShellEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Box Bridge v2.0.0 — 150 granular Android Power Tools (bringing total to 265 real tools):
 * Smart Vision & Gestures, App Dev / 120Hz QA / Local AI Profiling, Daily Hardware Toggles,
 * Communication & App Shortcuts, Notifications / Calls / Media, Power File & Archive Manager,
 * Network / Wi-Fi / VPN Diagnostics, Package & Activity Manager, Settings / Content / Binder,
 * and On-Phone Macro Runner + Persistent KV Store.
 */
object BridgePowerTools {

    private const val PREFS_MACROS = "box_bridge_macros_v2"
    private const val PREFS_KV = "box_bridge_kv_v2"
    @Volatile
    private var lastUiSnapshot: Set<String> = emptySet()

    private fun JsonObject.str(key: String): String =
        (this[key] as? JsonPrimitive)?.content ?: ""

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.content?.toIntOrNull()

    private fun JsonObject.long(key: String): Long? =
        (this[key] as? JsonPrimitive)?.content?.toLongOrNull()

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

    val ALL_POWER_TOOL_NAMES: List<String> = listOf(
        // 1. Smart Vision & Gestures (15)
        "screenshot_crop", "record_screen", "scroll_until_text", "tap_percent", "swipe_percent",
        "long_press_xy", "double_tap_xy", "drag_and_drop", "pinch_zoom", "ui_tree_diff",
        "get_focused_element", "list_clickable_elements", "list_text_fields", "tap_by_index", "get_screen_orientation",
        // 2. App Dev, 120Hz QA & Local AI Profiling (18)
        "measure_app_startup", "dump_frame_stats", "reset_frame_stats", "heap_dump_summary", "list_local_models",
        "toggle_layout_bounds", "toggle_gpu_overdraw", "set_animation_scale", "get_animation_scale", "backup_apk",
        "clear_app_data", "uninstall_app", "disable_app", "enable_app", "suspend_app",
        "unsuspend_app", "get_anr_traces", "get_usage_stats",
        // 3. Daily Hardware & System Toggles (16)
        "torch_toggle", "dark_mode_toggle", "get_dark_mode", "dnd_toggle", "get_dnd_status",
        "battery_saver_toggle", "get_battery_saver", "location_toggle", "get_location_status", "set_refresh_rate",
        "get_refresh_rate", "nfc_toggle", "hotspot_status", "set_auto_brightness", "set_stay_awake", "reboot_device",
        // 4. Communication, Social & App Shortcuts (15)
        "open_camera", "open_video_camera", "dial_number", "call_number", "compose_sms",
        "compose_email", "open_whatsapp_chat", "open_instagram_profile", "open_youtube_search", "open_maps_search",
        "open_maps_navigate", "open_play_store", "open_calendar_event", "add_contact_intent", "web_search_intent",
        // 5. Notifications, Calls & Media Control (12)
        "list_active_notifications_detailed", "dismiss_notification", "snooze_notification", "get_ringer_mode", "set_ringer_mode",
        "get_media_session", "toggle_speakerphone", "toggle_mic_mute", "get_audio_devices", "play_notification_sound",
        "get_call_state", "end_call",
        // 6. Power File, Archive & Download Manager (15)
        "http_download_to_sdcard", "zip_files", "unzip_file", "file_tail", "file_head",
        "file_grep", "file_append", "file_hash", "file_base64_read", "file_base64_write",
        "list_downloads", "list_recent_photos", "scan_media_file", "disk_usage_breakdown", "clean_temp_files",
        // 7. Network, Wi-Fi, VPN & ADB Diagnostics (14)
        "wifi_scan_results", "wifi_saved_networks", "wifi_connect", "wifi_disconnect", "get_network_interfaces",
        "get_routing_table", "get_open_ports", "get_vpn_status", "get_mobile_signal", "get_data_usage",
        "set_private_dns", "get_private_dns", "http_post_json", "get_public_ip",
        // 8. Package, Permissions & Activity Manager (15)
        "list_app_permissions", "list_app_activities", "get_apk_path", "get_app_version", "list_disabled_apps",
        "list_system_apps", "list_third_party_apps", "set_app_standby_bucket", "get_app_standby_bucket", "whitelist_battery_opt",
        "unwhitelist_battery_opt", "list_battery_whitelist", "trim_app_memory", "kill_background_processes", "list_recent_tasks",
        // 9. Settings, Content Providers & System Services (15)
        "settings_get", "settings_put", "settings_list", "content_query", "content_insert",
        "content_delete", "service_list", "cmd_exec", "dumpsys_service", "get_prop",
        "set_prop", "get_uptime", "get_datetime", "get_locale", "get_keyboard_list",
        // 10. On-Phone Macros, Persistent KV Store & Helpers (15)
        "macro_save", "macro_list", "macro_get", "macro_delete", "macro_run",
        "kv_set", "kv_get", "kv_list", "kv_delete", "sleep_ms",
        "set_keyboard", "hide_keyboard", "is_keyboard_visible", "get_sensors_list", "get_storage_volumes",
    )

    suspend fun execute(context: Context, name: String, args: JsonObject): ToolResult? = withContext(Dispatchers.IO) {
        when (name) {
            // ── 1. Smart Vision & Gestures ──────────────────────────────────
            "screenshot_crop" -> {
                val x = args.int("x") ?: 0
                val y = args.int("y") ?: 0
                val w = args.int("width") ?: args.int("w") ?: 500
                val h = args.int("height") ?: args.int("h") ?: 500
                val tmp = File(context.cacheDir, "crop_src.png")
                val cap = ShellEngine.exec("screencap -p '${tmp.absolutePath}'", 10)
                if (cap.exitCode != 0 || !tmp.exists()) {
                    return@withContext ToolResult.text("screencap failed: ${cap.stderr}", isError = true)
                }
                val bmp = BitmapFactory.decodeFile(tmp.absolutePath)
                    ?: return@withContext ToolResult.text("failed to decode screenshot", isError = true)
                val sx = x.coerceIn(0, (bmp.width - 1).coerceAtLeast(0))
                val sy = y.coerceIn(0, (bmp.height - 1).coerceAtLeast(0))
                val cw = w.coerceIn(1, (bmp.width - sx).coerceAtLeast(1))
                val ch = h.coerceIn(1, (bmp.height - sy).coerceAtLeast(1))
                val cropped = Bitmap.createBitmap(bmp, sx, sy, cw, ch)
                val baos = ByteArrayOutputStream()
                cropped.compress(Bitmap.CompressFormat.JPEG, 82, baos)
                bmp.recycle()
                cropped.recycle()
                tmp.delete()
                val b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
                ToolResult(
                    content = listOf(
                        buildJsonObject {
                            put("type", "image")
                            put("data", b64)
                            put("mimeType", "image/jpeg")
                        },
                        buildJsonObject {
                            put("type", "text")
                            put("text", "Cropped ${cw}x${ch} at ($sx,$sy)")
                        },
                    ),
                )
            }
            "record_screen" -> {
                val secs = (args.int("seconds") ?: 5).coerceIn(1, 30)
                val outPath = args.str("path").ifBlank { "/sdcard/Download/box_rec_${System.currentTimeMillis()}.mp4" }
                val res = ShellEngine.exec("screenrecord --time-limit $secs --bit-rate 4000000 '$outPath'", secs + 8)
                ToolResult.text("Recorded ${secs}s -> $outPath (exit=${res.exitCode})", isError = res.exitCode != 0)
            }
            "scroll_until_text" -> {
                val query = args.str("text").ifBlank { args.str("query") }
                if (query.isBlank()) return@withContext ToolResult.text("text is required", isError = true)
                val maxScrolls = (args.int("max_scrolls") ?: 6).coerceIn(1, 15)
                val dir = args.str("direction").ifBlank { "down" }
                val a11y = BridgeAccessibilityService.instance
                    ?: return@withContext ToolResult.text("Accessibility service not connected", isError = true)
                for (attempt in 0..maxScrolls) {
                    val match = a11y.dumpNodes().firstOrNull {
                        it.text.contains(query, ignoreCase = true) || it.desc.contains(query, ignoreCase = true)
                    }
                    if (match != null) {
                        return@withContext ToolResult.text(
                            "Found '${match.text.ifBlank { match.desc }}' at (${match.cx},${match.cy}) after $attempt scrolls",
                        )
                    }
                    if (attempt < maxScrolls) {
                        if (!a11y.scrollDirection(dir)) {
                            if (dir == "up") ShellEngine.exec("input swipe 540 500 540 1600 180", 5)
                            else ShellEngine.exec("input swipe 540 1600 540 500 180", 5)
                        }
                        delay(350)
                    }
                }
                val visible = a11y.dumpNodes().mapNotNull { it.text.ifBlank { it.desc }.takeIf { s -> s.isNotBlank() } }.distinct().take(12)
                ToolResult.text("'$query' not found after $maxScrolls scrolls. Hint - visible now: ${visible.joinToString(" | ")}", isError = true)
            }
            "tap_percent" -> {
                val dm = context.resources.displayMetrics
                val xPct = (args.float("x_pct") ?: args.float("x") ?: 50f).coerceIn(0f, 100f)
                val yPct = (args.float("y_pct") ?: args.float("y") ?: 50f).coerceIn(0f, 100f)
                val px = (dm.widthPixels * xPct / 100f).toInt()
                val py = (dm.heightPixels * yPct / 100f).toInt()
                sh("input tap $px $py")
            }
            "swipe_percent" -> {
                val dm = context.resources.displayMetrics
                val x1 = (dm.widthPixels * (args.float("x1_pct") ?: 50f) / 100f).toInt()
                val y1 = (dm.heightPixels * (args.float("y1_pct") ?: 75f) / 100f).toInt()
                val x2 = (dm.widthPixels * (args.float("x2_pct") ?: 50f) / 100f).toInt()
                val y2 = (dm.heightPixels * (args.float("y2_pct") ?: 25f) / 100f).toInt()
                val dur = (args.int("duration_ms") ?: 250).coerceIn(50, 3000)
                sh("input swipe $x1 $y1 $x2 $y2 $dur")
            }
            "long_press_xy" -> {
                val x = args.int("x") ?: return@withContext ToolResult.text("x required", isError = true)
                val y = args.int("y") ?: return@withContext ToolResult.text("y required", isError = true)
                val dur = (args.int("duration_ms") ?: 800).coerceIn(300, 5000)
                sh("input swipe $x $y $x $y $dur")
            }
            "double_tap_xy" -> {
                val x = args.int("x") ?: return@withContext ToolResult.text("x required", isError = true)
                val y = args.int("y") ?: return@withContext ToolResult.text("y required", isError = true)
                sh("input tap $x $y && sleep 0.08 && input tap $x $y")
            }
            "drag_and_drop" -> {
                val x1 = args.int("x1") ?: return@withContext ToolResult.text("x1 required", isError = true)
                val y1 = args.int("y1") ?: return@withContext ToolResult.text("y1 required", isError = true)
                val x2 = args.int("x2") ?: return@withContext ToolResult.text("x2 required", isError = true)
                val y2 = args.int("y2") ?: return@withContext ToolResult.text("y2 required", isError = true)
                val dur = (args.int("duration_ms") ?: 600).coerceIn(100, 5000)
                sh("input draganddrop $x1 $y1 $x2 $y2 $dur")
            }
            "pinch_zoom" -> {
                val mode = args.str("mode").ifBlank { "in" }.lowercase()
                val dm = context.resources.displayMetrics
                val cx = dm.widthPixels / 2
                val cy = dm.heightPixels / 2
                if (mode == "in") {
                    sh("input swipe $cx ${cy - 80} $cx ${cy - 320} 250")
                } else {
                    sh("input swipe $cx ${cy - 320} $cx ${cy - 80} 250")
                }
            }
            "ui_tree_diff" -> {
                val a11y = BridgeAccessibilityService.instance
                    ?: return@withContext ToolResult.text("Accessibility service not connected", isError = true)
                val current = a11y.dumpNodes()
                    .mapNotNull { it.text.ifBlank { it.desc }.takeIf { s -> s.isNotBlank() } }
                    .toSet()
                val added = (current - lastUiSnapshot).take(30)
                val removed = (lastUiSnapshot - current).take(30)
                lastUiSnapshot = current
                ToolResult.text(
                    "UI diff (total=${current.size}):\n+ Added (${added.size}): ${added.joinToString(" | ")}\n- Removed (${removed.size}): ${removed.joinToString(" | ")}",
                )
            }
            "get_focused_element" -> {
                val a11y = BridgeAccessibilityService.instance
                    ?: return@withContext ToolResult.text("Accessibility service not connected", isError = true)
                val editable = a11y.dumpNodes().filter { it.editable }
                if (editable.isEmpty()) ToolResult.text("No editable/focused text fields found on screen")
                else ToolResult.text(editable.joinToString("\n") { "[${it.cls.substringAfterLast('.')}] '${it.text}' desc='${it.desc}' @(${it.cx},${it.cy})" })
            }
            "list_clickable_elements" -> {
                val a11y = BridgeAccessibilityService.instance
                    ?: return@withContext ToolResult.text("Accessibility service not connected", isError = true)
                val nodes = a11y.dumpNodes().filter { it.clickable }
                ToolResult.text(
                    nodes.take(60).mapIndexed { i, n ->
                        val label = n.text.ifBlank { n.desc }.ifBlank { n.resId.substringAfterLast('/') }.ifBlank { n.cls.substringAfterLast('.') }
                        "[$i] $label @(${n.cx},${n.cy})"
                    }.joinToString("\n").ifBlank { "No clickable nodes" },
                )
            }
            "list_text_fields" -> {
                val a11y = BridgeAccessibilityService.instance
                    ?: return@withContext ToolResult.text("Accessibility service not connected", isError = true)
                val fields = a11y.dumpNodes().filter { it.editable }
                ToolResult.text(
                    fields.mapIndexed { i, n ->
                        "[$i] '${n.text}' hint='${n.desc}' id='${n.resId.substringAfterLast('/')}' @(${n.cx},${n.cy})"
                    }.joinToString("\n").ifBlank { "No text fields on screen" },
                )
            }
            "tap_by_index" -> {
                val idx = args.int("index") ?: return@withContext ToolResult.text("index required", isError = true)
                val a11y = BridgeAccessibilityService.instance
                    ?: return@withContext ToolResult.text("Accessibility service not connected", isError = true)
                val nodes = a11y.dumpNodes().filter { it.clickable }
                val target = nodes.getOrNull(idx)
                    ?: return@withContext ToolResult.text("index $idx out of range (0..${nodes.size - 1})", isError = true)
                sh("input tap ${target.cx} ${target.cy}")
            }
            "get_screen_orientation" -> sh("dumpsys input | grep -E 'SurfaceOrientation|Viewport' | head -n 8")

            // ── 2. App Dev, 120Hz QA & Local AI Profiling ───────────────────
            "measure_app_startup" -> {
                val pkg = safePkg(args.str("package"))
                if (pkg.isBlank()) return@withContext ToolResult.text("package required", isError = true)
                val cold = args.bool("cold") ?: true
                val flag = if (cold) "-S" else ""
                sh("COMP=$(cmd package resolve-activity --brief $pkg | tail -n 1); am start -W $flag -n \"\$COMP\"", 20)
            }
            "dump_frame_stats" -> {
                val pkg = safePkg(args.str("package"))
                if (pkg.isBlank()) return@withContext ToolResult.text("package required", isError = true)
                sh("dumpsys gfxinfo $pkg | grep -E 'Total frames|Janky frames|percentile|Number Missed|Number High|HISTOGRAM' | head -n 25")
            }
            "reset_frame_stats" -> {
                val pkg = safePkg(args.str("package"))
                if (pkg.isBlank()) return@withContext ToolResult.text("package required", isError = true)
                sh("dumpsys gfxinfo $pkg reset")
            }
            "heap_dump_summary" -> {
                val pkg = safePkg(args.str("package"))
                if (pkg.isBlank()) return@withContext ToolResult.text("package required", isError = true)
                sh("dumpsys meminfo $pkg | head -n 45")
            }
            "list_local_models" -> {
                val exts = setOf("gguf", "litertlm", "task", "onnx", "tflite", "bin", "safetensors")
                val roots = listOf(
                    Environment.getExternalStorageDirectory(),
                    File("/sdcard/Download"),
                    File("/sdcard/Models"),
                ).distinctBy { it.absolutePath }
                val found = mutableListOf<String>()
                fun scan(dir: File, depth: Int) {
                    if (depth > 4 || found.size >= 80 || !dir.exists()) return
                    dir.listFiles()?.forEach { f ->
                        if (f.isDirectory && !f.name.startsWith(".") && f.name != "Android") {
                            scan(f, depth + 1)
                        } else if (f.isFile && f.extension.lowercase() in exts && f.length() > 1_000_000L) {
                            val mb = f.length() / (1024 * 1024)
                            found.add("${f.absolutePath} (${mb} MB)")
                        }
                    }
                }
                roots.forEach { scan(it, 0) }
                ToolResult.text(
                    if (found.isEmpty()) "No local AI model files (.gguf/.litertlm/.task/.onnx) found in /sdcard"
                    else "Local AI Models (${found.size}):\n" + found.distinct().joinToString("\n"),
                )
            }
            "toggle_layout_bounds" -> {
                val on = args.bool("enabled") ?: true
                sh("setprop debug.layout $on && service call activity 1599295570")
            }
            "toggle_gpu_overdraw" -> {
                val on = args.bool("enabled") ?: true
                sh("setprop debug.hwui.overdraw ${if (on) "show" else "false"} && service call activity 1599295570")
            }
            "set_animation_scale" -> {
                val scale = (args.float("scale") ?: 1.0f).coerceIn(0f, 5f)
                sh(
                    "settings put global window_animation_scale $scale && " +
                        "settings put global transition_animation_scale $scale && " +
                        "settings put global animator_duration_scale $scale",
                )
            }
            "get_animation_scale" -> sh(
                "echo window=$(settings get global window_animation_scale) " +
                    "transition=$(settings get global transition_animation_scale) " +
                    "animator=$(settings get global animator_duration_scale)",
            )
            "backup_apk" -> {
                val pkg = safePkg(args.str("package"))
                if (pkg.isBlank()) return@withContext ToolResult.text("package required", isError = true)
                val dest = args.str("dest").ifBlank { "/sdcard/Download/${pkg}.apk" }
                sh("SRC=$(pm path $pkg | head -n 1 | cut -d: -f2); cp \"\$SRC\" '$dest' && ls -lh '$dest'")
            }
            "clear_app_data" -> {
                val pkg = safePkg(args.str("package"))
                if (pkg.isBlank()) return@withContext ToolResult.text("package required", isError = true)
                sh("pm clear $pkg")
            }
            "uninstall_app" -> {
                val pkg = safePkg(args.str("package"))
                if (pkg.isBlank()) return@withContext ToolResult.text("package required", isError = true)
                sh("pm uninstall $pkg")
            }
            "disable_app" -> {
                val pkg = safePkg(args.str("package"))
                if (pkg.isBlank()) return@withContext ToolResult.text("package required", isError = true)
                sh("pm disable-user --user 0 $pkg")
            }
            "enable_app" -> {
                val pkg = safePkg(args.str("package"))
                if (pkg.isBlank()) return@withContext ToolResult.text("package required", isError = true)
                sh("pm enable $pkg")
            }
            "suspend_app" -> {
                val pkg = safePkg(args.str("package"))
                if (pkg.isBlank()) return@withContext ToolResult.text("package required", isError = true)
                sh("pm suspend $pkg")
            }
            "unsuspend_app" -> {
                val pkg = safePkg(args.str("package"))
                if (pkg.isBlank()) return@withContext ToolResult.text("package required", isError = true)
                sh("pm unsuspend $pkg")
            }
            "get_anr_traces" -> sh("dumpsys dropbox --print data_app_anr | tail -n 80")
            "get_usage_stats" -> sh("dumpsys usagestats | grep -E 'package=.*totalTimeUsed=' | head -n 40")

            // ── 3. Daily Hardware & System Toggles ──────────────────────────
            "torch_toggle" -> {
                val on = args.bool("enabled") ?: true
                runCatching {
                    val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
                    val camId = cm.cameraIdList.firstOrNull() ?: error("No camera found")
                    cm.setTorchMode(camId, on)
                    ToolResult.text("Flashlight ${if (on) "ON" else "OFF"}")
                }.getOrElse { ToolResult.text("Flashlight error: ${it.message}", isError = true) }
            }
            "dark_mode_toggle" -> {
                val mode = args.str("mode").ifBlank { if (args.bool("enabled") == false) "no" else "yes" }
                sh("cmd uimode night $mode")
            }
            "get_dark_mode" -> sh("cmd uimode night")
            "dnd_toggle" -> {
                val mode = args.str("mode").ifBlank { if (args.bool("enabled") == false) "off" else "on" }
                sh("cmd notification set_dnd $mode")
            }
            "get_dnd_status" -> sh("settings get global zen_mode")
            "battery_saver_toggle" -> {
                val on = if (args.bool("enabled") == false) 0 else 1
                sh("settings put global low_power $on")
            }
            "get_battery_saver" -> sh("settings get global low_power")
            "location_toggle" -> {
                val on = if (args.bool("enabled") == false) 0 else 3
                sh("settings put secure location_mode $on")
            }
            "get_location_status" -> sh("settings get secure location_mode")
            "set_refresh_rate" -> {
                val hz = (args.int("hz") ?: 120).coerceIn(60, 144)
                val lockMin = args.bool("lock_min") ?: false
                val minHz = if (lockMin) hz else 60
                sh("settings put system peak_refresh_rate $hz.0 && settings put system min_refresh_rate $minHz.0")
            }
            "get_refresh_rate" -> sh(
                "echo peak=$(settings get system peak_refresh_rate) min=$(settings get system min_refresh_rate)",
            )
            "nfc_toggle" -> sh("svc nfc ${if (args.bool("enabled") == false) "disable" else "enable"}")
            "hotspot_status" -> sh("dumpsys wifi | grep -iE 'SoftAp|tethered' | head -n 10")
            "set_auto_brightness" -> sh("settings put system screen_brightness_mode ${if (args.bool("enabled") == false) 0 else 1}")
            "set_stay_awake" -> {
                val mode = args.str("mode").ifBlank { if (args.bool("enabled") == false) "false" else "usb" }
                sh("svc power stayon $mode")
            }
            "reboot_device" -> {
                val mode = args.str("mode").ifBlank { "" }
                if (mode.isBlank()) sh("svc power reboot") else sh("svc power reboot $mode")
            }

            // ── 4. Communication, Social & App Shortcuts ────────────────────
            "open_camera" -> startNativeIntent(context, Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))
            "open_video_camera" -> startNativeIntent(context, Intent(MediaStore.INTENT_ACTION_VIDEO_CAMERA))
            "dial_number" -> {
                val num = args.str("number")
                if (num.isBlank()) return@withContext ToolResult.text("number required", isError = true)
                startNativeIntent(context, Intent(Intent.ACTION_DIAL, Uri.parse("tel:$num")))
            }
            "call_number" -> {
                val num = args.str("number").replace(Regex("[^0-9+*#]"), "")
                if (num.isBlank()) return@withContext ToolResult.text("number required", isError = true)
                sh("am start -a android.intent.action.CALL -d tel:$num")
            }
            "compose_sms" -> {
                val num = args.str("number")
                val body = args.str("body").ifBlank { args.str("message") }
                val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$num")).apply {
                    putExtra("sms_body", body)
                }
                startNativeIntent(context, intent)
            }
            "compose_email" -> {
                val to = args.str("to")
                val subject = args.str("subject")
                val body = args.str("body")
                val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$to")).apply {
                    putExtra(Intent.EXTRA_SUBJECT, subject)
                    putExtra(Intent.EXTRA_TEXT, body)
                }
                startNativeIntent(context, intent)
            }
            "open_whatsapp_chat" -> {
                val phone = args.str("phone").replace(Regex("[^0-9]"), "")
                val text = URLEncoder.encode(args.str("text").ifBlank { args.str("message") }, "UTF-8")
                val url = if (text.isNotBlank()) "https://wa.me/$phone?text=$text" else "https://wa.me/$phone"
                startNativeIntent(context, Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            }
            "open_instagram_profile" -> {
                val user = args.str("username").trimStart('@')
                if (user.isBlank()) return@withContext ToolResult.text("username required", isError = true)
                startNativeIntent(context, Intent(Intent.ACTION_VIEW, Uri.parse("https://instagram.com/$user")))
            }
            "open_youtube_search" -> {
                val q = URLEncoder.encode(args.str("query"), "UTF-8")
                startNativeIntent(context, Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=$q")))
            }
            "open_maps_search" -> {
                val q = URLEncoder.encode(args.str("query"), "UTF-8")
                startNativeIntent(context, Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=$q")))
            }
            "open_maps_navigate" -> {
                val dest = URLEncoder.encode(args.str("destination").ifBlank { args.str("query") }, "UTF-8")
                startNativeIntent(context, Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=$dest")))
            }
            "open_play_store" -> {
                val pkg = safePkg(args.str("package"))
                val q = args.str("query")
                val uri = if (pkg.isNotBlank()) "market://details?id=$pkg" else "market://search?q=${URLEncoder.encode(q, "UTF-8")}"
                startNativeIntent(context, Intent(Intent.ACTION_VIEW, Uri.parse(uri)))
            }
            "open_calendar_event" -> {
                val title = args.str("title").ifBlank { "Event" }
                val startMs = args.long("start_ms") ?: (System.currentTimeMillis() + 3600_000L)
                val endMs = args.long("end_ms") ?: (startMs + 3600_000L)
                val intent = Intent(Intent.ACTION_INSERT).apply {
                    data = CalendarContract.Events.CONTENT_URI
                    putExtra(CalendarContract.Events.TITLE, title)
                    putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMs)
                    putExtra(CalendarContract.EXTRA_EVENT_END_TIME, endMs)
                }
                startNativeIntent(context, intent)
            }
            "add_contact_intent" -> {
                val intent = Intent(ContactsContract.Intents.Insert.ACTION).apply {
                    type = ContactsContract.RawContacts.CONTENT_TYPE
                    putExtra(ContactsContract.Intents.Insert.NAME, args.str("name"))
                    putExtra(ContactsContract.Intents.Insert.PHONE, args.str("phone"))
                    putExtra(ContactsContract.Intents.Insert.EMAIL, args.str("email"))
                }
                startNativeIntent(context, intent)
            }
            "web_search_intent" -> {
                val q = args.str("query")
                val intent = Intent(Intent.ACTION_WEB_SEARCH).apply {
                    putExtra("query", q)
                }
                startNativeIntent(context, intent)
            }

            // ── 5. Notifications, Calls & Media Control ─────────────────────
            "list_active_notifications_detailed" ->
                sh("dumpsys notification --noredact | grep -E 'NotificationRecord|android.title=|android.text=|key=' | head -n 80")
            "dismiss_notification" -> {
                val key = args.str("key")
                if (key.isBlank()) sh("service call notification 1")
                else sh("cmd notification cancel '$key'")
            }
            "snooze_notification" -> {
                val key = args.str("key")
                val mins = (args.int("minutes") ?: 30).coerceIn(1, 240)
                if (key.isBlank()) return@withContext ToolResult.text("key required", isError = true)
                sh("cmd notification snooze '$key' ${mins * 60_000L}")
            }
            "get_ringer_mode" -> {
                val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val mode = when (am.ringerMode) {
                    AudioManager.RINGER_MODE_SILENT -> "silent"
                    AudioManager.RINGER_MODE_VIBRATE -> "vibrate"
                    else -> "normal"
                }
                ToolResult.text("ringer_mode=$mode")
            }
            "set_ringer_mode" -> {
                val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val mode = when (args.str("mode").lowercase()) {
                    "silent" -> AudioManager.RINGER_MODE_SILENT
                    "vibrate" -> AudioManager.RINGER_MODE_VIBRATE
                    else -> AudioManager.RINGER_MODE_NORMAL
                }
                runCatching {
                    am.ringerMode = mode
                    ToolResult.text("ringer_mode set to ${args.str("mode").ifBlank { "normal" }}")
                }.getOrElse { ToolResult.text("ringer_mode failed: ${it.message}", isError = true) }
            }
            "get_media_session" -> sh("dumpsys media_session | grep -E 'package=|state=PlaybackState|description=' | head -n 25")
            "toggle_speakerphone" -> {
                val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val on = args.bool("enabled") ?: !am.isSpeakerphoneOn
                @Suppress("DEPRECATION")
                am.isSpeakerphoneOn = on
                ToolResult.text("speakerphone=$on")
            }
            "toggle_mic_mute" -> {
                val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val on = args.bool("enabled") ?: !am.isMicrophoneMute
                am.isMicrophoneMute = on
                ToolResult.text("mic_mute=$on")
            }
            "get_audio_devices" -> {
                val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val devs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { d ->
                    val type = when (d.type) {
                        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Speaker"
                        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth A2DP"
                        AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth SCO"
                        AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "Wired"
                        AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE -> "USB Audio"
                        else -> "Type(${d.type})"
                    }
                    "$type: ${d.productName}"
                }.distinct()
                ToolResult.text("Audio Outputs (${devs.size}):\n" + devs.joinToString("\n"))
            }
            "play_notification_sound" -> {
                runCatching {
                    val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                    val ringtone = RingtoneManager.getRingtone(context, uri)
                    ringtone.play()
                    ToolResult.text("Played notification chime")
                }.getOrElse { ToolResult.text("Chime failed: ${it.message}", isError = true) }
            }
            "get_call_state" -> sh("dumpsys telephony.registry | grep -E 'mCallState|mCallIncomingNumber' | head -n 6")
            "end_call" -> sh("input keyevent KEYCODE_ENDCALL")

            // ── 6. Power File, Archive & Download Manager ───────────────────
            "http_download_to_sdcard" -> {
                val urlStr = args.str("url")
                if (urlStr.isBlank()) return@withContext ToolResult.text("url required", isError = true)
                val filename = args.str("filename").ifBlank { urlStr.substringAfterLast('/').substringBefore('?').ifBlank { "download.bin" } }
                val dest = File("/sdcard/Download", filename)
                runCatching {
                    val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 15_000
                        readTimeout = 60_000
                        instanceFollowRedirects = true
                    }
                    conn.inputStream.use { inp ->
                        FileOutputStream(dest).use { out -> inp.copyTo(out) }
                    }
                    ToolResult.text("Downloaded ${dest.length()} bytes -> ${dest.absolutePath}")
                }.getOrElse { ToolResult.text("Download failed: ${it.message}", isError = true) }
            }
            "zip_files" -> {
                val srcPath = args.str("src")
                val destPath = args.str("dest").ifBlank { "$srcPath.zip" }
                val src = File(srcPath)
                if (!src.exists()) return@withContext ToolResult.text("src not found: $srcPath", isError = true)
                runCatching {
                    ZipOutputStream(FileOutputStream(destPath)).use { zos ->
                        val files = if (src.isDirectory) src.walkTopDown().filter { it.isFile }.toList() else listOf(src)
                        files.forEach { f ->
                            val entryName = if (src.isDirectory) f.relativeTo(src).path else f.name
                            zos.putNextEntry(ZipEntry(entryName))
                            FileInputStream(f).use { it.copyTo(zos) }
                            zos.closeEntry()
                        }
                    }
                    ToolResult.text("Zipped -> $destPath (${File(destPath).length()} bytes)")
                }.getOrElse { ToolResult.text("Zip failed: ${it.message}", isError = true) }
            }
            "unzip_file" -> {
                val srcPath = args.str("src")
                val destDir = File(args.str("dest").ifBlank { srcPath.removeSuffix(".zip") })
                if (!File(srcPath).exists()) return@withContext ToolResult.text("zip not found: $srcPath", isError = true)
                runCatching {
                    destDir.mkdirs()
                    var count = 0
                    ZipInputStream(FileInputStream(srcPath)).use { zis ->
                        var entry = zis.nextEntry
                        while (entry != null) {
                            val outFile = File(destDir, entry.name)
                            if (entry.isDirectory) outFile.mkdirs()
                            else {
                                outFile.parentFile?.mkdirs()
                                FileOutputStream(outFile).use { zis.copyTo(it) }
                                count++
                            }
                            zis.closeEntry()
                            entry = zis.nextEntry
                        }
                    }
                    ToolResult.text("Extracted $count files -> ${destDir.absolutePath}")
                }.getOrElse { ToolResult.text("Unzip failed: ${it.message}", isError = true) }
            }
            "file_tail" -> {
                val p = args.str("path")
                val lines = (args.int("lines") ?: 50).coerceIn(1, 500)
                sh("tail -n $lines '$p'")
            }
            "file_head" -> {
                val p = args.str("path")
                val lines = (args.int("lines") ?: 50).coerceIn(1, 500)
                sh("head -n $lines '$p'")
            }
            "file_grep" -> {
                val pattern = args.str("pattern").ifBlank { args.str("query") }
                val path = args.str("path")
                if (pattern.isBlank() || path.isBlank()) return@withContext ToolResult.text("pattern and path required", isError = true)
                sh("grep -rn '$pattern' '$path' | head -n 60")
            }
            "file_append" -> {
                val path = args.str("path")
                val content = args.str("content")
                runCatching {
                    File(path).appendText(content)
                    ToolResult.text("Appended ${content.length} chars to $path")
                }.getOrElse { ToolResult.text("Append failed: ${it.message}", isError = true) }
            }
            "file_hash" -> {
                val f = File(args.str("path"))
                if (!f.exists()) return@withContext ToolResult.text("not found: ${f.path}", isError = true)
                ToolResult.text("SHA-256: ${digest(f, "SHA-256")}\nMD5: ${digest(f, "MD5")}\nSize: ${f.length()} bytes")
            }
            "file_base64_read" -> {
                val f = File(args.str("path"))
                if (!f.exists()) return@withContext ToolResult.text("not found: ${f.path}", isError = true)
                if (f.length() > 512_000) return@withContext ToolResult.text("File > 512KB; use http or split", isError = true)
                ToolResult.text(Base64.encodeToString(f.readBytes(), Base64.NO_WRAP))
            }
            "file_base64_write" -> {
                val path = args.str("path")
                val b64 = args.str("base64")
                runCatching {
                    val bytes = Base64.decode(b64, Base64.DEFAULT)
                    val f = File(path)
                    f.parentFile?.mkdirs()
                    f.writeBytes(bytes)
                    ToolResult.text("Wrote ${bytes.size} bytes -> $path")
                }.getOrElse { ToolResult.text("Write failed: ${it.message}", isError = true) }
            }
            "list_downloads" -> sh("ls -lt /sdcard/Download | head -n 40")
            "list_recent_photos" -> sh("ls -lt /sdcard/DCIM/Camera /sdcard/Pictures/Screenshots 2>/dev/null | head -n 40")
            "scan_media_file" -> {
                val p = args.str("path")
                sh("am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d 'file://$p'")
            }
            "disk_usage_breakdown" -> sh("du -sh /sdcard/* 2>/dev/null | sort -hr | head -n 30")
            "clean_temp_files" -> {
                var removed = 0
                context.cacheDir.listFiles()?.forEach { if (it.name.startsWith("crop_") || it.name.endsWith(".tmp")) { if (it.delete()) removed++ } }
                ToolResult.text("Cleaned $removed temp files")
            }

            // ── 7. Network, Wi-Fi, VPN & ADB Diagnostics ────────────────────
            "wifi_scan_results" -> sh("cmd wifi list-scan-results | head -n 40")
            "wifi_saved_networks" -> sh("cmd wifi list-networks | head -n 40")
            "wifi_connect" -> {
                val ssid = args.str("ssid")
                val type = args.str("security").ifBlank { "wpa2" }
                val pass = args.str("password")
                if (ssid.isBlank()) return@withContext ToolResult.text("ssid required", isError = true)
                sh("cmd wifi connect-network '$ssid' $type '$pass'")
            }
            "wifi_disconnect" -> sh("cmd wifi disconnect")
            "get_network_interfaces" -> sh("ip -brief addr show")
            "get_routing_table" -> sh("ip route show")
            "get_open_ports" -> sh("ss -tuln 2>/dev/null || netstat -tuln 2>/dev/null | head -n 40")
            "get_vpn_status" -> sh("dumpsys connectivity | grep -iE 'VPN|tun0|Active default' | head -n 15")
            "get_mobile_signal" -> sh("dumpsys telephony.registry | grep -iE 'mSignalStrength|mServiceState' | head -n 10")
            "get_data_usage" -> sh("dumpsys netstats | grep -E 'iface=|rb=|tb=' | head -n 30")
            "set_private_dns" -> {
                val host = args.str("hostname")
                if (host.isBlank()) sh("settings put global private_dns_mode opportunistic")
                else sh("settings put global private_dns_mode hostname && settings put global private_dns_specifier '$host'")
            }
            "get_private_dns" -> sh("echo mode=$(settings get global private_dns_mode) host=$(settings get global private_dns_specifier)")
            "http_post_json" -> {
                val urlStr = args.str("url")
                val body = args.str("body").ifBlank { "{}" }
                if (urlStr.isBlank()) return@withContext ToolResult.text("url required", isError = true)
                runCatching {
                    val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        doOutput = true
                        setRequestProperty("Content-Type", "application/json")
                        connectTimeout = 10_000
                        readTimeout = 15_000
                    }
                    conn.outputStream.use { it.write(body.toByteArray()) }
                    val code = conn.responseCode
                    val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                    val resp = stream?.bufferedReader()?.readText()?.take(4000) ?: ""
                    ToolResult.text("HTTP $code\n$resp", isError = code !in 200..299)
                }.getOrElse { ToolResult.text("POST failed: ${it.message}", isError = true) }
            }
            "get_public_ip" -> {
                runCatching {
                    val ip = URL("https://api.ipify.org").readText().trim()
                    ToolResult.text("public_ip=$ip")
                }.getOrElse { ToolResult.text("Public IP lookup failed: ${it.message}", isError = true) }
            }

            // ── 8. Package, Permissions & Activity Manager ──────────────────
            "list_app_permissions" -> {
                val pkg = safePkg(args.str("package"))
                if (pkg.isBlank()) return@withContext ToolResult.text("package required", isError = true)
                sh("dumpsys package $pkg | grep -E 'android.permission.*granted=' | head -n 60")
            }
            "list_app_activities" -> {
                val pkg = safePkg(args.str("package"))
                if (pkg.isBlank()) return@withContext ToolResult.text("package required", isError = true)
                sh("dumpsys package $pkg | grep -E '$pkg/\\.' | head -n 50")
            }
            "get_apk_path" -> {
                val pkg = safePkg(args.str("package"))
                if (pkg.isBlank()) return@withContext ToolResult.text("package required", isError = true)
                sh("pm path $pkg")
            }
            "get_app_version" -> {
                val pkg = safePkg(args.str("package"))
                if (pkg.isBlank()) return@withContext ToolResult.text("package required", isError = true)
                sh("dumpsys package $pkg | grep -E 'versionName|versionCode|firstInstallTime|lastUpdateTime' | head -n 8")
            }
            "list_disabled_apps" -> sh("pm list packages -d | sed 's/package://g' | sort")
            "list_system_apps" -> sh("pm list packages -s | sed 's/package://g' | sort | head -n 120")
            "list_third_party_apps" -> sh("pm list packages -3 | sed 's/package://g' | sort")
            "set_app_standby_bucket" -> {
                val pkg = safePkg(args.str("package"))
                val bucket = args.str("bucket").ifBlank { "active" }
                if (pkg.isBlank()) return@withContext ToolResult.text("package required", isError = true)
                sh("am set-standby-bucket $pkg $bucket")
            }
            "get_app_standby_bucket" -> {
                val pkg = safePkg(args.str("package"))
                if (pkg.isBlank()) return@withContext ToolResult.text("package required", isError = true)
                sh("am get-standby-bucket $pkg")
            }
            "whitelist_battery_opt" -> {
                val pkg = safePkg(args.str("package"))
                if (pkg.isBlank()) return@withContext ToolResult.text("package required", isError = true)
                sh("dumpsys deviceidle whitelist +$pkg")
            }
            "unwhitelist_battery_opt" -> {
                val pkg = safePkg(args.str("package"))
                if (pkg.isBlank()) return@withContext ToolResult.text("package required", isError = true)
                sh("dumpsys deviceidle whitelist -$pkg")
            }
            "list_battery_whitelist" -> sh("dumpsys deviceidle whitelist | head -n 60")
            "trim_app_memory" -> {
                val pkg = safePkg(args.str("package"))
                val level = args.str("level").ifBlank { "RUNNING_LOW" }
                if (pkg.isBlank()) return@withContext ToolResult.text("package required", isError = true)
                sh("am send-trim-memory $pkg $level")
            }
            "kill_background_processes" -> sh("am kill-all && echo 'Killed background processes'")
            "list_recent_tasks" -> sh("dumpsys activity recents | grep -E 'Recent #|realActivity=' | head -n 30")

            // ── 9. Settings, Content Providers & System Services ────────────
            "settings_get" -> {
                val ns = safeNs(args.str("namespace"))
                val key = args.str("key")
                if (key.isBlank()) return@withContext ToolResult.text("key required", isError = true)
                sh("settings get $ns '$key'")
            }
            "settings_put" -> {
                val ns = safeNs(args.str("namespace"))
                val key = args.str("key")
                val value = args.str("value")
                if (key.isBlank()) return@withContext ToolResult.text("key required", isError = true)
                sh("settings put $ns '$key' '$value'")
            }
            "settings_list" -> {
                val ns = safeNs(args.str("namespace"))
                val filter = args.str("filter")
                if (filter.isBlank()) sh("settings list $ns | head -n 80")
                else sh("settings list $ns | grep -i '$filter' | head -n 80")
            }
            "content_query" -> {
                val uri = args.str("uri")
                if (uri.isBlank()) return@withContext ToolResult.text("uri required", isError = true)
                val limit = (args.int("limit") ?: 40).coerceIn(1, 200)
                sh("content query --uri '$uri' | head -n $limit")
            }
            "content_insert" -> {
                val uri = args.str("uri")
                val binds = args.str("binds")
                if (uri.isBlank() || binds.isBlank()) return@withContext ToolResult.text("uri and binds required", isError = true)
                sh("content insert --uri '$uri' $binds")
            }
            "content_delete" -> {
                val uri = args.str("uri")
                val where = args.str("where")
                if (uri.isBlank()) return@withContext ToolResult.text("uri required", isError = true)
                if (where.isBlank()) sh("content delete --uri '$uri'") else sh("content delete --uri '$uri' --where '$where'")
            }
            "service_list" -> sh("service list | head -n 100")
            "cmd_exec" -> {
                val service = args.str("service")
                val cmdArgs = args.str("args")
                if (service.isBlank()) return@withContext ToolResult.text("service required", isError = true)
                sh("cmd $service $cmdArgs")
            }
            "dumpsys_service" -> {
                val service = args.str("service")
                val dumpArgs = args.str("args")
                val lines = (args.int("lines") ?: 80).coerceIn(10, 300)
                if (service.isBlank()) return@withContext ToolResult.text("service required", isError = true)
                sh("dumpsys $service $dumpArgs | head -n $lines")
            }
            "get_prop" -> {
                val key = args.str("key")
                if (key.isBlank()) return@withContext ToolResult.text("key required", isError = true)
                sh("getprop '$key'")
            }
            "set_prop" -> {
                val key = args.str("key")
                val value = args.str("value")
                if (key.isBlank()) return@withContext ToolResult.text("key required", isError = true)
                sh("setprop '$key' '$value'")
            }
            "get_uptime" -> sh("uptime")
            "get_datetime" -> sh("date '+%Y-%m-%d %H:%M:%S %Z'")
            "get_locale" -> sh("getprop persist.sys.locale")
            "get_keyboard_list" -> sh("ime list -s")

            // ── 10. On-Phone Macros, Persistent KV Store & Helpers ──────────
            "macro_save" -> {
                val macroName = args.str("name")
                val stepsJson = (args["steps"] as? JsonArray)?.toString() ?: args.str("steps")
                if (macroName.isBlank() || stepsJson.isBlank()) {
                    return@withContext ToolResult.text("name and steps (JSON array of {tool, args}) required", isError = true)
                }
                context.getSharedPreferences(PREFS_MACROS, Context.MODE_PRIVATE)
                    .edit().putString(macroName, stepsJson).apply()
                ToolResult.text("Saved macro '$macroName'")
            }
            "macro_list" -> {
                val all = context.getSharedPreferences(PREFS_MACROS, Context.MODE_PRIVATE).all
                if (all.isEmpty()) ToolResult.text("No saved macros yet. Use macro_save to create one.")
                else ToolResult.text("Saved Macros (${all.size}):\n" + all.keys.sorted().joinToString("\n"))
            }
            "macro_get" -> {
                val macroName = args.str("name")
                val raw = context.getSharedPreferences(PREFS_MACROS, Context.MODE_PRIVATE).getString(macroName, null)
                    ?: return@withContext ToolResult.text("Macro '$macroName' not found", isError = true)
                ToolResult.text(raw)
            }
            "macro_delete" -> {
                val macroName = args.str("name")
                context.getSharedPreferences(PREFS_MACROS, Context.MODE_PRIVATE).edit().remove(macroName).apply()
                ToolResult.text("Deleted macro '$macroName'")
            }
            "macro_run" -> {
                val macroName = args.str("name")
                val raw = context.getSharedPreferences(PREFS_MACROS, Context.MODE_PRIVATE).getString(macroName, null)
                    ?: return@withContext ToolResult.text("Macro '$macroName' not found", isError = true)
                val steps = runCatching { Json.parseToJsonElement(raw).jsonArray }.getOrNull()
                    ?: return@withContext ToolResult.text("Invalid macro JSON", isError = true)
                val log = StringBuilder("Macro '$macroName' (${steps.size} steps):\n")
                for ((i, el) in steps.withIndex()) {
                    val obj = el.jsonObject
                    val tool = (obj["tool"] as? JsonPrimitive)?.content ?: continue
                    val stepArgs = obj["args"]?.jsonObject ?: JsonObject(emptyMap())
                    val res = BridgeSuperTools.execute(context, tool, stepArgs)
                        ?: ToolResult.text("Unknown step tool: $tool", isError = true)
                    val firstText = (res.content.firstOrNull()?.get("text") as? JsonPrimitive)?.content?.take(120) ?: "ok"
                    log.append("${i + 1}. $tool -> ${if (res.isError) "ERR: " else ""}$firstText\n")
                }
                ToolResult.text(log.toString().trim())
            }
            "kv_set" -> {
                val k = args.str("key")
                val v = args.str("value")
                if (k.isBlank()) return@withContext ToolResult.text("key required", isError = true)
                context.getSharedPreferences(PREFS_KV, Context.MODE_PRIVATE).edit().putString(k, v).apply()
                ToolResult.text("Stored '$k'")
            }
            "kv_get" -> {
                val k = args.str("key")
                val v = context.getSharedPreferences(PREFS_KV, Context.MODE_PRIVATE).getString(k, null)
                    ?: return@withContext ToolResult.text("Key '$k' not found", isError = true)
                ToolResult.text(v)
            }
            "kv_list" -> {
                val all = context.getSharedPreferences(PREFS_KV, Context.MODE_PRIVATE).all
                ToolResult.text(if (all.isEmpty()) "KV store empty" else all.entries.joinToString("\n") { "${it.key}=${it.value}" })
            }
            "kv_delete" -> {
                val k = args.str("key")
                context.getSharedPreferences(PREFS_KV, Context.MODE_PRIVATE).edit().remove(k).apply()
                ToolResult.text("Deleted key '$k'")
            }
            "sleep_ms" -> {
                val ms = (args.long("ms") ?: 500L).coerceIn(10L, 15_000L)
                delay(ms)
                ToolResult.text("Slept ${ms}ms")
            }
            "set_keyboard" -> {
                val id = args.str("id")
                if (id.isBlank()) return@withContext ToolResult.text("id required", isError = true)
                sh("ime set '$id'")
            }
            "hide_keyboard" -> sh("input keyevent KEYCODE_ESCAPE")
            "is_keyboard_visible" -> sh("dumpsys input_method | grep -E 'mInputShown|mCurId' | head -n 4")
            "get_sensors_list" -> {
                val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
                val list = sm.getSensorList(Sensor.TYPE_ALL).map { "${it.name} (${it.vendor})" }
                ToolResult.text("Sensors (${list.size}):\n" + list.take(50).joinToString("\n"))
            }
            "get_storage_volumes" -> sh("df -h /data /sdcard 2>/dev/null")

            else -> null
        }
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
        ToolResult.text("Launched ${intent.action ?: intent.dataString}")
    }.getOrElse { ToolResult.text("Intent failed: ${it.message}", isError = true) }

    private fun safePkg(raw: String): String = raw.replace(Regex("[^a-zA-Z0-9._]"), "")

    private fun safeNs(raw: String): String = when (raw.lowercase()) {
        "secure" -> "secure"
        "global" -> "global"
        else -> "system"
    }

    private fun digest(file: File, algo: String): String {
        val md = MessageDigest.getInstance(algo)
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
