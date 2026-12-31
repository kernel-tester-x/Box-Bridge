package com.box.bridge.service

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Freefall + OpenSky execution mode, tap responsiveness style, safety gate,
 * OpenSky Epoch Counter, and instant Kill Switch shared across Accessibility,
 * Live Talk Mode, Overlay, and MCP tools.
 */
object BridgeKillSwitch {

    enum class ExecutionMode(val id: String, val badge: String) {
        DRIVE("drive", "DRIVE"),
        GUIDE("guide", "GUIDE"),
        DRY_RUN("dry_run", "DRY-RUN"),
    }

    enum class TapStyle(val id: String) {
        /** Real snappy touch gesture + Skydive ripple (feels alive, not like TalkBack). */
        GESTURE("gesture"),
        /** 3ms ACTION_CLICK + Skydive ripple + auto-fallback to real gesture if UI doesn't react. */
        FAST_DIRECT("fast_direct"),
    }

    @Volatile
    var mode: ExecutionMode = ExecutionMode.DRIVE

    @Volatile
    var tapStyle: TapStyle = TapStyle.GESTURE

    @Volatile
    var turboSpeed: Boolean = true

    @Volatile
    var visualFeedbackEnabled: Boolean = true

    @Volatile
    var safetyGateEnabled: Boolean = true

    private val aborted = AtomicBoolean(false)

    /** OpenSky-style Epoch Counter: increments on Stop or new voice command to cancel stale work immediately. */
    private val epoch = AtomicLong(0L)

    @Volatile
    var abortReason: String = ""
        private set

    private val destructiveTools = setOf(
        "reboot_device",
        "uninstall_app",
        "clear_app_data",
        "file_delete",
        "factory_reset",
    )

    fun nextEpoch(): Long = epoch.incrementAndGet()

    fun currentEpoch(): Long = epoch.get()

    fun isStale(myEpoch: Long): Boolean = aborted.get() || epoch.get() != myEpoch

    fun triggerStop(reason: String = "Stopped by user") {
        abortReason = reason
        aborted.set(true)
        epoch.incrementAndGet()
        SkydiveOverlay.clear()
        BridgeState.log("KILL", "Kill switch triggered: $reason", isError = true)
    }

    fun reset() {
        aborted.set(false)
        abortReason = ""
    }

    fun isAborted(): Boolean = aborted.get()

    fun isBlockedBySafetyGate(tool: String, args: JsonObject): String? {
        if (!safetyGateEnabled) return null
        if (tool !in destructiveTools) return null
        val confirmed = runCatching { args["confirm"]?.jsonPrimitive?.booleanOrNull }.getOrNull() == true
        if (confirmed) return null
        return "Safety gate blocked destructive tool '$tool'. Re-run with confirm=true or disable safety_gate via set_execution_mode."
    }
}
