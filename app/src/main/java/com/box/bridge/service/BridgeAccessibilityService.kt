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
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val cx: Int get() = (left + right) / 2
    val cy: Int get() = (top + bottom) / 2
}

class BridgeAccessibilityService : AccessibilityService() {

    private val uiChangeFlow = MutableSharedFlow<Long>(replay = 0, extraBufferCapacity = 4)

    @Volatile
    var currentPackage: String = ""
        private set

    @Volatile
    var lastUiChangeMs: Long = 0L
        private set

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        BridgeState.log("A11Y", "Fast UI Engine v2 connected (event-driven 3ms direct click + 10ms UI tree)")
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
        return withTimeoutOrNull(timeoutMs.coerceIn(40L, 5_000L)) {
            uiChangeFlow.first()
            true
        } ?: false
    }

    fun dumpNodes(): List<FastUiNode> {
        val out = mutableListOf<FastUiNode>()
        val roots = mutableListOf<AccessibilityNodeInfo>()
        runCatching {
            val active = rootInActiveWindow
            if (active != null) roots.add(active)
            val allWins = windows
            if (!allWins.isNullOrEmpty()) {
                for (w in allWins) {
                    val r = w.root ?: continue
                    if (roots.none { it == r }) roots.add(r)
                }
            }
        }
        val rect = Rect()
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 32 || out.size >= 400) return
            if (!node.isVisibleToUser) return
            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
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
                walk(node.getChild(i), depth + 1)
            }
        }
        for (root in roots) {
            walk(root, 0)
        }
        return out
    }

    /**
     * Ultra-fast direct AccessibilityNodeInfo click (~3ms, zero gesture animation delay).
     * Walks up to a clickable parent if the matched text node itself is not clickable.
     * Returns matched label on success, or null to let caller fall back to coordinate gesture.
     */
    fun clickNodeDirect(query: String, index: Int = 0, longPress: Boolean = false): String? {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return null
        val root = rootInActiveWindow ?: return null
        val wordRegex = Regex("\\b" + Regex.escape(q) + "\\b")
        val matches = mutableListOf<Triple<Int, Int, Pair<String, AccessibilityNodeInfo>>>()

        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 32) return
            if (!node.isVisibleToUser) return
            val t = node.text?.toString()?.trim().orEmpty()
            val d = node.contentDescription?.toString()?.trim().orEmpty()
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
                matches.add(Triple(score, if (node.isClickable) 0 else 1, label to node))
            }
            for (i in 0 until node.childCount) {
                walk(node.getChild(i), depth + 1)
            }
        }
        walk(root, 0)
        if (matches.isEmpty()) return null
        val sorted = matches.sortedWith(compareBy({ it.first }, { it.second }))
        val (label, matchedNode) = sorted.getOrElse(index.coerceAtLeast(0)) { sorted.first() }.third

        val action = if (longPress) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
        var cur: AccessibilityNodeInfo? = matchedNode
        var hops = 0
        while (cur != null && hops < 5) {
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
