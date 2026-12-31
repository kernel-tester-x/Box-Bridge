package com.box.bridge.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.box.bridge.service.LiveTalkMode
import com.box.bridge.service.SkydiveOverlay
import com.box.bridge.ui.glass.Feel
import com.box.bridge.ui.glass.GlassChip
import com.box.bridge.ui.glass.GlassToggle
import com.box.bridge.ui.glass.rememberFeel
import com.box.bridge.ui.theme.Candy
import com.box.bridge.ui.theme.ClearType
import com.box.bridge.ui.theme.clear

@Composable
internal fun LiveTalkSettingsSection(context: Context) {
    val c = clear
    val feel = rememberFeel()
    val liveTalkEnabled by LiveTalkMode.enabled.collectAsState()

    Text("LIVE TALK MODE", style = ClearType.Eyebrow, color = c.inkSoft)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = if (liveTalkEnabled) "Live Talk Mode · Active" else "Live Talk Mode",
                style = ClearType.BodyStrong,
                color = if (liveTalkEnabled) Candy.Mint else c.ink,
            )
            Text(
                text = if (liveTalkEnabled) {
                    "Floating mic pill is listening · toggle off anytime"
                } else {
                    "Talk hands-free while Box Bridge drives"
                },
                style = ClearType.Caption,
                color = c.inkSoft,
            )
        }
        GlassToggle(
            checked = liveTalkEnabled,
            onCheckedChange = { on ->
                feel(if (on) Feel.ToggleOn else Feel.ToggleOff)
                if (on) LiveTalkMode.start(context) else LiveTalkMode.stop()
            },
        )
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GlassChip(
            label = "Clear Screen Overlay",
            selected = false,
            onClick = {
                feel(Feel.Tap)
                SkydiveOverlay.clear()
            },
        )
    }

    HorizontalDivider(thickness = 0.75.dp, color = c.line)
}
