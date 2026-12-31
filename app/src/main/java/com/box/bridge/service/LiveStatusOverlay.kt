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
 * Floating top-center interactive HUD pill rendered via AccessibilityService
 * (TYPE_ACCESSIBILITY_OVERLAY — requires zero extra overlay permissions).
 * Shows real-time AI status, active mode (DRIVE / GUIDE / DRY-RUN), and a live
 * tap-to-abort STOP kill switch button while automation is running.
 */
object LiveStatusOverlay {

    enum class Mode(val dotColor: Int, val prefix: String) {
        HANDS_OFF(Color.parseColor("#FF5252"), "DRIVING"),
        READING(Color.parseColor("#40C4FF"), "READING"),
        GUIDE(Color.parseColor("#F59E0B"), "GUIDE"),
        SAFE(Color.parseColor("#69F0AE"), "READY"),
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var container: LinearLayout? = null
    private var dotView: View? = null
    private var modeBadgeView: TextView? = null
    private var labelView: TextView? = null
    private var stopButtonView: TextView? = null
    private var hideRunnable: Runnable? = null

    private val handsOffTools = setOf(
        "run_sequence",
        "tap_element",
        "tap_number",
        "instant_command",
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
        if (tool == "show_status_banner" || tool == "stop_automation") return
        val isHandsOff = tool in handsOffTools
        val desc = describeTool(tool, args)
        val execMode = BridgeKillSwitch.mode
        val mode = when {
            execMode != BridgeKillSwitch.ExecutionMode.DRIVE && isHandsOff -> Mode.GUIDE
            isHandsOff -> Mode.HANDS_OFF
            else -> Mode.READING
        }
        show(mode, desc, autoHideMs = 0L, showStop = isHandsOff)
    }

    fun onToolDone(tool: String, isError: Boolean) {
        if (tool == "show_status_banner" || tool == "stop_automation") return
        if (BridgeKillSwitch.isAborted()) {
            show(Mode.SAFE, "Stopped by user · Safe to touch", autoHideMs = 3_000L, showStop = false)
            return
        }
        val msg = if (isError) "Step had an issue · Safe to touch" else "Done · Safe to touch"
        show(Mode.SAFE, msg, autoHideMs = 2_600L, showStop = false)
    }

    fun showBanner(text: String, handsOff: Boolean, durationSec: Int = 8) {
        val mode = if (handsOff) Mode.HANDS_OFF else Mode.SAFE
        val hideMs = if (durationSec <= 0) 0L else durationSec.coerceIn(2, 600) * 1_000L
        show(mode, text, autoHideMs = hideMs, showStop = handsOff)
    }

    fun hide() {
        mainHandler.post {
            hideRunnable?.let { mainHandler.removeCallbacks(it) }
            hideRunnable = null
            removeViewLocked()
        }
    }

    private fun show(mode: Mode, detail: String, autoHideMs: Long, showStop: Boolean) {
        mainHandler.post {
            hideRunnable?.let { mainHandler.removeCallbacks(it) }
            hideRunnable = null

            val svc = BridgeAccessibilityService.instance ?: return@post
            val wm = svc.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return@post

            ensureViewLocked(svc, wm)
            val d = dotView
            val b = modeBadgeView
            val l = labelView
            val s = stopButtonView

            if (d != null) {
                d.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(mode.dotColor)
                }
            }
            if (b != null) {
                val execMode = BridgeKillSwitch.mode
                b.text = execMode.badge
                val badgeColor = when (execMode) {
                    BridgeKillSwitch.ExecutionMode.DRIVE -> Color.parseColor("#2638BDF8")
                    BridgeKillSwitch.ExecutionMode.GUIDE -> Color.parseColor("#33F59E0B")
                    BridgeKillSwitch.ExecutionMode.DRY_RUN -> Color.parseColor("#33A78BFA")
                }
                b.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 18f
                    setColor(badgeColor)
                }
            }
            if (l != null) {
                val cleanDetail = detail.trim().take(42)
                l.text = if (cleanDetail.isEmpty()) mode.prefix else cleanDetail
            }
            if (s != null) {
                s.visibility = if (showStop) View.VISIBLE else View.GONE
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
            setPadding(dp(11), dp(6), dp(11), dp(6))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(22).toFloat()
                setColor(Color.parseColor("#EB11151E"))
                setStroke(dp(1), Color.parseColor("#38FFFFFF"))
            }
            elevation = dp(8).toFloat()
        }

        val dot = View(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply {
                marginEnd = dp(7)
            }
        }

        val badge = TextView(ctx).apply {
            setTextColor(Color.parseColor("#E2E8F0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(6), dp(2), dp(6), dp(2))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginEnd = dp(7)
            }
        }

        val text = TextView(ctx).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
        }

        val stopBtn = TextView(ctx).apply {
            this.text = "STOP"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(8), dp(3), dp(8), dp(3))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(Color.parseColor("#E11D48"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = dp(8)
            }
            visibility = View.GONE
            setOnClickListener {
                BridgeKillSwitch.triggerStop("User tapped STOP on HUD")
                show(Mode.SAFE, "Stopped · Safe to touch", autoHideMs = 2_400L, showStop = false)
            }
        }

        pill.addView(dot)
        pill.addView(badge)
        pill.addView(text)
        pill.addView(stopBtn)

        // Interactive ONLY on the small pill itself (FLAG_NOT_FOCUSABLE keeps keyboard/focus untouched)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(36)
        }

        runCatching {
            wm.addView(pill, params)
            container = pill
            dotView = dot
            modeBadgeView = badge
            labelView = text
            stopButtonView = stopBtn
        }
    }

    private fun removeViewLocked() {
        val view = container ?: return
        val svc = BridgeAccessibilityService.instance
        val wm = svc?.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        runCatching { wm?.removeViewImmediate(view) }\n        container = null
        dotView = null
        modeBadgeView = null
        labelView = null
        stopButtonView = null
    }

    private fun describeTool(tool: String, args: JsonObject): String {
        return when (tool) {
            "instant_command" -> {
                val c = args["command"]?.jsonPrimitive?.content?.take(26).orEmpty()
                if (c.isNotBlank()) c else "Instant command"
            }
            "show_numbers" -> "Labeling screen controls"
            "tap_number" -> "Tapping #${args["number"]?.jsonPrimitive?.content.orEmpty()}"
            "draw_callout" -> "Highlighting screen"
            "run_sequence" -> "Running UI steps"
            "tap_element" -> {
                val q = args["query"]?.jsonPrimitive?.content?.take(20).orEmpty()
                if (q.isNotBlank()) "Tapping '$q'" else "Tapping screen"
            }
            "input_action" -> "Sending touch input"
            "launch_app" -> {
                val pkg = args["package_name"]?.jsonPrimitive?.content
                    ?: args["package"]?.jsonPrimitive?.content
                    ?: ""
                val shortName = pkg.substringAfterLast('.').ifBlank { pkg }.take(20)
                if (shortName.isNotBlank()) "Opening $shortName" else "Opening app"
            }
            "force_stop_app" -> "Restarting app"
            "run_perf_trace" -> "Profiling CPU & RAM"
            "measure_app_startup" -> "Measuring startup"
            "install_apk_from_url" -> "Installing APK"
            "screenshot" -> "Viewing screen"
            "ui_elements", "ui_dump" -> "Reading screen"
            "read_logcat" -> "Reading logs"
            "run_shell" -> "Running command"
            "device_full_telemetry", "device_info", "bridge_doctor" -> "Checking device"
            "wait_for_ui" -> "Waiting for UI"
            else -> tool.replace('_', ' ').replaceFirstChar { it.uppercase() }
        }
    }
}
