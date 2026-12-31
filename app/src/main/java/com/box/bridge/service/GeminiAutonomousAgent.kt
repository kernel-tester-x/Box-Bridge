package com.box.bridge.service

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.speech.tts.TextToSpeech
import com.box.bridge.mcp.BridgeTools
import com.box.bridge.shell.ShellEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Skydive Fold 3.0 + DroidRun + Skyphone inspired Dual-Engine Gemini Autonomous Brain.
 *
 * v2.6.1:
 * - Anti-loop guards on Auto-Gemini handoff:
 *   1) Never re-sends when already inside the Gemini app.
 *   2) 12-second cooldown between Gemini app handoffs.
 *   3) Ignores short 1-2 word accidental noise & TTS echo.
 */
object GeminiAutonomousAgent {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val http = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(12, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var tts: TextToSpeech? = null
    @Volatile
    private var ttsReady: Boolean = false
    @Volatile
    private var lastHandoffMs: Long = 0L

    private val explicitAskPrefixes = setOf(
        "ask", "gemini", "hey", "what", "who", "when", "where", "why", "how",
        "explain", "write", "draft", "find", "search", "summarize", "check", "plan",
    )

    fun speakIfEnabled(context: Context, text: String) {
        if (!BridgePrefs.isVoiceReplies(context)) return
        val clean = text.trim().take(120)
        if (clean.isEmpty()) return
        if (tts == null) {
            tts = TextToSpeech(context.applicationContext) { status ->
                ttsReady = (status == TextToSpeech.SUCCESS)
                if (ttsReady) {
                    runCatching {
                        tts?.language = Locale.US
                        tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "box_bridge_tts")
                    }
                }
            }
        } else if (ttsReady) {
            runCatching {
                tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "box_bridge_tts")
            }
        }
    }

    suspend fun handleSpokenGoal(
        context: Context,
        goal: String,
        bridgeTools: BridgeTools,
        myEpoch: Long,
        onStatus: (String) -> Unit = {},
    ): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val cleanGoal = goal.trim()
        val words = cleanGoal.split(Regex("\\s+")).filter { it.isNotBlank() }
        val firstWord = words.firstOrNull()?.lowercase(Locale.US).orEmpty()

        // Ignore 1-2 word accidental chatter or TTS echo ("sent to gemini", "hello", "okay")
        val low = cleanGoal.lowercase(Locale.US)
        if (low.contains("sent to gemini") || low.contains("listening") || low.contains("box bridge")) {
            return@withContext false to "Ignored echo"
        }
        if (words.size <= 2 && firstWord !in explicitAskPrefixes) {
            return@withContext false to "Listening..."
        }

        val apiKey = BridgePrefs.getGeminiApiKey(context)
        if (apiKey.isNotBlank()) {
            return@withContext runDirectGeminiLoop(context, apiKey, cleanGoal, bridgeTools, myEpoch, onStatus)
        }
        if (BridgePrefs.isAutoGeminiHandoff(context)) {
            return@withContext handoffToGeminiApp(context, cleanGoal, myEpoch, onStatus)
        }
        false to "No local match"
    }

    private suspend fun runDirectGeminiLoop(
        context: Context,
        apiKey: String,
        goal: String,
        bridgeTools: BridgeTools,
        myEpoch: Long,
        onStatus: (String) -> Unit,
    ): Pair<Boolean, String> {
        val a11y = BridgeAccessibilityService.instance
            ?: return false to "Accessibility not connected"
        val history = mutableListOf<String>()

        for (step in 1..8) {
            if (BridgeKillSwitch.isStale(myEpoch)) return false to "Stopped"
            onStatus("Gemini step $step...")

            val nodes = a11y.dumpNodes()
                .filter { it.clickable || it.editable || it.label.isNotBlank() }
                .take(45)
            val screenSummary = buildString {
                appendLine("Current app: ${a11y.currentPackage.ifBlank { "unknown" }}")
                appendLine("Visible controls (label [cx,cy] flags):")
                nodes.forEachIndexed { idx, n ->
                    val flags = buildString {
                        if (n.clickable) append("C")
                        if (n.editable) append("E")
                    }
                    appendLine("${idx + 1}. \"${n.label.take(42)}\" [${n.cx},${n.cy}] $flags")
                }
            }

            val action = askGeminiNextAction(apiKey, goal, screenSummary, history)
                ?: return false to "Gemini API error"

            val type = action["action"]?.jsonPrimitive?.content?.lowercase().orEmpty()
            val say = action["say"]?.jsonPrimitive?.content.orEmpty()
            if (say.isNotBlank()) onStatus(say.take(26))

            BridgeState.log("AGENT", "Step $step [$type]: $say")
            val t0 = System.currentTimeMillis()

            when (type) {
                "done" -> {
                    val msg = say.ifBlank { "Done" }
                    speakIfEnabled(context, msg)
                    return true to msg
                }
                "open_app" -> {
                    val appName = action["app"]?.jsonPrimitive?.content.orEmpty()
                    val resolved = BridgeAccessibilityService.resolveAppPackage(context, appName)
                    if (resolved != null) {
                        val intent = context.packageManager.getLaunchIntentForPackage(resolved.first)?.apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                        }
                        if (intent != null) {
                            SkydiveOverlay.clearNumbers()
                            context.startActivity(intent)
                            history.add("Step $step: opened ${resolved.second}")
                            a11y.awaitSettled(t0, 900L, 150L, 1_600L)
                        }
                    } else {
                        history.add("Step $step: app '$appName' not found")
                    }
                }
                "tap_xy" -> {
                    val x = action["x"]?.jsonPrimitive?.intOrNull ?: 0
                    val y = action["y"]?.jsonPrimitive?.intOrNull ?: 0
                    if (x > 0 && y > 0) {
                        a11y.dispatchTap(x, y, label = say.take(18))
                        history.add("Step $step: tapped ($x,$y)")
                        a11y.awaitSettled(t0, 500L, 120L, 1_100L)
                    }
                }
                "tap_text" -> {
                    val q = action["text"]?.jsonPrimitive?.content.orEmpty()
                    val hit = if (q.isNotBlank()) a11y.findNodeBounds(q, 0) else null
                    if (hit != null) {
                        a11y.dispatchTap(hit.cx, hit.cy, label = q.take(18))
                        history.add("Step $step: tapped '$q'")
                        a11y.awaitSettled(t0, 500L, 120L, 1_100L)
                    } else {
                        history.add("Step $step: '$q' not found on screen")
                    }
                }
                "type_text" -> {
                    val text = action["text"]?.jsonPrimitive?.content.orEmpty()
                    val ok = a11y.setFocusedText(text)
                    if (!ok) {
                        bridgeTools.call("input_action", buildJsonObject {
                            put("action", "text")
                            put("value", text)
                        })
                    }
                    history.add("Step $step: typed '$text'")
                    delay(400L)
                }
                "scroll" -> {
                    val dir = action["direction"]?.jsonPrimitive?.content ?: "down"
                    a11y.scrollDirection(dir)
                    history.add("Step $step: scrolled $dir")
                    a11y.awaitSettled(t0, 400L, 100L, 900L)
                }
                "back" -> {
                    a11y.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                    history.add("Step $step: back")
                    a11y.awaitSettled(t0, 400L, 100L, 800L)
                }
                "home" -> {
                    a11y.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                    history.add("Step $step: home")
                    a11y.awaitSettled(t0, 400L, 100L, 800L)
                }
                "wait" -> {
                    delay(700L)
                    history.add("Step $step: waited")
                }
                else -> {
                    val msg = say.ifBlank { "Finished" }
                    return true to msg
                }
            }
        }
        return true to "Completed steps"
    }

    private fun askGeminiNextAction(
        apiKey: String,
        goal: String,
        screenSummary: String,
        history: List<String>,
    ): JsonObject? {
        val prompt = buildString {
            appendLine("You are Box Bridge's fast Android GUI agent. Return ONLY one compact JSON object for the next single action.")
            appendLine("Allowed actions:")
            appendLine("""{"action":"open_app","app":"WhatsApp","say":"Opening WhatsApp"}""")
            appendLine("""{"action":"tap_xy","x":360,"y":640,"say":"Tapping Mom"}""")
            appendLine("""{"action":"tap_text","text":"Search","say":"Tapping Search"}""")
            appendLine("""{"action":"type_text","text":"Mom","say":"Typing Mom"}""")
            appendLine("""{"action":"scroll","direction":"down","say":"Scrolling down"}""")
            appendLine("""{"action":"back","say":"Going back"}""")
            appendLine("""{"action":"home","say":"Going home"}""")
            appendLine("""{"action":"done","say":"Opened Mom's WhatsApp"}""")
            appendLine()
            appendLine("User goal: $goal")
            if (history.isNotEmpty()) {
                appendLine("Previous steps: ${history.takeLast(5).joinToString(" | ")}")
            }
            appendLine(screenSummary)
        }

        val reqBody = buildJsonObject {
            put("contents", buildJsonArray {
                add(buildJsonObject {
                    put("parts", buildJsonArray {
                        add(buildJsonObject { put("text", prompt) })
                    })
                })
            })
            put("generationConfig", buildJsonObject {
                put("temperature", 0.1)
                put("responseMimeType", "application/json")
            })
        }.toString()

        val url = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$apiKey"
        val req = Request.Builder()
            .url(url)
            .post(reqBody.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        return runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val raw = resp.body?.string().orEmpty()
                val root = json.parseToJsonElement(raw).jsonObject
                val text = root["candidates"]?.jsonArray?.firstOrNull()
                    ?.jsonObject?.get("content")?.jsonObject
                    ?.get("parts")?.jsonArray?.firstOrNull()
                    ?.jsonObject?.get("text")?.jsonPrimitive?.content
                    ?.trim().orEmpty()
                val cleaned = text.removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
                json.parseToJsonElement(cleaned).jsonObject
            }
        }.getOrNull()
    }

    private suspend fun handoffToGeminiApp(
        context: Context,
        goal: String,
        myEpoch: Long,
        onStatus: (String) -> Unit,
    ): Pair<Boolean, String> {
        val a11y = BridgeAccessibilityService.instance
            ?: return false to "Accessibility not connected"

        // Anti-loop guards: never re-send while already inside Gemini app or within 12s cooldown
        if (a11y.currentPackage == "com.google.android.apps.bard") {
            return false to "Already in Gemini"
        }
        val now = System.currentTimeMillis()
        if (now - lastHandoffMs < 12_000L) {
            return false to "Cooling down..."
        }
        lastHandoffMs = now

        onStatus("Opening Gemini...")

        val geminiPkg = listOf(
            "com.google.android.apps.bard",
            "com.google.android.googlequicksearchbox",
        ).firstOrNull { pkg -> context.packageManager.getLaunchIntentForPackage(pkg) != null }
            ?: BridgeAccessibilityService.resolveAppPackage(context, "gemini")?.first
            ?: return false to "Gemini app not installed"

        val launch = context.packageManager.getLaunchIntentForPackage(geminiPkg)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        } ?: return false to "Could not launch Gemini"

        SkydiveOverlay.clearNumbers()
        val t0 = System.currentTimeMillis()
        context.startActivity(launch)
        a11y.awaitSettled(actionStartMs = t0, reactTimeoutMs = 1_100L, quietMs = 180L, maxTotalMs = 2_000L)
        if (BridgeKillSwitch.isStale(myEpoch)) return false to "Stopped"

        onStatus("Sending to Gemini...")
        val askBox = a11y.findNodeBounds("Ask Gemini", 0)
            ?: a11y.findNodeBounds("Enter a prompt", 0)
            ?: a11y.findNodeBounds("Message Gemini", 0)
            ?: a11y.dumpNodes().firstOrNull { it.editable }

        if (askBox != null) {
            a11y.dispatchTap(askBox.cx, askBox.cy, label = "Ask Gemini")
            delay(320L)
        }
        if (BridgeKillSwitch.isStale(myEpoch)) return false to "Stopped"

        val promptText = "$goal (do this on my phone using Box Bridge)"
        val typed = a11y.setFocusedText(promptText) || a11y.setTextByQuery("Ask Gemini", promptText)
        if (!typed) {
            ShellEngine.exec("input text ${promptText.replace(" ", "%s")}", 5)
        }
        delay(300L)
        if (BridgeKillSwitch.isStale(myEpoch)) return false to "Stopped"

        val sendBtn = a11y.findNodeBounds("Send", 0)
            ?: a11y.findNodeBounds("Submit", 0)
            ?: a11y.dumpNodes().lastOrNull {
                it.clickable && (it.desc.contains("send", true) || it.desc.contains("submit", true))
            }

        if (sendBtn != null) {
            a11y.dispatchTap(sendBtn.cx, sendBtn.cy, label = "Send")
            BridgeState.log("AGENT", "Auto-sent voice command to Gemini app: \"$goal\"")
            return true to "Sent to Gemini"
        }
        return true to "Opened Gemini"
    }
}
