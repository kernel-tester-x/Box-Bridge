package com.box.bridge.service

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Floating non-touchable top-center status pill rendered via AccessibilityService
 * (TYPE_ACCESSIBILITY_OVERLAY — requires zero extra overlay permissions and never blocks touches).
 * Tells the user in real time what AI is doing and whether it is safe to touch the screen.
 */
object LiveStatusOverlay {

    enum class Mode(val dotColor: Int, val prefix: String) {
        HANDS_OFF(Color.parseColor("#FF5252"), "HANDS OFF"),
        READING(Color.parseColor("#40C4FF"), "AI READING"),
        SAFE(Color.parseColor("#69F0AE"), "SAFE TO TOUCH"),
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var container: LinearLayout? = null
    private var dotView: View? = null
    private var labelView: TextView? = null
    private var hideRunnable: Runnable? = null

    private val handsOffTools = setOf(
        "run_sequence",
        "tap_element",
        "input_action",
        "launch_app",
        "force_stop_app",
        "wait_for_ui",
        "run_perf_trace",
        "measure_app_startup",
        "install_apk_from_url",
        "reboot_device",
        "lock_screen",
        "unlock_screen",
        "set_brightness",
        "set_volume",
    )

    fun onToolStart(tool: String, args: JsonObject) {
        if (tool == "show_status_banner") return
        val isHandsOff = tool in handsOffTools
        val desc = describeTool(tool, args)
        val mode = if (isHandsOff) Mode.HANDS_OFF else Mode.READING
        show(mode, desc, autoHideMs = 0L)
    }

    fun onToolDone(tool: String, isError: Boolean) {
        if (tool == "show_status_banner") return
        val msg = if (isError) "Step had an issue · Safe to touch" else "Step done · Safe to touch"
        show(Mode.SAFE, msg, autoHideMs = 2_800L)
    }

    fun showBanner(text: String, handsOff: Boolean, durationSec: Int = 8) {
        val mode = if (handsOff) Mode.HANDS_OFF else Mode.SAFE
        val hideMs = if (durationSec <= 0) 0L else durationSec.coerceIn(2, 600) * 1_000L
        show(mode, text, autoHideMs = hideMs)
    }

    fun hide() {
        mainHandler.post {
            hideRunnable?.let { mainHandler.removeCallbacks(it) }
            hideRunnable = null
            removeViewLocked()
        }
    }

    private fun show(mode: Mode, detail: String, autoHideMs: Long) {
        mainHandler.post {
            hideRunnable?.let { mainHandler.removeCallbacks(it) }
            hideRunnable = null

            val svc = BridgeAccessibilityService.instance ?: return@post
            val wm = svc.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return@post

            ensureViewLocked(svc, wm)
            val d = dotView
            val l = labelView
            if (d != null) {
                val dotBg = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(mode.dotColor)
                }
                d.background = dotBg
            }
            if (l != null) {
                val cleanDetail = detail.trim().take(46)
                l.text = if (cleanDetail.isEmpty()) mode.prefix else "${mode.prefix} · $cleanDetail"
            }

            if (autoHideMs > 0L) {
                val r = Runnable { removeViewLocked() }
                hideRunnable = r
                mainHandler.postDelayed(r, autoHideMs)
            }
        }
    }

    private fun ensureViewLocked(ctx: Context, wm: WindowManager) {
        if (container != null) return
        val dp = { v: Int ->
            TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                v.toFloat(),
                ctx.resources.displayMetrics,
            ).toInt()
        }

        val pill = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(6), dp(14), dp(6))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(20).toFloat()
                setColor(Color.parseColor("#E614161D"))
                setStroke(dp(1), Color.parseColor("#33FFFFFF"))
            }
            elevation = dp(6).toFloat()
        }

        val dot = View(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply {
                marginEnd = dp(8)
            }
        }

        val text = TextView(ctx).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
        }

        pill.addView(dot)
        pill.addView(text)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(38)
        }

        runCatching {
            wm.addView(pill, params)
            container = pill
            dotView = dot
            labelView = text
        }
    }

    private fun removeViewLocked() {
        val view = container ?: return
        val svc = BridgeAccessibilityService.instance
        val wm = svc?.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        runCatching { wm?.removeViewImmediate(view) }
        container = null
        dotView = null
        labelView = null
    }

    private fun describeTool(tool: String, args: JsonObject): String {
        return when (tool) {
            "run_sequence" -> "Running automated UI steps"
            "tap_element" -> {
                val q = args["query"]?.jsonPrimitive?.content?.take(20).orEmpty()
                if (q.isNotBlank()) "Tapping '$q'" else "Tapping screen"
            }
            "input_action" -> "Sending input"
            "launch_app" -> {
                val pkg = args["package"]?.jsonPrimitive?.content?.substringAfterLast('.').orEmpty()
                if (pkg.isNotBlank()) "Opening $pkg" else "Opening app"
            }
            "force_stop_app" -> "Restarting app"
            "run_perf_trace" -> "Profiling CPU, RAM & speed"
            "measure_app_startup" -> "Measuring startup time"
            "install_apk_from_url" -> "Installing updated APK"
            "screenshot" -> "Viewing screen"
            "ui_elements", "ui_dump" -> "Reading screen layout"
            "read_logcat" -> "Reading app logs"
            "run_shell" -> "Running diagnostics"
            "device_full_telemetry", "device_info", "bridge_doctor" -> "Checking device telemetry"
            "dump_frame_stats" -> "Checking GPU frame times"
            "wait_for_ui" -> "Waiting for app response"
            else -> tool.replace('_', ' ').replaceFirstChar { it.uppercase() }
        }
    }
}
