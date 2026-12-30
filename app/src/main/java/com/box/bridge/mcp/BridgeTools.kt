package com.box.bridge.mcp

import android.app.ActivityManager
import android.content.Context
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.BatteryManager
import android.os.Build
import android.util.Base64
import com.box.bridge.service.BridgeState
import com.box.bridge.shell.ShellEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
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
            description = "Reads a text file from the device (with optional tail_lines limit).",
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
        val tmpPath = "/data/local/tmp/box_bridge_screen.png"
        val cap = ShellEngine.exec("screencap -p $tmpPath && chmod 644 $tmpPath && dumpsys window | grep -m1 'mCurrentFocus='", 15)
        if (cap.exitCode != 0) {
            return@withContext ToolResult.text("screencap failed (exit=${cap.exitCode}): ${cap.stderr}", isError = true)
        }
        val localFile = File(context.cacheDir, "bridge_screen.png")
        val copyRes = ShellEngine.exec("cp $tmpPath '${localFile.absolutePath}' && chmod 644 '${localFile.absolutePath}'", 10)
        val srcFile = if (copyRes.exitCode == 0 && localFile.exists() && localFile.length() > 0) localFile else File(tmpPath)

        val decoded = runCatching { BitmapFactory.decodeFile(srcFile.absolutePath) }.getOrNull()
        localFile.delete()
        if (decoded == null) {
            return@withContext ToolResult.text("Captured $tmpPath but failed to decode bitmap (copyExit=${copyRes.exitCode})", isError = true)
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
        val focus = cap.stdout.trim()
        val meta = "Screenshot captured: ${origW}x${origH} -> ${outW}x${outH} JPEG (${jpegBytes.size / 1024} KB)\n$focus"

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
        val tmpApk = File(context.cacheDir, "bridge_install.apk")
        runCatching {
            val req = Request.Builder().url(url).header("User-Agent", "BoxBridge/1.2").build()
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

    private suspend fun inputAction(args: JsonObject): ToolResult {
        val action = args.str("action").lowercase()
        val cmd = when (action) {
            "tap" -> "input tap ${args.int("x") ?: 0} ${args.int("y") ?: 0}"
            "swipe" -> "input swipe ${args.int("x") ?: 0} ${args.int("y") ?: 0} ${args.int("x2") ?: 0} ${args.int("y2") ?: 0} ${args.int("duration_ms") ?: 300}"
            "text" -> {
                val safe = args.str("value").replace(" ", "%s").replace("'", "")
                "input text '$safe'"
            }
            "keyevent" -> "input keyevent ${args.str("value").ifBlank { "KEYCODE_ENTER" }}"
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
}
