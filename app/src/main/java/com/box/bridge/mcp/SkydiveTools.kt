package com.box.bridge.mcp

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import com.box.bridge.service.BridgeAccessibilityService
import com.box.bridge.service.BridgeKillSwitch
import com.box.bridge.service.LiveTalkMode
import com.box.bridge.service.SkydiveOverlay
import com.box.bridge.shell.ShellEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.math.abs

/**
 * Port of Freefall (instant.py + Live Voice Mode + Guide mode + Kill Switch) &
 * OpenSky (commands.js + numbers.js + Epoch Counter) into Box Bridge Android v2.5.0.
 */
object SkydiveTools {

    @Volatile
    private var lastInstantCommand: String = ""

    val descriptors: List<ToolDescriptor> = listOf(
        ToolDescriptor(
            name = "instant_command",
            description = "Freefall/OpenSky 1ms local command router + compound on-device flows. Supports single or chained plain-English commands with zero cloud round-trips: 'open WhatsApp and say hello to Rohit', 'open YouTube and search lofi', 'open Settings then tap Battery', 'scroll down', 'a little more', 'show numbers', 'click 3', 'live talk on/off', 'guide mode', 'drive mode', 'stop'.",
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("command", buildJsonObject {
                        put("type", "string")
                        put("description", "Plain-English command or chained flow to run locally on-device")
                    })
                })
                put("required", buildJsonArray { add(JsonPrimitive("command")) })
            },
        ),
        ToolDescriptor(
            name = "show_numbers",
            description = "OpenSky-style numbered control overlay: draws crisp numbered badges (1, 2, 3...) over visible clickable/editable controls on screen (with child text labels inherited) and returns the numbered list.",
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("clickable_only", buildJsonObject {
                        put("type", "boolean")
                        put("description", "Only number clickable or editable controls (default true)")
                    })
                    put("max_items", buildJsonObject {
                        put("type", "integer")
                        put("description", "Maximum numbered badges to show (default 35, max 60)")
                    })
                })
            },
        ),
        ToolDescriptor(
            name = "tap_number",
            description = "Taps the numbered badge #N shown by show_numbers, with live stale-target verification and Skydive tap ripple.",
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("number", buildJsonObject {
                        put("type", "integer")
                        put("description", "1-based badge number from show_numbers")
                    })
                    put("long_press", buildJsonObject {
                        put("type", "boolean")
                        put("description", "Perform a long press instead of tap (default false)")
                    })
                })
                put("required", buildJsonArray { add(JsonPrimitive("number")) })
            },
        ),
        ToolDescriptor(
            name = "draw_callout",
            description = "Freefall Guide / Skydive ink callout: draws a glowing focus box and floating callout card around a UI element (by query) or screen coordinate (x, y) without touching the screen.",
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("query", buildJsonObject {
                        put("type", "string")
                        put("description", "Element label/text/desc to highlight (optional if x,y given)")
                    })
                    put("x", buildJsonObject { put("type", "integer") })
                    put("y", buildJsonObject { put("type", "integer") })
                    put("title", buildJsonObject {
                        put("type", "string")
                        put("description", "Short callout headline")
                    })
                    put("subtitle", buildJsonObject {
                        put("type", "string")
                        put("description", "Optional helper note shown under title")
                    })
                    put("duration_sec", buildJsonObject {
                        put("type", "integer")
                        put("description", "Seconds to stay visible (default 6, 0 = until clear_overlay)")
                    })
                })
                put("required", buildJsonArray { add(JsonPrimitive("title")) })
            },
        ),
        ToolDescriptor(
            name = "clear_overlay",
            description = "Clears all Skydive ink callouts, highlights, and numbered badges from the screen.",
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {})
            },
        ),
        ToolDescriptor(
            name = "set_execution_mode",
            description = "Configures Box Bridge modes & speed: mode ('drive'|'guide'|'dry_run'), live_talk (true/false to toggle the floating hands-free Live Talk Mode pill), tap_style ('gesture'|'fast_direct'), turbo_speed (true/false), visual_feedback (true/false), and safety_gate (true/false).",
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("mode", buildJsonObject {
                        put("type", "string")
                        put("description", "One of: drive, guide, dry_run")
                    })
                    put("live_talk", buildJsonObject {
                        put("type", "boolean")
                        put("description", "Toggle Live Talk Mode ON or OFF (floating mic pill that listens while driving)")
                    })
                    put("tap_style", buildJsonObject {
                        put("type", "string")
                        put("description", "One of: gesture (default, natural responsive touch), fast_direct (3ms ACTION_CLICK)")
                    })
                    put("turbo_speed", buildJsonObject {
                        put("type", "boolean")
                        put("description", "Ultra-fast 18ms taps & 105ms flicks (default true)")
                    })
                    put("visual_feedback", buildJsonObject {
                        put("type", "boolean")
                        put("description", "Enable Skydive tap ripples and swipe trails (default true)")
                    })
                    put("safety_gate", buildJsonObject {
                        put("type", "boolean")
                        put("description", "Require confirm=true for destructive tools (default true)")
                    })
                })
            },
        ),
        ToolDescriptor(
            name = "get_voice_commands",
            description = "Reads recent spoken utterances captured by Live Talk Mode (including any complex requests queued for Gemini).",
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("drain", buildJsonObject {
                        put("type", "boolean")
                        put("description", "Clear returned items from the queue (default true)")
                    })
                })
            },
        ),
        ToolDescriptor(
            name = "stop_automation",
            description = "Triggers the instant kill switch and bumps the Epoch Counter to abort any running automation and clear overlays.",
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("reason", buildJsonObject {
                        put("type", "string")
                        put("description", "Optional abort reason")
                    })
                })
            },
        ),
    )

    fun handles(toolName: String): Boolean =
        toolName in setOf(
            "instant_command",
            "show_numbers",
            "tap_number",
            "draw_callout",
            "clear_overlay",
            "set_execution_mode",
            "get_voice_commands",
            "stop_automation",
        )

    suspend fun execute(context: Context, name: String, args: JsonObject, bridgeTools: BridgeTools): ToolResult {
        return when (name) {
            "instant_command" -> runInstantCommand(context, args.str("command"), bridgeTools, BridgeKillSwitch.currentEpoch())
            "show_numbers" -> showNumbers(
                clickableOnly = args.bool("clickable_only") ?: true,
                maxItems = (args.int("max_items") ?: 35).coerceIn(5, 60),
            )
            "tap_number" -> tapNumber(
                number = args.int("number") ?: -1,
                longPress = args.bool("long_press") ?: false,
            )
            "draw_callout" -> drawCallout(args)
            "clear_overlay" -> {
                SkydiveOverlay.clear()
                ToolResult.text("Skydive overlay cleared.")
            }
            "set_execution_mode" -> setExecutionMode(context, args)
            "get_voice_commands" -> getVoiceCommands(args.bool("drain") ?: true)
            "stop_automation" -> {
                val reason = args.str("reason").ifBlank { "Stopped via MCP tool" }
                BridgeKillSwitch.triggerStop(reason)
                ToolResult.text("Kill switch triggered: $reason")
            }
            else -> ToolResult.text("Unknown Skydive tool: $name", isError = true)
        }
    }

    /** Entry point used by LiveTalkMode when the user speaks while Box Bridge is running. */
    suspend fun executeVoiceCommand(
        context: Context,
        spoken: String,
        bridgeTools: BridgeTools,
        myEpoch: Long,
    ): ToolResult = runInstantCommand(context, spoken, bridgeTools, myEpoch)

    private suspend fun runInstantCommand(
        context: Context,
        rawCmd: String,
        bridgeTools: BridgeTools,
        myEpoch: Long,
    ): ToolResult = withContext(Dispatchers.IO) {
        if (BridgeKillSwitch.isStale(myEpoch)) {
            return@withContext ToolResult.text("Aborted (interrupted by newer command or STOP)", isError = true)
        }
        val cleaned = rawCmd.trim()
        if (cleaned.isEmpty()) return@withContext ToolResult.text("command is required", isError = true)
        val low = cleaned.lowercase()

        if (low in setOf("live talk on", "turn on live talk", "enable live talk", "start live talk")) {
            LiveTalkMode.start(context)
            return@withContext ToolResult.text("Live Talk Mode ON (floating mic pill active).")
        }
        if (low in setOf("live talk off", "turn off live talk", "disable live talk", "stop live talk")) {
            LiveTalkMode.stop()
            return@withContext ToolResult.text("Live Talk Mode OFF.")
        }

        parseWhatsAppFlow(cleaned)?.let { (person, message) ->
            lastInstantCommand = cleaned
            return@withContext runWhatsAppMessageFlow(context, person, message, myEpoch)
        }

        val openSearch = Regex("^(?:open|launch)\\s+(.+?)\\s+(?:and|then)\\s+search\\s+(?:for\\s+)?(.+)$", RegexOption.IGNORE_CASE).find(cleaned)
        if (openSearch != null) {
            lastInstantCommand = cleaned
            val appName = openSearch.groupValues[1].trim()
            val query = openSearch.groupValues[2].trim()
            return@withContext runOpenAndSearchFlow(context, appName, query, myEpoch)
        }

        if (cleaned.contains(" then ", ignoreCase = true) || cleaned.contains(" -> ")) {
            val parts = cleaned.split(Regex("\\s+then\\s+|\\s*->\\s*", RegexOption.IGNORE_CASE))
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            if (parts.size >= 2) {
                val results = mutableListOf<String>()
                val a11y = BridgeAccessibilityService.instance
                for ((idx, part) in parts.withIndex()) {
                    if (BridgeKillSwitch.isStale(myEpoch)) {
                        results.add("[$idx] aborted")
                        break
                    }
                    val t0 = System.currentTimeMillis()
                    val r = runInstantCommand(context, part, bridgeTools, myEpoch)
                    val txt = r.content.firstOrNull()?.get("text")?.jsonPrimitive?.content.orEmpty()
                    results.add("[$idx] $part -> $txt")
                    if (r.isError) return@withContext ToolResult.text(results.joinToString("\n"), isError = true)
                    if (idx < parts.lastIndex) {
                        a11y?.awaitSettled(actionStartMs = t0, reactTimeoutMs = 300L, quietMs = 90L, maxTotalMs = 650L)
                            ?: delay(220L)
                    }
                }
                return@withContext ToolResult.text(results.joinToString("\n"))
            }
        }

        if (low in setOf("again", "repeat", "a little more", "more", "do it again", "same again")) {
            val prev = lastInstantCommand
            if (prev.isBlank()) return@withContext ToolResult.text("Nothing to repeat yet.", isError = true)
            return@withContext runInstantCommand(context, prev, bridgeTools, myEpoch)
        }

        if (low in setOf("stop", "cancel", "abort", "halt")) {
            BridgeKillSwitch.triggerStop("Instant command: $cleaned")
            return@withContext ToolResult.text("Stopped.")
        }
        if (low in setOf("clear", "clear overlay", "hide numbers", "hide overlay")) {
            SkydiveOverlay.clear()
            return@withContext ToolResult.text("Overlay cleared.")
        }
        if (low in setOf("guide mode", "guide", "mode guide")) {
            BridgeKillSwitch.mode = BridgeKillSwitch.ExecutionMode.GUIDE
            return@withContext ToolResult.text("Mode set to GUIDE (highlights targets without clicking).")
        }
        if (low in setOf("drive mode", "drive", "mode drive")) {
            BridgeKillSwitch.mode = BridgeKillSwitch.ExecutionMode.DRIVE
            return@withContext ToolResult.text("Mode set to DRIVE (normal interactive control).")
        }
        if (low in setOf("dry run", "dry-run", "dry_run", "mode dry run")) {
            BridgeKillSwitch.mode = BridgeKillSwitch.ExecutionMode.DRY_RUN
            return@withContext ToolResult.text("Mode set to DRY-RUN (preview only, no touches).")
        }

        val a11y = BridgeAccessibilityService.instance

        if (low in setOf("show numbers", "numbers", "label screen", "number screen")) {
            lastInstantCommand = cleaned
            return@withContext showNumbers(clickableOnly = true, maxItems = 35)
        }

        when (low) {
            "back", "go back" -> {
                lastInstantCommand = cleaned
                val ok = a11y?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) == true ||
                    ShellEngine.exec("input keyevent KEYCODE_BACK", 5).exitCode == 0
                return@withContext ToolResult.text("Went back", isError = !ok)
            }
            "home", "go home", "home screen" -> {
                lastInstantCommand = cleaned
                val ok = a11y?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME) == true ||
                    ShellEngine.exec("input keyevent KEYCODE_HOME", 5).exitCode == 0
                return@withContext ToolResult.text("Went home", isError = !ok)
            }
            "recents", "recent apps", "app switcher", "overview" -> {
                lastInstantCommand = cleaned
                val ok = a11y?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS) == true ||
                    ShellEngine.exec("input keyevent KEYCODE_APP_SWITCH", 5).exitCode == 0
                return@withContext ToolResult.text("Opened recents", isError = !ok)
            }
            "notifications", "open notifications", "shade" -> {
                val ok = a11y?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS) == true
                return@withContext ToolResult.text("Opened notifications", isError = !ok)
            }
            "quick settings", "open quick settings" -> {
                val ok = a11y?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS) == true
                return@withContext ToolResult.text("Opened quick settings", isError = !ok)
            }
        }

        if (low in setOf("volume up", "louder", "turn up volume", "vol up")) {
            lastInstantCommand = cleaned
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
            return@withContext ToolResult.text("Volume up")
        }
        if (low in setOf("volume down", "quieter", "turn down volume", "vol down")) {
            lastInstantCommand = cleaned
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
            return@withContext ToolResult.text("Volume down")
        }
        if (low in setOf("mute", "mute volume", "silence")) {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI)
            return@withContext ToolResult.text("Toggled mute")
        }

        val scrollMatch = Regex("^(scroll|swipe)\\s+(down|up|left|right)(?:\\s+(\\d+)\\s*times?)?.*").find(low)
        if (scrollMatch != null) {
            val dir = scrollMatch.groupValues[2]
            val times = (scrollMatch.groupValues[3].toIntOrNull() ?: 1).coerceIn(1, 6)
            lastInstantCommand = "scroll $dir"
            repeat(times) { idx ->
                if (BridgeKillSwitch.isStale(myEpoch)) return@withContext ToolResult.text("Stopped mid-scroll", isError = true)
                a11y?.scrollDirection(dir)
                if (idx < times - 1) delay(150L)
            }
            return@withContext ToolResult.text(if (times > 1) "Scrolled $dir x$times" else "Scrolled $dir")
        }

        val openMatch = Regex("^(open|launch|start|switch to)\\s+(.+)$", RegexOption.IGNORE_CASE).find(cleaned)
        if (openMatch != null) {
            val appQuery = openMatch.groupValues[2].trim()
            lastInstantCommand = cleaned
            val resolved = BridgeAccessibilityService.resolveAppPackage(context, appQuery)
            if (resolved != null) {
                val (pkg, label) = resolved
                if (BridgeKillSwitch.mode != BridgeKillSwitch.ExecutionMode.DRIVE) {
                    return@withContext ToolResult.text("[${BridgeKillSwitch.mode.badge}] Would open '$label' ($pkg)")
                }
                val launchIntent = context.packageManager.getLaunchIntentForPackage(pkg)?.apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                }
                if (launchIntent != null) {
                    context.startActivity(launchIntent)
                    return@withContext ToolResult.text("Opened '$label' ($pkg)")
                }
            }
            return@withContext ToolResult.text("Could not find installed app matching '$appQuery'", isError = true)
        }

        val tapMatch = Regex("^(long\\s*press|click|tap|press|hit|select)\\s+#?(.+)$", RegexOption.IGNORE_CASE).find(cleaned)
        if (tapMatch != null) {
            val verb = tapMatch.groupValues[1].lowercase()
            val target = tapMatch.groupValues[2].trim()
            val longPress = verb.startsWith("long")
            lastInstantCommand = cleaned
            val num = target.toIntOrNull()
            if (num != null && SkydiveOverlay.getNumberBadge(num) != null) {
                return@withContext tapNumber(num, longPress)
            }
            return@withContext bridgeTools.call(
                "tap_element",
                buildJsonObject {
                    put("query", target)
                    put("long_press", longPress)
                },
            )
        }

        val typeMatch = Regex("^(type|enter|write)\\s+(.+)$", RegexOption.IGNORE_CASE).find(cleaned)
        if (typeMatch != null) {
            val text = typeMatch.groupValues[2]
            lastInstantCommand = cleaned
            val ok = a11y?.setFocusedText(text) == true
            return@withContext if (ok) {
                ToolResult.text("Typed '${text.take(40)}'")
            } else {
                bridgeTools.call("input_action", buildJsonObject {
                    put("action", "text")
                    put("value", text)
                })
            }
        }

        ToolResult.text("Not a local instant command: '$cleaned'", isError = true)
    }

    private fun parseWhatsAppFlow(text: String): Pair<String, String>? {
        val patterns = listOf(
            Regex("^(?:open\\s+)?whatsapp\\s+(?:and\\s+)?(?:say|send)\\s+(.+?)\\s+to\\s+(.+)$", RegexOption.IGNORE_CASE) to true,
            Regex("^(?:open\\s+)?whatsapp\\s+(?:and\\s+)?(?:message|text|tell)\\s+([A-Za-z0-9._-]+(?:\\s+[A-Za-z0-9._-]+)?)\\s+(?:that\\s+|saying\\s+)?(.+)$", RegexOption.IGNORE_CASE) to false,
            Regex("^(?:say|send)\\s+(.+?)\\s+to\\s+(.+?)\\s+(?:on|in)\\s+whatsapp$", RegexOption.IGNORE_CASE) to true,
            Regex("^(?:message|text|tell)\\s+([A-Za-z0-9._-]+(?:\\s+[A-Za-z0-9._-]+)?)\\s+(.+?)\\s+(?:on|in)\\s+whatsapp$", RegexOption.IGNORE_CASE) to false,
        )
        for ((regex, msgFirst) in patterns) {
            val m = regex.find(text) ?: continue
            val a = m.groupValues[1].trim()
            val b = m.groupValues[2].trim()
            if (a.isNotBlank() && b.isNotBlank()) {
                return if (msgFirst) (b to a) else (a to b)
            }
        }
        return null
    }

    private suspend fun runWhatsAppMessageFlow(
        context: Context,
        person: String,
        message: String,
        myEpoch: Long,
    ): ToolResult {
        val a11y = BridgeAccessibilityService.instance
            ?: return ToolResult.text("AccessibilityService not connected", isError = true)
        val resolved = BridgeAccessibilityService.resolveAppPackage(context, "WhatsApp")
            ?: return ToolResult.text("WhatsApp is not installed", isError = true)

        if (BridgeKillSwitch.mode != BridgeKillSwitch.ExecutionMode.DRIVE) {
            return ToolResult.text("[${BridgeKillSwitch.mode.badge}] Would open WhatsApp, find '$person', and send '$message'")
        }

        val tLaunch = System.currentTimeMillis()
        val intent = context.packageManager.getLaunchIntentForPackage(resolved.first)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        } ?: return ToolResult.text("Cannot launch WhatsApp", isError = true)
        context.startActivity(intent)
        a11y.awaitSettled(actionStartMs = tLaunch, reactTimeoutMs = 900L, quietMs = 150L, maxTotalMs = 1_500L)
        if (BridgeKillSwitch.isStale(myEpoch)) return ToolResult.text("Stopped", isError = true)

        var chatOpened = a11y.clickNodeDirect(person, 0, false) != null
        if (!chatOpened) {
            val tSearch = System.currentTimeMillis()
            val searchHit = a11y.clickNodeDirect("Search", 0, false)
                ?: a11y.clickNodeDirect("Ask Meta AI or Search", 0, false)
            if (searchHit != null) {
                a11y.awaitSettled(actionStartMs = tSearch, reactTimeoutMs = 450L, quietMs = 100L, maxTotalMs = 800L)
                if (BridgeKillSwitch.isStale(myEpoch)) return ToolResult.text("Stopped", isError = true)
                a11y.setFocusedText(person)
                delay(320L)
                if (BridgeKillSwitch.isStale(myEpoch)) return ToolResult.text("Stopped", isError = true)
                chatOpened = a11y.clickNodeDirect(person, 0, false) != null
            }
        }
        if (!chatOpened) {
            return ToolResult.text("Opened WhatsApp, couldn't find chat '$person' automatically", isError = true)
        }

        a11y.awaitSettled(actionStartMs = System.currentTimeMillis(), reactTimeoutMs = 500L, quietMs = 120L, maxTotalMs = 900L)
        if (BridgeKillSwitch.isStale(myEpoch)) return ToolResult.text("Stopped", isError = true)

        val typed = a11y.setTextByQuery("Message", message) || a11y.setFocusedText(message)
        if (!typed) {
            return ToolResult.text("Opened chat with '$person', couldn't focus message box", isError = true)
        }
        delay(120L)
        if (BridgeKillSwitch.isStale(myEpoch)) return ToolResult.text("Stopped", isError = true)

        val sent = a11y.clickNodeDirect("Send", 0, false) != null
        return if (sent) {
            ToolResult.text("Sent '$message' to $person on WhatsApp")
        } else {
            ToolResult.text("Typed '$message' for $person (tap Send to confirm)")
        }
    }

    private suspend fun runOpenAndSearchFlow(
        context: Context,
        appName: String,
        query: String,
        myEpoch: Long,
    ): ToolResult {
        val a11y = BridgeAccessibilityService.instance
            ?: return ToolResult.text("AccessibilityService not connected", isError = true)
        val resolved = BridgeAccessibilityService.resolveAppPackage(context, appName)
            ?: return ToolResult.text("App '$appName' not found", isError = true)
        val t0 = System.currentTimeMillis()
        val intent = context.packageManager.getLaunchIntentForPackage(resolved.first)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        } ?: return ToolResult.text("Cannot launch '${resolved.second}'", isError = true)
        context.startActivity(intent)
        a11y.awaitSettled(actionStartMs = t0, reactTimeoutMs = 900L, quietMs = 150L, maxTotalMs = 1_500L)
        if (BridgeKillSwitch.isStale(myEpoch)) return ToolResult.text("Stopped", isError = true)

        val tSearch = System.currentTimeMillis()
        a11y.clickNodeDirect("Search", 0, false)
        a11y.awaitSettled(actionStartMs = tSearch, reactTimeoutMs = 450L, quietMs = 100L, maxTotalMs = 800L)
        if (BridgeKillSwitch.isStale(myEpoch)) return ToolResult.text("Stopped", isError = true)

        a11y.setFocusedText(query)
        delay(100L)
        ShellEngine.exec("input keyevent KEYCODE_ENTER", 4)
        return ToolResult.text("Opened ${resolved.second} and searched '$query'")
    }

    private suspend fun showNumbers(clickableOnly: Boolean, maxItems: Int): ToolResult = withContext(Dispatchers.IO) {
        val a11y = BridgeAccessibilityService.instance
            ?: return@withContext ToolResult.text("AccessibilityService not connected", isError = true)
        val nodes = a11y.dumpNodes()
        val filtered = nodes.filter { n ->
            n.enabled &&
                (if (clickableOnly) (n.clickable || n.editable) else true) &&
                (n.label.isNotBlank() || n.clickable || n.editable) &&
                (n.right - n.left) >= 16 && (n.bottom - n.top) >= 16
        }

        val badges = mutableListOf<SkydiveOverlay.NumberBadge>()
        for (n in filtered) {
            if (badges.size >= maxItems) break
            val dup = badges.any { abs(it.cx - n.cx) < 28 && abs(it.cy - n.cy) < 28 }
            if (dup) continue
            badges.add(
                SkydiveOverlay.NumberBadge(
                    number = badges.size + 1,
                    label = n.label.ifBlank { n.cls.ifBlank { "Control" } }.take(44),
                    left = n.left,
                    top = n.top,
                    right = n.right,
                    bottom = n.bottom,
                )
            )
        }

        SkydiveOverlay.showNumbers(badges)
        if (badges.isEmpty()) {
            return@withContext ToolResult.text("No visible controls found to number.")
        }
        val sb = StringBuilder()
        sb.appendLine("Numbered ${badges.size} controls on screen (use tap_number or instant_command 'click N'):")
        for (b in badges) {
            sb.appendLine("[${b.number}] ${b.label} (${b.cx},${b.cy})")
        }
        ToolResult.text(sb.toString().trim())
    }

    private suspend fun tapNumber(number: Int, longPress: Boolean): ToolResult = withContext(Dispatchers.IO) {
        val badge = SkydiveOverlay.getNumberBadge(number)
            ?: return@withContext ToolResult.text("Badge #$number not found. Call show_numbers first.", isError = true)
        val a11y = BridgeAccessibilityService.instance
            ?: return@withContext ToolResult.text("AccessibilityService not connected", isError = true)

        val live = a11y.dumpNodes()
        val verified = live.firstOrNull {
            abs(it.cx - badge.cx) <= 45 && abs(it.cy - badge.cy) <= 45 && it.enabled
        }
        if (verified == null) {
            return@withContext ToolResult.text(
                "stale_target: #$number '${badge.label}' moved or disappeared. Call show_numbers again.",
                isError = true,
            )
        }

        if (BridgeKillSwitch.mode == BridgeKillSwitch.ExecutionMode.DRIVE) {
            SkydiveOverlay.showNumbers(emptyList())
        }
        val ok = a11y.dispatchTap(
            x = verified.cx,
            y = verified.cy,
            durationMs = if (longPress) 550L else 18L,
            label = "#$number ${badge.label}",
        )
        ToolResult.text(
            "${if (longPress) "Long-pressed" else "Tapped"} #$number '${badge.label}' at (${verified.cx},${verified.cy}) [${BridgeKillSwitch.mode.badge}]",
            isError = !ok,
        )
    }

    private suspend fun drawCallout(args: JsonObject): ToolResult = withContext(Dispatchers.IO) {
        val title = args.str("title").ifBlank { "Look here" }
        val subtitle = args.str("subtitle")
        val durMs = (args.int("duration_sec") ?: 6).coerceIn(0, 120) * 1_000L
        val query = args.str("query")
        val a11y = BridgeAccessibilityService.instance

        if (query.isNotBlank() && a11y != null) {
            val node = a11y.findNodeBounds(query, 0)
            if (node != null) {
                SkydiveOverlay.showCallout(
                    left = node.left,
                    top = node.top,
                    right = node.right,
                    bottom = node.bottom,
                    title = title,
                    subtitle = subtitle,
                    accentColor = SkydiveOverlay.COLOR_AMBER,
                    durationMs = durMs,
                )
                return@withContext ToolResult.text("Drew callout '$title' on '${node.label}' (${node.cx},${node.cy})")
            }
        }

        val x = args.int("x")
        val y = args.int("y")
        if (x != null && y != null) {
            SkydiveOverlay.showCallout(
                left = (x - 48).coerceAtLeast(0),
                top = (y - 48).coerceAtLeast(0),
                right = x + 48,
                bottom = y + 48,
                title = title,
                subtitle = subtitle,
                accentColor = SkydiveOverlay.COLOR_CYAN,
                durationMs = durMs,
            )
            return@withContext ToolResult.text("Drew callout '$title' at ($x,$y)")
        }

        ToolResult.text("Provide either a visible 'query' or 'x' and 'y' coordinates for draw_callout.", isError = true)
    }

    private fun setExecutionMode(context: Context, args: JsonObject): ToolResult {
        val modeArg = args.str("mode").lowercase()
        if (modeArg.isNotBlank()) {
            BridgeKillSwitch.mode = when (modeArg) {
                "guide" -> BridgeKillSwitch.ExecutionMode.GUIDE
                "dry_run", "dry-run", "dryrun" -> BridgeKillSwitch.ExecutionMode.DRY_RUN
                else -> BridgeKillSwitch.ExecutionMode.DRIVE
            }
        }
        val styleArg = args.str("tap_style").lowercase()
        if (styleArg.isNotBlank()) {
            BridgeKillSwitch.tapStyle = when (styleArg) {
                "fast_direct", "direct", "a11y" -> BridgeKillSwitch.TapStyle.FAST_DIRECT
                else -> BridgeKillSwitch.TapStyle.GESTURE
            }
        }
        args.bool("turbo_speed")?.let { BridgeKillSwitch.turboSpeed = it }
        args.bool("visual_feedback")?.let { BridgeKillSwitch.visualFeedbackEnabled = it }
        args.bool("safety_gate")?.let { BridgeKillSwitch.safetyGateEnabled = it }
        args.bool("live_talk")?.let { enable ->
            if (enable) LiveTalkMode.start(context) else LiveTalkMode.stop()
        }

        val summary = buildJsonObject {
            put("mode", BridgeKillSwitch.mode.id)
            put("live_talk", LiveTalkMode.isEnabled())
            put("tap_style", BridgeKillSwitch.tapStyle.id)
            put("turbo_speed", BridgeKillSwitch.turboSpeed)
            put("visual_feedback", BridgeKillSwitch.visualFeedbackEnabled)
            put("safety_gate", BridgeKillSwitch.safetyGateEnabled)
        }
        return ToolResult.text("Execution settings updated: $summary")
    }

    private fun getVoiceCommands(drain: Boolean): ToolResult {
        val list = if (drain) LiveTalkMode.drainVoiceInbox() else LiveTalkMode.peekVoiceInbox()
        if (list.isEmpty()) {
            return ToolResult.text("No pending voice commands (live_talk=${LiveTalkMode.isEnabled()}).")
        }
        val sb = StringBuilder()
        sb.appendLine("Live Talk Mode voice log (live_talk=${LiveTalkMode.isEnabled()}):")
        for (u in list) {
            sb.appendLine("- \"${u.text}\" [local=${u.handledLocally}] -> ${u.outcome}")
        }
        return ToolResult.text(sb.toString().trim())
    }

    private fun JsonObject.str(key: String): String =
        runCatching { this[key]?.jsonPrimitive?.content }.getOrNull().orEmpty()

    private fun JsonObject.int(key: String): Int? =
        runCatching { this[key]?.jsonPrimitive?.intOrNull }.getOrNull()

    private fun JsonObject.bool(key: String): Boolean? =
        runCatching { this[key]?.jsonPrimitive?.booleanOrNull }.getOrNull()
}
