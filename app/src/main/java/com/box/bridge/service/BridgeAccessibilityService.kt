package com.box.bridge.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.os.Looper
import android.provider.Settings
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.box.bridge.shell.ShellEngine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

data class FastUiNode(
    val text: String,
    val desc: String,
    val resId: String,
    val cls: String,
    val clickable: Boolean,
    val editable: Boolean,
    val enabled: Boolean,
    val checked: Boolean,
    val selected: Boolean,
    val layer: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val cx: Int get() = (left + right) / 2
    val cy: Int get() = (top + bottom) / 2
    val label: String get() = text.ifBlank { desc.ifBlank { resId } }
}

class BridgeAccessibilityService : AccessibilityService() {

    private val uiChangeFlow = MutableSharedFlow<Long>(replay = 0, extraBufferCapacity = 16)

    @Volatile
    var currentPackage: String = ""
        private set

    @Volatile
    var lastUiChangeMs: Long = 0L
        private set

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        BridgeState.log("A11Y", "Skydive Turbo Engine v2.5 connected (18ms Gestures + Visual Ink + Live Talk Mode)")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString()
        if (!pkg.isNullOrBlank()) currentPackage = pkg
        val now = System.currentTimeMillis()
        lastUiChangeMs = now
        uiChangeFlow.tryEmit(now)
    }

    override fun onInterrupt() {
    }

    override fun onDestroy() {
        LiveTalkMode.stop()
        SkydiveOverlay.hide()
        LiveStatusOverlay.hide()
        if (instance === this) instance = null
        BridgeState.log("A11Y", "Skydive Engine disconnected")
        super.onDestroy()
    }

    /** Suspends until the next Android window/content change event or timeout. */
    suspend fun awaitUiChange(timeoutMs: Long): Boolean {
        if (BridgeKillSwitch.isAborted()) return false
        return withTimeoutOrNull(timeoutMs.coerceIn(15L, 5_000L)) {
            uiChangeFlow.first()
            true
        } ?: false
    }

    /**
     * Turbo Freefall settle (Act-or-Wait) using event-driven Accessibility events.
     * Respects BridgeKillSwitch & turboSpeed for ultra-fast multi-step responsiveness.
     */
    suspend fun awaitSettled(
        actionStartMs: Long,
        reactTimeoutMs: Long = if (BridgeKillSwitch.turboSpeed) 260L else 550L,
        quietMs: Long = if (BridgeKillSwitch.turboSpeed) 90L else 180L,
        maxTotalMs: Long = if (BridgeKillSwitch.turboSpeed) 650L else 1_400L,
    ): Pair<Boolean, Long> {
        val hardDeadline = actionStartMs + maxTotalMs.coerceIn(120L, 5_000L)
        val reactDeadline = minOf(actionStartMs + reactTimeoutMs.coerceIn(60L, 3_000L), hardDeadline)

        while (lastUiChangeMs <= actionStartMs) {
            if (BridgeKillSwitch.isAborted()) {
                return false to (System.currentTimeMillis() - actionStartMs)
            }
            val left = reactDeadline - System.currentTimeMillis()
            if (left <= 0L) {
                return false to (System.currentTimeMillis() - actionStartMs)
            }
            awaitUiChange(minOf(left, 80L))
        }

        while (true) {
            if (BridgeKillSwitch.isAborted()) {
                return true to (System.currentTimeMillis() - actionStartMs)
            }
            val now = System.currentTimeMillis()
            if (now >= hardDeadline) {
                return true to (now - actionStartMs)
            }
            val quietFor = now - lastUiChangeMs
            if (quietFor >= quietMs) {
                return true to (now - actionStartMs)
            }
            val waitSlice = minOf(quietMs - quietFor, hardDeadline - now).coerceAtLeast(15L)
            awaitUiChange(waitSlice)
        }
    }

    private fun cleanText(raw: CharSequence?): String {
        if (raw == null) return ""
        val sb = StringBuilder(raw.length)
        var prevSpace = false
        for (ch in raw) {
            val type = Character.getType(ch)
            if (type == Character.FORMAT.toInt()) continue
            if (ch.isWhitespace()) {
                if (!prevSpace && sb.isNotEmpty()) {
                    sb.append(' ')
                    prevSpace = true
                }
            } else {
                sb.append(ch)
                prevSpace = false
            }
            if (sb.length >= 200) break
        }
        return sb.toString().trim()
    }

    /** Pulls the first visible human label from direct children of a clickable row (e.g. Settings LinearLayout -> "Battery"). */
    private fun findFirstChildLabel(node: AccessibilityNodeInfo, maxDepth: Int = 3): String {
        if (maxDepth <= 0) return ""
        val count = node.childCount.coerceAtMost(8)
        for (i in 0 until count) {
            val child = node.getChild(i) ?: continue
            if (!child.isVisibleToUser) continue
            val t = if (child.isPassword) "" else cleanText(child.text)
            if (t.isNotEmpty()) return t
            val d = cleanText(child.contentDescription)
            if (d.isNotEmpty()) return d
            val nested = findFirstChildLabel(child, maxDepth - 1)
            if (nested.isNotEmpty()) return nested
        }
        return ""
    }

    fun dumpNodes(): List<FastUiNode> {
        val out = mutableListOf<FastUiNode>()
        val orderedRoots = mutableListOf<Pair<String, AccessibilityNodeInfo>>()
        runCatching {
            val allWins = windows
            if (!allWins.isNullOrEmpty()) {
                val sorted = allWins
                    .filter { it.root != null && it.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }
                    .sortedByDescending { it.layer }
                val topLayer = sorted.firstOrNull()?.layer ?: 0
                for (w in sorted) {
                    val r = w.root ?: continue
                    val layerTag = when {
                        w.type == AccessibilityWindowInfo.TYPE_SYSTEM -> "system"
                        sorted.size > 1 && w.layer == topLayer && w.isFocused &&
                            (w.title?.toString()?.contains("dialog", ignoreCase = true) == true || w.layer > sorted.last().layer) -> "dialog"
                        else -> ""
                    }
                    if (orderedRoots.none { it.second == r }) {
                        orderedRoots.add(layerTag to r)
                    }
                }
            }
            val active = rootInActiveWindow
            if (active != null && orderedRoots.none { it.second == active }) {
                orderedRoots.add(0, "" to active)
            }
        }

        val rect = Rect()
        fun walk(node: AccessibilityNodeInfo?, depth: Int, layerTag: String) {
            if (node == null || depth > 32 || out.size >= 400) return
            if (!node.isVisibleToUser) return
            val isPwd = node.isPassword
            var text = if (isPwd) "[hidden]" else cleanText(node.text)
            val desc = cleanText(node.contentDescription)
            val resId = node.viewIdResourceName?.substringAfterLast('/')?.trim().orEmpty()
            val clickable = node.isClickable || node.isFocusable
            val editable = node.isEditable
            if (clickable && text.isEmpty() && desc.isEmpty() && node.childCount in 1..6) {
                val childLabel = findFirstChildLabel(node, 2)
                if (childLabel.isNotEmpty()) text = childLabel
            }
            if (text.isNotEmpty() || desc.isNotEmpty() || clickable || editable) {
                node.getBoundsInScreen(rect)
                if (rect.right > rect.left && rect.bottom > rect.top) {
                    val cls = node.className?.toString()?.substringAfterLast('.').orEmpty()
                    out.add(
                        FastUiNode(
                            text = text,
                            desc = desc,
                            resId = resId,
                            cls = cls,
                            clickable = clickable,
                            editable = editable,
                            enabled = node.isEnabled,
                            checked = node.isChecked,
                            selected = node.isSelected,
                            layer = layerTag,
                            left = rect.left,
                            top = rect.top,
                            right = rect.right,
                            bottom = rect.bottom,
                        )
                    )
                }
            }
            val count = node.childCount
            for (i in 0 until count) {
                walk(node.getChild(i), depth + 1, layerTag)
            }
        }
        for ((layerTag, root) in orderedRoots) {
            walk(root, 0, layerTag)
        }
        return out
    }

    /** Finds the highest-priority visible UI node matching [query] without clicking it. */
    fun findNodeBounds(query: String, index: Int = 0): FastUiNode? {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return null
        val nodes = dumpNodes()
        if (nodes.isEmpty()) return null
        val wordRegex = Regex("\\b" + Regex.escape(q) + "\\b")
        val ranked = nodes.mapNotNull { n ->
            val tl = n.text.lowercase()
            val dl = n.desc.lowercase()
            val rl = n.resId.lowercase()
            val score = when {
                tl == q || dl == q || rl == q -> 0
                tl.startsWith(q) || dl.startsWith(q) -> 1
                wordRegex.containsMatchIn(tl) || wordRegex.containsMatchIn(dl) -> 2
                tl.contains(q) || dl.contains(q) || rl.contains(q) -> 3
                else -> -1
            }
            if (score >= 0) Triple(score, if (n.clickable) 0 else 1, n) else null
        }.sortedWith(compareBy({ it.first }, { it.second }))
        return ranked.getOrElse(index.coerceAtLeast(0)) { ranked.firstOrNull() ?: return null }.third
    }

    /**
     * Skydive Turbo tap engine:
     * - Snappy 18ms real touch gestures with Skydive ripple in GESTURE mode (feels instant & alive).
     * - 3ms ACTION_CLICK + ripple in FAST_DIRECT mode.
     * - Guide & Dry-Run modes highlight without touching.
     */
    fun clickNodeDirect(query: String, index: Int = 0, longPress: Boolean = false): String? {
        if (BridgeKillSwitch.isAborted()) return null
        val q = query.trim().lowercase()
        if (q.isEmpty()) return null
        val roots = mutableListOf<AccessibilityNodeInfo>()
        runCatching {
            val allWins = windows
            if (!allWins.isNullOrEmpty()) {
                allWins
                    .filter { it.root != null && it.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }
                    .sortedByDescending { it.layer }
                    .forEach { w -> w.root?.let { r -> if (roots.none { it == r }) roots.add(r) } }
            }
            val active = rootInActiveWindow
            if (active != null && roots.none { it == active }) roots.add(0, active)
        }
        if (roots.isEmpty()) return null

        val wordRegex = Regex("\\b" + Regex.escape(q) + "\\b")
        val matches = mutableListOf<Triple<Int, Int, Pair<String, AccessibilityNodeInfo>>>()

        fun walk(node: AccessibilityNodeInfo?, depth: Int, winRank: Int) {
            if (node == null || depth > 32) return
            if (!node.isVisibleToUser || !node.isEnabled) return
            val t = if (node.isPassword) "" else cleanText(node.text)
            val d = cleanText(node.contentDescription)
            val r = node.viewIdResourceName?.substringAfterLast('/')?.trim().orEmpty()
            val tl = t.lowercase()
            val dl = d.lowercase()
            val rl = r.lowercase()
            val score = when {
                tl == q || dl == q || rl == q -> 0
                tl.startsWith(q) || dl.startsWith(q) -> 1
                wordRegex.containsMatchIn(tl) || wordRegex.containsMatchIn(dl) -> 2
                tl.contains(q) || dl.contains(q) || rl.contains(q) -> 3
                else -> -1
            }
            if (score >= 0) {
                val label = t.ifBlank { d.ifBlank { r } }
                val priority = (score * 10) + winRank
                matches.add(Triple(priority, if (node.isClickable) 0 else 1, label to node))
            }
            for (i in 0 until node.childCount) {
                walk(node.getChild(i), depth + 1, winRank)
            }
        }
        roots.forEachIndexed { idx, root -> walk(root, 0, idx) }
        if (matches.isEmpty()) return null
        val sorted = matches.sortedWith(compareBy({ it.first }, { it.second }))
        val (label, matchedNode) = sorted.getOrElse(index.coerceAtLeast(0)) { sorted.first() }.third

        val bounds = Rect()
        matchedNode.getBoundsInScreen(bounds)
        val hasBounds = bounds.right > bounds.left && bounds.bottom > bounds.top
        val cx = bounds.centerX()
        val cy = bounds.centerY()

        when (BridgeKillSwitch.mode) {
            BridgeKillSwitch.ExecutionMode.GUIDE -> {
                if (hasBounds) {
                    SkydiveOverlay.showCallout(
                        left = bounds.left,
                        top = bounds.top,
                        right = bounds.right,
                        bottom = bounds.bottom,
                        title = "${if (longPress) "Long-press" else "Tap"}: $label",
                        subtitle = "Guide mode · tap here yourself",
                        accentColor = SkydiveOverlay.COLOR_AMBER,
                    )
                }
                return "[GUIDE] $label"
            }
            BridgeKillSwitch.ExecutionMode.DRY_RUN -> {
                if (hasBounds) {
                    SkydiveOverlay.showCallout(
                        left = bounds.left,
                        top = bounds.top,
                        right = bounds.right,
                        bottom = bounds.bottom,
                        title = "[DRY-RUN] ${if (longPress) "Long-press" else "Tap"}: $label",
                        subtitle = "Preview at ($cx, $cy) · no touch sent",
                        accentColor = SkydiveOverlay.COLOR_CYAN,
                    )
                }
                return "[DRY-RUN] $label"
            }
            BridgeKillSwitch.ExecutionMode.DRIVE -> Unit
        }

        if (BridgeKillSwitch.tapStyle == BridgeKillSwitch.TapStyle.GESTURE && hasBounds) {
            val dur = if (longPress) 550L else if (BridgeKillSwitch.turboSpeed) 18L else 35L
            if (longPress) {
                SkydiveOverlay.showLongPress(cx, cy, dur, label)
            } else {
                SkydiveOverlay.showTap(cx, cy, label)
            }
            if (dispatchTapBlocking(cx, cy, dur)) {
                return label
            }
        }

        val action = if (longPress) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
        var cur: AccessibilityNodeInfo? = matchedNode
        var hops = 0
        while (cur != null && hops < 6) {
            val capable = if (longPress) cur.isLongClickable else cur.isClickable
            if (capable && cur.performAction(action)) {
                if (hasBounds) {
                    if (longPress) SkydiveOverlay.showLongPress(cx, cy, 550L, label)
                    else SkydiveOverlay.showTap(cx, cy, label)
                }
                return label
            }
            cur = cur.parent
            hops++
        }
        return null
    }

    private fun dispatchTapBlocking(x: Int, y: Int, durationMs: Long): Boolean {
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(15L, 3_000L))
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val isMain = Looper.myLooper() == Looper.getMainLooper()
        if (isMain || (BridgeKillSwitch.turboSpeed && durationMs <= 40L)) {
            return dispatchGesture(gesture, null, null)
        }
        val latch = CountDownLatch(1)
        var completed = false
        val dispatched = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    completed = true
                    latch.countDown()
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    completed = false
                    latch.countDown()
                }
            },
            null,
        )
        if (!dispatched) return false
        latch.await((durationMs + 90L).coerceIn(80L, 3_200L), TimeUnit.MILLISECONDS)
        return completed
    }

    /** Instant in-process text entry on the currently focused input (Unicode/space safe, ~5ms). */
    fun setFocusedText(value: String): Boolean {
        if (BridgeKillSwitch.isAborted()) return false
        if (BridgeKillSwitch.mode != BridgeKillSwitch.ExecutionMode.DRIVE) return true
        val focused = findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (focused != null && focused.isEditable) {
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
            }
            if (focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return true
        }
        return setTextByQuery("", value)
    }

    /** Turbo scroll with snappy 105ms flick gesture + glowing swipe trail. */
    fun scrollDirection(direction: String): Boolean {
        if (BridgeKillSwitch.isAborted()) return false
        val dir = direction.lowercase()
        val dm = resources.displayMetrics
        val w = dm.widthPixels.takeIf { it > 0 } ?: 1080
        val h = dm.heightPixels.takeIf { it > 0 } ?: 2400
        if (BridgeKillSwitch.mode != BridgeKillSwitch.ExecutionMode.DRIVE) {
            SkydiveOverlay.showCallout(
                left = w / 4, top = h / 3, right = (w * 3) / 4, bottom = (h * 2) / 3,
                title = "[${BridgeKillSwitch.mode.badge}] Scroll $dir",
                subtitle = "No touch sent",
                accentColor = SkydiveOverlay.COLOR_AMBER,
            )
            return true
        }

        val flickMs = if (BridgeKillSwitch.turboSpeed) 105L else 190L
        when (dir) {
            "up" -> SkydiveOverlay.showSwipe(w / 2, h / 3, w / 2, (h * 2) / 3, flickMs)
            "left" -> SkydiveOverlay.showSwipe((w * 3) / 4, h / 2, w / 4, h / 2, flickMs)
            "right" -> SkydiveOverlay.showSwipe(w / 4, h / 2, (w * 3) / 4, h / 2, flickMs)
            else -> SkydiveOverlay.showSwipe(w / 2, (h * 2) / 3, w / 2, h / 3, flickMs)
        }

        if (BridgeKillSwitch.tapStyle == BridgeKillSwitch.TapStyle.GESTURE) {
            val path = Path().apply {
                when (dir) {
                    "up" -> { moveTo(w / 2f, h * 0.28f); lineTo(w / 2f, h * 0.78f) }
                    "left" -> { moveTo(w * 0.82f, h / 2f); lineTo(w * 0.18f, h / 2f) }
                    "right" -> { moveTo(w * 0.18f, h / 2f); lineTo(w * 0.82f, h / 2f) }
                    else -> { moveTo(w / 2f, h * 0.76f); lineTo(w / 2f, h * 0.24f) }
                }
            }
            val stroke = GestureDescription.StrokeDescription(path, 0L, flickMs)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            if (dispatchGesture(gesture, null, null)) {
                return true
            }
        }

        val root = rootInActiveWindow ?: return false
        val forward = dir in setOf("down", "right", "forward")
        val action = if (forward) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        } else {
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        }
        var best: AccessibilityNodeInfo? = null
        var bestArea = 0L
        val rect = Rect()

        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 28) return
            if (!node.isVisibleToUser) return
            if (node.isScrollable) {
                node.getBoundsInScreen(rect)
                val area = (rect.width().toLong().coerceAtLeast(0)) * (rect.height().toLong().coerceAtLeast(0))
                if (area > bestArea) {
                    bestArea = area
                    best = node
                }
            }
            for (i in 0 until node.childCount) {
                walk(node.getChild(i), depth + 1)
            }
        }
        walk(root, 0)
        return best?.performAction(action) == true
    }

    suspend fun dispatchTap(x: Int, y: Int, durationMs: Long = 18L, label: String = ""): Boolean {
        if (BridgeKillSwitch.isAborted()) return false
        if (BridgeKillSwitch.mode != BridgeKillSwitch.ExecutionMode.DRIVE) {
            SkydiveOverlay.showCallout(
                left = (x - 42).coerceAtLeast(0),
                top = (y - 42).coerceAtLeast(0),
                right = x + 42,
                bottom = y + 42,
                title = "[${BridgeKillSwitch.mode.badge}] ${if (durationMs >= 300L) "Long-press" else "Tap"}",
                subtitle = if (label.isNotBlank()) label else "($x, $y) · no touch sent",
                accentColor = SkydiveOverlay.COLOR_AMBER,
            )
            return true
        }
        if (durationMs >= 300L) {
            SkydiveOverlay.showLongPress(x, y, durationMs, label)
        } else {
            SkydiveOverlay.showTap(x, y, label)
        }
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(15L, 3000L))
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return runGesture(gesture)
    }

    suspend fun dispatchSwipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long = 115L): Boolean {
        if (BridgeKillSwitch.isAborted()) return false
        if (BridgeKillSwitch.mode != BridgeKillSwitch.ExecutionMode.DRIVE) {
            SkydiveOverlay.showSwipe(x1, y1, x2, y2, durationMs, SkydiveOverlay.COLOR_AMBER)
            return true
        }
        SkydiveOverlay.showSwipe(x1, y1, x2, y2, durationMs)
        val path = Path().apply {
            moveTo(x1.toFloat(), y1.toFloat())
            lineTo(x2.toFloat(), y2.toFloat())
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(40L, 3000L))
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return runGesture(gesture)
    }

    private suspend fun runGesture(gesture: GestureDescription): Boolean {
        val done = CompletableDeferred<Boolean>()
        val dispatched = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    done.complete(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    done.complete(false)
                }
            },
            null,
        )
        if (!dispatched) return false
        return withTimeoutOrNull(2_000L) { done.await() } ?: false
    }

    fun setTextByQuery(query: String, value: String): Boolean {
        if (BridgeKillSwitch.isAborted()) return false
        val root = rootInActiveWindow ?: return false
        val q = query.trim().lowercase()
        var target: AccessibilityNodeInfo? = null
        var fallbackEditable: AccessibilityNodeInfo? = null

        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 32 || target != null) return
            if (!node.isVisibleToUser) return
            val text = node.text?.toString()?.lowercase().orEmpty()
            val desc = node.contentDescription?.toString()?.lowercase().orEmpty()
            val resId = node.viewIdResourceName?.lowercase().orEmpty()
            if (node.isEditable && fallbackEditable == null) {
                fallbackEditable = node
            }
            if (q.isNotEmpty() && (text.contains(q) || desc.contains(q) || resId.contains(q))) {
                if (node.isEditable) {
                    target = node
                    return
                }
                val p = node.parent
                if (p != null && p.isEditable) {
                    target = p
                    return
                }
            }
            for (i in 0 until node.childCount) {
                walk(node.getChild(i), depth + 1)
            }
        }
        walk(root, 0)
        val chosen = target ?: fallbackEditable ?: return false
        val rect = Rect()
        chosen.getBoundsInScreen(rect)
        if (BridgeKillSwitch.mode != BridgeKillSwitch.ExecutionMode.DRIVE) {
            if (rect.right > rect.left && rect.bottom > rect.top) {
                SkydiveOverlay.showCallout(
                    left = rect.left, top = rect.top, right = rect.right, bottom = rect.bottom,
                    title = "[${BridgeKillSwitch.mode.badge}] Type text",
                    subtitle = value.take(36),
                    accentColor = SkydiveOverlay.COLOR_AMBER,
                )
            }
            return true
        }
        if (rect.right > rect.left && rect.bottom > rect.top) {
            SkydiveOverlay.showTap(rect.centerX(), rect.centerY(), "Type")
        }
        chosen.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        chosen.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
        }
        return chosen.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    suspend fun captureBitmap(): Bitmap? {
        val deferred = CompletableDeferred<Bitmap?>()
        runCatching {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                mainExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        val bmp = runCatching {
                            val hw = Bitmap.wrapHardwareBuffer(screenshot.hardwareBuffer, screenshot.colorSpace)
                            val sw = hw?.copy(Bitmap.Config.ARGB_8888, false)
                            hw?.recycle()
                            screenshot.hardwareBuffer.close()
                            sw
                        }.getOrNull()
                        deferred.complete(bmp)
                    }

                    override fun onFailure(errorCode: Int) {
                        deferred.complete(null)
                    }
                },
            )
        }.onFailure {
            deferred.complete(null)
        }
        return withTimeoutOrNull(2_500L) { deferred.await() }
    }

    companion object {
        @Volatile
        var instance: BridgeAccessibilityService? = null

        val isConnected: Boolean
            get() = instance != null

        private const val SERVICE_COMPONENT = "com.box.bridge/com.box.bridge.service.BridgeAccessibilityService"

        fun resolveAppPackage(context: Context, rawQuery: String): Pair<String, String>? {
            val q = rawQuery.trim()
            if (q.isEmpty()) return null
            val pm = context.packageManager

            if (q.contains('.')) {
                val directIntent = runCatching { pm.getLaunchIntentForPackage(q) }.getOrNull()
                if (directIntent != null) {
                    val label = runCatching {
                        val ai = pm.getApplicationInfo(q, 0)
                        pm.getApplicationLabel(ai).toString()
                    }.getOrDefault(q)
                    return q to label
                }
            }

            val ql = q.lowercase()
            val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val resolved = runCatching {
                pm.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)
            }.getOrDefault(emptyList())

            var bestScore = Int.MAX_VALUE
            var bestPair: Pair<String, String>? = null

            for (ri in resolved) {
                val pkg = ri.activityInfo?.packageName ?: continue
                val label = runCatching { ri.loadLabel(pm).toString().trim() }.getOrDefault("")
                val ll = label.lowercase()
                val pl = pkg.lowercase()
                val score = when {
                    ll == ql -> 0
                    pl == ql -> 1
                    ll.startsWith(ql) -> 2
                    ll.contains(ql) -> 3
                    pl.substringAfterLast('.') == ql -> 4
                    pl.contains(ql) -> 5
                    else -> continue
                }
                if (score < bestScore) {
                    bestScore = score
                    bestPair = pkg to label.ifBlank { pkg }
                    if (score == 0) break
                }
            }
            return bestPair
        }

        fun openAccessibilitySettings(context: Context) {
            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }

        suspend fun ensureEnabledViaShizuku(): Boolean {
            if (isConnected) return true
            val script = """
                SVC="$SERVICE_COMPONENT"
                CUR=${'$'}(settings get secure enabled_accessibility_services 2>/dev/null)
                case "${'$'}CUR" in
                  *"${'$'}SVC"*) ;;
                  ""|"null") settings put secure enabled_accessibility_services "${'$'}SVC" ;;
                  *) settings put secure enabled_accessibility_services "${'$'}CUR:${'$'}SVC" ;;
                esac
                settings put secure accessibility_enabled 1
            """.trimIndent()
            val res = ShellEngine.exec(script, 8)
            if (res.exitCode != 0) return false
            repeat(15) {
                if (isConnected) return true
                delay(120)
            }
            return isConnected
        }
    }
}
