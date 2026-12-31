package com.box.bridge.mcp

import android.app.ActivityManager
import android.content.Context
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.BatteryManager
import android.os.Build
import android.util.Base64
import android.accessibilityservice.AccessibilityService
import com.box.bridge.service.BridgeAccessibilityService
import com.box.bridge.service.BridgeState
import com.box.bridge.shell.ShellEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit

data class ToolDescriptor(
    val name: String,
    val description: String,
    val inputSchema: JsonObject,
)

data class ToolResult(
    val content: List<JsonObject>,
    val isError: Boolean = false,
) {
    companion object {
        fun text(msg: String, isError: Boolean = false): ToolResult = ToolResult(
            content = listOf(
                buildJsonObject {
                    put("type", "text")
                    put("text", msg)
                }
            ),
            isError = isError,
        )
    }
}

class BridgeTools(private val context: Context) {

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    val descriptors: List<ToolDescriptor> = listOf(
        ToolDescriptor(
            name = "device_info",
            description = "Returns Android version, SDK, device model, free/total RAM, battery level, and active privileged shell engine (shizuku/root).",
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {})
            },
        ),
        ToolDescriptor(
            name = "device_full_telemetry",
            description = "Captures a complete device snapshot in one call: SoC/kernel/CPU features, per-core cur/max frequencies, RAM/swap, storage, battery voltage/temp, thermal zones, screen/lock/foreground activity, installed Box/Bridge versions, and local GGUF/LiteRT model files.",
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {})
            },
        ),
        ToolDescriptor(
            name = "screenshot",
            description = "Captures the live Android screen via screencap, downscales & compresses to JPEG, and returns it as a native MCP image block plus screen metadata so you can visually inspect the UI.",
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("max_width", buildJsonObject {
                        put("type", "integer")
                        put("description", "Max output width in pixels (default 720, range 360..1080)")
                    })
                    put("quality", buildJsonObject {
                        put("type", "integer")
                        put("description", "JPEG quality 40..90 (default 72)")
                    })
                })
            },
        ),
        ToolDescriptor(
            name = "get_crashes",
            description = "Collects crash logcat buffer, native tombstones, ANRs, and recent dropbox crash reports (optionally filtered by package name, default com.box.gallery).",
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("package_name", buildJsonObject {
                        put("type", "string")
                        put("description", "Optional package filter (default com.box.gallery; pass 'all' for system-wide)")
                    })
                    put("lines", buildJsonObject {
                        put("type", "integer")
                        put("description", "Max crash lines to return (default 180, max 400)")
                    })
                })
            },
        ),
        ToolDescriptor(
            name = "run_perf_trace",
            description = "Samples live CPU core frequencies, thermal zone temperatures, app PSS/RSS memory (dumpsys meminfo), and top CPU threads for a package over duration_seconds (default 4, max 15).",
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("package_name", buildJsonObject {
                        put("type", "string")
                        put("description", "Target Android package (default com.box.gallery)")
                    })
                    put("duration_seconds", buildJsonObject {
                        put("type", "integer")
                        put("description", "Sampling duration in seconds (default 4, max 15)")
                    })
                })
            },
        ),
        ToolDescriptor(
            name = "file_list",
            description = "Lists files and directories with sizes and timestamps at a given Android path (e.g. /sdcard/Download).",
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("path", buildJsonObject {
                        put("type", "string")
                        put("description", "Directory path to list (default /sdcard/Download)")
                    })
                })
            },
        ),
        ToolDescriptor(
            name = "file_read",
            description = "Reads a text file from the device (with optional tail_lines or max_bytes limit).",
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("path", buildJsonObject {
                        put("type", "string")
                        put("description", "Absolute file path on device")
                    })
                    put("tail_lines", buildJsonObject {
                        put("type", "integer")
                        put("description", "Optional number of trailing lines to read (default 200)")
                    })
                })
                put("required", buildJsonArray { add(JsonPrimitive("path")) })
            },
        ),
        ToolDescriptor(
            name = "gguf_info",
            description = "Inspects a .gguf model file on the phone (or discovers all .gguf/.litertlm models if path is omitted): size, GGUF magic/version, tensor count, architecture, and SHA-256 prefix.",
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("path", buildJsonObject {
                        put("type", "string")
                        put("description", "Optional absolute path to a .gguf file; if omitted, lists all discovered local models")
                    })
                })
            },
        ),
        ToolDescriptor(
            name = "install_apk_from_url",
            description = "Downloads an APK from a direct HTTPS URL (such as GitHub Releases) and installs it via pm install -r -g.",
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("url", buildJsonObject {
                        put("type", "string")
                        put("description", "Direct HTTPS download URL for the .apk file")
                    })
                })
                put("required", buildJsonArray { add(JsonPrimitive("url")) })
            },
        ),
        ToolDescriptor(
            name = "launch_app",
            description = "Launches an Android app by package name (defaults to com.box.gallery) or optional explicit component.",
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("package_name", buildJsonObject {
                        put("type", "string")
                        put("description", "Android package name, e.g. com.box.gallery")
                    })
                    put("activity", buildJsonObject {
                        put("type", "string")
                        put("description", "Optional explicit activity component, e.g. com.box.gallery/.MainActivity")
                    })
                })
            },
        ),
        ToolDescriptor(
            name = "force_stop_app",
            description = "Force-stops an Android app cleanly by package name (defaults to com.box.gallery).",
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("package_name", buildJsonObject {
                        put("type", "string")
                        put("description", "Android package name")
                    })
                })
            },
        ),
        ToolDescriptor(
            name = "read_logcat",
            description = "Reads recent Android logcat output, optionally filtered by regex/tag and line limit.",
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("filter", buildJsonObject {
                        put("type", "string")
                        put("description", "Optional grep -E pattern (e.g. offlineLLM-Cpp|LlamaCpp|AndroidRuntime|FATAL)")
                    })
                    put("lines", buildJsonObject {
                        put("type", "integer")
                        put("description", "Number of tail lines to return (default 120, max 400)")
                    })
                })
            },
        ),
        ToolDescriptor(
            name = "clear_logcat",
            description = "Clears the Android logcat ring buffer before running a fresh test.",
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {})
            },
        ),
        ToolDescriptor(
            name = "ui_dump",
            description = "Captures the current Android screen UI hierarchy XML via uiautomator dump so you can read dialogs, errors, and button coordinates.",
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {})
            },
        ),
        ToolDescriptor(
            name = "input_action",
            description = "Sends UI input to the phone: tap (x, y), swipe (x1, y1, x2, y2, ms), text (value), or keyevent (code).",
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("action", buildJsonObject {
                        put("type", "string")
                        put("description", "One of: tap, swipe, text, keyevent")
                    })
                    put("x", buildJsonObject { put("type", "integer") })
                    put("y", buildJsonObject { put("type", "integer") })
                    put("x2", buildJsonObject { put("type", "integer") })
                    put("y2", buildJsonObject { put("type", "integer") })
                    put("duration_ms", buildJsonObject { put("type", "integer") })
                    put("value", buildJsonObject { put("type", "string") })
                })
                put("required", buildJsonArray { add(JsonPrimitive("action")) })
            },
        ),
        ToolDescriptor(
            name = "run_shell",
            description = "Executes a shell command via Shizuku (UID 2000) or root and returns exitCode, stdout, and stderr.",
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("command", buildJsonObject {
                        put("type", "string")
                        put("description", "Shell command to run")
                    })
                    put("timeout_seconds", buildJsonObject {
                        put("type", "integer")
                        put("description", "Timeout in seconds (default 25, max 90)")
                    })
                })
                put("required", buildJsonArray { add(JsonPrimitive("command")) })
            },
        ),
        ToolDescriptor(
            name = "ui_elements",
            description = "Captures and parses the live UI tree into a compact list of visible elements with text, content-desc, resource-id, pixel center (x,y), and 0..1000 normalized coords (inspired by Skyphone Atomic Geometry).",
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("filter", buildJsonObject {
                        put("type", "string")
                        put("description", "Optional case-insensitive substring filter on text/desc/id")
                    })
                    put("clickable_only", buildJsonObject {
                        put("type", "boolean")
                        put("description", "If true, only return clickable or editable nodes (default false)")
                    })
                })
            },
        ),
        ToolDescriptor(
            name = "tap_element",
            description = "Finds a live UI element by text, content-desc, or resource-id (case-insensitive substring) and taps (or long-presses) its exact center without hardcoded coordinates.",
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("query", buildJsonObject {
                        put("type", "string")
                        put("description", "Substring to match against text, content-desc, or resource-id")
                    })
                    put("index", buildJsonObject {
                        put("type", "integer")
                        put("description", "Zero-based match index if multiple elements match (default 0)")
                    })
                    put("long_press", buildJsonObject {
                        put("type", "boolean")
                        put("description", "If true, performs a 650ms long press instead of a tap")
                    })
                })
                put("required", buildJsonArray { add(JsonPrimitive("query")) })
            },
        ),
        ToolDescriptor(
            name = "wait_for_ui",
            description = "Polls the live UI hierarchy until a target text/desc appears or disappears (e.g. wait until AI generation finishes), eliminating blind sleeps.",
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("text", buildJsonObject {
                        put("type", "string")
                        put("description", "Case-insensitive substring to watch for in UI text or content-desc")
                    })
                    put("mode", buildJsonObject {
                        put("type", "string")
                        put("description", "'appear' (default) or 'disappear'")
                    })
                    put("timeout_ms", buildJsonObject {
                        put("type", "integer")
                        put("description", "Max wait in milliseconds (default 20000, max 60000)")
                    })
                    put("poll_ms", buildJsonObject {
                        put("type", "integer")
                        put("description", "Poll interval in milliseconds (default 1000, range 400..5000)")
                    })
                })
                put("required", buildJsonArray { add(JsonPrimitive("text")) })
            },
        ),
        ToolDescriptor(
            name = "run_sequence",
            description = "Executes a continuous multi-step automation sequence natively on-device in a single MCP call using 10ms AccessibilityService (wake, launch_app, tap, tap_text, tap_if_found, wait_and_tap, type_in, long_press, swipe, text, keyevent, back, home, recents, sleep, wait_for_text, wait_until_gone, shell) with zero cloud round-trip gaps.",
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("steps", buildJsonObject {
                        put("type", "array")
                        put("description", "Ordered list of step objects, each with 'action' (tap|tap_text|long_press|swipe|text|keyevent|back|home|recents|sleep|wait_for_text|wait_until_gone|shell) and action params")
                    })
                    put("include_screenshot", buildJsonObject {
                        put("type", "boolean")
                        put("description", "Attach a final JPEG screenshot after the last step (default false)")
                    })
                    put("include_ui", buildJsonObject {
                        put("type", "boolean")
                        put("description", "Include compact parsed UI elements after the last step (default false)")
                    })
                    put("logcat_filter", buildJsonObject {
                        put("type", "string")
                        put("description", "Optional grep -E logcat filter to include at the end of the sequence")
                    })
                })
                put("required", buildJsonArray { add(JsonPrimitive("steps")) })
            },
        ),
        ToolDescriptor(
            name = "bridge_doctor",
            description = "Runs a fast self-check on Box Bridge (Shizuku/root, screencap, uiautomator, screen geometry, tunnel state, RAM, and tool count) and returns structured JSON.",
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {})
            },
        ),
    )

    suspend fun call(name: String, args: JsonObject): ToolResult {
        BridgeState.recordToolCall(name)
        val startMs = System.currentTimeMillis()
        val result: ToolResult = when (name) {
            "device_info" -> deviceInfo()
            "device_full_telemetry" -> deviceFullTelemetry()
            "screenshot" -> screenshot(args.int("max_width") ?: 720, args.int("quality") ?: 72)
            "get_crashes" -> getCrashes(args.str("package_name").ifBlank { "com.box.gallery" }, args.int("lines") ?: 180)
            "run_perf_trace" -> runPerfTrace(args.str("package_name").ifBlank { "com.box.gallery" }, args.int("duration_seconds") ?: 4)
            "file_list" -> fileList(args.str("path").ifBlank { "/sdcard/Download" })
            "file_read" -> fileRead(args.str("path"), args.int("tail_lines") ?: 200)
            "gguf_info" -> ggufInfo(args.str("path"))
            "install_apk_from_url" -> installApkFromUrl(args.str("url"))
            "launch_app" -> launchApp(args.str("package_name").ifBlank { "com.box.gallery" }, args.str("activity"))
            "force_stop_app" -> forceStopApp(args.str("package_name").ifBlank { "com.box.gallery" })
            "read_logcat" -> readLogcat(args.str("filter"), args.int("lines") ?: 120)
            "clear_logcat" -> clearLogcat()
            "ui_dump" -> uiDump()
            "input_action" -> inputAction(args)
            "run_shell" -> runShell(args.str("command"), args.int("timeout_seconds") ?: 25)
            "ui_elements" -> uiElements(args.str("filter"), args.bool("clickable_only") ?: false)
            "tap_element" -> tapElement(args.str("query"), args.int("index") ?: 0, args.bool("long_press") ?: false)
            "wait_for_ui" -> waitForUi(
                text = args.str("text"),
                mode = args.str("mode").ifBlank { "appear" },
                timeoutMs = (args.int("timeout_ms") ?: 20_000).coerceIn(1_000, 60_000),
                pollMs = (args.int("poll_ms") ?: if (BridgeAccessibilityService.isConnected) 150 else 800).coerceIn(25, 5_000),
            )
            "run_sequence" -> runSequence(args)
            "bridge_doctor" -> bridgeDoctor()
            else -> ToolResult.text("Unknown tool: $name", isError = true)
        }
        val elapsed = System.currentTimeMillis() - startMs
        BridgeState.log(
            tag = "MCP",
            message = "$name -> ${if (result.isError) "ERR" else "OK"} (${elapsed}ms)",
            isError = result.isError,
        )
        return result
    }

    private fun deviceInfo(): ToolResult {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mem = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mem)
        val battIntent = context.registerReceiver(null, IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
        val level = battIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val battPct = if (level >= 0 && scale > 0) (level * 100) / scale else -1

        val info = buildJsonObject {
            put("model", "${Build.MANUFACTURER} ${Build.MODEL}")
            put("androidRelease", Build.VERSION.RELEASE)
            put("sdkInt", Build.VERSION.SDK_INT)
            put("abis", Build.SUPPORTED_ABIS.joinToString(", "))
            put("freeRamMb", mem.availMem / (1024 * 1024))
            put("totalRamMb", mem.totalMem / (1024 * 1024))
            put("batteryPercent", battPct)
            put("shellStatus", ShellEngine.status.value.label)
        }
        return ToolResult.text(info.toString())
    }

    private suspend fun deviceFullTelemetry(): ToolResult = withContext(Dispatchers.IO) {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mem = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mem)
        val battIntent = context.registerReceiver(null, IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
        val level = battIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val battPct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
        val battTempC = (battIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0
        val battMv = battIntent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
        val battStatus = battIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1

        val script = """
            echo "=== HARDWARE ==="
            echo "soc=$(getprop ro.soc.model) platform=$(getprop ro.board.platform) hardware=$(getprop ro.hardware)"
            echo "kernel=$(uname -r) patch=$(getprop ro.build.version.security_patch)"
            grep -m1 '^Features' /proc/cpuinfo || true
            echo "=== CPU_FREQS ==="
            for c in /sys/devices/system/cpu/cpu[0-9]*; do
              n=${'$'}(basename "${'$'}c")
              cur=${'$'}(cat "${'$'}c/cpufreq/scaling_cur_freq" 2>/dev/null || echo "-")
              max=${'$'}(cat "${'$'}c/cpufreq/cpuinfo_max_freq" 2>/dev/null || echo "-")
              echo "${'$'}n cur=${'$'}cur max=${'$'}max"
            done
            echo "=== MEMORY_STORAGE ==="
            grep -E '^(MemTotal|MemAvailable|SwapTotal|SwapFree):' /proc/meminfo
            df -h /data 2>/dev/null | tail -n 1
            echo "=== THERMALS ==="
            for z in /sys/class/thermal/thermal_zone*; do
              t=${'$'}(cat "${'$'}z/type" 2>/dev/null)
              v=${'$'}(cat "${'$'}z/temp" 2>/dev/null)
              if [ -n "${'$'}t" ] && [ -n "${'$'}v" ]; then
                echo "${'$'}t=${'$'}v"
              fi
            done | head -n 18
            echo "=== SCREEN_WINDOW ==="
            dumpsys power 2>/dev/null | grep -E 'mWakefulness=|Display Power:' | head -n 4
            dumpsys window 2>/dev/null | grep -E 'mCurrentFocus=|mFocusedApp=' | head -n 4
            wm size 2>/dev/null; wm density 2>/dev/null
            echo "=== PACKAGES ==="
            echo -n "com.box.gallery: "; dumpsys package com.box.gallery 2>/dev/null | grep -E 'versionName=|versionCode=' | tr '\n' ' '; echo ""
            echo -n "com.box.bridge: "; dumpsys package com.box.bridge 2>/dev/null | grep -E 'versionName=|versionCode=' | tr '\n' ' '; echo ""
            echo "=== LOCAL_MODELS ==="
            find /sdcard/Download /sdcard/Android/data/com.box.gallery/files -maxdepth 4 \( -name '*.gguf' -o -name '*.litertlm' -o -name '*.task' \) -exec ls -lh {} + 2>/dev/null | head -n 20
        """.trimIndent()

        val res = ShellEngine.exec(script, 25)
        val header = buildString {
            appendLine("=== DEVICE ===")
            appendLine("model=${Build.MANUFACTURER} ${Build.MODEL} | android=${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}) | abis=${Build.SUPPORTED_ABIS.joinToString(",")}")
            appendLine("ram_free=${mem.availMem / (1024 * 1024)}MB / ${mem.totalMem / (1024 * 1024)}MB | lowMem=${mem.lowMemory}")
            appendLine("battery=${battPct}% | temp=${battTempC}C | voltage=${battMv}mV | status=$battStatus | shell=${ShellEngine.status.value.label}")
            appendLine()
            append(res.stdout.ifBlank { res.stderr })
        }
        ToolResult.text(header.trim(), isError = res.exitCode != 0 && res.stdout.isBlank())
    }

    private suspend fun screenshot(maxWidth: Int, quality: Int): ToolResult = withContext(Dispatchers.IO) {
        val safeW = maxWidth.coerceIn(360, 1080)
        val safeQ = quality.coerceIn(40, 90)
        var focus = ""
        var engineTag = "a11y-hw"
        var decoded: Bitmap? = BridgeAccessibilityService.instance?.captureBitmap()
        if (decoded == null) {
            engineTag = "screencap"
            val tmpPath = "/data/local/tmp/box_bridge_screen.png"
            val cap = ShellEngine.exec("screencap -p $tmpPath && chmod 644 $tmpPath && dumpsys window | grep -m1 'mCurrentFocus='", 15)
            if (cap.exitCode != 0) {
                return@withContext ToolResult.text("screencap failed (exit=${cap.exitCode}): ${cap.stderr}", isError = true)
            }
            focus = cap.stdout.trim()
            val localFile = File(context.cacheDir, "bridge_screen.png")
            val copyRes = ShellEngine.exec("cp $tmpPath '${localFile.absolutePath}' && chmod 644 '${localFile.absolutePath}'", 10)
            val srcFile = if (copyRes.exitCode == 0 && localFile.exists() && localFile.length() > 0) localFile else File(tmpPath)
            decoded = runCatching { BitmapFactory.decodeFile(srcFile.absolutePath) }.getOrNull()
            localFile.delete()
            if (decoded == null) {
                return@withContext ToolResult.text("Captured $tmpPath but failed to decode bitmap (copyExit=${copyRes.exitCode})", isError = true)
            }
        }

        val origW = decoded.width
        val origH = decoded.height
        val scaled = if (origW > safeW) {
            val targetH = (origH.toFloat() * safeW / origW).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(decoded, safeW, targetH, true).also {
                if (it !== decoded) decoded.recycle()
            }
        } else {
            decoded
        }

        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, safeQ, out)
        val outW = scaled.width
        val outH = scaled.height
        scaled.recycle()

        val jpegBytes = out.toByteArray()
        val b64 = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)
        val meta = "Screenshot [$engineTag]: ${origW}x${origH} -> ${outW}x${outH} JPEG (${jpegBytes.size / 1024} KB)" + if (focus.isNotBlank()) "\n$focus" else ""

        ToolResult(
            content = listOf(
                buildJsonObject {
                    put("type", "image")
                    put("data", b64)
                    put("mimeType", "image/jpeg")
                },
                buildJsonObject {
                    put("type", "text")
                    put("text", meta.trim())
                },
            ),
            isError = false,
        )
    }

    private suspend fun getCrashes(pkg: String, lines: Int): ToolResult = withContext(Dispatchers.IO) {
        val safeLines = lines.coerceIn(40, 400)
        val filterBlock = if (pkg.equals("all", ignoreCase = true) || pkg.isBlank()) {
            "cat"
        } else {
            val escaped = pkg.replace("'", "'\\''")
            "grep -E -C 4 '$escaped|FATAL|SIGSEGV|SIGABRT|SIGBUS|tombstone|llama|ggml|box_engine|ANR'"
        }
        val script = """
            echo "=== CRASH_LOGCAT ==="
            logcat -b crash -d -v time | tail -n $safeLines
            echo "=== RECENT_FATAL_MAIN ==="
            logcat -d -v time *:E | $filterBlock | tail -n 80
            echo "=== DROPBOX_CRASHES ==="
            dumpsys dropbox 2>/dev/null | grep -E 'data_app_crash|data_app_native_crash|data_app_anr|SYSTEM_TOMBSTONE' | tail -n 12
        """.trimIndent()
        val res = ShellEngine.exec(script, 25)
        ToolResult.text(res.stdout.ifBlank { "(no crash records found)" }.trim(), isError = res.exitCode != 0 && res.stdout.isBlank())
    }

    private suspend fun runPerfTrace(pkg: String, durationSec: Int): ToolResult = withContext(Dispatchers.IO) {
        val secs = durationSec.coerceIn(1, 15)
        val safePkg = pkg.replace("'", "")
        val script = """
            echo "=== PERF_TRACE pkg=$safePkg duration=${secs}s ==="
            PID=${'$'}(pidof $safePkg 2>/dev/null | awk '{print ${'$'}1}')
            echo "pid=${'$'}{PID:-not_running}"
            echo "--- MEMINFO_START ---"
            dumpsys meminfo $safePkg 2>/dev/null | grep -E 'TOTAL PSS:|Native Heap|Dalvik Heap|Graphics|Private Dirty' | head -n 10
            for i in ${'$'}(seq 1 $secs); do
              freqs=""
              for c in /sys/devices/system/cpu/cpu[0-9]*; do
                f=${'$'}(cat "${'$'}c/cpufreq/scaling_cur_freq" 2>/dev/null || echo "-")
                freqs="${'$'}freqs ${'$'}(basename ${'$'}c):${'$'}f"
              done
              t0=${'$'}(cat /sys/class/thermal/thermal_zone0/temp 2>/dev/null || echo "-")
              echo "t=${'$'}i s | therm0=${'$'}t0 |${'$'}freqs"
              if [ -n "${'$'}PID" ]; then
                top -H -b -n 1 -p "${'$'}PID" 2>/dev/null | head -n 10
              fi
              sleep 1
            done
            echo "--- MEMINFO_END ---"
            dumpsys meminfo $safePkg 2>/dev/null | grep -E 'TOTAL PSS:|Native Heap|Dalvik Heap|Graphics|Private Dirty' | head -n 10
        """.trimIndent()
        val res = ShellEngine.exec(script, secs + 20)
        ToolResult.text(res.stdout.ifBlank { res.stderr }.trim(), isError = res.exitCode != 0 && res.stdout.isBlank())
    }

    private suspend fun fileList(path: String): ToolResult {
        val safe = path.replace("'", "'\\''")
        val res = ShellEngine.exec("ls -la '$safe'", 15)
        return ToolResult.text((res.stdout.ifBlank { res.stderr }).trim(), isError = res.exitCode != 0)
    }

    private suspend fun fileRead(path: String, tailLines: Int): ToolResult {
        if (path.isBlank()) return ToolResult.text("path is required", isError = true)
        val safe = path.replace("'", "'\\''")
        val safeLines = tailLines.coerceIn(10, 500)
        val res = ShellEngine.exec("tail -n $safeLines '$safe' | head -c 32000", 15)
        return ToolResult.text((res.stdout.ifBlank { res.stderr }).trim(), isError = res.exitCode != 0)
    }

    private suspend fun ggufInfo(path: String): ToolResult {
        if (path.isBlank()) {
            val res = ShellEngine.exec(
                "find /sdcard/Download /sdcard/Android/data/com.box.gallery/files -maxdepth 4 \\( -name '*.gguf' -o -name '*.litertlm' -o -name '*.task' \\) -exec ls -lh {} + 2>/dev/null",
                20,
            )
            return ToolResult.text(res.stdout.ifBlank { "(no local .gguf / .litertlm models found)" }.trim())
        }
        val safe = path.replace("'", "'\\''")
        val script = """
            ls -lh '$safe'
            head -c 4 '$safe' | od -An -tc
            head -c 24 '$safe' | od -An -tx4
            head -c 4096 '$safe' | strings -n 4 | grep -E 'general\.|architecture|name|quantization|context_length|qwen|gemma|llama' | head -n 30
            head -c 1048576 '$safe' | sha256sum
        """.trimIndent()
        val res = ShellEngine.exec(script, 20)
        return ToolResult.text((res.stdout.ifBlank { res.stderr }).trim(), isError = res.exitCode != 0)
    }

    private suspend fun installApkFromUrl(url: String): ToolResult = withContext(Dispatchers.IO) {
        if (!url.startsWith("https://")) {
            return@withContext ToolResult.text("url must start with https://", isError = true)
        }
        val stageDir = context.externalCacheDir ?: context.cacheDir
        val tmpApk = File(stageDir, "bridge_install.apk")
        runCatching {
            val req = Request.Builder().url(url).header("User-Agent", "BoxBridge/1.4").build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Download failed: HTTP ${resp.code}")
                val body = resp.body ?: error("Empty response body")
                tmpApk.outputStream().use { out -> body.byteStream().copyTo(out) }
            }
        }.onFailure { e ->
            return@withContext ToolResult.text("APK download error: ${e.message}", isError = true)
        }

        val sizeMb = tmpApk.length() / (1024.0 * 1024.0)
        val res = ShellEngine.exec("cat '${tmpApk.absolutePath}' | pm install -r -g -S ${tmpApk.length()}", 90)
        tmpApk.delete()
        val combined = buildString {
            appendLine("Downloaded: ${"%.1f".format(sizeMb)} MB")
            appendLine("Engine: ${res.engine} | Exit: ${res.exitCode}")
            if (res.stdout.isNotBlank()) appendLine(res.stdout.trim())
            if (res.stderr.isNotBlank()) appendLine(res.stderr.trim())
        }
        ToolResult.text(combined.trim(), isError = res.exitCode != 0)
    }

    private suspend fun launchApp(pkg: String, activity: String): ToolResult {
        val cmd = if (activity.isNotBlank()) {
            "am start -W -n $activity"
        } else {
            "monkey -p $pkg -c android.intent.category.LAUNCHER 1"
        }
        val res = ShellEngine.exec(cmd, 20)
        return ToolResult.text("exit=${res.exitCode} (${res.engine})\n${res.stdout}\n${res.stderr}".trim(), isError = res.exitCode != 0)
    }

    private suspend fun forceStopApp(pkg: String): ToolResult {
        val res = ShellEngine.exec("am force-stop $pkg", 15)
        return ToolResult.text("force-stopped $pkg (exit=${res.exitCode}, ${res.engine})", isError = res.exitCode != 0)
    }

    private suspend fun readLogcat(filter: String, lines: Int): ToolResult {
        val safeLines = lines.coerceIn(20, 400)
        val cmd = if (filter.isNotBlank()) {
            val escaped = filter.replace("'", "'\\''")
            "logcat -d -v time | grep -E '$escaped' | tail -n $safeLines"
        } else {
            "logcat -d -v time -t $safeLines"
        }
        val res = ShellEngine.exec(cmd, 20)
        val out = res.stdout.ifBlank { "(no matching logcat lines)" }
        return ToolResult.text(out.trim(), isError = res.exitCode != 0 && res.stdout.isBlank())
    }

    private suspend fun clearLogcat(): ToolResult {
        val res = ShellEngine.exec("logcat -c", 10)
        return ToolResult.text("logcat cleared (exit=${res.exitCode})", isError = res.exitCode != 0)
    }

    private suspend fun uiDump(): ToolResult {
        val res = ShellEngine.exec("uiautomator dump /data/local/tmp/box_ui.xml && cat /data/local/tmp/box_ui.xml", 25)
        return ToolResult.text((res.stdout.ifBlank { res.stderr }).trim(), isError = res.exitCode != 0)
    }

    private data class UiNode(
        val text: String,
        val desc: String,
        val resId: String,
        val cls: String,
        val clickable: Boolean,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
        val enabled: Boolean = true,
        val checked: Boolean = false,
        val selected: Boolean = false,
        val layer: String = "",
    ) {
        val cx: Int get() = (left + right) / 2
        val cy: Int get() = (top + bottom) / 2
        val label: String get() = text.ifBlank { desc.ifBlank { resId } }
    }

    private var a11yAutoEnableAttempted = false
    @Volatile
    private var lastIndexedNodes: List<UiNode> = emptyList()
    @Volatile
    private var lastLineMap: Map<Int, String> = emptyMap()
    private val macroJson = Json { ignoreUnknownKeys = true; prettyPrint = false }

    private fun getScreenSize(): Pair<Int, Int> {
        val dm = context.resources.displayMetrics
        val w = dm.widthPixels.takeIf { it > 0 } ?: 720
        val h = dm.heightPixels.takeIf { it > 0 } ?: 1600
        return w to h
    }

    private fun resolveCoord(x: Int, y: Int, normalized: Boolean): Pair<Int, Int> {
        if (!normalized) return x to y
        val (w, h) = getScreenSize()
        return ((x.coerceIn(0, 1000) * w) / 1000) to ((y.coerceIn(0, 1000) * h) / 1000)
    }

    private fun parseUiNodes(xml: String): List<UiNode> {
        val nodeRegex = Regex("<node\\s+([^>]+)/?>")
        val attrRegex = Regex("([a-zA-Z0-9_-]+)=\"([^\"]*)\"")
        val boundsRegex = Regex("\\[(\\d+),(\\d+)\\]\\[(\\d+),(\\d+)\\]")
        val out = mutableListOf<UiNode>()
        for (m in nodeRegex.findAll(xml)) {
            val attrs = mutableMapOf<String, String>()
            for (am in attrRegex.findAll(m.groupValues[1])) {
                attrs[am.groupValues[1]] = am.groupValues[2]
                    .replace("&amp;", "&")
                    .replace("&lt;", "<")
                    .replace("&gt;", ">")
                    .replace("&quot;", "\"")
                    .replace("&#10;", " ")
            }
            val text = attrs["text"].orEmpty().trim()
            val desc = attrs["content-desc"].orEmpty().trim()
            val resId = attrs["resource-id"].orEmpty().substringAfterLast('/')
            val clickable = attrs["clickable"] == "true" || attrs["focusable"] == "true"
            if (text.isEmpty() && desc.isEmpty() && !clickable) continue
            val bm = boundsRegex.find(attrs["bounds"].orEmpty()) ?: continue
            val l = bm.groupValues[1].toIntOrNull() ?: continue
            val t = bm.groupValues[2].toIntOrNull() ?: continue
            val r = bm.groupValues[3].toIntOrNull() ?: continue
            val b = bm.groupValues[4].toIntOrNull() ?: continue
            if (r <= l || b <= t) continue
            val cls = attrs["class"].orEmpty().substringAfterLast('.')
            out.add(UiNode(text, desc, resId, cls, clickable, l, t, r, b))
        }
        return out
    }

    private suspend fun dumpAndParseUi(): Pair<List<UiNode>, String?> {
        var a11y = BridgeAccessibilityService.instance
        if (a11y == null && !a11yAutoEnableAttempted) {
            a11yAutoEnableAttempted = true
            runCatching { BridgeAccessibilityService.ensureEnabledViaShizuku() }
            a11y = BridgeAccessibilityService.instance
        }
        if (a11y != null) {
            val fast = runCatching { a11y.dumpNodes() }.getOrNull()
            if (!fast.isNullOrEmpty()) {
                return fast.map {
                    UiNode(
                        text = it.text,
                        desc = it.desc,
                        resId = it.resId,
                        cls = it.cls,
                        clickable = it.clickable,
                        left = it.left,
                        top = it.top,
                        right = it.right,
                        bottom = it.bottom,
                        enabled = it.enabled,
                        checked = it.checked,
                        selected = it.selected,
                        layer = it.layer,
                    )
                } to null
            }
        }
        val res = ShellEngine.exec("uiautomator dump /data/local/tmp/box_ui.xml >/dev/null 2>&1 && cat /data/local/tmp/box_ui.xml", 15)
        if (res.exitCode != 0 || res.stdout.isBlank()) {
            return emptyList<UiNode>() to (res.stderr.ifBlank { "uiautomator dump failed (exit=${res.exitCode})" })
        }
        return parseUiNodes(res.stdout) to null
    }

    private fun rankNodeMatches(nodes: List<UiNode>, query: String): List<UiNode> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return emptyList()
        val wordRegex = Regex("\\b" + Regex.escape(q) + "\\b")
        return nodes.mapNotNull { n ->
            val t = n.text.lowercase()
            val d = n.desc.lowercase()
            val r = n.resId.lowercase()
            val score = when {
                t == q || d == q || r == q -> 0
                t.startsWith(q) || d.startsWith(q) -> 1
                wordRegex.containsMatchIn(t) || wordRegex.containsMatchIn(d) -> 2
                t.contains(q) || d.contains(q) || r.contains(q) -> 3
                else -> -1
            }
            if (score < 0) null else Triple(score, if (n.clickable) 0 else 1, n)
        }.sortedWith(compareBy({ it.first }, { it.second })).map { it.third }
    }

    private fun formatUiNodes(
        nodes: List<UiNode>,
        screenW: Int,
        screenH: Int,
        filter: String,
        clickableOnly: Boolean,
        diffMode: Boolean = false,
    ): String {
        val q = filter.trim().lowercase()
        val filtered = nodes.filter { n ->
            (!clickableOnly || n.clickable) &&
                (q.isEmpty() || n.text.lowercase().contains(q) || n.desc.lowercase().contains(q) || n.resId.lowercase().contains(q))
        }.take(80)
        if (filtered.isEmpty()) return "(no matching UI elements)"
        lastIndexedNodes = filtered
        val engine = if (BridgeAccessibilityService.isConnected) "a11y" else "uiautomator"
        val frontPkg = BridgeAccessibilityService.instance?.currentPackage.orEmpty()
        val lineMap = linkedMapOf<Int, String>()
        filtered.forEachIndexed { idx, n ->
            val nx = (n.cx * 1000) / screenW.coerceAtLeast(1)
            val ny = (n.cy * 1000) / screenH.coerceAtLeast(1)
            val label = buildString {
                if (n.text.isNotEmpty()) append("text=\"${n.text.take(60)}\" ")
                if (n.desc.isNotEmpty()) append("desc=\"${n.desc.take(60)}\" ")
                if (n.resId.isNotEmpty()) append("id=${n.resId} ")
            }.trim()
            val flags = buildString {
                if (n.clickable) append(" [click]")
                if (!n.enabled) append(" (disabled)")
                if (n.selected) append(" (selected)")
                if (n.checked) append(" (checked)")
                if (n.layer.isNotEmpty()) append(" (in open ${n.layer})")
            }
            lineMap[idx] = "#$idx $label | ${n.cls} | px=(${n.cx},${n.cy}) norm=($nx,$ny)$flags"
        }

        val prev = lastLineMap
        lastLineMap = lineMap
        if (diffMode && prev.isNotEmpty()) {
            val diffLines = mutableListOf<String>()
            for ((k, v) in lineMap) {
                val old = prev[k]
                if (old == null) diffLines.add("+$v")
                else if (old != v) diffLines.add("~$v")
            }
            for (k in prev.keys) {
                if (k !in lineMap) diffLines.add("-#$k")
            }
            val ratio = diffLines.size.toDouble() / lineMap.size.coerceAtLeast(1)
            if (ratio < 0.65) {
                return buildString {
                    appendLine("screen=${screenW}x${screenH} | pkg=$frontPkg | diff=${diffLines.size}/${lineMap.size} | engine=$engine")
                    if (diffLines.isEmpty()) appendLine("(unchanged)") else diffLines.forEach { appendLine(it) }
                }.trim()
            }
        }
        return buildString {
            appendLine("screen=${screenW}x${screenH} | pkg=$frontPkg | count=${filtered.size} | engine=$engine")
            lineMap.values.forEach { appendLine(it) }
        }.trim()
    }

    private suspend fun uiElements(filter: String, clickableOnly: Boolean): ToolResult = withContext(Dispatchers.IO) {
        val (nodes, err) = dumpAndParseUi()
        if (err != null) return@withContext ToolResult.text(err, isError = true)
        val (w, h) = getScreenSize()
        ToolResult.text(formatUiNodes(nodes, w, h, filter, clickableOnly))
    }

    private suspend fun performTapFast(x: Int, y: Int, longPress: Boolean): Pair<Boolean, String> {
        val a11y = BridgeAccessibilityService.instance
        if (a11y != null) {
            val ok = a11y.dispatchTap(x, y, if (longPress) 650L else 35L)
            if (ok) return true to "a11y"
        }
        val cmd = if (longPress) "input swipe $x $y $x $y 650" else "input tap $x $y"
        val res = ShellEngine.exec(cmd, 10)
        return (res.exitCode == 0) to "shell(exit=${res.exitCode})"
    }

    private suspend fun tapElement(query: String, index: Int, longPress: Boolean, includeUi: Boolean = false): ToolResult = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext ToolResult.text("query is required", isError = true)
        val t0 = System.currentTimeMillis()
        val a11y = BridgeAccessibilityService.instance
        val directLabel = a11y?.let { runCatching { it.clickNodeDirect(query, index, longPress) }.getOrNull() }
        val ok: Boolean
        val summary: String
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
            val (tapped, via) = performTapFast(target.cx, target.cy, longPress)
            ok = tapped
            summary = "${if (longPress) "long_press" else "tap"} '${target.label}' at (${target.cx},${target.cy}) via $via"
        }
        if (ok && includeUi) {
            a11y?.awaitSettled(actionStartMs = t0, reactTimeoutMs = 450L, quietMs = 180L, maxTotalMs = 1_200L)
            val (nodes, uiErr) = dumpAndParseUi()
            val (w, h) = getScreenSize()
            val uiBlock = uiErr ?: formatUiNodes(nodes, w, h, "", false)
            return@withContext ToolResult.text("$summary\n\n=== FINAL_UI ===\n$uiBlock")
        }
        ToolResult.text(summary, isError = !ok)
    }

    /**
     * Port of Freefall elements.py stale-target check + Opensky numbers.js tap_index:
     * Re-reads the live UI tree before clicking #N and refuses with stale_target if it moved/changed.
     */
    private suspend fun tapIndex(index: Int, expectText: String, longPress: Boolean): ToolResult = withContext(Dispatchers.IO) {
        val cached = lastIndexedNodes.getOrNull(index)
            ?: return@withContext ToolResult.text("No cached element #$index (run ui_elements first)", isError = true)
        if (expectText.isNotBlank() && !cached.label.contains(expectText, ignoreCase = true)) {
            return@withContext ToolResult.text("stale_target: #$index is '${cached.label}', expected '$expectText'", isError = true)
        }
        val (live, err) = dumpAndParseUi()
        if (err != null) return@withContext ToolResult.text(err, isError = true)
        val verified = live.firstOrNull {
            it.label == cached.label &&
                kotlin.math.abs(it.cx - cached.cx) <= 40 &&
                kotlin.math.abs(it.cy - cached.cy) <= 40
        } ?: return@withContext ToolResult.text("stale_target: #$index '${cached.label}' changed or disappeared", isError = true)

        if (!verified.enabled) {
            return@withContext ToolResult.text("refused: #$index '${verified.label}' is disabled", isError = true)
        }
        val (ok, via) = performTapFast(verified.cx, verified.cy, longPress)
        ToolResult.text("tap_index #$index '${verified.label}' at (${verified.cx},${verified.cy}) via $via", isError = !ok)
    }

    /** Port of Opensky workflows.js expect / condition guard. */
    private suspend fun expectText(text: String, state: String): ToolResult = withContext(Dispatchers.IO) {
        if (text.isBlank()) return@withContext ToolResult.text("text is required", isError = true)
        val (nodes, err) = dumpAndParseUi()
        if (err != null) return@withContext ToolResult.text(err, isError = true)
        val matches = rankNodeMatches(nodes, text)
        val hit = matches.firstOrNull()
            ?: return@withContext ToolResult.text("expect_text('$text') failed: not visible on screen", isError = true)
        val ok = when (state.lowercase()) {
            "" -> true
            "selected" -> hit.selected
            "unselected" -> !hit.selected
            "checked" -> hit.checked
            "unchecked" -> !hit.checked
            "enabled" -> hit.enabled
            "disabled" -> !hit.enabled
            else -> true
        }
        if (!ok) {
            return@withContext ToolResult.text("expect_text('$text', state=$state) failed (selected=${hit.selected}, checked=${hit.checked}, enabled=${hit.enabled})", isError = true)
        }
        ToolResult.text("expect_text('$text'${if (state.isNotBlank()) ", $state" else ""}) OK")
    }

    private suspend fun waitForUi(text: String, mode: String, timeoutMs: Int, pollMs: Int): ToolResult = withContext(Dispatchers.IO) {
        if (text.isBlank()) return@withContext ToolResult.text("text is required", isError = true)
        val wantAppear = !mode.equals("disappear", ignoreCase = true)
        val q = text.trim().lowercase()
        val deadline = System.currentTimeMillis() + timeoutMs
        val a11y = BridgeAccessibilityService.instance
        var polls = 0
        while (System.currentTimeMillis() <= deadline) {
            polls++
            val (nodes, _) = dumpAndParseUi()
            val found = nodes.any { it.text.lowercase().contains(q) || it.desc.lowercase().contains(q) || it.resId.lowercase().contains(q) }
            if ((wantAppear && found) || (!wantAppear && !found)) {
                return@withContext ToolResult.text("wait_for_ui($mode, '$text') satisfied after $polls checks")
            }
            val left = (deadline - System.currentTimeMillis()).coerceAtLeast(0L)
            if (left <= 0L) break
            if (a11y != null) {
                a11y.awaitUiChange(minOf(pollMs.toLong().coerceAtLeast(40L), left))
            } else {
                delay(minOf(pollMs.toLong(), left))
            }
        }
        ToolResult.text("wait_for_ui($mode, '$text') timed out after ${timeoutMs}ms ($polls checks)", isError = true)
    }

    private suspend fun waitAndTap(text: String, timeoutMs: Int, pollMs: Int, index: Int, longPress: Boolean): ToolResult = withContext(Dispatchers.IO) {
        if (text.isBlank()) return@withContext ToolResult.text("text is required", isError = true)
        val deadline = System.currentTimeMillis() + timeoutMs
        val a11y = BridgeAccessibilityService.instance
        var polls = 0
        while (System.currentTimeMillis() <= deadline) {
            polls++
            if (a11y != null) {
                val directLabel = runCatching { a11y.clickNodeDirect(text, index, longPress) }.getOrNull()
                if (directLabel != null) {
                    return@withContext ToolResult.text(
                        "wait_and_tap '$directLabel' after $polls checks via a11y-direct (3ms)"
                    )
                }
            }
            val (nodes, _) = dumpAndParseUi()
            val matches = rankNodeMatches(nodes, text)
            if (matches.isNotEmpty()) {
                val target = matches.getOrElse(index.coerceAtLeast(0)) { matches.first() }
                val (ok, via) = performTapFast(target.cx, target.cy, longPress)
                return@withContext ToolResult.text(
                    "wait_and_tap '${target.label}' at (${target.cx},${target.cy}) after $polls checks via $via",
                    isError = !ok,
                )
            }
            val left = (deadline - System.currentTimeMillis()).coerceAtLeast(0L)
            if (left <= 0L) break
            if (a11y != null) {
                a11y.awaitUiChange(minOf(pollMs.toLong().coerceAtLeast(40L), left))
            } else {
                delay(minOf(pollMs.toLong(), left))
            }
        }
        ToolResult.text("wait_and_tap('$text') timed out after ${timeoutMs}ms ($polls checks)", isError = true)
    }

    private fun macroFile(): File = File(context.filesDir, "bridge_macros.json")

    private fun loadMacros(): MutableMap<String, JsonArray> {
        val f = macroFile()
        if (!f.exists()) return linkedMapOf()
        return runCatching {
            val obj = macroJson.parseToJsonElement(f.readText()).jsonObject
            obj.mapValues { (_, v) -> v.jsonArray }.toMutableMap()
        }.getOrDefault(linkedMapOf())
    }

    private fun saveMacros(map: Map<String, JsonArray>) {
        val obj = buildJsonObject {
            map.forEach { (k, v) -> put(k, v) }
        }
        macroFile().writeText(obj.toString())
    }

    private fun bindMacroParams(steps: JsonArray, params: JsonObject?): JsonArray {
        if (params == null || params.isEmpty()) return steps
        var raw = steps.toString()
        for ((k, v) in params) {
            val replacement = runCatching { v.jsonPrimitive.content }.getOrDefault("")
            raw = raw.replace("{{$k}}", replacement)
        }
        return runCatching { macroJson.parseToJsonElement(raw).jsonArray }.getOrDefault(steps)
    }

    private suspend fun typeIn(query: String, value: String, submitQuery: String): ToolResult = withContext(Dispatchers.IO) {
        val a11y = BridgeAccessibilityService.instance
        var injected = false
        if (a11y != null) {
            injected = runCatching { a11y.setTextByQuery(query, value) }.getOrDefault(false)
        }
        if (!injected) {
            if (query.isNotBlank()) {
                val tapRes = tapElement(query, 0, false)
                if (tapRes.isError) return@withContext tapRes
                delay(250)
            }
            val safe = value.replace("\\", "").replace("'", "").replace("\"", "").replace(" ", "%s")
            val res = ShellEngine.exec("input text '$safe'", 10)
            if (res.exitCode != 0) return@withContext ToolResult.text("type_in failed: ${res.stderr}", isError = true)
        }
        if (submitQuery.isNotBlank()) {
            delay(150)
            val sub = waitAndTap(submitQuery, 3_000, 120, 0, false)
            if (sub.isError) return@withContext sub
        }
        ToolResult.text("type_in '$query' (${value.length} chars, via ${if (injected) "a11y" else "shell"})${if (submitQuery.isNotBlank()) " + submit '$submitQuery'" else ""}")
    }

    private suspend fun runSequence(args: JsonObject): ToolResult = withContext(Dispatchers.IO) {
        val steps = args["steps"] as? JsonArray
            ?: return@withContext ToolResult.text("'steps' array is required", isError = true)
        val logs = mutableListOf<String>()
        var hadError = false
        val defaultPoll = if (BridgeAccessibilityService.isConnected) 25 else 500
        val autoSettle = args.bool("auto_settle") ?: true
        val diffUi = args.bool("diff_ui") ?: false
        val a11y = BridgeAccessibilityService.instance
        val mutatingActions = setOf("tap", "long_press", "swipe", "tap_text", "wait_and_tap", "tap_index", "scroll", "back", "home", "ensure_app", "launch_app")

        // Support saving/running/listing Opensky-style on-device macros
        val expandedSteps = mutableListOf<JsonObject>()
        for (el in steps) {
            val st = runCatching { el.jsonObject }.getOrNull() ?: continue
            if (st.str("action").lowercase() == "run_macro") {
                val name = st.str("name")
                val saved = loadMacros()[name]
                if (saved != null) {
                    val bound = bindMacroParams(saved, st["params"] as? JsonObject)
                    bound.mapNotNull { runCatching { it.jsonObject }.getOrNull() }.forEach { expandedSteps.add(it) }
                    continue
                }
            }
            expandedSteps.add(st)
        }

        for ((i, step) in expandedSteps.withIndex()) {
            val action = step.str("action").lowercase()
            val t0 = System.currentTimeMillis()
            val stepRes: ToolResult = when (action) {
                "wake" -> runShell("input keyevent KEYCODE_WAKEUP && wm dismiss-keyguard && cmd statusbar collapse", 8)
                "launch_app" -> launchApp(step.str("package_name").ifBlank { step.str("package").ifBlank { "com.box.gallery" } }, step.str("activity"))
                "ensure_app" -> {
                    val pkg = step.str("package_name").ifBlank { step.str("package").ifBlank { "com.box.gallery" } }
                    runShell("cmd statusbar collapse", 4)
                    val curPkg = a11y?.rootInActiveWindow?.packageName?.toString().orEmpty()
                    if (curPkg == pkg) ToolResult.text("already in $pkg") else launchApp(pkg, step.str("activity"))
                }
                "tap", "long_press", "swipe", "text", "keyevent", "back", "home", "recents" -> inputAction(step)
                "scroll" -> {
                    val dir = step.str("direction").ifBlank { "down" }
                    if (a11y != null && a11y.scrollDirection(dir)) {
                        ToolResult.text("scroll $dir via a11y-direct (5ms)")
                    } else {
                        val (w, h) = getScreenSize()
                        val y1 = if (dir == "up") (h * 0.30).toInt() else (h * 0.72).toInt()
                        val y2 = if (dir == "up") (h * 0.75).toInt() else (h * 0.25).toInt()
                        inputAction(buildJsonObject {
                            put("action", "swipe")
                            put("x", w / 2); put("y", y1); put("x2", w / 2); put("y2", y2); put("duration_ms", 200)
                        })
                    }
                }
                "tap_text" -> waitAndTap(
                    text = step.str("text").ifBlank { step.str("query") },
                    timeoutMs = (step.int("timeout_ms") ?: 1_200).coerceIn(100, 15_000),
                    pollMs = defaultPoll,
                    index = step.int("index") ?: 0,
                    longPress = step.bool("long_press") ?: false,
                )
                "tap_index" -> tapIndex(
                    index = step.int("index") ?: -1,
                    expectText = step.str("expect_text"),
                    longPress = step.bool("long_press") ?: false,
                )
                "tap_if_found" -> {
                    val q = step.str("text").ifBlank { step.str("query") }
                    val res = tapElement(q, step.int("index") ?: 0, step.bool("long_press") ?: false)
                    if (res.isError) ToolResult.text("skipped '$q' (not found)") else res
                }
                "wait_and_tap" -> waitAndTap(
                    text = step.str("text").ifBlank { step.str("query") },
                    timeoutMs = (step.int("timeout_ms") ?: 15_000).coerceIn(500, 60_000),
                    pollMs = (step.int("poll_ms") ?: defaultPoll).coerceIn(25, 5_000),
                    index = step.int("index") ?: 0,
                    longPress = step.bool("long_press") ?: false,
                )
                "expect_text" -> expectText(
                    text = step.str("text").ifBlank { step.str("query") },
                    state = step.str("state"),
                )
                "wait_settled" -> {
                    if (a11y != null) {
                        val (changed, ms) = a11y.awaitSettled(
                            actionStartMs = t0,
                            reactTimeoutMs = (step.int("react_ms") ?: 500).toLong(),
                            quietMs = (step.int("quiet_ms") ?: 200).toLong(),
                            maxTotalMs = (step.int("timeout_ms") ?: 1_500).toLong(),
                        )
                        ToolResult.text("settled in ${ms}ms (changed=$changed)")
                    } else {
                        delay(250)
                        ToolResult.text("settled (fallback 250ms)")
                    }
                }
                "save_macro" -> {
                    val name = step.str("name")
                    val macroSteps = step["steps"] as? JsonArray
                    if (name.isBlank() || macroSteps == null) {
                        ToolResult.text("save_macro requires name and steps[]", isError = true)
                    } else {
                        val all = loadMacros()
                        all[name] = macroSteps
                        saveMacros(all)
                        ToolResult.text("saved macro '$name' (${macroSteps.size} steps)")
                    }
                }
                "list_macros" -> {
                    val all = loadMacros()
                    ToolResult.text(if (all.isEmpty()) "(no saved macros)" else all.entries.joinToString(", ") { "${it.key}(${it.value.size})" })
                }
                "run_macro" -> ToolResult.text("macro '${step.str("name")}' not found", isError = true)
                "type_in" -> typeIn(
                    query = step.str("query").ifBlank { step.str("text_field") },
                    value = step.str("value"),
                    submitQuery = step.str("submit"),
                )
                "sleep" -> {
                    val ms = (step.int("ms") ?: 300).coerceIn(50, 30_000)
                    delay(ms.toLong())
                    ToolResult.text("slept ${ms}ms")
                }
                "wait_for_text" -> waitForUi(
                    text = step.str("text"),
                    mode = "appear",
                    timeoutMs = (step.int("timeout_ms") ?: 15_000).coerceIn(500, 60_000),
                    pollMs = (step.int("poll_ms") ?: defaultPoll).coerceIn(25, 5_000),
                )
                "wait_until_gone" -> waitForUi(
                    text = step.str("text"),
                    mode = "disappear",
                    timeoutMs = (step.int("timeout_ms") ?: 30_000).coerceIn(500, 60_000),
                    pollMs = (step.int("poll_ms") ?: defaultPoll).coerceIn(25, 5_000),
                )
                "shell" -> runShell(step.str("command"), step.int("timeout_seconds") ?: 25)
                else -> ToolResult.text("Unsupported sequence action: $action", isError = true)
            }
            val dispMs = System.currentTimeMillis() - t0
            var settleTag = ""
            if (!stepRes.isError && autoSettle && a11y != null && action in mutatingActions && step.bool("settle") != false) {
                val (changed, settleMs) = a11y.awaitSettled(actionStartMs = t0, reactTimeoutMs = 450L, quietMs = 180L, maxTotalMs = 1_200L)
                settleTag = " [disp=${dispMs}ms settle=${settleMs}ms${if (!changed) " NO_PROGRESS front=${a11y.currentPackage}" else ""}]"
            } else {
                settleTag = " [disp=${dispMs}ms]"
            }
            val summary = stepRes.content.firstOrNull()?.get("text")?.jsonPrimitive?.content.orEmpty().replace('\n', ' ').take(180)
            logs.add("[$i] $action -> ${if (stepRes.isError) "ERR" else "OK"}: $summary$settleTag")
            if (stepRes.isError && step.bool("continue_on_error") != true) {
                hadError = true
                break
            }
        }

        val outBlocks = mutableListOf<JsonObject>()
        val report = StringBuilder()
        report.appendLine("=== SEQUENCE (${logs.size}/${expandedSteps.size} steps) ===")
        logs.forEach { report.appendLine(it) }

        if (args.bool("include_ui") ?: true) {
            val (nodes, err) = dumpAndParseUi()
            val (w, h) = getScreenSize()
            report.appendLine()
            report.appendLine("=== FINAL_UI ===")
            report.appendLine(err ?: formatUiNodes(nodes, w, h, "", false, diffMode = diffUi))
        }

        val logFilter = args.str("logcat_filter")
        if (logFilter.isNotBlank()) {
            val lc = readLogcat(logFilter, 80)
            val lcText = lc.content.firstOrNull()?.get("text")?.jsonPrimitive?.content.orEmpty()
            report.appendLine()
            report.appendLine("=== LOGCAT ===")
            report.appendLine(lcText)
        }

        if (args.bool("include_screenshot") == true) {
            val shot = screenshot(720, 72)
            shot.content.firstOrNull { it["type"]?.jsonPrimitive?.content == "image" }?.let { outBlocks.add(it) }
        }

        outBlocks.add(
            buildJsonObject {
                put("type", "text")
                put("text", report.toString().trim())
            }
        )
        ToolResult(content = outBlocks, isError = hadError)
    }

    private suspend fun bridgeDoctor(): ToolResult = withContext(Dispatchers.IO) {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mem = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mem)
        val (w, h) = getScreenSize()
        if (!BridgeAccessibilityService.isConnected) {
            runCatching { BridgeAccessibilityService.ensureEnabledViaShizuku() }
        }
        val a11yOk = BridgeAccessibilityService.isConnected
        val t0 = System.currentTimeMillis()
        val (nodes, uiErr) = dumpAndParseUi()
        val uiDumpMs = System.currentTimeMillis() - t0
        val scOk = if (a11yOk) {
            BridgeAccessibilityService.instance?.captureBitmap()?.also { it.recycle() } != null
        } else {
            ShellEngine.exec("screencap -p /data/local/tmp/box_doc.png && rm -f /data/local/tmp/box_doc.png", 8).exitCode == 0
        }
        val st = BridgeState.state.value
        val doc = buildJsonObject {
            put("status", if (scOk && uiErr == null) "healthy" else "degraded")
            put("shell", ShellEngine.status.value.label)
            put("accessibilityOk", a11yOk)
            put("uiEngine", if (a11yOk) "AccessibilityService (fast)" else "uiautomator (fallback)")
            put("uiDumpMs", uiDumpMs)
            put("uiNodeCount", nodes.size)
            put("screencapOk", scOk)
            put("screen", "${w}x${h}")
            put("tunnelStatus", st.tunnelStatus)
            put("publicUrl", st.publicUrl.orEmpty())
            put("toolCount", descriptors.size)
            put("freeRamMb", mem.availMem / (1024 * 1024))
            put("totalRamMb", mem.totalMem / (1024 * 1024))
        }
        ToolResult.text(doc.toString())
    }

    private suspend fun inputAction(args: JsonObject): ToolResult {
        val action = args.str("action").lowercase()
        val norm = args.bool("normalized") == true
        val a11y = BridgeAccessibilityService.instance

        if (a11y != null) {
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
        }

        val cmd = when (action) {
            "tap" -> {
                val (px, py) = resolveCoord(args.int("x") ?: 0, args.int("y") ?: 0, norm)
                "input tap $px $py"
            }
            "long_press" -> {
                val (px, py) = resolveCoord(args.int("x") ?: 0, args.int("y") ?: 0, norm)
                val dur = (args.int("duration_ms") ?: 650).coerceIn(250, 3000)
                "input swipe $px $py $px $py $dur"
            }
            "swipe" -> {
                val (px1, py1) = resolveCoord(args.int("x") ?: 0, args.int("y") ?: 0, norm)
                val (px2, py2) = resolveCoord(args.int("x2") ?: 0, args.int("y2") ?: 0, norm)
                "input swipe $px1 $py1 $px2 $py2 ${args.int("duration_ms") ?: 300}"
            }
            "text" -> {
                val safe = args.str("value")
                    .replace("\\", "")
                    .replace("'", "")
                    .replace("\"", "")
                    .replace(" ", "%s")
                "input text '$safe'"
            }
            "keyevent" -> "input keyevent ${args.str("value").ifBlank { "KEYCODE_ENTER" }}"
            "back" -> "input keyevent KEYCODE_BACK"
            "home" -> "input keyevent KEYCODE_HOME"
            "recents" -> "input keyevent KEYCODE_APP_SWITCH"
            else -> return ToolResult.text("Unsupported action: $action", isError = true)
        }
        val res = ShellEngine.exec(cmd, 15)
        return ToolResult.text("input $action -> exit=${res.exitCode}\n${res.stderr}".trim(), isError = res.exitCode != 0)
    }

    private suspend fun runShell(command: String, timeoutSec: Int): ToolResult {
        if (command.isBlank()) return ToolResult.text("command is required", isError = true)
        val res = ShellEngine.exec(command, timeoutSec.coerceIn(2, 90))
        val out = buildString {
            appendLine("exit=${res.exitCode} (${res.engine})")
            if (res.stdout.isNotBlank()) appendLine(res.stdout.trim())
            if (res.stderr.isNotBlank()) appendLine("STDERR:\n${res.stderr.trim()}")
        }
        return ToolResult.text(out.trim(), isError = res.exitCode != 0)
    }

    private fun JsonObject.str(key: String): String =
        runCatching { this[key]?.jsonPrimitive?.content }.getOrNull().orEmpty()

    private fun JsonObject.int(key: String): Int? =
        runCatching { this[key]?.jsonPrimitive?.intOrNull }.getOrNull()

    private fun JsonObject.bool(key: String): Boolean? =
        runCatching { this[key]?.jsonPrimitive?.booleanOrNull }.getOrNull()
}
