#!/usr/bin/env python3
"""Idempotent v2.5.1 runtime fixes:
1. Auto-clear numbered overlay badges on app switch & 15s TTL.
2. Live Talk Mode SpeechRecognizer watchdog + pill single-line/ellipsize layout fix.
3. Everyday voice commands (close app, force close, clear screen, turn off talk mode) + visible-button tap fallback.
4. Wire LiveTalkSettingsSection() into Bridge Settings (SettingsOverlay).
"""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]


def patch_file(rel_path: str, replacements: list[tuple[str, str]], marker: str) -> None:
    p = ROOT / rel_path
    src = p.read_text(encoding="utf-8")
    if marker in src:
        print(f"[v2.5.1] Already patched: {rel_path}")
        return
    for old, new in replacements:
        if old not in src:
            raise AssertionError(f"[v2.5.1] Anchor not found in {rel_path}: {old[:80]!r}")
        src = src.replace(old, new, 1)
    p.write_text(src, encoding="utf-8")
    print(f"[v2.5.1] Patched: {rel_path}")


# 1. SkydiveOverlay.kt: clearNumbers() + 15s TTL auto-expiry
patch_file(
    "app/src/main/java/com/box/bridge/service/SkydiveOverlay.kt",
    [
        (
            "    private var numberBadges: List<NumberBadge> = emptyList()",
            "    private var numberBadges: List<NumberBadge> = emptyList()\n    private var numberExpireRunnable: Runnable? = null",
        ),
        (
            """    fun showNumbers(badges: List<NumberBadge>) {
        numberBadges = badges
        mainHandler.post {
            if (badges.isEmpty()) {
                maybeDetachIfIdleLocked()
                return@post
            }
            ensureAttachedLocked() ?: return@post
            canvasView?.postInvalidateOnAnimation()
        }
    }

    fun clear() {
        numberBadges = emptyList()
        mainHandler.post {
            pulses.clear()
            trails.clear()
            callouts.clear()
            removeViewLocked()
        }
    }""",
            """    fun showNumbers(badges: List<NumberBadge>, ttlMs: Long = 15_000L) {
        numberBadges = badges
        mainHandler.post {
            numberExpireRunnable?.let { mainHandler.removeCallbacks(it) }
            numberExpireRunnable = null
            if (badges.isEmpty()) {
                maybeDetachIfIdleLocked()
                return@post
            }
            ensureAttachedLocked() ?: return@post
            canvasView?.postInvalidateOnAnimation()
            if (ttlMs > 0L) {
                val r = Runnable { clearNumbers() }
                numberExpireRunnable = r
                mainHandler.postDelayed(r, ttlMs.coerceIn(3_000L, 60_000L))
            }
        }
    }

    fun clearNumbers() {
        if (numberBadges.isEmpty()) return
        numberBadges = emptyList()
        mainHandler.post {
            numberExpireRunnable?.let { mainHandler.removeCallbacks(it) }
            numberExpireRunnable = null
            canvasView?.postInvalidateOnAnimation()
            maybeDetachIfIdleLocked()
        }
    }

    fun clear() {
        numberBadges = emptyList()
        mainHandler.post {
            numberExpireRunnable?.let { mainHandler.removeCallbacks(it) }
            numberExpireRunnable = null
            pulses.clear()
            trails.clear()
            callouts.clear()
            removeViewLocked()
        }
    }""",
        ),
    ],
    marker="fun clearNumbers()",
)

# 2. BridgeAccessibilityService.kt: clear stale numbered badges on app switch
patch_file(
    "app/src/main/java/com/box/bridge/service/BridgeAccessibilityService.kt",
    [
        (
            """    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString()
        if (!pkg.isNullOrBlank()) currentPackage = pkg
        val now = System.currentTimeMillis()
        lastUiChangeMs = now
        uiChangeFlow.tryEmit(now)
    }""",
            """    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString()
        if (!pkg.isNullOrBlank()) {
            val prev = currentPackage
            currentPackage = pkg
            if (prev.isNotBlank() && prev != pkg && pkg != "com.box.bridge" && pkg != "com.android.systemui") {
                SkydiveOverlay.clearNumbers()
            }
        }
        val now = System.currentTimeMillis()
        lastUiChangeMs = now
        uiChangeFlow.tryEmit(now)
    }""",
        ),
    ],
    marker="SkydiveOverlay.clearNumbers()",
)

# 3. LiveTalkMode.kt: SpeechRecognizer watchdog + pill layout fix + expanded off-phrases
patch_file(
    "app/src/main/java/com/box/bridge/service/LiveTalkMode.kt",
    [
        (
            "import android.util.TypedValue",
            "import android.text.TextUtils\nimport android.util.TypedValue",
        ),
        (
            "    private var restartRunnable: Runnable? = null",
            "    private var restartRunnable: Runnable? = null\n    private var watchdogRunnable: Runnable? = null",
        ),
        (
            """        mainHandler.post {
            restartRunnable?.let { mainHandler.removeCallbacks(it) }
            restartRunnable = null
            destroyRecognizerLocked()
            removePillLocked()
        }""",
            """        mainHandler.post {
            restartRunnable?.let { mainHandler.removeCallbacks(it) }
            restartRunnable = null
            cancelWatchdogLocked()
            destroyRecognizerLocked()
            removePillLocked()
        }""",
        ),
        (
            """            override fun onReadyForSpeech(params: Bundle?) {
                if (_enabled.value && !paused) {
                    updatePillState(if (executing) "Driving · say 'stop' anytime" else "Listening...", Color.parseColor("#34D399"))
                }
            }

            override fun onBeginningOfSpeech() {
                updatePillState("Hearing you...", Color.parseColor("#38BDF8"))
            }

            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() {
                if (_enabled.value && !paused) {
                    updatePillState("Processing...", Color.parseColor("#F59E0B"))
                }
            }""",
            """            override fun onReadyForSpeech(params: Bundle?) {
                armWatchdogLocked(14_000L)
                if (_enabled.value && !paused) {
                    updatePillState(if (executing) "Driving · say 'stop'" else "Listening...", Color.parseColor("#34D399"))
                }
            }

            override fun onBeginningOfSpeech() {
                armWatchdogLocked(12_000L)
                updatePillState("Hearing you...", Color.parseColor("#38BDF8"))
            }

            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() {
                armWatchdogLocked(4_500L)
                if (_enabled.value && !paused) {
                    updatePillState("Processing...", Color.parseColor("#F59E0B"))
                }
            }""",
        ),
        (
            """            override fun onResults(results: Bundle?) {
                val spoken = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                    .orEmpty()
                if (spoken.isNotBlank()) {
                    handleSpokenPhrase(spoken)
                }
                scheduleRestartLocked(320L)
            }

            override fun onError(error: Int) {
                val delayMs = when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> 250L
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                        updatePillState("Mic permission needed", Color.parseColor("#FB7185"))
                        2_500L
                    }
                    else -> 650L
                }
                scheduleRestartLocked(delayMs)
            }""",
            """            override fun onResults(results: Bundle?) {
                cancelWatchdogLocked()
                val spoken = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                    .orEmpty()
                if (spoken.isNotBlank()) {
                    handleSpokenPhrase(spoken)
                }
                scheduleRestartLocked(260L)
            }

            override fun onError(error: Int) {
                cancelWatchdogLocked()
                val delayMs = when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> 220L
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                        updatePillState("Mic permission needed", Color.parseColor("#FB7185"))
                        2_500L
                    }
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
                    SpeechRecognizer.ERROR_AUDIO -> {
                        destroyRecognizerLocked()
                        700L
                    }
                    else -> 550L
                }
                scheduleRestartLocked(delayMs)
            }""",
        ),
        (
            """        runCatching { sr.startListening(intent) }.onFailure {
            scheduleRestartLocked(900L)
        }""",
            """        armWatchdogLocked(14_000L)
        runCatching { sr.startListening(intent) }.onFailure {
            cancelWatchdogLocked()
            scheduleRestartLocked(900L)
        }""",
        ),
        (
            """        if (low in setOf("exit live talk", "turn off live talk", "live talk off", "stop listening", "close live talk")) {""",
            """        if (low in setOf(
                "exit live talk", "turn off live talk", "live talk off", "stop listening",
                "close live talk", "turn off talk mode", "off talk mode", "talk mode off",
                "disable talk mode", "close talk mode", "turn off voice",
            )
        ) {""",
        ),
        (
            """                if (!res.isError) {
                    updatePillState("Done · ${textOut.take(28)}", Color.parseColor("#34D399"))
                } else {
                    updatePillState("Queued for Gemini · ${spoken.take(22)}", Color.parseColor("#A78BFA"))
                }""",
            """                if (!res.isError) {
                    updatePillState("Done · ${textOut.take(24)}", Color.parseColor("#34D399"))
                } else {
                    updatePillState("No match · ${spoken.take(18)}", Color.parseColor("#A78BFA"))
                }""",
        ),
        (
            """    private fun destroyRecognizerLocked() {
        val sr = speechRecognizer ?: return
        speechRecognizer = null
        runCatching {
            sr.cancel()
            sr.destroy()
        }
    }""",
            """    private fun armWatchdogLocked(timeoutMs: Long) {
        cancelWatchdogLocked()
        if (!_enabled.value || paused) return
        val r = Runnable {
            if (_enabled.value && !paused) {
                BridgeState.log("TALK", "SpeechRecognizer watchdog recovery (${timeoutMs}ms)")
                destroyRecognizerLocked()
                updatePillState("Listening...", Color.parseColor("#34D399"))
                startListeningLocked()
            }
        }
        watchdogRunnable = r
        mainHandler.postDelayed(r, timeoutMs)
    }

    private fun cancelWatchdogLocked() {
        watchdogRunnable?.let { mainHandler.removeCallbacks(it) }
        watchdogRunnable = null
    }

    private fun destroyRecognizerLocked() {
        cancelWatchdogLocked()
        val sr = speechRecognizer ?: return
        speechRecognizer = null
        runCatching {
            sr.cancel()
            sr.destroy()
        }
    }""",
        ),
        (
            """        val transcript = TextView(svc).apply {
            text = "Listening..."
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
        }""",
            """        val transcript = TextView(svc).apply {
            text = "Listening..."
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(148)
        }""",
        ),
        (
            '        val pauseBtn = TextView(svc).apply {\n            text = "MIC"',
            '        val pauseBtn = TextView(svc).apply {\n            text = "MIC"\n            maxLines = 1\n            isSingleLine = true',
        ),
        (
            '        val stopBtn = TextView(svc).apply {\n            text = "STOP"',
            '        val stopBtn = TextView(svc).apply {\n            text = "STOP"\n            maxLines = 1\n            isSingleLine = true',
        ),
        (
            '        val closeBtn = TextView(svc).apply {\n            text = "✕"',
            '        val closeBtn = TextView(svc).apply {\n            text = "✕"\n            maxLines = 1\n            isSingleLine = true',
        ),
    ],
    marker="armWatchdogLocked",
)

# 4. SkydiveTools.kt: natural commands + visible-button tap fallback + clearNumbers on nav
patch_file(
    "app/src/main/java/com/box/bridge/mcp/SkydiveTools.kt",
    [
        (
            """        if (low in setOf("live talk on", "turn on live talk", "enable live talk", "start live talk")) {
            LiveTalkMode.start(context)
            return@withContext ToolResult.text("Live Talk Mode ON (floating mic pill active).")
        }
        if (low in setOf("live talk off", "turn off live talk", "disable live talk", "stop live talk")) {
            LiveTalkMode.stop()
            return@withContext ToolResult.text("Live Talk Mode OFF.")
        }""",
            """        if (low in setOf("live talk on", "turn on live talk", "enable live talk", "start live talk", "talk mode on", "turn on talk mode", "enable talk mode")) {
            LiveTalkMode.start(context)
            return@withContext ToolResult.text("Live Talk Mode ON (floating mic pill active).")
        }
        if (low in setOf("live talk off", "turn off live talk", "disable live talk", "stop live talk", "talk mode off", "turn off talk mode", "off talk mode", "disable talk mode", "close talk mode", "turn off voice")) {
            LiveTalkMode.stop()
            return@withContext ToolResult.text("Live Talk Mode OFF.")
        }""",
        ),
        (
            """        if (low in setOf("clear", "clear overlay", "hide numbers", "hide overlay")) {
            SkydiveOverlay.clear()
            return@withContext ToolResult.text("Overlay cleared.")
        }""",
            """        if (low in setOf("clear", "clear screen", "clear overlay", "hide numbers", "remove numbers", "hide boxes", "clear boxes", "remove boxes", "hide overlay")) {
            SkydiveOverlay.clear()
            return@withContext ToolResult.text("Overlay cleared.")
        }""",
        ),
        (
            """        when (low) {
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
            }""",
            """        when (low) {
            "back", "go back" -> {
                lastInstantCommand = cleaned
                SkydiveOverlay.clearNumbers()
                val ok = a11y?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) == true ||
                    ShellEngine.exec("input keyevent KEYCODE_BACK", 5).exitCode == 0
                return@withContext ToolResult.text("Went back", isError = !ok)
            }
            "home", "go home", "home screen", "close this app", "close app", "exit app", "exit this app", "minimize", "minimize app", "close" -> {
                lastInstantCommand = cleaned
                SkydiveOverlay.clearNumbers()
                val ok = a11y?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME) == true ||
                    ShellEngine.exec("input keyevent KEYCODE_HOME", 5).exitCode == 0
                return@withContext ToolResult.text(if (low.contains("close") || low.contains("exit")) "Closed app" else "Went home", isError = !ok)
            }
            "force close", "force close app", "kill this app", "kill app" -> {
                lastInstantCommand = cleaned
                SkydiveOverlay.clearNumbers()
                val curPkg = a11y?.currentPackage.orEmpty()
                if (curPkg.isNotBlank() && curPkg != "com.box.bridge" && curPkg != "com.android.systemui" && !curPkg.contains("launcher")) {
                    ShellEngine.exec("am force-stop $curPkg", 5)
                }
                a11y?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                return@withContext ToolResult.text("Force-closed ${curPkg.ifBlank { "app" }}")
            }
            "recents", "recent apps", "app switcher", "overview" -> {
                lastInstantCommand = cleaned
                SkydiveOverlay.clearNumbers()
                val ok = a11y?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS) == true ||
                    ShellEngine.exec("input keyevent KEYCODE_APP_SWITCH", 5).exitCode == 0
                return@withContext ToolResult.text("Opened recents", isError = !ok)
            }""",
        ),
        (
            """                if (launchIntent != null) {
                    context.startActivity(launchIntent)
                    return@withContext ToolResult.text("Opened '$label' ($pkg)")
                }""",
            """                if (launchIntent != null) {
                    SkydiveOverlay.clearNumbers()
                    context.startActivity(launchIntent)
                    return@withContext ToolResult.text("Opened '$label' ($pkg)")
                }""",
        ),
        (
            """        ToolResult.text("Not a local instant command: '$cleaned'", isError = true)""",
            """        // Direct visible-button fallback: if a short spoken phrase (1-4 words) matches a visible control on screen, tap it
        val wordCount = cleaned.split(Regex("\\\\s+")).count { it.isNotBlank() }
        if (a11y != null && wordCount in 1..4 && cleaned.length >= 2) {
            val match = a11y.findNodeBounds(cleaned, 0)
            if (match != null) {
                lastInstantCommand = cleaned
                return@withContext bridgeTools.call(
                    "tap_element",
                    buildJsonObject {
                        put("query", cleaned)
                        put("long_press", false)
                    },
                )
            }
        }

        ToolResult.text("Not a local instant command: '$cleaned'", isError = true)""",
        ),
    ],
    marker="close this app",
)

# 5. BridgeScreen.kt: wire LiveTalkSettingsSection(context) inside SettingsOverlay
patch_file(
    "app/src/main/java/com/box/bridge/ui/BridgeScreen.kt",
    [
        (
            '            Text("TUNNEL MODE", style = ClearType.Eyebrow, color = c.inkSoft)',
            '            LiveTalkSettingsSection(context = context)\n\n            Text("TUNNEL MODE", style = ClearType.Eyebrow, color = c.inkSoft)',
        ),
    ],
    marker="LiveTalkSettingsSection(context = context)",
)
print("[v2.5.1] All patches applied cleanly.")
