package com.box.bridge.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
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
        BridgeState.log("A11Y", "Fast UI Engine v2.3 connected (Freefall settle + Opensky controls + 3ms direct click)")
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
        if (instance === this) instance = null
        BridgeState.log("A11Y", "Fast UI Engine disconnected")
        super.onDestroy()
    }

    /** Suspends until the next Android window/content change event or timeout. */
    suspend fun awaitUiChange(timeoutMs: Long): Boolean {
        return withTimeoutOrNull(timeoutMs.coerceIn(20L, 5_000L)) {
            uiChangeFlow.first()
            true
        } ?: false
    }

    /**
     * Port of Freefall's settle.py (Act-or-Wait) using event-driven Accessibility events:
     * 1. Waits up to [reactTimeoutMs] for the first UI change after [actionStartMs].
     * 2. Once changed, waits until events stay quiet for [quietMs] (no animation/churn),
     *    capped at [maxTotalMs] so it never hangs on tickers or spinners.
     * Returns Pair(changed, elapsedMs).
     */
    suspend fun awaitSettled(
        actionStartMs: Long,
        reactTimeoutMs: Long = 650L,
        quietMs: Long = 200L,
        maxTotalMs: Long = 1_500L,
    ): Pair<Boolean, Long> {
        val hardDeadline = actionStartMs + maxTotalMs.coerceIn(150L, 5_000L)
        val reactDeadline = minOf(actionStartMs + reactTimeoutMs.coerceIn(80L, 3_000L), hardDeadline)

        // Phase 1: wait for first reaction
        while (lastUiChangeMs <= actionStartMs) {
            val left = reactDeadline - System.currentTimeMillis()
            if (left <= 0L) {
                return false to (System.currentTimeMillis() - actionStartMs)
            }
            awaitUiChange(minOf(left, 120L))
        }

        // Phase 2: wait for quiet window (screen finished animating)
        while (true) {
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
            // Drop zero-width/format chars (Freefall elements.py _clean_text)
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

    fun dumpNodes(): List<FastUiNode> {
        val out = mutableListOf<FastUiNode>()
        // Prioritize highest-layer windows first (dialogs, sheets, popovers) per Freefall elements.py LAYERS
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
            val text = if (isPwd) "[hidden]" else cleanText(node.text)
            val desc = cleanText(node.contentDescription)
            val resId = node.viewIdResourceName?.substringAfterLast('/')?.trim().orEmpty()
            val clickable = node.isClickable || node.isFocusable
            val editable = node.isEditable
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

    /**
     * Ultra-fast direct AccessibilityNodeInfo click (~3ms, zero gesture animation delay).
     * Walks up to a clickable parent if the matched text node itself is not clickable.
     * Searches highest-layer windows (dialogs/sheets) first.
     */
    fun clickNodeDirect(query: String, index: Int = 0, longPress: Boolean = false): String? {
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

        val action = if (longPress) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
        var cur: AccessibilityNodeInfo? = matchedNode
        var hops = 0
        while (cur != null && hops < 6) {
            val capable = if (longPress) cur.isLongClickable else cur.isClickable
            if (capable && cur.performAction(action)) {
                return label
            }
            cur = cur.parent
            hops++
        }
        return null
    }

    /** Instant in-process text entry on the currently focused input (Unicode/space safe, ~5ms). */
    fun setFocusedText(value: String): Boolean {
        val focused = findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (focused != null && focused.isEditable) {
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
            }
            if (focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return true
        }
        return setTextByQuery("", value)
    }

    /** Instant Accessibility scroll on the largest visible scrollable container (~5ms). */
    fun scrollDirection(direction: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val forward = direction.lowercase() in setOf("down", "right", "forward")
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

    suspend fun dispatchTap(x: Int, y: Int, durationMs: Long = 25L): Boolean {
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(15L, 3000L))
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return runGesture(gesture)
    }

    suspend fun dispatchSwipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long = 180L): Boolean {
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
        return withTimeoutOrNull(3_000L) { done.await() } ?: false
    }

    fun setTextByQuery(query: String, value: String): Boolean {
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
