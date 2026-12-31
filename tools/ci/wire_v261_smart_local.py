#!/usr/bin/env python3
"""Idempotent v2.6.1 smart local execution fixes:
- Handle 'say hi to my mom', 'send hello to dad', 'text Rohit ...' locally via WhatsApp without needing the word 'WhatsApp'.
- Handle 'open settings', 'open system', 'open wifi', 'open bluetooth', 'open camera', 'open phone', etc. via native Android intents in 15ms.
- Handle 'turn on/off wifi' and 'turn on/off bluetooth' locally via Shizuku.
- Strip trailing filler words ('please', 'now', 'app', 'for me', 'bro') before resolving apps.
"""
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]


def patch_file(rel_path: str, replacements: list[tuple[str, str]], marker: str) -> None:
    p = ROOT / rel_path
    src = p.read_text(encoding="utf-8")
    if marker in src:
        print(f"[v2.6.1] Already patched: {rel_path}")
        return
    for old, new in replacements:
        if old not in src:
            raise AssertionError(f"[v2.6.1] Anchor not found in {rel_path}: {old[:80]!r}")
        src = src.replace(old, new, 1)
    p.write_text(src, encoding="utf-8")
    print(f"[v2.6.1] Patched: {rel_path}")


patch_file(
    "app/src/main/java/com/box/bridge/mcp/SkydiveTools.kt",
    [
        (
            "import android.media.AudioManager",
            "import android.media.AudioManager\nimport android.provider.Settings",
        ),
        (
            """        val openMatch = Regex("^(open|launch|start|switch to)\\\\s+(.+)$", RegexOption.IGNORE_CASE).find(cleaned)
        if (openMatch != null) {
            val appQuery = openMatch.groupValues[2].trim()
            lastInstantCommand = cleaned
            val resolved = BridgeAccessibilityService.resolveAppPackage(context, appQuery)""",
            r"""        if (low in setOf("wifi on", "turn on wifi", "enable wifi", "turn on wi-fi")) {
            ShellEngine.exec("svc wifi enable", 4)
            return@withContext ToolResult.text("Wi-Fi turned ON")
        }
        if (low in setOf("wifi off", "turn off wifi", "disable wifi", "turn off wi-fi")) {
            ShellEngine.exec("svc wifi disable", 4)
            return@withContext ToolResult.text("Wi-Fi turned OFF")
        }
        if (low in setOf("bluetooth on", "turn on bluetooth", "enable bluetooth")) {
            ShellEngine.exec("svc bluetooth enable", 4)
            return@withContext ToolResult.text("Bluetooth turned ON")
        }
        if (low in setOf("bluetooth off", "turn off bluetooth", "disable bluetooth")) {
            ShellEngine.exec("svc bluetooth disable", 4)
            return@withContext ToolResult.text("Bluetooth turned OFF")
        }

        val openMatch = Regex("^(open|launch|start|switch to|go to)\\s+(.+)$", RegexOption.IGNORE_CASE).find(cleaned)
        if (openMatch != null) {
            val appQuery = openMatch.groupValues[2]
                .replace(Regex("\\s+(?:please|now|app|for me|bro|pls)$", RegexOption.IGNORE_CASE), "")
                .trim()
            val qLow = appQuery.lowercase()
            lastInstantCommand = cleaned

            // Direct Android system intents (15ms, works even if launcher label differs)
            val systemAction: Pair<String, String>? = when (qLow) {
                "settings", "setting", "system", "system settings", "phone settings", "device settings" ->
                    Settings.ACTION_SETTINGS to "Settings"
                "wifi", "wi-fi", "wifi settings", "wi-fi settings" ->
                    Settings.ACTION_WIFI_SETTINGS to "Wi-Fi Settings"
                "bluetooth", "bluetooth settings" ->
                    Settings.ACTION_BLUETOOTH_SETTINGS to "Bluetooth Settings"
                "display", "display settings", "brightness" ->
                    Settings.ACTION_DISPLAY_SETTINGS to "Display Settings"
                "battery", "battery settings" ->
                    Settings.ACTION_BATTERY_SAVER_SETTINGS to "Battery Settings"
                "sound", "sound settings", "volume settings" ->
                    Settings.ACTION_SOUND_SETTINGS to "Sound Settings"
                "apps", "app settings", "applications" ->
                    Settings.ACTION_APPLICATION_SETTINGS to "App Settings"
                "accessibility", "accessibility settings" ->
                    Settings.ACTION_ACCESSIBILITY_SETTINGS to "Accessibility Settings"
                "camera" ->
                    "android.media.action.STILL_IMAGE_CAMERA" to "Camera"
                "phone", "dialer", "keypad" ->
                    Intent.ACTION_DIAL to "Phone"
                else -> null
            }
            if (systemAction != null) {
                SkydiveOverlay.clearNumbers()
                val sysIntent = Intent(systemAction.first).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val ok = runCatching { context.startActivity(sysIntent); true }.getOrDefault(false)
                if (ok) return@withContext ToolResult.text("Opened ${systemAction.second}")
            }

            val resolved = BridgeAccessibilityService.resolveAppPackage(context, appQuery)""",
        ),
        (
            r"""            Regex("^(?:message|text|tell)\\s+([A-Za-z0-9._-]+(?:\\s+[A-Za-z0-9._-]+)?)\\s+(.+?)\\s+(?:on|in)\\s+whatsapp$", RegexOption.IGNORE_CASE) to false,
        )""",
            r"""            Regex("^(?:message|text|tell)\\s+([A-Za-z0-9._-]+(?:\\s+[A-Za-z0-9._-]+)?)\\s+(.+?)\\s+(?:on|in)\\s+whatsapp$", RegexOption.IGNORE_CASE) to false,
            Regex("^(?:say|send)\\s+(.+?)\\s+to\\s+(?:my\\s+)?([A-Za-z0-9._-]+(?:\\s+[A-Za-z0-9._-]+)?)$", RegexOption.IGNORE_CASE) to true,
            Regex("^(?:message|text|tell)\\s+(?:my\\s+)?([A-Za-z0-9._-]+(?:\\s+[A-Za-z0-9._-]+)?)\\s+(?:that\\s+|saying\\s+)?(.+)$", RegexOption.IGNORE_CASE) to false,
        )""",
        ),
    ],
    marker="Settings.ACTION_SETTINGS",
)
print("[v2.6.1] Smart local execution patches applied cleanly.")
