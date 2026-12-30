package com.box.bridge.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.box.bridge.shell.ShellEngine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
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

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        BridgeState.log("A11Y", "Fast UI Engine connected (10ms in-process UI tree + gestures)")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
    }

    override fun onInterrupt() {
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        BridgeState.log("A11Y", "Fast UI Engine disconnected")
        super.onDestroy()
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

    suspend fun dispatchTap(x: Int, y: Int, durationMs: Long = 35L): Boolean {
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(20L, 3000L))
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return runGesture(gesture)
    }

    suspend fun dispatchSwipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long = 260L): Boolean {
        val path = Path().apply {
            moveTo(x1.toFloat(), y1.toFloat())
            lineTo(x2.toFloat(), y2.toFloat())
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(50L, 3000L))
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
        return withTimeoutOrNull(3_500L) { done.await() } ?: false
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
                delay(150)
            }
            return isConnected
        }
    }
}
