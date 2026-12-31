#!/usr/bin/env python3
"""Idempotent v2.7.0 Skydive Fold 3.0 permanent architecture fixes:
1. Default Auto-Send to Gemini App = OFF in BridgePrefs + add Tap-to-Talk (default ON) & Wake Word ("Hey Box").
2. Update LiveTalkMode to honor Tap-to-Talk (tap MIC -> 1 command -> idle) and optional "Hey Box" wake word.
"""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]


def patch_file(rel_path: str, replacements: list[tuple[str, str]], marker: str) -> None:
    p = ROOT / rel_path
    src = p.read_text(encoding="utf-8")
    if marker in src:
        print(f"[v2.7.0] Already patched: {rel_path}")
        return
    for old, new in replacements:
        if old not in src:
            raise AssertionError(f"[v2.7.0] Anchor not found in {rel_path}: {old[:80]!r}")
        src = src.replace(old, new, 1)
    p.write_text(src, encoding="utf-8")
    print(f"[v2.7.0] Patched: {rel_path}")


# 1. BridgePrefs.kt: Auto-Send OFF by default + Tap-to-Talk ON by default + Wake Word option
patch_file(
    "app/src/main/java/com/box/bridge/service/BridgePrefs.kt",
    [
        (
            '    private const val KEY_VOICE_REPLIES = "voice_replies"',
            '    private const val KEY_VOICE_REPLIES = "voice_replies"\n    private const val KEY_TAP_TO_TALK = "tap_to_talk"\n    private const val KEY_WAKE_WORD_ONLY = "wake_word_only"',
        ),
        (
            """    fun isAutoGeminiHandoff(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_GEMINI_HANDOFF, true)""",
            """    fun isAutoGeminiHandoff(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_GEMINI_HANDOFF, false)""",
        ),
        (
            """    fun setVoiceReplies(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_VOICE_REPLIES, enabled).apply()
    }""",
            """    fun setVoiceReplies(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_VOICE_REPLIES, enabled).apply()
    }

    fun isTapToTalk(context: Context): Boolean =
        prefs(context).getBoolean(KEY_TAP_TO_TALK, true)

    fun setTapToTalk(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_TAP_TO_TALK, enabled).apply()
    }

    fun isWakeWordOnly(context: Context): Boolean =
        prefs(context).getBoolean(KEY_WAKE_WORD_ONLY, false)

    fun setWakeWordOnly(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_WAKE_WORD_ONLY, enabled).apply()
    }""",
        ),
    ],
    marker="KEY_TAP_TO_TALK",
)

# 2. LiveTalkMode.kt: Tap-to-Talk (default ON) + Wake Word ("Hey Box") in continuous mode
patch_file(
    "app/src/main/java/com/box/bridge/service/LiveTalkMode.kt",
    [
        (
            """            mainHandler.post {
                if (!_enabled.value) return@post
                ensurePillAttachedLocked()
                updatePillState("Listening...", Color.parseColor("#38BDF8"))
                startListeningLocked()
            }""",
            """            mainHandler.post {
                if (!_enabled.value) return@post
                ensurePillAttachedLocked()
                if (BridgePrefs.isTapToTalk(ctx)) {
                    paused = true
                    updatePillState("Tap MIC to speak", Color.parseColor("#94A3B8"))
                } else {
                    updatePillState("Listening...", Color.parseColor("#38BDF8"))
                    startListeningLocked()
                }
            }""",
        ),
        (
            """                if (spoken.isNotBlank()) {
                    handleSpokenPhrase(spoken)
                }
                scheduleRestartLocked(260L)""",
            """                if (spoken.isNotBlank()) {
                    handleSpokenPhrase(spoken)
                }
                val ctxLocal = appContext
                if (ctxLocal != null && BridgePrefs.isTapToTalk(ctxLocal)) {
                    paused = true
                    destroyRecognizerLocked()
                    if (spoken.isBlank()) updatePillState("Tap MIC to speak", Color.parseColor("#94A3B8"))
                } else {
                    scheduleRestartLocked(260L)
                }""",
        ),
        (
            """                scheduleRestartLocked(delayMs)
            }""",
            """                val ctxLocal = appContext
                if (ctxLocal != null && BridgePrefs.isTapToTalk(ctxLocal)) {
                    paused = true
                    destroyRecognizerLocked()
                    updatePillState("Tap MIC to speak", Color.parseColor("#94A3B8"))
                } else {
                    scheduleRestartLocked(delayMs)
                }
            }""",
        ),
        (
            """        val low = spoken.lowercase(Locale.US)
        BridgeState.log("TALK", "Heard: \\"$spoken\\"")""",
            r"""        val rawLow = spoken.lowercase(Locale.US)
        BridgeState.log("TALK", "Heard: \"$spoken\"")

        // In continuous mode with Wake Word ON, require "Hey Box" / "Hey Sky" (except instant STOP)
        val effectiveSpoken = if (!BridgePrefs.isTapToTalk(ctx) && BridgePrefs.isWakeWordOnly(ctx) &&
            rawLow !in setOf("stop", "cancel", "abort", "halt")
        ) {
            val wake = Regex("^(?:hey\\s+box|ok\\s+box|okay\\s+box|hey\\s+sky|box)\\s+(.+)$", RegexOption.IGNORE_CASE)
                .find(spoken)
            if (wake == null) {
                updatePillState("Say 'Hey Box ...'", Color.parseColor("#94A3B8"))
                return
            }
            wake.groupValues[1].trim()
        } else {
            spoken
        }
        val low = effectiveSpoken.lowercase(Locale.US)""",
        ),
        (
            "            val res = SkydiveTools.executeVoiceCommand(ctx, spoken, tools, myEpoch)",
            "            val res = SkydiveTools.executeVoiceCommand(ctx, effectiveSpoken, tools, myEpoch)",
        ),
        (
            "                goal = spoken,",
            "                goal = effectiveSpoken,",
        ),
        (
            """            setOnClickListener {
                paused = !paused
                if (paused) {
                    destroyRecognizerLocked()
                    updatePillState("Mic paused", Color.parseColor("#94A3B8"))
                } else {
                    updatePillState("Listening...", Color.parseColor("#34D399"))
                    startListeningLocked()
                }
            }""",
            """            setOnClickListener {
                val ctxLocal = appContext
                if (ctxLocal != null && BridgePrefs.isTapToTalk(ctxLocal)) {
                    if (paused) {
                        paused = false
                        updatePillState("Listening...", Color.parseColor("#34D399"))
                        startListeningLocked()
                    } else {
                        paused = true
                        destroyRecognizerLocked()
                        updatePillState("Tap MIC to speak", Color.parseColor("#94A3B8"))
                    }
                } else {
                    paused = !paused
                    if (paused) {
                        destroyRecognizerLocked()
                        updatePillState("Mic paused", Color.parseColor("#94A3B8"))
                    } else {
                        updatePillState("Listening...", Color.parseColor("#34D399"))
                        startListeningLocked()
                    }
                }
            }""",
        ),
    ],
    marker="BridgePrefs.isTapToTalk",
)
print("[v2.7.0] Skydive Fold 3.0 architecture patches applied cleanly.")
