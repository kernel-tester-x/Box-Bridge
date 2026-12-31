package com.box.bridge.service

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.box.bridge.mcp.BridgeTools
import com.box.bridge.mcp.SkydiveTools
import com.box.bridge.shell.ShellEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Toggleable Freefall / OpenSky / colonelpanic8-style "Live Talk Mode" for Android.
 *
 * Strictly a toggleable mode (OFF by default). When toggled ON (via Quick Settings tile,
 * MCP tool `set_execution_mode(live_talk=true)`, or `instant_command("live talk on")`):
 * - Displays a sleek draggable floating Skydive Voice Pill over ANY app.
 * - Listens continuously via Android on-device SpeechRecognizer while Box Bridge drives.
 * - Executes spoken commands right in front of your screen in ~1-15ms (including chained
 *   flows like "open WhatsApp and say hello to Rohit" or "open YouTube and search lofi").
 * - Saying "stop" or giving a new command bumps the Epoch Counter to interrupt mid-step.
 * - Buffers unmatched conversational utterances into a live Voice Inbox readable by Gemini.
 */
object LiveTalkMode {

    data class VoiceUtterance(
        val timestampMs: Long,
        val text: String,
        val handledLocally: Boolean,
        val outcome: String,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _enabled = MutableStateFlow(false)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    @Volatile
    private var paused: Boolean = false

    @Volatile
    private var executing: Boolean = false

    private var appContext: Context? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private var restartRunnable: Runnable? = null

    private var pillContainer: LinearLayout? = null
    private var pillParams: WindowManager.LayoutParams? = null
    private var micDotView: View? = null
    private var transcriptView: TextView? = null
    private var pauseBtnView: TextView? = null

    private val voiceInbox = ArrayDeque<VoiceUtterance>(24)

    fun isEnabled(): Boolean = _enabled.value

    fun toggle(context: Context): Boolean {
        return if (_enabled.value) {
            stop()
            false
        } else {
            start(context)
            true
        }
    }

    fun start(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        if (_enabled.value) {
            paused = false
            mainHandler.post {
                updatePillState("Listening...", Color.parseColor("#38BDF8"))
                startListeningLocked()
            }
            return
        }
        _enabled.value = true
        paused = false
        BridgeState.log("TALK", "Live Talk Mode ENABLED")

        scope.launch {
            val hasMic = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
            if (!hasMic) {
                ShellEngine.exec("pm grant com.box.bridge android.permission.RECORD_AUDIO", 5)
            }
            mainHandler.post {
                if (!_enabled.value) return@post
                ensurePillAttachedLocked()
                updatePillState("Listening...", Color.parseColor("#38BDF8"))
                startListeningLocked()
            }
        }
    }

    fun stop() {
        if (!_enabled.value && pillContainer == null) return
        _enabled.value = false
        paused = false
        executing = false
        BridgeState.log("TALK", "Live Talk Mode DISABLED")
        mainHandler.post {
            restartRunnable?.let { mainHandler.removeCallbacks(it) }
            restartRunnable = null
            destroyRecognizerLocked()
            removePillLocked()
        }
    }

    fun drainVoiceInbox(limit: Int = 10): List<VoiceUtterance> = synchronized(voiceInbox) {
        val out = mutableListOf<VoiceUtterance>()
        while (voiceInbox.isNotEmpty() && out.size < limit) {
            out.add(voiceInbox.removeFirst())
        }
        out
    }

    fun peekVoiceInbox(): List<VoiceUtterance> = synchronized(voiceInbox) {
        voiceInbox.toList()
    }

    private fun recordUtterance(text: String, handledLocally: Boolean, outcome: String) {
        synchronized(voiceInbox) {
            if (voiceInbox.size >= 24) voiceInbox.removeFirst()
            voiceInbox.addLast(VoiceUtterance(System.currentTimeMillis(), text, handledLocally, outcome))
        }
    }

    private fun startListeningLocked() {
        if (!_enabled.value || paused) return
        val ctx = appContext ?: return
        if (!SpeechRecognizer.isRecognitionAvailable(ctx)) {
            updatePillState("No speech service on device", Color.parseColor("#FB7185"))
            return
        }
        destroyRecognizerLocked()

        val sr = runCatching { SpeechRecognizer.createSpeechRecognizer(ctx) }.getOrNull() ?: return
        speechRecognizer = sr
        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                if (_enabled.value && !paused) {
                    updatePillState(if (executing) "Driving · say 'stop' anytime" else "Listening...", Color.parseColor("#34D399"))
                }
            }

            override fun onBeginningOfSpeech() {
                updatePillState("Hearing you...", Color.parseColor("#38BDF8"))
            }

            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() {
                if (_enabled.value && !paused) {
                    updatePillState("Processing...", Color.parseColor("#F59E0B"))
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                    .orEmpty()
                if (partial.isNotBlank()) {
                    updatePillState("\"$partial\"", Color.parseColor("#38BDF8"))
                    val low = partial.lowercase(Locale.US)
                    if (low == "stop" || low == "cancel" || low.endsWith(" stop")) {
                        BridgeKillSwitch.triggerStop("Voice barge-in: stop")
                        updatePillState("Stopped!", Color.parseColor("#FB7185"))
                    }
                }
            }

            override fun onResults(results: Bundle?) {
                val spoken = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                    .orEmpty()
                if (spoken.isNotBlank()) {
                    handleSpokenPhrase(spoken)
                }
                scheduleRestartLocked(320L)
            }

            override fun onError(error: Int) {
                val delayMs = when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> 250L
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                        updatePillState("Mic permission needed", Color.parseColor("#FB7185"))
                        2_500L
                    }
                    else -> 650L
                }
                scheduleRestartLocked(delayMs)
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 900L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 700L)
        }
        runCatching { sr.startListening(intent) }.onFailure {
            scheduleRestartLocked(900L)
        }
    }

    private fun handleSpokenPhrase(spoken: String) {
        val ctx = appContext ?: return
        val low = spoken.lowercase(Locale.US)
        BridgeState.log("TALK", "Heard: \"$spoken\"")

        if (low in setOf("exit live talk", "turn off live talk", "live talk off", "stop listening", "close live talk")) {
            recordUtterance(spoken, true, "Live Talk Mode turned off")
            stop()
            return
        }

        if (low in setOf("stop", "cancel", "abort", "halt")) {
            BridgeKillSwitch.triggerStop("Voice command: $spoken")
            recordUtterance(spoken, true, "Stopped")
            updatePillState("Stopped", Color.parseColor("#FB7185"))
            return
        }

        val myEpoch = BridgeKillSwitch.nextEpoch()
        BridgeKillSwitch.reset()
        executing = true
        updatePillState("Doing: ${spoken.take(30)}", Color.parseColor("#F59E0B"))

        scope.launch {
            val tools = BridgeTools(ctx)
            val res = SkydiveTools.executeVoiceCommand(ctx, spoken, tools, myEpoch)
            executing = false
            val textOut = res.content.firstOrNull()?.get("text")?.toString()?.trim('"').orEmpty()
            recordUtterance(spoken, handledLocally = !res.isError, outcome = textOut.take(120))
            mainHandler.post {
                if (!_enabled.value) return@post
                if (!res.isError) {
                    updatePillState("Done · ${textOut.take(28)}", Color.parseColor("#34D399"))
                } else {
                    updatePillState("Queued for Gemini · ${spoken.take(22)}", Color.parseColor("#A78BFA"))
                }
            }
        }
    }

    private fun scheduleRestartLocked(delayMs: Long) {
        restartRunnable?.let { mainHandler.removeCallbacks(it) }
        if (!_enabled.value || paused) return
        val r = Runnable {
            if (_enabled.value && !paused) {
                startListeningLocked()
            }
        }
        restartRunnable = r
        mainHandler.postDelayed(r, delayMs)
    }

    private fun destroyRecognizerLocked() {
        val sr = speechRecognizer ?: return
        speechRecognizer = null
        runCatching {
            sr.cancel()
            sr.destroy()
        }
    }

    private fun updatePillState(status: String, dotColor: Int) {
        mainHandler.post {
            micDotView?.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(dotColor)
            }
            transcriptView?.text = status.take(38)
            pauseBtnView?.text = if (paused) "MIC OFF" else "MIC"
        }
    }

    private fun ensurePillAttachedLocked() {
        if (pillContainer != null) return
        val svc = BridgeAccessibilityService.instance ?: return
        val wm = svc.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        val dp = { v: Int ->
            TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                v.toFloat(),
                svc.resources.displayMetrics,
            ).toInt()
        }

        val pill = LinearLayout(svc).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(24).toFloat()
                setColor(Color.parseColor("#F20F172A"))
                setStroke(dp(1), Color.parseColor("#5538BDF8"))
            }
            elevation = dp(10).toFloat()
        }

        val dot = View(svc).apply {
            layoutParams = LinearLayout.LayoutParams(dp(9), dp(9)).apply {
                marginEnd = dp(8)
            }
        }

        val title = TextView(svc).apply {
            text = "LIVE"
            setTextColor(Color.parseColor("#38BDF8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginEnd = dp(7)
            }
        }

        val transcript = TextView(svc).apply {
            text = "Listening..."
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
        }

        val pauseBtn = TextView(svc).apply {
            text = "MIC"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(Color.parseColor("#3338BDF8"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = dp(8)
            }
            setOnClickListener {
                paused = !paused
                if (paused) {
                    destroyRecognizerLocked()
                    updatePillState("Mic paused", Color.parseColor("#94A3B8"))
                } else {
                    updatePillState("Listening...", Color.parseColor("#34D399"))
                    startListeningLocked()
                }
            }
        }

        val stopBtn = TextView(svc).apply {
            text = "STOP"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(Color.parseColor("#E11D48"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = dp(6)
            }
            setOnClickListener {
                BridgeKillSwitch.triggerStop("User tapped STOP on Live Talk pill")
                updatePillState("Stopped", Color.parseColor("#FB7185"))
            }
        }

        val closeBtn = TextView(svc).apply {
            text = "✕"
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(8), dp(2), dp(4), dp(2))
            setOnClickListener { stop() }
        }

        pill.addView(dot)
        pill.addView(title)
        pill.addView(transcript)
        pill.addView(pauseBtn)
        pill.addView(stopBtn)
        pill.addView(closeBtn)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dp(92)
        }

        var initX = 0
        var initY = 0
        var touchX = 0f
        var touchY = 0f
        pill.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    initX = params.x
                    initY = params.y
                    touchX = ev.rawX
                    touchY = ev.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = initX + (ev.rawX - touchX).toInt()
                    params.y = initY - (ev.rawY - touchY).toInt()
                    runCatching { wm.updateViewLayout(pill, params) }
                    true
                }
                else -> false
            }
        }

        runCatching {
            wm.addView(pill, params)
            pillContainer = pill
            pillParams = params
            micDotView = dot
            transcriptView = transcript
            pauseBtnView = pauseBtn
        }
    }

    private fun removePillLocked() {
        val view = pillContainer ?: return
        val svc = BridgeAccessibilityService.instance
        val wm = svc?.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        runCatching { wm?.removeViewImmediate(view) }
        pillContainer = null
        pillParams = null
        micDotView = null
        transcriptView = null
        pauseBtnView = null
    }
}
