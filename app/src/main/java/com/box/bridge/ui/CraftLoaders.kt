package com.box.bridge.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.box.bridge.ui.glass.Capsule
import com.box.bridge.ui.glass.GlassMotion
import com.box.bridge.ui.theme.Candy
import com.box.bridge.ui.theme.ClearType
import com.box.bridge.ui.theme.ExpressiveMonoFontFamily

/**
 * Code-drawn Comet Ring loader (replaces generic Material spinners).
 * Smoothly rotating sweep-gradient fading arc with a bright rounded head.
 */
@Composable
internal fun CometRingLoader(
    color: Color,
    size: Dp = 18.dp,
    strokeWidth: Dp = 2.2.dp,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "cometRing")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 760, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "cometAngle",
    )
    Canvas(modifier = modifier.size(size)) {
        val strokePx = strokeWidth.toPx()
        val inset = strokePx / 2f
        val arcSize = Size(this.size.width - strokePx, this.size.height - strokePx)
        rotate(degrees = angle) {
            drawArc(
                brush = Brush.sweepGradient(
                    0.0f to Color.Transparent,
                    0.25f to color.copy(alpha = 0.15f),
                    0.85f to color.copy(alpha = 0.85f),
                    1.0f to color,
                ),
                startAngle = 0f,
                sweepAngle = 290f,
                useCenter = false,
                topLeft = Offset(inset, inset),
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round),
            )
        }
    }
}

/**
 * Code-drawn Liquid Fill capsule progress bar with spring fill,
 * top specular highlight meniscus, and tabular percentage readout.
 */
@Composable
internal fun LiquidFillProgressBar(
    progress: Float,
    accent: Color,
    trackColor: Color,
    labelColor: Color,
    modifier: Modifier = Modifier,
) {
    val animatedProgress by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = GlassMotion.shape(),
        label = "liquidFillProgress",
    )
    val pct = (animatedProgress * 100f).toInt().coerceIn(0, 100)
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(9.dp)
                .clip(Capsule)
                .background(trackColor),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(animatedProgress.coerceAtLeast(0.04f))
                    .height(9.dp)
                    .clip(Capsule)
                    .background(
                        Brush.horizontalGradient(
                            listOf(
                                accent.copy(alpha = 0.82f),
                                accent,
                            ),
                        ),
                    ),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(Color.White.copy(alpha = 0.30f)),
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            Text(
                text = "$pct%",
                style = ClearType.Caption.copy(
                    fontFamily = ExpressiveMonoFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontFeatureSettings = "tnum, zero",
                ),
                color = labelColor,
            )
        }
    }
}

/**
 * Tactile Copy -> Check icon morph with scale-fade crossfade and spring confirm pulse.
 */
@Composable
internal fun CopyCheckMorphIcon(
    copied: Boolean,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val pulse by animateFloatAsState(
        targetValue = if (copied) 1.12f else 1f,
        animationSpec = GlassMotion.shape(),
        label = "copyConfirmPulse",
    )
    AnimatedContent(
        targetState = copied,
        transitionSpec = {
            (fadeIn(tween(160)) + scaleIn(initialScale = 0.75f, animationSpec = tween(160))) togetherWith
                (fadeOut(tween(120)) + scaleOut(targetScale = 0.75f, animationSpec = tween(120)))
        },
        label = "copyCheckMorph",
        modifier = modifier.graphicsLayer {
            scaleX = pulse
            scaleY = pulse
        },
    ) { isCopied ->
        Icon(
            imageVector = if (isCopied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
            contentDescription = "Copy MCP URL",
            tint = if (isCopied) Candy.Mint else accent,
            modifier = Modifier.size(18.dp),
        )
    }
}
