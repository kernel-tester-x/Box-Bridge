package com.box.bridge.mcp

import android.app.ActivityManager
import android.content.Context
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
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
import java.io.File
import java.util.concurrent.TimeUnit

data class ToolDescriptor(
    val name: String,
    val description: String,
    val inputSchema: JsonObject,
)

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
                        put("description", "Optional grep -E pattern (e.g. LlamaCpp|smollm|AndroidRuntime|FATAL)")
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

    suspend fun call(name: String, args: JsonObject): Pair<String, Boolean> {
        BridgeState.recordToolCall(name)
        val startMs = System.currentTimeMillis()
        val result: Pair<String, Boolean> = when (name) {
            "device_info" -> deviceInfo()
            "install_apk_from_url" -> installApkFromUrl(args.str("url"))
            "launch_app" -> launchApp(args.str("package_name").ifBlank { "com.box.gallery" }, args.str("activity"))
            "force_stop_app" -> forceStopApp(args.str("package_name").ifBlank { "com.box.gallery" })
            "read_logcat" -> readLogcat(args.str("filter"), args.int("lines") ?: 120)
            "clear_logcat" -> clearLogcat()
            "ui_dump" -> uiDump()
            "input_action" -> inputAction(args)
            "run_shell" -> runShell(args.str("command"), args.int("timeout_seconds") ?: 25)
            else -> Pair("Unknown tool: $name", true)
        }
        val elapsed = System.currentTimeMillis() - startMs
        BridgeState.log(
            tag = "MCP",
            message = "$name -> ${if (result.second) "ERR" else "OK"} (${elapsed}ms)",
            isError = result.second,
        )
        return result
    }

    private fun deviceInfo(): Pair<String, Boolean> {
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
        return Pair(info.toString(), false)
    }

    private suspend fun installApkFromUrl(url: String): Pair<String, Boolean> = withContext(Dispatchers.IO) {
        if (!url.startsWith("https://")) {
            return@withContext Pair("url must start with https://", true)
        }
        val tmpApk = File(context.cacheDir, "bridge_install.apk")
        runCatching {
            val req = Request.Builder().url(url).header("User-Agent", "BoxBridge/1.0").build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Download failed: HTTP ${resp.code}")
                val body = resp.body ?: error("Empty response body")
                tmpApk.outputStream().use { out -> body.byteStream().copyTo(out) }
            }
        }.onFailure { e ->
            return@withContext Pair("APK download error: ${e.message}", true)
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
        Pair(combined.trim(), res.exitCode != 0)
    }

    private suspend fun launchApp(pkg: String, activity: String): Pair<String, Boolean> {
        val cmd = if (activity.isNotBlank()) {
            "am start -W -n $activity"
        } else {
            "monkey -p $pkg -c android.intent.category.LAUNCHER 1"
        }
        val res = ShellEngine.exec(cmd, 20)
        return Pair("exit=${res.exitCode} (${res.engine})\n${res.stdout}\n${res.stderr}".trim(), res.exitCode != 0)
    }

    private suspend fun forceStopApp(pkg: String): Pair<String, Boolean> {
        val res = ShellEngine.exec("am force-stop $pkg", 15)
        return Pair("force-stopped $pkg (exit=${res.exitCode}, ${res.engine})", res.exitCode != 0)
    }

    private suspend fun readLogcat(filter: String, lines: Int): Pair<String, Boolean> {
        val safeLines = lines.coerceIn(20, 400)
        val cmd = if (filter.isNotBlank()) {
            val escaped = filter.replace("'", "'\\''")
            "logcat -d -v time | grep -E '$escaped' | tail -n $safeLines"
        } else {
            "logcat -d -v time -t $safeLines"
        }
        val res = ShellEngine.exec(cmd, 20)
        val out = res.stdout.ifBlank { "(no matching logcat lines)" }
        return Pair(out.trim(), res.exitCode != 0 && res.stdout.isBlank())
    }

    private suspend fun clearLogcat(): Pair<String, Boolean> {
        val res = ShellEngine.exec("logcat -c", 10)
        return Pair("logcat cleared (exit=${res.exitCode})", res.exitCode != 0)
    }

    private suspend fun uiDump(): Pair<String, Boolean> {
        val res = ShellEngine.exec("uiautomator dump /data/local/tmp/box_ui.xml && cat /data/local/tmp/box_ui.xml", 25)
        return Pair((res.stdout.ifBlank { res.stderr }).trim(), res.exitCode != 0)
    }

    private suspend fun inputAction(args: JsonObject): Pair<String, Boolean> {
        val action = args.str("action").lowercase()
        val cmd = when (action) {
            "tap" -> "input tap ${args.int("x") ?: 0} ${args.int("y") ?: 0}"
            "swipe" -> "input swipe ${args.int("x") ?: 0} ${args.int("y") ?: 0} ${args.int("x2") ?: 0} ${args.int("y2") ?: 0} ${args.int("duration_ms") ?: 300}"
            "text" -> {
                val safe = args.str("value").replace(" ", "%s").replace("'", "")
                "input text '$safe'"
            }
            "keyevent" -> "input keyevent ${args.str("value").ifBlank { "KEYCODE_ENTER" }}"
            else -> return Pair("Unsupported action: $action", true)
        }
        val res = ShellEngine.exec(cmd, 15)
        return Pair("input $action -> exit=${res.exitCode}\n${res.stderr}".trim(), res.exitCode != 0)
    }

    private suspend fun runShell(command: String, timeoutSec: Int): Pair<String, Boolean> {
        if (command.isBlank()) return Pair("command is required", true)
        val res = ShellEngine.exec(command, timeoutSec.coerceIn(2, 90))
        val out = buildString {
            appendLine("exit=${res.exitCode} (${res.engine})")
            if (res.stdout.isNotBlank()) appendLine(res.stdout.trim())
            if (res.stderr.isNotBlank()) appendLine("STDERR:\n${res.stderr.trim()}")
        }
        return Pair(out.trim(), res.exitCode != 0)
    }

    private fun JsonObject.str(key: String): String =
        runCatching { this[key]?.jsonPrimitive?.content }.getOrNull().orEmpty()

    private fun JsonObject.int(key: String): Int? =
        runCatching { this[key]?.jsonPrimitive?.intOrNull }.getOrNull()
}
