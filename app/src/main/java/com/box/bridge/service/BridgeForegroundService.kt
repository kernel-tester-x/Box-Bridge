package com.box.bridge.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.box.bridge.MainActivity
import com.box.bridge.mcp.McpHttpServer
import com.box.bridge.shell.ShellEngine
import com.box.bridge.tunnel.CloudflareTunnelManager
import com.box.bridge.tunnel.BridgeRelaySync
import com.box.bridge.tunnel.PinggyTunnelManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class BridgeForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var mcpServer: McpHttpServer
    private lateinit var cloudflareTunnel: CloudflareTunnelManager
    private lateinit var pinggyTunnel: PinggyTunnelManager
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        ShellEngine.init(this)
        mcpServer = McpHttpServer(this)
        cloudflareTunnel = CloudflareTunnelManager(this, serviceScope)
        pinggyTunnel = PinggyTunnelManager(serviceScope)
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopBridge()
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                val notif = buildNotification("Starting MCP server & live HTTPS tunnel...")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
                } else {
                    startForeground(NOTIF_ID, notif)
                }
                startBridge()
            }
        }
        return START_STICKY
    }

    private fun acquireWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) return
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BoxBridge::LiveTunnel").apply {
                setReferenceCounted(false)
                acquire(4 * 60 * 60 * 1000L)
            }
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    private fun startBridge() {
        acquireWakeLock()
        val port = BridgePrefs.getPort(this)
        val mode = BridgePrefs.getTunnelMode(this)
        BridgeState.update {
            it.copy(
                running = true,
                starting = true,
                localUrl = "http://127.0.0.1:$port/mcp",
                tunnelMode = mode,
                lastError = null,
            )
        }
        BridgeRelaySync.startWatching(serviceScope)
        serviceScope.launch {
            runCatching { BridgeAccessibilityService.ensureEnabledViaShizuku() }

            cloudflareTunnel.stop()
            pinggyTunnel.stop()
            runCatching { mcpServer.start(port) }.onFailure { e ->
                BridgeState.log("MCP", "Server start failed: ${e.message}", isError = true)
            }
            when (mode) {
                TunnelMode.PINGGY -> {
                    pinggyTunnel.start(port) { url ->
                        updateNotification("Live • $url")
                    }
                }
                TunnelMode.NAMED, TunnelMode.QUICK -> {
                    cloudflareTunnel.start(port)
                }
            }
            BridgeState.update { it.copy(starting = false) }
            val url = BridgeState.state.value.publicUrl ?: "http://127.0.0.1:$port/mcp"
            updateNotification("Live • $url")
        }
    }

    private fun stopBridge() {
        BridgeRelaySync.stop()
        pinggyTunnel.stop()
        cloudflareTunnel.stop()
        mcpServer.stop()
        releaseWakeLock()
        BridgeState.update {
            it.copy(
                running = false,
                starting = false,
                publicUrl = null,
                tunnelStatus = "Offline",
            )
        }
        BridgeState.log("SYS", "Box Bridge stopped")
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Box Bridge Live Service",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Keeps the local MCP server and HTTPS tunnel active in the background"
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(subtitle: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, BridgeForegroundService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle("Box Bridge MCP")
            .setContentText(subtitle)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopIntent)
            .build()
    }

    private fun updateNotification(subtitle: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_ID, buildNotification(subtitle))
    }

    override fun onDestroy() {
        stopBridge()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "box_bridge_live"
        private const val NOTIF_ID = 8765
        const val ACTION_START = "com.box.bridge.START"
        const val ACTION_STOP = "com.box.bridge.STOP"

        fun start(context: Context) {
            val intent = Intent(context, BridgeForegroundService::class.java).setAction(ACTION_START)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, BridgeForegroundService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }
    }
}
