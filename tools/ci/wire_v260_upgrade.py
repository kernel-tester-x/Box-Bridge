#!/usr/bin/env python3
"""Idempotent v2.6.0 Skydive Dual-Engine + Two-Way Gemini Brain patches."""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]


def patch_file(rel_path: str, replacements: list[tuple[str, str]], marker: str) -> None:
    p = ROOT / rel_path
    src = p.read_text(encoding="utf-8")
    if marker in src:
        print(f"[v2.6.0] Already patched: {rel_path}")
        return
    for old, new in replacements:
        if old not in src:
            raise AssertionError(f"[v2.6.0] Anchor not found in {rel_path}: {old[:80]!r}")
        src = src.replace(old, new, 1)
    p.write_text(src, encoding="utf-8")
    print(f"[v2.6.0] Patched: {rel_path}")


# 1. BridgePrefs.kt: add Gemini API key, auto-handoff to Gemini app, full Gemini access, voice replies
patch_file(
    "app/src/main/java/com/box/bridge/service/BridgePrefs.kt",
    [
        (
            '    private const val KEY_PORT = "local_port"',
            '    private const val KEY_PORT = "local_port"\n    private const val KEY_GEMINI_API_KEY = "gemini_api_key"\n    private const val KEY_AUTO_GEMINI_HANDOFF = "auto_gemini_handoff"\n    private const val KEY_FULL_GEMINI_ACCESS = "full_gemini_access"\n    private const val KEY_VOICE_REPLIES = "voice_replies"',
        ),
        (
            """    fun getPort(context: Context): Int =
        prefs(context).getInt(KEY_PORT, 8765)""",
            """    fun getPort(context: Context): Int =
        prefs(context).getInt(KEY_PORT, 8765)

    fun getGeminiApiKey(context: Context): String =
        prefs(context).getString(KEY_GEMINI_API_KEY, "").orEmpty()

    fun setGeminiApiKey(context: Context, key: String) {
        prefs(context).edit().putString(KEY_GEMINI_API_KEY, key.trim()).apply()
    }

    fun isAutoGeminiHandoff(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_GEMINI_HANDOFF, true)

    fun setAutoGeminiHandoff(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_GEMINI_HANDOFF, enabled).apply()
    }

    fun isFullGeminiAccess(context: Context): Boolean =
        prefs(context).getBoolean(KEY_FULL_GEMINI_ACCESS, true)

    fun setFullGeminiAccess(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_FULL_GEMINI_ACCESS, enabled).apply()
        BridgeKillSwitch.safetyGateEnabled = !enabled
    }

    fun isVoiceReplies(context: Context): Boolean =
        prefs(context).getBoolean(KEY_VOICE_REPLIES, true)

    fun setVoiceReplies(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_VOICE_REPLIES, enabled).apply()
    }""",
        ),
    ],
    marker="KEY_GEMINI_API_KEY",
)

# 2. BridgeKillSwitch.kt: default safetyGateEnabled = false (Full Gemini Access by default)
patch_file(
    "app/src/main/java/com/box/bridge/service/BridgeKillSwitch.kt",
    [
        (
            "    var safetyGateEnabled: Boolean = true",
            "    var safetyGateEnabled: Boolean = false",
        ),
    ],
    marker="var safetyGateEnabled: Boolean = false",
)

# 3. LiveTalkMode.kt: escalate unmatched voice commands to GeminiAutonomousAgent (Direct API loop OR auto Gemini app handoff)
patch_file(
    "app/src/main/java/com/box/bridge/service/LiveTalkMode.kt",
    [
        (
            """        scope.launch {
            val tools = BridgeTools(ctx)
            val res = SkydiveTools.executeVoiceCommand(ctx, spoken, tools, myEpoch)
            executing = false
            val textOut = res.content.firstOrNull()?.get("text")?.toString()?.trim('"').orEmpty()
            recordUtterance(spoken, handledLocally = !res.isError, outcome = textOut.take(120))
            mainHandler.post {
                if (!_enabled.value) return@post
                if (!res.isError) {
                    updatePillState("Done · ${textOut.take(24)}", Color.parseColor("#34D399"))
                } else {
                    updatePillState("No match · ${spoken.take(18)}", Color.parseColor("#A78BFA"))
                }
            }
        }""",
            """        scope.launch {
            val tools = BridgeTools(ctx)
            val res = SkydiveTools.executeVoiceCommand(ctx, spoken, tools, myEpoch)
            if (!res.isError) {
                executing = false
                val textOut = res.content.firstOrNull()?.get("text")?.toString()?.trim('"').orEmpty()
                recordUtterance(spoken, handledLocally = true, outcome = textOut.take(120))
                mainHandler.post {
                    if (_enabled.value) updatePillState("Done · ${textOut.take(24)}", Color.parseColor("#34D399"))
                }
                return@launch
            }

            // Escalate to Skydive Dual-Engine Gemini Brain (Direct Gemini API loop OR automatic Gemini App handoff)
            mainHandler.post {
                if (_enabled.value) updatePillState("Gemini · ${spoken.take(20)}", Color.parseColor("#A78BFA"))
            }
            val agentOutcome = GeminiAutonomousAgent.handleSpokenGoal(
                context = ctx,
                goal = spoken,
                bridgeTools = tools,
                myEpoch = myEpoch,
                onStatus = { st ->
                    mainHandler.post {
                        if (_enabled.value) updatePillState(st, Color.parseColor("#A78BFA"))
                    }
                },
            )
            executing = false
            recordUtterance(spoken, handledLocally = agentOutcome.first, outcome = agentOutcome.second.take(120))
            mainHandler.post {
                if (!_enabled.value) return@post
                if (agentOutcome.first) {
                    updatePillState("Done · ${agentOutcome.second.take(24)}", Color.parseColor("#34D399"))
                } else {
                    updatePillState(agentOutcome.second.take(28), Color.parseColor("#FB7185"))
                }
            }
        }""",
        ),
    ],
    marker="GeminiAutonomousAgent.handleSpokenGoal",
)

# 4. SkydiveTools.kt: strip filler prefixes, add natural "open mom's WhatsApp" flow, fix self-tap bug in Box Bridge, add run_autonomous_goal MCP tool
patch_file(
    "app/src/main/java/com/box/bridge/mcp/SkydiveTools.kt",
    [
        (
            "import com.box.bridge.service.LiveTalkMode",
            "import com.box.bridge.service.GeminiAutonomousAgent\nimport com.box.bridge.service.LiveTalkMode",
        ),
        (
            """        ToolDescriptor(
            name = "stop_automation",""",
            """        ToolDescriptor(
            name = "run_autonomous_goal",
            description = "Runs Box Bridge's on-device Skydive Dual-Engine Gemini Brain (Observe -> Plan -> Act -> Verify) for a natural-language phone goal, or hands it to the Gemini app automatically.",
            inputSchema = buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("goal", buildJsonObject {
                        put("type", "string")
                        put("description", "Natural-language task to accomplish on the phone")
                    })
                })
                put("required", buildJsonArray { add(JsonPrimitive("goal")) })
            },
        ),
        ToolDescriptor(
            name = "stop_automation",""",
        ),
        (
            '            "stop_automation",',
            '            "run_autonomous_goal",\n            "stop_automation",',
        ),
        (
            '            "stop_automation" -> {',
            '''            "run_autonomous_goal" -> {
                val goal = args.str("goal").trim()
                if (goal.isEmpty()) ToolResult.text("goal is required", isError = true)
                else {
                    val (ok, msg) = GeminiAutonomousAgent.handleSpokenGoal(context, goal, bridgeTools, BridgeKillSwitch.currentEpoch())
                    ToolResult.text(msg, isError = !ok)
                }
            }
            "stop_automation" -> {''',
        ),
        (
            """        val cleaned = rawCmd.trim()
        if (cleaned.isEmpty()) return@withContext ToolResult.text("command is required", isError = true)
        val low = cleaned.lowercase()""",
            """        val rawTrim = rawCmd.trim()
        if (rawTrim.isEmpty()) return@withContext ToolResult.text("command is required", isError = true)
        val cleaned = rawTrim
            .replace(Regex("^(?:hey\\s+|ok\\s+|okay\\s+|bro\\s+|please\\s+|just\\s+|do\\s+do\\s+|can\\s+you\\s+|could\\s+you\\s+|i\\s+want\\s+you\\s+to\\s+|go\\s+ahead\\s+and\\s+)+", RegexOption.IGNORE_CASE), "")
            .trim()
            .ifEmpty { rawTrim }
        val low = cleaned.lowercase()""",
        ),
        (
            """        parseWhatsAppFlow(cleaned)?.let { (person, message) ->
            lastInstantCommand = cleaned
            return@withContext runWhatsAppMessageFlow(context, person, message, myEpoch)
        }""",
            """        parseWhatsAppFlow(cleaned)?.let { (person, message) ->
            lastInstantCommand = cleaned
            return@withContext runWhatsAppMessageFlow(context, person, message, myEpoch)
        }

        parseOpenWhatsAppChat(cleaned)?.let { person ->
            lastInstantCommand = cleaned
            return@withContext runOpenWhatsAppChatFlow(context, person, myEpoch)
        }""",
        ),
        (
            """        val wordCount = cleaned.split(Regex("\\\\s+")).count { it.isNotBlank() }
        if (a11y != null && wordCount in 1..4 && cleaned.length >= 2) {""",
            """        val wordCount = cleaned.split(Regex("\\\\s+")).count { it.isNotBlank() }
        if (a11y != null && a11y.currentPackage != "com.box.bridge" && wordCount in 1..3 && cleaned.length >= 2) {""",
        ),
        (
            """    private fun parseWhatsAppFlow(text: String): Pair<String, String>? {""",
            """    private fun parseOpenWhatsAppChat(text: String): String? {
        val patterns = listOf(
            Regex("^(?:open|show|check|go\\s+to)\\s+(?:my\\s+)?([A-Za-z0-9._-]+)(?:'s|s)?\\s+(?:like\\s+)?whatsapp(?:\\s+(?:account|chat|messages?))?$", RegexOption.IGNORE_CASE),
            Regex("^(?:open|show|check)\\s+whatsapp\\s+(?:for|of|to|with|chat\\s+with)\\s+(?:my\\s+)?([A-Za-z0-9._-]+(?:\\s+[A-Za-z0-9._-]+)?)$", RegexOption.IGNORE_CASE),
            Regex("^(?:open|show|check)\\s+(?:my\\s+)?([A-Za-z0-9._-]+(?:\\s+[A-Za-z0-9._-]+)?)\\s+(?:on|in)\\s+whatsapp$", RegexOption.IGNORE_CASE),
        )
        for (regex in patterns) {
            val m = regex.find(text) ?: continue
            val person = m.groupValues[1].trim()
            if (person.isNotBlank()) return person
        }
        return null
    }

    private suspend fun runOpenWhatsAppChatFlow(
        context: Context,
        person: String,
        myEpoch: Long,
    ): ToolResult {
        val a11y = BridgeAccessibilityService.instance
            ?: return ToolResult.text("Accessibility service not connected", isError = true)
        val wa = BridgeAccessibilityService.resolveAppPackage(context, "whatsapp")
            ?: return ToolResult.text("WhatsApp is not installed", isError = true)
        val launch = context.packageManager.getLaunchIntentForPackage(wa.first)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        } ?: return ToolResult.text("Could not launch WhatsApp", isError = true)

        SkydiveOverlay.clearNumbers()
        val t0 = System.currentTimeMillis()
        context.startActivity(launch)
        a11y.awaitSettled(actionStartMs = t0, reactTimeoutMs = 900L, quietMs = 150L, maxTotalMs = 1_600L)
        if (BridgeKillSwitch.isStale(myEpoch)) return ToolResult.text("Stopped", isError = true)

        val cleanName = person.removeSuffix("'s").removeSuffix("s").ifBlank { person }
        val candidates = buildList {
            add(cleanName)
            if (cleanName.equals("mum", ignoreCase = true) || cleanName.equals("mummy", ignoreCase = true)) {
                add("Mom")
                add("Ma")
                add("Maa")
            } else if (cleanName.equals("mom", ignoreCase = true)) {
                add("Mum")
                add("Ma")
                add("Maa")
            }
        }.distinct()

        for (cand in candidates) {
            val direct = a11y.findNodeBounds(cand, 0)
            if (direct != null) {
                a11y.dispatchTap(direct.cx, direct.cy, label = cand)
                return ToolResult.text("Opened $cand on WhatsApp")
            }
        }

        val searchBtn = a11y.findNodeBounds("Search", 0) ?: a11y.findNodeBounds("Ask Meta AI or Search", 0)
        if (searchBtn != null) {
            val t1 = System.currentTimeMillis()
            a11y.dispatchTap(searchBtn.cx, searchBtn.cy, label = "Search")
            a11y.awaitSettled(actionStartMs = t1, reactTimeoutMs = 450L, quietMs = 100L, maxTotalMs = 800L)
        }
        if (BridgeKillSwitch.isStale(myEpoch)) return ToolResult.text("Stopped", isError = true)

        for (cand in candidates) {
            a11y.setFocusedText(cand)
            delay(480L)
            if (BridgeKillSwitch.isStale(myEpoch)) return ToolResult.text("Stopped", isError = true)
            val hit = a11y.findNodeBounds(cand, 1) ?: a11y.findNodeBounds(cand, 0)
            if (hit != null && hit.cy > 260) {
                a11y.dispatchTap(hit.cx, hit.cy, label = cand)
                return ToolResult.text("Opened $cand on WhatsApp")
            }
        }
        return ToolResult.text("Opened WhatsApp and searched '$cleanName'")
    }

    private fun parseWhatsAppFlow(text: String): Pair<String, String>? {""",
        ),
    ],
    marker="runOpenWhatsAppChatFlow",
)
print("[v2.6.0] All patches applied cleanly.")
