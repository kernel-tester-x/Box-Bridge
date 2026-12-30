package com.box.bridge.tunnel

import android.content.Context
import com.box.bridge.service.BridgePrefs
import com.box.bridge.service.BridgeState
import com.box.bridge.service.TunnelMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.TimeUnit

class CloudflareTunnelManager(
    private val context: Context,
    private val scope: CoroutineScope,
) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var process: Process? = null
    private var readerJob: Job? = null

    fun isBinaryAvailable(): Boolean {
        val bin = File(context.applicationInfo.nativeLibraryDir, "libcloudflared.so")
        return bin.exists() && bin.canExecute()
    }

    suspend fun start(localPort: Int) = withContext(Dispatchers.IO) {
        stop()
        val bin = File(context.applicationInfo.nativeLibraryDir, "libcloudflared.so")
        if (!bin.exists()) {
            BridgeState.update { it.copy(tunnelStatus = "Local Only (No binary)") }
            BridgeState.log("TUNNEL", "libcloudflared.so not bundled in APK; local MCP only.", isError = true)
            return@withContext
        }

        val mode = BridgePrefs.getTunnelMode(context)
        val token = BridgePrefs.getCloudflareToken(context)
        val edgeIps = resolveEdgeIps()
        if (edgeIps.isEmpty()) {
            BridgeState.update { it.copy(tunnelStatus = "DNS Failed") }
            BridgeState.log("TUNNEL", "Could not resolve Cloudflare Edge IPs. Check Wi-Fi/internet.", isError = true)
            return@withContext
        }

        if (mode == TunnelMode.NAMED && token.isNotBlank()) {
            startNamedTunnel(bin, token, edgeIps)
        } else {
            startQuickTunnel(bin, localPort, edgeIps)
        }
    }

    private fun startQuickTunnel(bin: File, localPort: Int, edgeIps: List<String>) {
        BridgeState.update { it.copy(tunnelStatus = "Registering Quick Tunnel...") }
        BridgeState.log("TUNNEL", "Registering trycloudflare.com Quick Tunnel via native Android DNS...")

        val req = Request.Builder()
            .url("https://api.trycloudflare.com/tunnel")
            .post("".toRequestBody("application/json".toMediaType()))
            .header("User-Agent", "BoxBridge/1.0")
            .build()

        val resp = runCatching { http.newCall(req).execute() }.getOrElse { e ->
            BridgeState.update { it.copy(tunnelStatus = "Quick API Error") }
            BridgeState.log("TUNNEL", "Quick Tunnel API failed: ${e.message}", isError = true)
            return
        }

        val body = resp.use { r ->
            if (!r.isSuccessful) {
                BridgeState.update { it.copy(tunnelStatus = "HTTP ${r.code}") }
                BridgeState.log("TUNNEL", "trycloudflare.com returned HTTP ${r.code}", isError = true)
                return
            }
            r.body?.string().orEmpty()
        }

        val result = runCatching { JSONObject(body).getJSONObject("result") }.getOrElse { e ->
            BridgeState.update { it.copy(tunnelStatus = "Parse Error") }
            BridgeState.log("TUNNEL", "Invalid Quick Tunnel response: ${e.message}", isError = true)
            return
        }

        val tunnelId = result.getString("id")
        val hostname = result.getString("hostname")
        val accountTag = result.optString("account_tag", "quick")
        val secret = result.getString("secret")

        val tunnelDir = File(context.cacheDir, "cf_tunnel").apply { mkdirs() }
        val credsFile = File(tunnelDir, "$tunnelId.json")
        credsFile.writeText(
            JSONObject()
                .put("AccountTag", accountTag)
                .put("TunnelSecret", secret)
                .put("TunnelID", tunnelId)
                .toString()
        )

        val configFile = File(tunnelDir, "config.yml")
        configFile.writeText(
            "tunnel: $tunnelId\n" +
                "credentials-file: ${credsFile.absolutePath}\n" +
                "ingress:\n" +
                "  - service: http://127.0.0.1:$localPort\n"
        )

        val args = mutableListOf(
            bin.absolutePath,
            "tunnel",
            "--no-autoupdate",
            "--protocol", "http2",
            "--edge-ip-version", "4",
        )
        edgeIps.take(4).forEach { ip ->
            args.add("--edge")
            args.add("$ip:7844")
        }
        args.addAll(listOf("--config", configFile.absolutePath, "run", tunnelId))

        val mcpUrl = "https://$hostname/mcp"
        spawnProcess(args, mcpUrl)
    }

    private fun startNamedTunnel(bin: File, token: String, edgeIps: List<String>) {
        BridgeState.update { it.copy(tunnelStatus = "Connecting Named Tunnel...") }
        BridgeState.log("TUNNEL", "Starting permanent Cloudflare Named Tunnel...")
        val args = mutableListOf(
            bin.absolutePath,
            "tunnel",
            "--no-autoupdate",
            "--protocol", "http2",
            "--edge-ip-version", "4",
        )
        edgeIps.take(4).forEach { ip ->
            args.add("--edge")
            args.add("$ip:7844")
        }
        args.addAll(listOf("run", "--token", token))

        val customBase = BridgePrefs.getCustomPublicUrl(context)
        val mcpUrl = if (customBase.isNotBlank()) {
            if (customBase.endsWith("/mcp")) customBase else "$customBase/mcp"
        } else {
            "Named Tunnel Active (set hostname in Settings)"
        }
        spawnProcess(args, mcpUrl)
    }

    private fun spawnProcess(args: List<String>, advertisedUrl: String) {
        try {
            val proc = ProcessBuilder(args)
                .redirectErrorStream(true)
                .start()
            process = proc
            BridgeState.update {
                it.copy(
                    publicUrl = advertisedUrl,
                    tunnelStatus = "Connecting...",
                )
            }
            readerJob = scope.launch(Dispatchers.IO) {
                BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        val l = line ?: continue
                        if (l.contains("Registered tunnel connection", ignoreCase = true)) {
                            BridgeState.update { it.copy(tunnelStatus = "Connected (HTTPS)") }
                            BridgeState.log("TUNNEL", "Connected -> $advertisedUrl")
                        } else if (l.contains("ERR", ignoreCase = true) || l.contains("failed", ignoreCase = true)) {
                            BridgeState.log("TUNNEL", l.take(180), isError = true)
                        }
                    }
                }
                val code = runCatching { proc.waitFor() }.getOrDefault(-1)
                if (process === proc) {
                    BridgeState.update { it.copy(tunnelStatus = "Exited ($code)") }
                    BridgeState.log("TUNNEL", "cloudflared exited with code $code", isError = code != 0)
                }
            }
        } catch (e: Throwable) {
            BridgeState.update { it.copy(tunnelStatus = "Launch Failed") }
            BridgeState.log("TUNNEL", "Failed to start cloudflared: ${e.message}", isError = true)
        }
    }

    private fun resolveEdgeIps(): List<String> {
        val hosts = listOf("region1.v2.argotunnel.com", "region2.v2.argotunnel.com")
        val ips = LinkedHashSet<String>()
        for (host in hosts) {
            runCatching {
                InetAddress.getAllByName(host)
                    .filterIsInstance<Inet4Address>()
                    .mapNotNull { it.hostAddress }
                    .forEach { ips.add(it) }
            }
        }
        return ips.toList()
    }

    fun stop() {
        readerJob?.cancel()
        readerJob = null
        val p = process
        process = null
        runCatching { p?.destroy() }
        runCatching { p?.destroyForcibly() }
        BridgeState.update { it.copy(publicUrl = null, tunnelStatus = "Offline") }
    }
}
