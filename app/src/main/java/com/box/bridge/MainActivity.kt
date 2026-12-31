package com.box.bridge

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.box.bridge.shell.ShellEngine
import com.box.bridge.ui.BridgeAppScreen
import com.box.bridge.ui.glass.GlassSettings
import com.box.bridge.ui.glass.MotionSettings
import com.box.bridge.ui.glass.ProvideGlassHaptics
import com.box.bridge.ui.glass.Wallpaper
import com.box.bridge.ui.theme.ClearAppearance
import com.box.bridge.ui.theme.ClearTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        GlassSettings.load(this)
        MotionSettings.load(this)
        ClearAppearance.load(this)

        // Default to luminous Aurora wallpaper on first launch so Liquid Glass refracts real color
        val bridgePrefs = getSharedPreferences("box_bridge_ui", MODE_PRIVATE)
        if (!bridgePrefs.getBoolean("artefact_v16_migrated", false)) {
            GlassSettings.updateWallpaper(this, Wallpaper.Aurora)
            bridgePrefs.edit().putBoolean("artefact_v16_migrated", true).apply()
        }

        ShellEngine.init(this)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
            }
        }

        setContent {
            val isDark = isSystemInDarkTheme()
            DisposableEffect(isDark) {
                enableEdgeToEdge(
                    statusBarStyle = if (isDark) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT,
                        )
                    },
                    navigationBarStyle = if (isDark) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT,
                        )
                    },
                )
                onDispose {}
            }

            ClearTheme(dark = isDark) {
                ProvideGlassHaptics {
                    BridgeAppScreen()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        ShellEngine.refreshStatus()
    }
}
