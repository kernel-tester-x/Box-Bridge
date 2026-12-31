package com.box.bridge.mcp

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import com.box.bridge.service.BridgeAccessibilityService
import com.box.bridge.service.BridgeKillSwitch
import com.box.bridge.service.SkydiveOverlay
import com.box.bridge.shell.ShellEngine
import kotlinx.coroutines.Dispatchers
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
 * Port of Freefall (instant.py + Guide mode + Kill Switch) & OpenSky (commands.js + numbers.js)
 * into Box Bridge Android.
 *
 * Tools provided:
 * - instant_command: 1ms local plain-English command router (zero LLM round-trips)
 * - show_numbers: OpenSky numbered control badges overlaid on screen
 * - tap_number: Taps numbered badge #N with live stale-target check & Skydive ripple
 * - draw_callout: Freefall Guide / Skydive ink focus box + callout card
 * - clear_overlay: Clears all ink, callouts, and numbered badges
 * - set_execution_mode: Switch Drive / Guide / Dry-Run, tap_style (gesture vs fast_direct), visual_feedback, safety_gate
 * - stop_automation: Instant kill switch
 */
object SkydiveTools {

    @Volatile
    private var lastInstantCommand: String = ""

    val descriptors: List<ToolDescriptor> = listOf(
        ToolDescriptor(
            name = "instant_command",
            description = "Freefall/OpenSky 1ms local command router. Runs plain-English actions on-device with zero cloud round-trips: 'open YouTube', 'scroll down', 'a little more', 'again', 'show numbers', 'click 3', 'click Search', 'type hello', 'back', 'home', 'recents', 'notifications', 'volume up/down/mute', 'guide mode', 'drive mode', 'dry run', 'clear', 'stop'.",
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("command", buildJsonObject {
                        put("type", "string")
                        put("description", "Plain-English command to run locally (e.g. 'open WhatsApp', 'scroll down', 'show numbers', 'click 4', 'a little more')")
                    })
                })
                put("required", buildJsonArray { add(JsonPrimitive("command")) })
            },
        ),
        ToolDescriptor(
            name = "show_numbers",
            description = "OpenSky-style numbered control overlay: draws crisp numbered badges (1, 2, 3...) over visible clickable/editable controls on screen and returns the numbered list so you can tap by number with tap_number.",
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
                        put("description", "Short callout headline (e.g. 'Tap Send')")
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
            description = "Configures Freefall/OpenSky responsiveness & safety settings: mode ('drive'|'guide'|'dry_run'), tap_style ('gesture' for natural responsive touches vs 'fast_direct' for 3ms ACTION_CLICK), visual_feedback (tap ripples & swipe trails), and safety_gate (guard destructive tools).",
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("mode", buildJsonObject {
                        put("type", "string")
                        put("description", "One of: drive, guide, dry_run")
                    })
                    put("tap_style", buildJsonObject {
                        put("type", "string")
                        put("description", "One of: gesture (default, responsive real touch), fast_direct (3ms ACTION_CLICK)")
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
            name = "stop_automation",
            description = "Triggers the instant kill switch to abort any running automation sequence and clear all overlays.",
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
            "stop_automation",
        )

    suspend fun execute(context: Context, name: String, args: JsonObject, bridgeTools: BridgeTools): ToolResult {
        return when (name) {
            "instant_command" -> runInstantCommand(context, args.str("command"), bridgeTools)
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
            "set_execution_mode" -> setExecutionMode(args)
            "stop_automation" -> {
                val reason = args.str("reason").ifBlank { "Stopped via MCP tool" }
                BridgeKillSwitch.triggerStop(reason)
                ToolResult.text("Kill switch triggered: $reason")
            }
            else -> ToolResult.text("Unknown Skydive tool: $name", isError = true)
        }
    }

    private suspend fun runInstantCommand(context: Context, rawCmd: String, bridgeTools: BridgeTools): ToolResult =
        withContext(Dispatchers.IO) {
            val cleaned = rawCmd.trim()
            if (cleaned.isEmpty()) return@withContext ToolResult.text("command is required", isError = true)
            val low = cleaned.lowercase()

            // Repeat / "a little more" memory (from Freefall instant.py)
            if (low in setOf("again", "repeat", "a little more", "more", "do it again", "same again")) {
                val prev = lastInstantCommand
                if (prev.isBlank()) {
                    return@withContext ToolResult.text("Nothing to repeat yet.", isError = true)
                }
                return@withContext runInstantCommand(context, prev, bridgeTools)
            }

            // Kill switch & mode switches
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

            // Numbered overlay
            if (low in setOf("show numbers", "numbers", "label screen", "number screen")) {
                lastInstantCommand = cleaned
                return@withContext showNumbers(clickableOnly = true, maxItems = 35)
            }

            // Navigation shortcuts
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

            // Volume & brightness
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

            // Scrolling
            val scrollMatch = Regex("^(scroll|swipe)\\s+(down|up|left|right).*").find(low)
            if (scrollMatch != null) {
                val dir = scrollMatch.groupValues[2]
                lastInstantCommand = "scroll $dir"
                val ok = a11y?.scrollDirection(dir) == true
                return@withContext if (ok) {
                    ToolResult.text("Scrolled $dir")
                } else {
                    bridgeTools.call("input_action", buildJsonObject {
                        put("action", "scroll")
                        put("direction", dir)
                    })
                }
            }

            // Open / Launch app by human name ("open YouTube", "launch WhatsApp", "switch to Settings")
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
                        return@withContext ToolResult.text("Opened '$label' ($pkg) in ~12ms")
                    }
                }
                return@withContext ToolResult.text("Could not find installed app matching '$appQuery'", isError = true)
            }

            // Click / Tap / Press number or label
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

            // Type text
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

            ToolResult.text(
                "Unrecognized instant_command '$cleaned'. Supported: open <app>, scroll down/up/left/right, a little more, show numbers, click <N|label>, type <text>, back, home, recents, volume up/down/mute, guide mode, drive mode, dry run, clear, stop.",
                isError = true,
            )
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

        // Deduplicate near-identical centers so badges never pile up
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

        // Live stale-target verification (Freefall elements.py + OpenSky numbers.js)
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

        // Clear number badges before tapping so the screen feels clean after selection
        if (BridgeKillSwitch.mode == BridgeKillSwitch.ExecutionMode.DRIVE) {
            SkydiveOverlay.showNumbers(emptyList())
        }
        val ok = a11y.dispatchTap(
            x = verified.cx,
            y = verified.cy,
            durationMs = if (longPress) 600L else 38L,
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

    private fun setExecutionMode(args: JsonObject): ToolResult {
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
        args.bool("visual_feedback")?.let { BridgeKillSwitch.visualFeedbackEnabled = it }
        args.bool("safety_gate")?.let { BridgeKillSwitch.safetyGateEnabled = it }

        val summary = buildJsonObject {
            put("mode", BridgeKillSwitch.mode.id)
            put("tap_style", BridgeKillSwitch.tapStyle.id)
            put("visual_feedback", BridgeKillSwitch.visualFeedbackEnabled)
            put("safety_gate", BridgeKillSwitch.safetyGateEnabled)
        }
        return ToolResult.text("Execution settings updated: $summary")
    }

    private fun JsonObject.str(key: String): String =
        runCatching { this[key]?.jsonPrimitive?.content }.getOrNull().orEmpty()

    private fun JsonObject.int(key: String): Int? =
        runCatching { this[key]?.jsonPrimitive?.intOrNull }.getOrNull()

    private fun JsonObject.bool(key: String): Boolean? =
        runCatching { this[key]?.jsonPrimitive?.booleanOrNull }.getOrNull()
}
