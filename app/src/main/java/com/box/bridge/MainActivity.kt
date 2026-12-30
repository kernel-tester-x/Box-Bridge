package com.box.bridge

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.box.bridge.shell.ShellEngine
import com.box.bridge.ui.BridgeAppScreen
import com.box.bridge.ui.glass.GlassSettings
import com.box.bridge.ui.glass.ProvideGlassHaptics
import com.box.bridge.ui.theme.ClearTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        GlassSettings.load(this)
        ShellEngine.init(this)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
            }
        }

        setContent {
            ClearTheme(dark = true) {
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
