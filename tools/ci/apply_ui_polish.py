#!/usr/bin/env python3
"""Applies targeted v1.7.0 Craft Polish Pass to BridgeScreen.kt:
1. Apple 8% light-mode card elevation on ArtefactDeskCard
2. Code-drawn LiquidFillProgressBar replacing stock LinearProgressIndicator
3. Code-drawn CometRingLoader when tunnel is connecting
4. Tactile CopyCheckMorphIcon on Hero Endpoint Card
"""
from pathlib import Path

repo_root = Path(__file__).resolve().parents[2]
ui_path = repo_root / "app/src/main/java/com/box/bridge/ui/BridgeScreen.kt"
src = ui_path.read_text(encoding="utf-8")

# 1. Add shadow import & remove unused LinearProgressIndicator import
if "import androidx.compose.ui.draw.shadow" not in src:
    src = src.replace(
        "import androidx.compose.ui.draw.clip",
        "import androidx.compose.ui.draw.clip\nimport androidx.compose.ui.draw.shadow",
        1,
    )
src = src.replace("import androidx.compose.material3.LinearProgressIndicator\n", "")

# 2. Replace stock LinearProgressIndicator with LiquidFillProgressBar
old_progress = """                                        if (updateState.installing) {
                                            Spacer(Modifier.height(12.dp))
                                            LinearProgressIndicator(
                                                progress = { updateState.progress.coerceIn(0f, 1f) },
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(7.dp)
                                                    .clip(Capsule),
                                                color = p.accent,
                                                trackColor = p.ink.copy(alpha = 0.14f),
                                            )
                                        } else {"""
new_progress = """                                        if (updateState.installing) {
                                            Spacer(Modifier.height(12.dp))
                                            LiquidFillProgressBar(
                                                progress = updateState.progress.coerceIn(0f, 1f),
                                                accent = p.accent,
                                                trackColor = p.ink.copy(alpha = 0.14f),
                                                labelColor = p.inkSoft,
                                            )
                                        } else {"""
if old_progress in src:
    src = src.replace(old_progress, new_progress, 1)

# 3. Hero Endpoint Card: CometRingLoader when connecting
old_badge = """                                        ToneBadge(
                                            text = if (copiedRecently) "Copied" else if (isLive) "Live" else "Local",
                                            accent = if (copiedRecently || isLive) Candy.Mint else p.accent,
                                        )"""
new_badge = """                                        val isConnecting = state.running && !isLive
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            if (isConnecting) {
                                                CometRingLoader(color = p.accent, size = 16.dp, strokeWidth = 2.dp)
                                            }
                                            ToneBadge(
                                                text = when {
                                                    copiedRecently -> "Copied"
                                                    isLive -> "Live"
                                                    isConnecting -> "Connecting"
                                                    else -> "Local"
                                                },
                                                accent = if (copiedRecently || isLive) Candy.Mint else p.accent,
                                            )
                                        }"""
if old_badge in src:
    src = src.replace(old_badge, new_badge, 1)

# 4. Hero Endpoint Card: CopyCheckMorphIcon
old_copy = """                                        Icon(
                                            imageVector = if (copiedRecently) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                                            contentDescription = "Copy MCP URL",
                                            tint = if (copiedRecently) Candy.Mint else p.accent,
                                            modifier = Modifier.size(18.dp),
                                        )"""
new_copy = """                                        CopyCheckMorphIcon(
                                            copied = copiedRecently,
                                            accent = p.accent,
                                        )"""
if old_copy in src:
    src = src.replace(old_copy, new_copy, 1)

# 5. Apple 8% Light-Mode Card Elevation on ArtefactDeskCard
old_card = """    Column(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(Brush.verticalGradient(listOf(palette.top, palette.bottom)))"""
new_card = """    val isLight = !clear.dark
    Column(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .then(
                if (isLight) {
                    Modifier.shadow(
                        elevation = if (pressed && onClick != null) 14.dp else 10.dp,
                        shape = shape,
                        ambientColor = Color.Black.copy(alpha = 0.08f),
                        spotColor = Color.Black.copy(alpha = 0.08f),
                    )
                } else {
                    Modifier
                },
            )
            .clip(shape)
            .background(Brush.verticalGradient(listOf(palette.top, palette.bottom)))"""
if old_card in src:
    src = src.replace(old_card, new_card, 1)

ui_path.write_text(src, encoding="utf-8")
assert "LiquidFillProgressBar(" in src and "CometRingLoader(" in src and "CopyCheckMorphIcon(" in src and "ambientColor = Color.Black.copy(alpha = 0.08f)" in src
print("apply_ui_polish.py applied and verified cleanly!")
