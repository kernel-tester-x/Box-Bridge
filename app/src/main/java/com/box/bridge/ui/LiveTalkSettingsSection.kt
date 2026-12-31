package com.box.bridge.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.box.bridge.service.BridgePrefs
import com.box.bridge.service.LiveTalkMode
import com.box.bridge.service.SkydiveOverlay
import com.box.bridge.ui.glass.Feel
import com.box.bridge.ui.glass.GlassChip
import com.box.bridge.ui.glass.GlassToggle
import com.box.bridge.ui.glass.Squircle
import com.box.bridge.ui.glass.concentricRadius
import com.box.bridge.ui.glass.rememberFeel
import com.box.bridge.ui.theme.Candy
import com.box.bridge.ui.theme.ClearType
import com.box.bridge.ui.theme.clear

@Composable
internal fun LiveTalkSettingsSection(context: Context) {
    val c = clear
    val feel = rememberFeel()
    val liveTalkEnabled by LiveTalkMode.enabled.collectAsState()
    var autoGemini by remember { mutableStateOf(BridgePrefs.isAutoGeminiHandoff(context)) }
    var fullAccess by remember { mutableStateOf(BridgePrefs.isFullGeminiAccess(context)) }
    var voiceReplies by remember { mutableStateOf(BridgePrefs.isVoiceReplies(context)) }
    var geminiKey by remember { mutableStateOf(BridgePrefs.getGeminiApiKey(context)) }
    val fieldShape = Squircle(concentricRadius(30.dp, 16.dp))

    Text("LIVE TALK & GEMINI BRAIN", style = ClearType.Eyebrow, color = c.inkSoft)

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

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Auto-Send to Gemini App", style = ClearType.BodyStrong, color = c.ink)
            Text("Sends complex voice requests straight to Gemini automatically", style = ClearType.Caption, color = c.inkSoft)
        }
        GlassToggle(
            checked = autoGemini,
            onCheckedChange = { on ->
                feel(if (on) Feel.ToggleOn else Feel.ToggleOff)
                autoGemini = on
                BridgePrefs.setAutoGeminiHandoff(context, on)
            },
        )
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Full Access for Gemini", style = ClearType.BodyStrong, color = c.ink)
            Text("Unrestricted 265 phone abilities, shell & instant driving", style = ClearType.Caption, color = c.inkSoft)
        }
        GlassToggle(
            checked = fullAccess,
            onCheckedChange = { on ->
                feel(if (on) Feel.ToggleOn else Feel.ToggleOff)
                fullAccess = on
                BridgePrefs.setFullGeminiAccess(context, on)
            },
        )
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Spoken Voice Replies", style = ClearType.BodyStrong, color = c.ink)
            Text("Speak short confirmations when tasks finish", style = ClearType.Caption, color = c.inkSoft)
        }
        GlassToggle(
            checked = voiceReplies,
            onCheckedChange = { on ->
                feel(if (on) Feel.ToggleOn else Feel.ToggleOff)
                voiceReplies = on
                BridgePrefs.setVoiceReplies(context, on)
            },
        )
    }

    OutlinedTextField(
        value = geminiKey,
        onValueChange = {
            geminiKey = it
            BridgePrefs.setGeminiApiKey(context, it)
        },
        label = { Text("Optional Gemini API Key (on-device driving)") },
        singleLine = true,
        shape = fieldShape,
        modifier = Modifier.fillMaxWidth(),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = c.ink,
            unfocusedTextColor = c.ink,
            focusedBorderColor = Candy.Sky,
            unfocusedBorderColor = c.line,
        ),
    )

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
