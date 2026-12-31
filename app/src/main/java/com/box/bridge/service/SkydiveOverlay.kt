package com.box.bridge.service

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Fullscreen click-through Skydive / Freefall / OpenSky visual feedback & ink overlay.
 * Uses TYPE_ACCESSIBILITY_OVERLAY + FLAG_NOT_TOUCHABLE so it requires zero extra overlay
 * permissions and NEVER blocks user touches.
 *
 * Renders:
 * - Animated tap ripples + optional floating label
 * - Long-press progress ring
 * - Smooth glowing swipe trails with directional arrowhead
 * - Guide / Dry-Run highlight boxes + leader-line callout cards
 * - OpenSky-style numbered control badges (1, 2, 3...)
 */
object SkydiveOverlay {

    data class NumberBadge(
        val number: Int,
        val label: String,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
    ) {
        val cx: Int get() = (left + right) / 2
        val cy: Int get() = (top + bottom) / 2
    }

    private data class TapPulse(
        val x: Float,
        val y: Float,
        val label: String,
        val startMs: Long,
        val durationMs: Long,
        val color: Int,
        val isLongPress: Boolean,
    )

    private data class SwipeTrail(
        val x1: Float,
        val y1: Float,
        val x2: Float,
        val y2: Float,
        val startMs: Long,
        val durationMs: Long,
        val color: Int,
    )

    private data class CalloutBox(
        val rect: RectF,
        val title: String,
        val subtitle: String,
        val accentColor: Int,
        val expireAtMs: Long,
    )

    const val COLOR_CYAN = 0xFF38BDF8.toInt()
    const val COLOR_AMBER = 0xFFF59E0B.toInt()
    const val COLOR_MINT = 0xFF34D399.toInt()
    const val COLOR_CORAL = 0xFFFB7185.toInt()

    private val mainHandler = Handler(Looper.getMainLooper())
    private var canvasView: InkCanvasView? = null

    private val pulses = mutableListOf<TapPulse>()
    private val trails = mutableListOf<SwipeTrail>()
    private val callouts = mutableListOf<CalloutBox>()

    @Volatile
    private var numberBadges: List<NumberBadge> = emptyList()

    fun getNumberBadge(number: Int): NumberBadge? =
        numberBadges.firstOrNull { it.number == number }

    fun getAllNumberBadges(): List<NumberBadge> = numberBadges

    fun showTap(x: Int, y: Int, label: String = "", color: Int = COLOR_CYAN) {
        if (!BridgeKillSwitch.visualFeedbackEnabled) return
        mainHandler.post {
            ensureAttachedLocked() ?: return@post
            pulses.add(
                TapPulse(
                    x = x.toFloat(),
                    y = y.toFloat(),
                    label = label.trim().take(28),
                    startMs = SystemClock.uptimeMillis(),
                    durationMs = 580L,
                    color = color,
                    isLongPress = false,
                )
            )
            if (pulses.size > 8) pulses.removeAt(0)
            canvasView?.postInvalidateOnAnimation()
        }
    }

    fun showLongPress(x: Int, y: Int, durationMs: Long = 600L, label: String = "") {
        if (!BridgeKillSwitch.visualFeedbackEnabled) return
        mainHandler.post {
            ensureAttachedLocked() ?: return@post
            pulses.add(
                TapPulse(
                    x = x.toFloat(),
                    y = y.toFloat(),
                    label = label.trim().take(28),
                    startMs = SystemClock.uptimeMillis(),
                    durationMs = (durationMs + 320L).coerceIn(500L, 3_500L),
                    color = COLOR_AMBER,
                    isLongPress = true,
                )
            )
            if (pulses.size > 8) pulses.removeAt(0)
            canvasView?.postInvalidateOnAnimation()
        }
    }

    fun showSwipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long = 220L, color: Int = COLOR_CYAN) {
        if (!BridgeKillSwitch.visualFeedbackEnabled) return
        mainHandler.post {
            ensureAttachedLocked() ?: return@post
            trails.add(
                SwipeTrail(
                    x1 = x1.toFloat(),
                    y1 = y1.toFloat(),
                    x2 = x2.toFloat(),
                    y2 = y2.toFloat(),
                    startMs = SystemClock.uptimeMillis(),
                    durationMs = (durationMs + 480L).coerceIn(520L, 2_000L),
                    color = color,
                )
            )
            if (trails.size > 6) trails.removeAt(0)
            canvasView?.postInvalidateOnAnimation()
        }
    }

    fun showCallout(
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        title: String,
        subtitle: String = "",
        accentColor: Int = COLOR_AMBER,
        durationMs: Long = 6_000L,
    ) {
        mainHandler.post {
            ensureAttachedLocked() ?: return@post
            val expire = if (durationMs <= 0L) Long.MAX_VALUE else SystemClock.uptimeMillis() + durationMs.coerceIn(800L, 120_000L)
            callouts.clear()
            callouts.add(
                CalloutBox(
                    rect = RectF(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat()),
                    title = title.trim().take(48),
                    subtitle = subtitle.trim().take(72),
                    accentColor = accentColor,
                    expireAtMs = expire,
                )
            )
            canvasView?.postInvalidateOnAnimation()
        }
    }

    fun showNumbers(badges: List<NumberBadge>) {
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
    }

    fun hide() = clear()

    private fun ensureAttachedLocked(): InkCanvasView? {
        canvasView?.let { return it }
        val svc = BridgeAccessibilityService.instance ?: return null
        val wm = svc.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return null
        val view = InkCanvasView(svc)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }
        return runCatching {
            wm.addView(view, params)
            canvasView = view
            view
        }.getOrNull()
    }

    private fun maybeDetachIfIdleLocked() {
        if (pulses.isEmpty() && trails.isEmpty() && callouts.isEmpty() && numberBadges.isEmpty()) {
            removeViewLocked()
        }
    }

    private fun removeViewLocked() {
        val view = canvasView ?: return
        val svc = BridgeAccessibilityService.instance
        val wm = svc?.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        runCatching { wm?.removeViewImmediate(view) }
        canvasView = null
    }

    private class InkCanvasView(ctx: Context) : View(ctx) {
        private val dp: Float = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, 1f, ctx.resources.displayMetrics
        )
        private val sp: Float = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP, 1f, ctx.resources.displayMetrics
        )

        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        private val subTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFD1D5DB.toInt()
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            textSize = 11.5f * sp
        }
        private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val now = SystemClock.uptimeMillis()
            var needsMoreFrames = false

            // 1. OpenSky numbered control badges
            val badges = numberBadges
            if (badges.isNotEmpty()) {
                textPaint.textSize = 11f * sp
                for (b in badges) {
                    val numStr = b.number.toString()
                    val tw = textPaint.measureText(numStr)
                    val bw = maxOf(20f * dp, tw + 10f * dp)
                    val bh = 18f * dp
                    val bx = b.left.toFloat().coerceIn(4f * dp, (width - bw - 4f * dp).coerceAtLeast(4f * dp))
                    val by = b.top.toFloat().coerceIn(4f * dp, (height - bh - 4f * dp).coerceAtLeast(4f * dp))
                    val badgeRect = RectF(bx, by, bx + bw, by + bh)

                    // Subtle outline on the control itself
                    ringPaint.color = 0x6638BDF8
                    ringPaint.strokeWidth = 1.25f * dp
                    canvas.drawRoundRect(
                        RectF(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat()),
                        8f * dp, 8f * dp, ringPaint
                    )

                    // Crisp numbered pill
                    fillPaint.color = 0xEB0F172A.toInt()
                    canvas.drawRoundRect(badgeRect, 6f * dp, 6f * dp, fillPaint)
                    ringPaint.color = COLOR_CYAN
                    ringPaint.strokeWidth = 1.2f * dp
                    canvas.drawRoundRect(badgeRect, 6f * dp, 6f * dp, ringPaint)

                    val fm = textPaint.fontMetrics
                    val ty = badgeRect.centerY() - (fm.ascent + fm.descent) / 2f
                    canvas.drawText(numStr, badgeRect.centerX() - tw / 2f, ty, textPaint)
                }
            }

            // 2. Guide / Dry-Run callout boxes
            val cIter = callouts.iterator()
            while (cIter.hasNext()) {
                val c = cIter.next()
                if (now >= c.expireAtMs) {
                    cIter.remove()
                    continue
                }
                if (c.expireAtMs != Long.MAX_VALUE) needsMoreFrames = true
                drawCallout(canvas, c)
            }

            // 3. Swipe trails
            val tIter = trails.iterator()
            while (tIter.hasNext()) {
                val t = tIter.next()
                val age = now - t.startMs
                if (age >= t.durationMs) {
                    tIter.remove()
                    continue
                }
                needsMoreFrames = true
                val progress = (age.toFloat() / t.durationMs).coerceIn(0f, 1f)
                val alpha = ((1f - progress) * 235).toInt().coerceIn(0, 255)
                val curX = t.x1 + (t.x2 - t.x1) * min(1f, progress * 2.2f)
                val curY = t.y1 + (t.y2 - t.y1) * min(1f, progress * 2.2f)

                trailPaint.shader = LinearGradient(
                    t.x1, t.y1, curX, curY,
                    Color.argb(alpha / 6, Color.red(t.color), Color.green(t.color), Color.blue(t.color)),
                    Color.argb(alpha, Color.red(t.color), Color.green(t.color), Color.blue(t.color)),
                    Shader.TileMode.CLAMP,
                )
                trailPaint.strokeWidth = 6f * dp
                canvas.drawLine(t.x1, t.y1, curX, curY, trailPaint)
                trailPaint.shader = null

                // Glowing head dot + arrowhead
                fillPaint.color = Color.argb(alpha, 255, 255, 255)
                canvas.drawCircle(curX, curY, 5.5f * dp, fillPaint)
                val angle = atan2((t.y2 - t.y1).toDouble(), (t.x2 - t.x1).toDouble())
                val headLen = 13f * dp
                val p = Path().apply {
                    moveTo(curX, curY)
                    lineTo(
                        (curX - headLen * cos(angle - 0.55)).toFloat(),
                        (curY - headLen * sin(angle - 0.55)).toFloat(),
                    )
                    moveTo(curX, curY)
                    lineTo(
                        (curX - headLen * cos(angle + 0.55)).toFloat(),
                        (curY - headLen * sin(angle + 0.55)).toFloat(),
                    )
                }
                ringPaint.color = Color.argb(alpha, Color.red(t.color), Color.green(t.color), Color.blue(t.color))
                ringPaint.strokeWidth = 3f * dp
                canvas.drawPath(p, ringPaint)
            }

            // 4. Tap & long-press ripples
            val pIter = pulses.iterator()
            while (pIter.hasNext()) {
                val p = pIter.next()
                val age = now - p.startMs
                if (age >= p.durationMs) {
                    pIter.remove()
                    continue
                }
                needsMoreFrames = true
                val prog = (age.toFloat() / p.durationMs).coerceIn(0f, 1f)
                val easeOut = 1f - (1f - prog) * (1f - prog)
                val alpha = ((1f - prog) * 245).toInt().coerceIn(0, 255)
                val radius = (12f + easeOut * (if (p.isLongPress) 44f else 34f)) * dp

                // Soft translucent halo
                fillPaint.color = Color.argb(alpha / 5, Color.red(p.color), Color.green(p.color), Color.blue(p.color))
                canvas.drawCircle(p.x, p.y, radius, fillPaint)

                // Outer crisp ring
                ringPaint.color = Color.argb(alpha, Color.red(p.color), Color.green(p.color), Color.blue(p.color))
                ringPaint.strokeWidth = (if (p.isLongPress) 3.5f else 2.6f) * dp
                if (p.isLongPress) {
                    val oval = RectF(p.x - radius, p.y - radius, p.x + radius, p.y + radius)
                    canvas.drawArc(oval, -90f, 360f * min(1f, prog * 1.4f), false, ringPaint)
                } else {
                    canvas.drawCircle(p.x, p.y, radius, ringPaint)
                }

                // Bright core dot
                fillPaint.color = Color.argb(alpha, 255, 255, 255)
                canvas.drawCircle(p.x, p.y, (5.5f * (1f - prog * 0.4f)) * dp, fillPaint)

                // Optional floating label chip
                if (p.label.isNotEmpty()) {
                    textPaint.textSize = 11.5f * sp
                    val tw = textPaint.measureText(p.label)
                    val padH = 9f * dp
                    val chipW = tw + padH * 2
                    val chipH = 22f * dp
                    val cx = p.x.coerceIn(chipW / 2 + 8f * dp, (width - chipW / 2 - 8f * dp).coerceAtLeast(chipW / 2))
                    val cy = (p.y - 36f * dp).coerceAtLeast(chipH + 12f * dp)
                    val chipRect = RectF(cx - chipW / 2, cy - chipH / 2, cx + chipW / 2, cy + chipH / 2)
                    fillPaint.color = Color.argb((alpha * 0.9f).toInt(), 15, 23, 42)
                    canvas.drawRoundRect(chipRect, 11f * dp, 11f * dp, fillPaint)
                    ringPaint.color = Color.argb(alpha, Color.red(p.color), Color.green(p.color), Color.blue(p.color))
                    ringPaint.strokeWidth = 1.2f * dp
                    canvas.drawRoundRect(chipRect, 11f * dp, 11f * dp, ringPaint)
                    val fm = textPaint.fontMetrics
                    textPaint.alpha = alpha
                    canvas.drawText(p.label, chipRect.left + padH, chipRect.centerY() - (fm.ascent + fm.descent) / 2f, textPaint)
                    textPaint.alpha = 255
                }
            }

            if (needsMoreFrames) {
                postInvalidateOnAnimation()
            } else if (pulses.isEmpty() && trails.isEmpty() && callouts.isEmpty() && numberBadges.isEmpty()) {
                mainHandler.post { maybeDetachIfIdleLocked() }
            }
        }

        private fun drawCallout(canvas: Canvas, c: CalloutBox) {
            val pad = 4f * dp
            val box = RectF(c.rect.left - pad, c.rect.top - pad, c.rect.right + pad, c.rect.bottom + pad)
            fillPaint.color = Color.argb(38, Color.red(c.accentColor), Color.green(c.accentColor), Color.blue(c.accentColor))
            canvas.drawRoundRect(box, 12f * dp, 12f * dp, fillPaint)
            ringPaint.color = c.accentColor
            ringPaint.strokeWidth = 2.6f * dp
            canvas.drawRoundRect(box, 12f * dp, 12f * dp, ringPaint)

            if (c.title.isBlank() && c.subtitle.isBlank()) return

            textPaint.textSize = 13f * sp
            val titleW = textPaint.measureText(c.title)
            val subW = if (c.subtitle.isNotBlank()) subTextPaint.measureText(c.subtitle) else 0f
            val cardPadH = 12f * dp
            val cardPadV = 8f * dp
            val cardW = (maxOf(titleW, subW) + cardPadH * 2).coerceAtMost(width - 24f * dp)
            val cardH = cardPadV * 2 + (18f * dp) + if (c.subtitle.isNotBlank()) 16f * dp else 0f

            val placeAbove = box.top > cardH + 28f * dp
            val cardTop = if (placeAbove) box.top - cardH - 14f * dp else (box.bottom + 14f * dp).coerceAtMost(height - cardH - 16f * dp)
            val cardLeft = (box.centerX() - cardW / 2f).coerceIn(12f * dp, (width - cardW - 12f * dp).coerceAtLeast(12f * dp))
            val cardRect = RectF(cardLeft, cardTop, cardLeft + cardW, cardTop + cardH)

            // Leader line
            val anchorY = if (placeAbove) box.top else box.bottom
            val cardAnchorY = if (placeAbove) cardRect.bottom else cardRect.top
            ringPaint.color = c.accentColor
            ringPaint.strokeWidth = 2f * dp
            canvas.drawLine(box.centerX(), anchorY, cardRect.centerX(), cardAnchorY, ringPaint)

            // Dark frosted callout card
            fillPaint.color = 0xF0111827.toInt()
            canvas.drawRoundRect(cardRect, 12f * dp, 12f * dp, fillPaint)
            ringPaint.color = c.accentColor
            ringPaint.strokeWidth = 1.5f * dp
            canvas.drawRoundRect(cardRect, 12f * dp, 12f * dp, ringPaint)

            var ty = cardRect.top + cardPadV + 13f * dp
            canvas.drawText(c.title, cardRect.left + cardPadH, ty, textPaint)
            if (c.subtitle.isNotBlank()) {
                ty += 16f * dp
                canvas.drawText(c.subtitle, cardRect.left + cardPadH, ty, subTextPaint)
            }
        }
    }
}
