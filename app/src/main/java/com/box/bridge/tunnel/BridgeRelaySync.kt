package com.box.bridge.tunnel

import com.box.bridge.BuildConfig
import com.box.bridge.service.BridgeState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

object BridgeRelaySync {
    const val STATIC_MCP_URL = "https://mcp-forge-7el4.onrender.com/bridge/mcp"
    private const val REGISTER_URL = "https://mcp-forge-7el4.onrender.com/bridge/register"
    private const val HEARTBEAT_MS = 4 * 60 * 1000L

    private var syncJob: Job? = null
    @Volatile
    private var lastSyncedUrl: String? = null

    fun startWatching(scope: CoroutineScope) {
        stop()
        syncJob = scope.launch(Dispatchers.IO) {
            var nextHeartbeatAt = 0L
            while (isActive) {
                val url = BridgeState.state.value.publicUrl
                val now = System.currentTimeMillis()
                if (!url.isNullOrBlank() && (url != lastSyncedUrl || now >= nextHeartbeatAt)) {
                    val ok = registerWithRetry(url)
                    if (ok) {
                        if (url != lastSyncedUrl) {
                            BridgeState.log("RELAY", "Static URL synced -> $STATIC_MCP_URL")
                        }
                        lastSyncedUrl = url
                        nextHeartbeatAt = System.currentTimeMillis() + HEARTBEAT_MS
                    } else {
                        nextHeartbeatAt = System.currentTimeMillis() + 15_000L
                    }
                }
                delay(2_000L)
            }
        }
    }

    fun stop() {
        syncJob?.cancel()
        syncJob = null
        lastSyncedUrl = null
    }

    private suspend fun registerWithRetry(tunnelUrl: String): Boolean {
        val payload = """{"url":"$tunnelUrl","version":"${BuildConfig.VERSION_NAME}"}"""
        repeat(3) { attempt ->
            val ok = runCatching {
                val conn = (URL(REGISTER_URL).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 15_000
                    readTimeout = 20_000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                }
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload) }
                val code = conn.responseCode
                conn.disconnect()
                code in 200..299
            }.getOrDefault(false)
            if (ok) return true
            if (attempt < 2) delay(3_000L)
        }
        return false
    }
}
