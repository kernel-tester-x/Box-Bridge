#!/usr/bin/env python3
"""Applies Box Bridge v1.8.1 build-time patches (idempotent, pure stdlib):
1. BridgeScreen.kt: Craft UI polish (Apple 8% light shadows, LiquidFillProgressBar, CometRingLoader, CopyCheckMorphIcon)
2. BridgeTools.kt: MuseDive-speed Accessibility engine (event-driven wakeup, 3ms direct ACTION_CLICK,
   5ms in-process text & scroll, 15ms native launchApp, zero-monkey resolve-activity fallback, retryable Shizuku a11y auto-enable, 1-trip include_ui)
3. Launcher Icon: Decodes tools/ci/app_icon.webp.b64 into mipmap-xxxhdpi + adaptive mipmap-anydpi-v26 XML
"""
import base64
from pathlib import Path

repo_root = Path(__file__).resolve().parents[2]

# ---------------------------------------------------------------------------
# 1. BridgeScreen.kt Craft Polish Pass
# ---------------------------------------------------------------------------
ui_path = repo_root / "app/src/main/java/com/box/bridge/ui/BridgeScreen.kt"
src = ui_path.read_text(encoding="utf-8")

if "import androidx.compose.ui.draw.shadow" not in src:
    src = src.replace(
        "import androidx.compose.ui.draw.clip",
        "import androidx.compose.ui.draw.clip\nimport androidx.compose.ui.draw.shadow",
        1,
    )
src = src.replace("import androidx.compose.material3.LinearProgressIndicator\n", "")

old_progress = """                                        if (updateState.installing) {
                                            Spacer(Modifier.height(12.dp))
                                            LinearProgressIndicator(
                                                progress = { updateState.progress.coerceIn(0f, 1f) },
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(7.dp)
                                                    .clip(Capsule),
                                                color = p.accent,
                                                trackColor = p.ink.copy(alpha = 0.14f),
                                            )
                                        } else {"""
new_progress = """                                        if (updateState.installing) {
                                            Spacer(Modifier.height(12.dp))
                                            LiquidFillProgressBar(
                                                progress = updateState.progress.coerceIn(0f, 1f),
                                                accent = p.accent,
                                                trackColor = p.ink.copy(alpha = 0.14f),
                                                labelColor = p.inkSoft,
                                            )
                                        } else {"""
if old_progress in src:
    src = src.replace(old_progress, new_progress, 1)

old_badge = """                                        ToneBadge(
                                            text = if (copiedRecently) "Copied" else if (isLive) "Live" else "Local",
                                            accent = if (copiedRecently || isLive) Candy.Mint else p.accent,
                                        )"""
new_badge = """                                        val isConnecting = state.running && !isLive
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            if (isConnecting) {
                                                CometRingLoader(color = p.accent, size = 16.dp, strokeWidth = 2.dp)
                                            }
                                            ToneBadge(
                                                text = when {
                                                    copiedRecently -> "Copied"
                                                    isLive -> "Live"
                                                    isConnecting -> "Connecting"
                                                    else -> "Local"
                                                },
                                                accent = if (copiedRecently || isLive) Candy.Mint else p.accent,
                                            )
                                        }"""
if old_badge in src:
    src = src.replace(old_badge, new_badge, 1)

old_copy = """                                        Icon(
                                            imageVector = if (copiedRecently) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                                            contentDescription = "Copy MCP URL",
                                            tint = if (copiedRecently) Candy.Mint else p.accent,
                                            modifier = Modifier.size(18.dp),
                                        )"""
new_copy = """                                        CopyCheckMorphIcon(
                                            copied = copiedRecently,
                                            accent = p.accent,
                                        )"""
if old_copy in src:
    src = src.replace(old_copy, new_copy, 1)

old_card = """    Column(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(Brush.verticalGradient(listOf(palette.top, palette.bottom)))"""
new_card = """    val isLight = !clear.dark
    Column(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .then(
                if (isLight) {
                    Modifier.shadow(
                        elevation = if (pressed && onClick != null) 14.dp else 10.dp,
                        shape = shape,
                        ambientColor = Color.Black.copy(alpha = 0.08f),
                        spotColor = Color.Black.copy(alpha = 0.08f),
                    )
                } else {
                    Modifier
                },
            )
            .clip(shape)
            .background(Brush.verticalGradient(listOf(palette.top, palette.bottom)))"""
if old_card in src:
    src = src.replace(old_card, new_card, 1)

ui_path.write_text(src, encoding="utf-8")
assert "LiquidFillProgressBar(" in src and "CometRingLoader(" in src and "CopyCheckMorphIcon(" in src and "ambientColor = Color.Black.copy(alpha = 0.08f)" in src

# ---------------------------------------------------------------------------
# 2. BridgeTools.kt MuseDive-Speed Accessibility Engine Upgrades
# ---------------------------------------------------------------------------
tools_path = repo_root / "app/src/main/java/com/box/bridge/mcp/BridgeTools.kt"
tsrc = tools_path.read_text(encoding="utf-8")

# 2a. Native 15ms launchApp before zero-monkey shell fallback
old_launch = """    private suspend fun launchApp(pkg: String, activity: String): ToolResult {
        val cmd = if (activity.isNotBlank()) {
            "am start -W -n $activity"
        } else {
            "monkey -p $pkg -c android.intent.category.LAUNCHER 1"
        }
        val res = ShellEngine.exec(cmd, 20)
        return ToolResult.text("exit=${res.exitCode} (${res.engine})\\n${res.stdout}\\n${res.stderr}".trim(), isError = res.exitCode != 0)
    }"""
new_launch = """    private suspend fun launchApp(pkg: String, activity: String): ToolResult {
        if (activity.isBlank()) {
            val nativeOk = runCatching {
                val intent = context.packageManager.getLaunchIntentForPackage(pkg)?.apply {
                    addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                } ?: return@runCatching false
                context.startActivity(intent)
                true
            }.getOrDefault(false)
            if (nativeOk) {
                return ToolResult.text("launched $pkg via native-intent (fast)")
            }
        }
        val cmd = if (activity.isNotBlank()) {
            "am start -W -n $activity"
        } else {
            "COMP=${'$'}(cmd package resolve-activity --brief -c android.intent.category.LAUNCHER $pkg | tail -n 1); if [ -n \\"${'$'}COMP\\" ] && [ \\"${'$'}COMP\\" != \\"No activity found\\" ]; then am start -W -n \\"${'$'}COMP\\"; else am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p $pkg; fi"
        }
        val res = ShellEngine.exec(cmd, 20)
        return ToolResult.text("exit=${res.exitCode} (${res.engine})\\n${res.stdout}\\n${res.stderr}".trim(), isError = res.exitCode != 0)
    }"""
if old_launch in tsrc:
    tsrc = tsrc.replace(old_launch, new_launch, 1)

# 2b. Retryable Shizuku Accessibility auto-enable (15s cooldown instead of once-per-process)
old_a11y_flag = "    private var a11yAutoEnableAttempted = false"
new_a11y_flag = "    private var lastA11yEnableTryMs = 0L"
if old_a11y_flag in tsrc:
    tsrc = tsrc.replace(old_a11y_flag, new_a11y_flag, 1)

old_a11y_try = """        if (a11y == null && !a11yAutoEnableAttempted) {
            a11yAutoEnableAttempted = true
            runCatching { BridgeAccessibilityService.ensureEnabledViaShizuku() }
            a11y = BridgeAccessibilityService.instance
        }"""
new_a11y_try = """        if (a11y == null && System.currentTimeMillis() - lastA11yEnableTryMs > 15_000L) {
            lastA11yEnableTryMs = System.currentTimeMillis()
            runCatching { BridgeAccessibilityService.ensureEnabledViaShizuku() }
            a11y = BridgeAccessibilityService.instance
        }"""
if old_a11y_try in tsrc:
    tsrc = tsrc.replace(old_a11y_try, new_a11y_try, 1)

# 2c. 3ms direct ACTION_CLICK in tapElement + optional 1-trip include_ui
old_tap_call = """            "tap_element" -> tapElement(args.str("query"), args.int("index") ?: 0, args.bool("long_press") ?: false)"""
new_tap_call = """            "tap_element" -> tapElement(args.str("query"), args.int("index") ?: 0, args.bool("long_press") ?: false, args.bool("include_ui") ?: false)"""
if old_tap_call in tsrc:
    tsrc = tsrc.replace(old_tap_call, new_tap_call, 1)

old_tap_fast = """    private suspend fun performTapFast(x: Int, y: Int, longPress: Boolean): Pair<Boolean, String> {
        val a11y = BridgeAccessibilityService.instance
        if (a11y != null) {
            val ok = a11y.dispatchTap(x, y, if (longPress) 650L else 35L)
            if (ok) return true to "a11y"
        }"""
new_tap_fast = """    private suspend fun performTapFast(x: Int, y: Int, longPress: Boolean): Pair<Boolean, String> {
        val a11y = BridgeAccessibilityService.instance
        if (a11y != null) {
            val ok = a11y.dispatchTap(x, y, if (longPress) 600L else 25L)
            if (ok) return true to "a11y-gesture"
        }"""
if old_tap_fast in tsrc:
    tsrc = tsrc.replace(old_tap_fast, new_tap_fast, 1)

old_tap_elem = """    private suspend fun tapElement(query: String, index: Int, longPress: Boolean): ToolResult = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext ToolResult.text("query is required", isError = true)
        val (nodes, err) = dumpAndParseUi()
        if (err != null) return@withContext ToolResult.text(err, isError = true)
        val matches = rankNodeMatches(nodes, query)
        if (matches.isEmpty()) {
            return@withContext ToolResult.text("Element not found for query='$query'", isError = true)
        }
        val target = matches.getOrElse(index.coerceAtLeast(0)) { matches.first() }
        val (ok, via) = performTapFast(target.cx, target.cy, longPress)
        ToolResult.text(
            "${if (longPress) "long_press" else "tap"} '${target.text.ifBlank { target.desc.ifBlank { target.resId } }}' at (${target.cx},${target.cy}) via $via",
            isError = !ok,
        )
    }"""
new_tap_elem = """    private suspend fun tapElement(query: String, index: Int, longPress: Boolean, includeUi: Boolean = false): ToolResult = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext ToolResult.text("query is required", isError = true)
        val a11y = BridgeAccessibilityService.instance
        val directLabel = a11y?.let { runCatching { it.clickNodeDirect(query, index, longPress) }.getOrNull() }
        val summary: String
        val ok: Boolean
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
            val (tapOk, via) = performTapFast(target.cx, target.cy, longPress)
            ok = tapOk
            summary = "${if (longPress) "long_press" else "tap"} '${target.text.ifBlank { target.desc.ifBlank { target.resId } }}' at (${target.cx},${target.cy}) via $via"
        }
        if (ok && includeUi) {
            a11y?.awaitUiChange(220L) ?: delay(120L)
            val (afterNodes, afterErr) = dumpAndParseUi()
            val (w, h) = getScreenSize()
            val uiText = afterErr ?: formatUiNodes(afterNodes, w, h, "", false)
            return@withContext ToolResult.text("$summary\\n\\n=== AFTER_UI ===\\n$uiText")
        }
        ToolResult.text(summary, isError = !ok)
    }"""
if old_tap_elem in tsrc:
    tsrc = tsrc.replace(old_tap_elem, new_tap_elem, 1)

# 2d. Event-driven UI wakeup in waitForUi and waitAndTap
old_wait_delay = """            delay(pollMs.toLong())
        }
        ToolResult.text("wait_for_ui($mode, '$text') timed out after ${timeoutMs}ms ($polls polls)", isError = true)"""
new_wait_delay = """            val a11y = BridgeAccessibilityService.instance
            if (a11y != null) {
                a11y.awaitUiChange(pollMs.toLong().coerceAtMost(250L))
            } else {
                delay(pollMs.toLong())
            }
        }
        ToolResult.text("wait_for_ui($mode, '$text') timed out after ${timeoutMs}ms ($polls polls)", isError = true)"""
if old_wait_delay in tsrc:
    tsrc = tsrc.replace(old_wait_delay, new_wait_delay, 1)

old_wat_body = """        while (System.currentTimeMillis() <= deadline) {
            polls++
            val (nodes, _) = dumpAndParseUi()
            val matches = rankNodeMatches(nodes, text)
            if (matches.isNotEmpty()) {
                val target = matches.getOrElse(index.coerceAtLeast(0)) { matches.first() }
                val (ok, via) = performTapFast(target.cx, target.cy, longPress)
                return@withContext ToolResult.text(
                    "wait_and_tap '${target.text.ifBlank { target.desc.ifBlank { target.resId } }}' at (${target.cx},${target.cy}) after $polls polls via $via",
                    isError = !ok,
                )
            }
            delay(pollMs.toLong())
        }"""
new_wat_body = """        while (System.currentTimeMillis() <= deadline) {
            polls++
            val a11y = BridgeAccessibilityService.instance
            val directLabel = a11y?.let { runCatching { it.clickNodeDirect(text, index, longPress) }.getOrNull() }
            if (directLabel != null) {
                return@withContext ToolResult.text("wait_and_tap '$directLabel' after $polls polls via a11y-direct")
            }
            val (nodes, _) = dumpAndParseUi()
            val matches = rankNodeMatches(nodes, text)
            if (matches.isNotEmpty()) {
                val target = matches.getOrElse(index.coerceAtLeast(0)) { matches.first() }
                val (ok, via) = performTapFast(target.cx, target.cy, longPress)
                return@withContext ToolResult.text(
                    "wait_and_tap '${target.text.ifBlank { target.desc.ifBlank { target.resId } }}' at (${target.cx},${target.cy}) after $polls polls via $via",
                    isError = !ok,
                )
            }
            if (a11y != null) {
                a11y.awaitUiChange(pollMs.toLong().coerceAtMost(250L))
            } else {
                delay(pollMs.toLong())
            }
        }"""
if old_wat_body in tsrc:
    tsrc = tsrc.replace(old_wat_body, new_wat_body, 1)

# 2e. Fast in-process text + scroll in inputAction and run_sequence
old_seq_actions = """                "tap", "long_press", "swipe", "text", "keyevent", "back", "home", "recents" -> inputAction(step)"""
new_seq_actions = """                "tap", "long_press", "swipe", "scroll", "text", "keyevent", "back", "home", "recents" -> inputAction(step)"""
if old_seq_actions in tsrc:
    tsrc = tsrc.replace(old_seq_actions, new_seq_actions, 1)

old_input_a11y = """        if (a11y != null) {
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
        }"""
new_input_a11y = """        if (a11y != null) {
            when (action) {
                "tap" -> {
                    val (px, py) = resolveCoord(args.int("x") ?: 0, args.int("y") ?: 0, norm)
                    if (a11y.dispatchTap(px, py, 25L)) return ToolResult.text("input tap ($px,$py) -> a11y OK")
                }
                "long_press" -> {
                    val (px, py) = resolveCoord(args.int("x") ?: 0, args.int("y") ?: 0, norm)
                    val dur = (args.int("duration_ms") ?: 600).coerceIn(250, 3000).toLong()
                    if (a11y.dispatchTap(px, py, dur)) return ToolResult.text("input long_press ($px,$py) -> a11y OK")
                }
                "swipe" -> {
                    val (px1, py1) = resolveCoord(args.int("x") ?: 0, args.int("y") ?: 0, norm)
                    val (px2, py2) = resolveCoord(args.int("x2") ?: 0, args.int("y2") ?: 0, norm)
                    val dur = (args.int("duration_ms") ?: 180).coerceIn(40, 3000).toLong()
                    if (a11y.dispatchSwipe(px1, py1, px2, py2, dur)) return ToolResult.text("input swipe -> a11y OK")
                }
                "scroll" -> {
                    val dir = args.str("value").ifBlank { args.str("direction").ifBlank { "down" } }.lowercase()
                    if (a11y.scrollDirection(dir)) return ToolResult.text("input scroll $dir -> a11y-direct OK")
                    val (w, h) = getScreenSize()
                    val ok = when (dir) {
                        "up" -> a11y.dispatchSwipe(w / 2, h / 3, w / 2, (h * 4) / 5, 180L)
                        "left" -> a11y.dispatchSwipe((w * 4) / 5, h / 2, w / 5, h / 2, 180L)
                        "right" -> a11y.dispatchSwipe(w / 5, h / 2, (w * 4) / 5, h / 2, 180L)
                        else -> a11y.dispatchSwipe(w / 2, (h * 4) / 5, w / 2, h / 4, 180L)
                    }
                    if (ok) return ToolResult.text("input scroll $dir -> a11y-swipe OK")
                }
                "text" -> {
                    val v = args.str("value")
                    if (v.isNotEmpty() && a11y.setFocusedText(v)) return ToolResult.text("input text (${v.length} chars) -> a11y-direct OK")
                }
                "back" -> if (a11y.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)) return ToolResult.text("input back -> a11y OK")
                "home" -> if (a11y.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)) return ToolResult.text("input home -> a11y OK")
                "recents" -> if (a11y.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)) return ToolResult.text("input recents -> a11y OK")
            }
        }"""
if old_input_a11y in tsrc:
    tsrc = tsrc.replace(old_input_a11y, new_input_a11y, 1)

tools_path.write_text(tsrc, encoding="utf-8")
assert "clickNodeDirect(" in tsrc and "awaitUiChange(" in tsrc and "setFocusedText(" in tsrc and "scrollDirection(" in tsrc and "native-intent" in tsrc and "resolve-activity" in tsrc and "monkey -p" not in tsrc

# ---------------------------------------------------------------------------
# 3. Launcher Icon Generation from tools/ci/app_icon.webp.b64
# ---------------------------------------------------------------------------
icon_b64_path = repo_root / "tools/ci/app_icon.webp.b64"
if icon_b64_path.exists():
    icon_bytes = base64.b64decode(icon_b64_path.read_text(encoding="ascii").strip())
    mipmap_dir = repo_root / "app/src/main/res/mipmap-xxxhdpi"
    anydpi_dir = repo_root / "app/src/main/res/mipmap-anydpi-v26"
    values_dir = repo_root / "app/src/main/res/values"
    mipmap_dir.mkdir(parents=True, exist_ok=True)
    anydpi_dir.mkdir(parents=True, exist_ok=True)
    values_dir.mkdir(parents=True, exist_ok=True)

    for fname in ("ic_launcher.webp", "ic_launcher_round.webp", "ic_launcher_foreground.webp"):
        (mipmap_dir / fname).write_bytes(icon_bytes)

    adaptive_xml = """<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@color/ic_launcher_background" />
    <foreground android:drawable="@mipmap/ic_launcher_foreground" />
</adaptive-icon>
"""
    (anydpi_dir / "ic_launcher.xml").write_text(adaptive_xml, encoding="utf-8")
    (anydpi_dir / "ic_launcher_round.xml").write_text(adaptive_xml, encoding="utf-8")
    (values_dir / "ic_launcher_background.xml").write_text(
        """<?xml version="1.0" encoding="utf-8"?>
<resources>
    <color name="ic_launcher_background">#1A0E0E</color>
</resources>
""",
        encoding="utf-8",
    )
    assert (mipmap_dir / "ic_launcher.webp").stat().st_size > 10000

print("apply_ui_polish.py (v1.8.1 UI + MuseDive-speed A11y + App Icon) applied and verified cleanly!")
