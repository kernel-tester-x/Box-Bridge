package com.box.bridge.tunnel

import com.box.bridge.service.BridgeState
import com.jcraft.jsch.ChannelShell
import com.jcraft.jsch.JSch
import com.jcraft.jsch.KeyPair
import com.jcraft.jsch.Session
import com.jcraft.jsch.UIKeyboardInteractive
import com.jcraft.jsch.UserInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.net.URI
import java.util.Properties

class PinggyTunnelManager(
    private val scope: CoroutineScope,
) {
    @Volatile
    private var session: Session? = null

    @Volatile
    private var channel: ChannelShell? = null

    @Volatile
    private var wantRunning = false

    private var supervisorJob: Job? = null

    suspend fun start(localPort: Int, onUrlReady: (String) -> Unit = {}) = withContext(Dispatchers.IO) {
        stop()
        wantRunning = true
        supervisorJob = scope.launch(Dispatchers.IO) {
            var backoffMs = 1_500L
            while (isActive && wantRunning) {
                val connected = runOnce(localPort, onUrlReady)
                if (!wantRunning || !isActive) break
                if (connected) {
                    backoffMs = 1_500L
                }
                BridgeState.update { it.copy(tunnelStatus = "Reconnecting Pinggy...") }
                BridgeState.log("TUNNEL", "Tunnel dropped — auto-reconnecting in ${backoffMs / 1000}s...")
                delay(backoffMs)
                backoffMs = (backoffMs * 2).coerceAtMost(10_000L)
            }
        }
    }

    private fun runOnce(localPort: Int, onUrlReady: (String) -> Unit): Boolean {
        BridgeState.update { it.copy(tunnelStatus = "Connecting Pinggy...") }
        BridgeState.log("TUNNEL", "Opening instant HTTPS tunnel via free.pinggy.io:443...")
        var announced = false
        var s: Session? = null
        var ch: ChannelShell? = null

        try {
            val jsch = JSch()
            val keyPair = KeyPair.genKeyPair(jsch, KeyPair.RSA, 2048)
            val privOut = ByteArrayOutputStream()
            val pubOut = ByteArrayOutputStream()
            keyPair.writePrivateKey(privOut)
            keyPair.writePublicKey(pubOut, "boxbridge")
            keyPair.dispose()
            jsch.addIdentity("boxbridge", privOut.toByteArray(), pubOut.toByteArray(), null)

            s = jsch.getSession("free", "free.pinggy.io", 443)
            s.setPassword("free")
            s.setConfig(
                Properties().apply {
                    put("StrictHostKeyChecking", "no")
                    put("PreferredAuthentications", "publickey,password,keyboard-interactive,none")
                    put("TCPKeepAlive", "yes")
                }
            )
            s.userInfo = object : UserInfo, UIKeyboardInteractive {
                override fun getPassphrase(): String? = null
                override fun getPassword(): String = "free"
                override fun promptPassword(message: String?): Boolean = true
                override fun promptPassphrase(message: String?): Boolean = false
                override fun promptYesNo(message: String?): Boolean = true
                override fun showMessage(message: String?) {}
                override fun promptKeyboardInteractive(
                    destination: String?,
                    name: String?,
                    instruction: String?,
                    prompt: Array<out String>?,
                    echo: BooleanArray?,
                ): Array<String> = Array(prompt?.size ?: 0) { "" }
            }
            s.serverAliveInterval = 8_000
            s.serverAliveCountMax = 3
            s.connect(20_000)
            session = s

            s.setPortForwardingR(0, "127.0.0.1", localPort)

            ch = s.openChannel("shell") as ChannelShell
            ch.setPty(false)
            val input = ch.inputStream
            ch.connect(10_000)
            channel = ch

            val ansiRegex = Regex("\\u001B\\[[;?0-9]*[A-Za-z]")
            val urlRegex = Regex("https://[a-zA-Z0-9.-]+\\.[a-z]{2,}")
            val ignoredHosts = setOf(
                "pinggy.io",
                "www.pinggy.io",
                "dashboard.pinggy.io",
                "docs.pinggy.io",
                "free.pinggy.io",
                "a.pinggy.io",
                "pro.pinggy.io",
            )

            BufferedReader(InputStreamReader(input)).use { reader ->
                var rawLine: String? = null
                while (wantRunning && reader.readLine().also { rawLine = it } != null) {
                    val clean = ansiRegex.replace(rawLine ?: "", "").trim()
                    if (clean.isEmpty()) continue

                    val matches = urlRegex.findAll(clean).map { it.value }.toList()
                    for (candidate in matches) {
                        val host = runCatching { URI(candidate).host?.lowercase() }.getOrNull().orEmpty()
                        if (host.isEmpty() || host in ignoredHosts) continue
                        if (!host.contains("pinggy")) continue

                        if (!announced) {
                            announced = true
                            val mcpUrl = "${candidate.trimEnd('/')}/mcp"
                            BridgeState.update {
                                it.copy(
                                    publicUrl = mcpUrl,
                                    tunnelStatus = "Connected (Pinggy)",
                                )
                            }
                            BridgeState.log("TUNNEL", "Connected -> $mcpUrl")
                            onUrlReady(mcpUrl)
                        }
                    }

                    if (clean.contains("error", ignoreCase = true) || clean.contains("expired", ignoreCase = true)) {
                        BridgeState.log("TUNNEL", clean.take(180), isError = true)
                    }
                }
            }
        } catch (e: Throwable) {
            if (wantRunning) {
                BridgeState.log("TUNNEL", "Pinggy error: ${e.message ?: e.javaClass.simpleName}", isError = true)
            }
        } finally {
            runCatching { ch?.disconnect() }
            runCatching { s?.disconnect() }
            if (channel === ch) channel = null
            if (session === s) session = null
        }
        return announced
    }

    fun stop() {
        wantRunning = false
        supervisorJob?.cancel()
        supervisorJob = null
        val ch = channel
        channel = null
        val s = session
        session = null
        runCatching { ch?.disconnect() }
        runCatching { s?.disconnect() }
        BridgeState.update { it.copy(publicUrl = null, tunnelStatus = "Offline") }
    }
}
