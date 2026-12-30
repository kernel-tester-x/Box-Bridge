package com.box.bridge

import android.app.Application
import com.box.bridge.shell.ShellEngine
import com.box.bridge.ui.glass.GlassSettings

class BoxBridgeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        GlassSettings.load(this)
        ShellEngine.init(this)
    }
}
