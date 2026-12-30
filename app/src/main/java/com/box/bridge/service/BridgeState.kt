package com.box.bridge.service

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class BridgeLogEntry(
    val timestamp: String,
    val tag: String,
    val message: String,
    val isError: Boolean = false,
)

data class BridgeUiState(
    val running: Boolean = false,
    val starting: Boolean = false,
    val localUrl: String = "http://127.0.0.1:8765/mcp",
    val publicUrl: String? = null,
    val tunnelStatus: String = "Offline",
    val tunnelMode: TunnelMode = TunnelMode.PINGGY,
    val totalRequests: Int = 0,
    val toolHits: Map<String, Int> = emptyMap(),
    val logs: List<BridgeLogEntry> = emptyList(),
    val lastError: String? = null,
)

object BridgeState {
    private val _state = MutableStateFlow(BridgeUiState())
    val state: StateFlow<BridgeUiState> = _state.asStateFlow()

    private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.US)

    fun update(block: (BridgeUiState) -> BridgeUiState) {
        _state.update(block)
    }

    fun log(tag: String, message: String, isError: Boolean = false) {
        val entry = BridgeLogEntry(
            timestamp = timeFmt.format(Date()),
            tag = tag,
            message = message,
            isError = isError,
        )
        _state.update { current ->
            val updated = (listOf(entry) + current.logs).take(120)
            current.copy(
                logs = updated,
                lastError = if (isError) message else current.lastError,
            )
        }
    }

    fun recordToolCall(toolName: String) {
        _state.update { current ->
            val hits = current.toolHits.toMutableMap()
            hits[toolName] = (hits[toolName] ?: 0) + 1
            current.copy(
                totalRequests = current.totalRequests + 1,
                toolHits = hits,
            )
        }
    }

    fun clearLogs() {
        _state.update { it.copy(logs = emptyList(), lastError = null) }
    }
}
