package com.box.bridge.service

import android.content.Context
import android.content.SharedPreferences

enum class TunnelMode(val id: String, val label: String) {
    PINGGY("pinggy", "Pinggy Instant (Zero Setup)"),
    NAMED("named", "CF Named (Permanent URL)"),
    QUICK("quick", "CF Quick (trycloudflare)"),
}

object BridgePrefs {
    private const val FILE = "box_bridge_prefs"
    private const val KEY_TUNNEL_MODE = "tunnel_mode"
    private const val KEY_CF_TOKEN = "cf_token"
    private const val KEY_CUSTOM_URL = "custom_url"
    private const val KEY_BEARER_SECRET = "bearer_secret"
    private const val KEY_PORT = "local_port"

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun getTunnelMode(context: Context): TunnelMode {
        val raw = prefs(context).getString(KEY_TUNNEL_MODE, TunnelMode.PINGGY.id)
        return TunnelMode.entries.firstOrNull { it.id == raw } ?: TunnelMode.PINGGY
    }

    fun setTunnelMode(context: Context, mode: TunnelMode) {
        prefs(context).edit().putString(KEY_TUNNEL_MODE, mode.id).apply()
    }

    fun getCloudflareToken(context: Context): String =
        prefs(context).getString(KEY_CF_TOKEN, "").orEmpty()

    fun setCloudflareToken(context: Context, rawInput: String) {
        val cleaned = extractToken(rawInput)
        prefs(context).edit().putString(KEY_CF_TOKEN, cleaned).apply()
    }

    fun getCustomPublicUrl(context: Context): String =
        prefs(context).getString(KEY_CUSTOM_URL, "").orEmpty()

    fun setCustomPublicUrl(context: Context, url: String) {
        prefs(context).edit().putString(KEY_CUSTOM_URL, url.trim().trimEnd('/')).apply()
    }

    fun getBearerSecret(context: Context): String =
        prefs(context).getString(KEY_BEARER_SECRET, "").orEmpty()

    fun setBearerSecret(context: Context, secret: String) {
        prefs(context).edit().putString(KEY_BEARER_SECRET, secret.trim()).apply()
    }

    fun getPort(context: Context): Int =
        prefs(context).getInt(KEY_PORT, 8765)

    fun extractToken(input: String): String {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return ""
        val tokenRegex = Regex("eyJ[A-Za-z0-9_-]{20,}")
        return tokenRegex.find(trimmed)?.value ?: trimmed
    }
}
