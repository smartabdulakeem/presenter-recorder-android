package com.presentercast.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.CenterFocusStrong
import androidx.compose.material.icons.rounded.Circle
import androidx.compose.material.icons.rounded.CropSquare
import androidx.compose.material.icons.rounded.DoNotDisturb
import androidx.compose.material.icons.rounded.FormatAlignCenter
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Highlight
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PersonOutline
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.South
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.StayCurrentPortrait
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.VerticalAlignBottom
import androidx.compose.material.icons.rounded.VerticalAlignCenter
import androidx.compose.material.icons.rounded.VerticalAlignTop
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.Waves
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.presentercast.annotation.AnnotationTool
import com.presentercast.settings.ArabicFontStyle
import com.presentercast.settings.AudioMode
import com.presentercast.settings.BackgroundMode
import com.presentercast.settings.CalloutAnimation
import com.presentercast.settings.CameraLayoutMode
import com.presentercast.settings.CameraRingStyle
import com.presentercast.settings.CameraShape
import com.presentercast.settings.CardPosition
import com.presentercast.settings.CardTheme
import com.presentercast.settings.TrailFeel
import com.presentercast.text.CalloutTextAnimator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Compact visual reference grid showing custom drawn mini-previews of all 13 arrow & teaching tools
 * so users immediately know what each floating icon draws on screen.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ArrowsVisualGuideGrid(
    strokeColorArgb: Int,
    modifier: Modifier = Modifier
) {
    val accent = Color(strokeColorArgb).let {
        if (it == Color.White) Color(0xFF38BDF8) else it
    }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = "Arrows & Tools Preview",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium
        )
        Text(
            text = "Quick visual guide matching the floating Edge Pill toolbar",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            AnnotationTool.entries.forEach { tool ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Canvas(modifier = Modifier.size(18.dp)) {
                            drawToolGlyph(tool, accent)
                        }
                        Text(
                            text = tool.guideName(),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

private fun AnnotationTool.guideName(): String = when (this) {
    AnnotationTool.SMART_AUTO -> "Smart Auto"
    AnnotationTool.STRAIGHT_ARROW -> "Arrow"
    AnnotationTool.CURVED_ARROW -> "Curved"
    AnnotationTool.CIRCLE_ARROW -> "Circle+Arrow"
    AnnotationTool.CIRCLE_OVAL -> "Circle"
    AnnotationTool.UNDERLINE -> "Underline"
    AnnotationTool.HIGHLIGHTER -> "Marker"
    AnnotationTool.BOX -> "Box"
    AnnotationTool.DOUBLE_ARROW -> "Double"
    AnnotationTool.SPOTLIGHT -> "Spotlight"
    AnnotationTool.STEP_BADGE -> "Step 1·2·3"
    AnnotationTool.CHECK_STAMP -> "Check"
    AnnotationTool.CROSS_STAMP -> "Cross"
}

private fun DrawScope.drawToolGlyph(tool: AnnotationTool, color: Color) {
    val w = size.width
    val h = size.height
    val sw = 2.1.dp.toPx()
    val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)

    when (tool) {
        AnnotationTool.SMART_AUTO -> {
            val p = Path().apply {
                moveTo(w * 0.5f, h * 0.1f)
                lineTo(w * 0.62f, h * 0.38f)
                lineTo(w * 0.9f, h * 0.5f)
                lineTo(w * 0.62f, h * 0.62f)
                lineTo(w * 0.5f, h * 0.9f)
                lineTo(w * 0.38f, h * 0.62f)
                lineTo(w * 0.1f, h * 0.5f)
                lineTo(w * 0.38f, h * 0.38f)
                close()
            }
            drawPath(p, color = color)
        }
        AnnotationTool.STRAIGHT_ARROW -> {
            drawLine(color, Offset(w * 0.16f, h * 0.84f), Offset(w * 0.82f, h * 0.18f), sw, StrokeCap.Round)
            drawLine(color, Offset(w * 0.48f, h * 0.18f), Offset(w * 0.82f, h * 0.18f), sw, StrokeCap.Round)
            drawLine(color, Offset(w * 0.82f, h * 0.52f), Offset(w * 0.82f, h * 0.18f), sw, StrokeCap.Round)
        }
        AnnotationTool.CURVED_ARROW -> {
            val p = Path().apply {
                moveTo(w * 0.18f, h * 0.82f)
                quadraticTo(w * 0.22f, h * 0.18f, w * 0.84f, h * 0.28f)
            }
            drawPath(p, color, style = stroke)
            drawLine(color, Offset(w * 0.62f, h * 0.14f), Offset(w * 0.84f, h * 0.28f), sw, StrokeCap.Round)
            drawLine(color, Offset(w * 0.66f, h * 0.48f), Offset(w * 0.84f, h * 0.28f), sw, StrokeCap.Round)
        }
        AnnotationTool.CIRCLE_ARROW -> {
            drawOval(color, Offset(w * 0.1f, h * 0.28f), Size(w * 0.56f, h * 0.56f), style = stroke)
            drawLine(color, Offset(w * 0.9f, h * 0.12f), Offset(w * 0.62f, h * 0.38f), sw, StrokeCap.Round)
            drawLine(color, Offset(w * 0.62f, h * 0.2f), Offset(w * 0.62f, h * 0.38f), sw, StrokeCap.Round)
            drawLine(color, Offset(w * 0.8f, h * 0.38f), Offset(w * 0.62f, h * 0.38f), sw, StrokeCap.Round)
        }
        AnnotationTool.CIRCLE_OVAL -> {
            drawCircle(color, radius = w * 0.36f, style = stroke)
        }
        AnnotationTool.UNDERLINE -> {
            drawLine(color, Offset(w * 0.12f, h * 0.72f), Offset(w * 0.88f, h * 0.72f), sw * 1.25f, StrokeCap.Round)
        }
        AnnotationTool.HIGHLIGHTER -> {
            drawLine(
                color.copy(alpha = 0.55f),
                Offset(w * 0.14f, h * 0.55f),
                Offset(w * 0.86f, h * 0.45f),
                sw * 3.0f,
                StrokeCap.Butt
            )
        }
        AnnotationTool.BOX -> {
            drawRoundRect(
                color = color,
                topLeft = Offset(w * 0.14f, h * 0.2f),
                size = Size(w * 0.72f, h * 0.6f),
                cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                style = stroke
            )
        }
        AnnotationTool.DOUBLE_ARROW -> {
            drawLine(color, Offset(w * 0.14f, h * 0.5f), Offset(w * 0.86f, h * 0.5f), sw, StrokeCap.Round)
            drawLine(color, Offset(w * 0.32f, h * 0.3f), Offset(w * 0.14f, h * 0.5f), sw, StrokeCap.Round)
            drawLine(color, Offset(w * 0.32f, h * 0.7f), Offset(w * 0.14f, h * 0.5f), sw, StrokeCap.Round)
            drawLine(color, Offset(w * 0.68f, h * 0.3f), Offset(w * 0.86f, h * 0.5f), sw, StrokeCap.Round)
            drawLine(color, Offset(w * 0.68f, h * 0.7f), Offset(w * 0.86f, h * 0.5f), sw, StrokeCap.Round)
        }
        AnnotationTool.SPOTLIGHT -> {
            drawRect(Color(0x660F172A))
            drawCircle(color, radius = w * 0.32f, style = stroke)
            drawCircle(color.copy(alpha = 0.22f), radius = w * 0.3f)
        }
        AnnotationTool.STEP_BADGE -> {
            drawCircle(color, radius = w * 0.4f)
            drawLine(Color.White, Offset(w * 0.5f, h * 0.28f), Offset(w * 0.5f, h * 0.72f), sw * 0.9f, StrokeCap.Round)
        }
        AnnotationTool.CHECK_STAMP -> {
            val p = Path().apply {
                moveTo(w * 0.18f, h * 0.52f)
                lineTo(w * 0.42f, h * 0.76f)
                lineTo(w * 0.84f, h * 0.24f)
            }
            drawPath(p, color, style = stroke)
        }
        AnnotationTool.CROSS_STAMP -> {
            drawLine(color, Offset(w * 0.22f, h * 0.22f), Offset(w * 0.78f, h * 0.78f), sw, StrokeCap.Round)
            drawLine(color, Offset(w * 0.78f, h * 0.22f), Offset(w * 0.22f, h * 0.78f), sw, StrokeCap.Round)
        }
    }
}

/**
 * Live animated mini-callout preview rendered inside Settings so the user immediately sees
 * what every callout animation actually looks like before recording.
 */
@Composable
fun CalloutAnimationLivePreview(
    animation: CalloutAnimation,
    theme: CardTheme,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "settings_anim_preview")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2_400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "preview_phase"
    )

    val (bgColor, strokeColor, textColor) = when (theme) {
        CardTheme.DARK_GLASS -> Triple(Color(0xFF111827), Color(0x55FFFFFF), Color(0xFFF8FAFC))
        CardTheme.LIGHT_CARD -> Triple(Color(0xFFFFFFFF), Color(0x330F172A), Color(0xFF0F172A))
        CardTheme.ACCENT_PILL -> Triple(Color(0xFF2563EB), Color(0x88FFFFFF), Color.White)
        CardTheme.TAJWEED_GOLD -> Triple(Color(0xFF1E160F), Color(0xCCF2C94C), Color(0xFFF2C94C))
    }

    val sampleRaw = "Live **SmartCast** preview card"
    val parsed = remember(sampleRaw) { CalloutTextAnimator.parseFocusSpans(sampleRaw) }
    val display = parsed.displayText

    val animScale = when (animation) {
        CalloutAnimation.POP -> {
            val t = (phase / 0.25f).coerceIn(0f, 1f)
            0.78f + 0.22f * (1f - (1f - t) * (1f - t))
        }
        CalloutAnimation.PULSE_LOOP -> 1f + 0.055f * sin(phase * 2.0 * PI).toFloat()
        CalloutAnimation.KINETIC_DROP -> {
            val t = (phase / 0.30f).coerceIn(0f, 1f)
            1.14f - 0.14f * t
        }
        else -> 1f
    }
    val animOffsetY = when (animation) {
        CalloutAnimation.FLOAT_BOUNCE -> sin(phase * 2.0 * PI).toFloat() * 14f
        CalloutAnimation.KINETIC_DROP -> {
            val t = (phase / 0.30f).coerceIn(0f, 1f)
            -26f * (1f - t * t)
        }
        else -> 0f
    }

    val annotated = remember(animation, phase, textColor) {
        buildAnnotatedString {
            append(display)
            when (animation) {
                CalloutAnimation.TYPEWRITER -> {
                    val reveal = (phase / 0.72f).coerceIn(0f, 1f)
                    val visible = CalloutTextAnimator.computeTypewriterVisibleLength(parsed, reveal)
                    if (visible < display.length) {
                        addStyle(
                            SpanStyle(color = Color.Transparent),
                            start = visible,
                            end = display.length
                        )
                    }
                }
                CalloutAnimation.WORD_SPOTLIGHT -> {
                    val idx = ((phase * parsed.wordRanges.size).toInt())
                        .coerceIn(0, (parsed.wordRanges.size - 1).coerceAtLeast(0))
                    parsed.wordRanges.getOrNull(idx)?.let { range ->
                        addStyle(
                            SpanStyle(
                                background = Color(0xFFF2E8D5),
                                color = Color(0xFF1E160F)
                            ),
                            start = range.first,
                            end = range.last + 1
                        )
                    }
                }
                CalloutAnimation.FOCUS_PART -> {
                    val intensity = (0.5 - 0.5 * cos(phase * 4.0 * PI)).toFloat().coerceIn(0f, 1f)
                    val fg = lerp(Color(0xFFF2C94C), Color(0xFF67E8F9), intensity)
                    val bg = lerp(Color(0x33F2C94C), Color(0x6638BDF8), intensity)
                    parsed.focusRanges.forEach { range ->
                        addStyle(
                            SpanStyle(color = fg, background = bg),
                            start = range.first,
                            end = range.last + 1
                        )
                    }
                }
                else -> Unit
            }
        }
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    modifier = Modifier.graphicsLayer {
                        scaleX = animScale
                        scaleY = animScale
                        translationY = animOffsetY
                    },
                    shape = RoundedCornerShape(14.dp),
                    color = bgColor,
                    border = BorderStroke(1.dp, strokeColor),
                    shadowElevation = 4.dp
                ) {
                    Text(
                        text = annotated,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        style = LocalTextStyle.current.copy(
                            color = textColor,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        textAlign = TextAlign.Center
                    )
                }
            }
            Text(
                text = animation.explain(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

internal fun TrailFeel.icon(): ImageVector = when (this) {
    TrailFeel.OFF -> Icons.Rounded.DoNotDisturb
    TrailFeel.SUBTLE -> Icons.Rounded.Waves
    TrailFeel.SILKY -> Icons.Rounded.AutoFixHigh
}

internal fun CalloutAnimation.icon(): ImageVector = when (this) {
    CalloutAnimation.POP -> Icons.Rounded.AutoAwesome
    CalloutAnimation.TYPEWRITER -> Icons.Rounded.Keyboard
    CalloutAnimation.WORD_SPOTLIGHT -> Icons.Rounded.Highlight
    CalloutAnimation.PULSE_LOOP -> Icons.Rounded.GraphicEq
    CalloutAnimation.FLOAT_BOUNCE -> Icons.Rounded.Waves
    CalloutAnimation.KINETIC_DROP -> Icons.Rounded.South
    CalloutAnimation.FOCUS_PART -> Icons.Rounded.CenterFocusStrong
}

internal fun CalloutAnimation.explain(): String = when (this) {
    CalloutAnimation.POP -> "Snappy scale-bounce entrance when card appears"
    CalloutAnimation.TYPEWRITER -> "Reveals text smoothly (word-by-word for Arabic so cursive never breaks)"
    CalloutAnimation.WORD_SPOTLIGHT -> "Glowing pill jumps across each word as you teach"
    CalloutAnimation.PULSE_LOOP -> "Gentle rhythmic zoom pulse to keep viewers focused"
    CalloutAnimation.FLOAT_BOUNCE -> "Soft up-and-down floating hover over the screen"
    CalloutAnimation.KINETIC_DROP -> "Drops down with spring bounce for punchy reveals"
    CalloutAnimation.FOCUS_PART -> "Highlights **starred** words with shimmering gold-to-cyan glow"
}

internal fun CardTheme.icon(): ImageVector = Icons.Rounded.Palette

internal fun CardTheme.swatchColor(): Color = when (this) {
    CardTheme.DARK_GLASS -> Color(0xFF111827)
    CardTheme.LIGHT_CARD -> Color(0xFFF8FAFC)
    CardTheme.ACCENT_PILL -> Color(0xFF2563EB)
    CardTheme.TAJWEED_GOLD -> Color(0xFFD4AF37)
}

internal fun CardPosition.icon(): ImageVector = when (this) {
    CardPosition.TOP -> Icons.Rounded.VerticalAlignTop
    CardPosition.CENTER -> Icons.Rounded.VerticalAlignCenter
    CardPosition.BOTTOM -> Icons.Rounded.VerticalAlignBottom
}

internal fun CameraLayoutMode.icon(): ImageVector = when (this) {
    CameraLayoutMode.BUBBLE -> Icons.Rounded.Circle
    CameraLayoutMode.HALF_TOP -> Icons.Rounded.VerticalAlignTop
    CameraLayoutMode.HALF_BOTTOM -> Icons.Rounded.VerticalAlignBottom
    CameraLayoutMode.CORNER_LARGE -> Icons.Rounded.PictureInPictureAlt
}

internal fun CameraLayoutMode.explain(): String = when (this) {
    CameraLayoutMode.BUBBLE -> "Small movable circle/box floating anywhere over your screen"
    CameraLayoutMode.HALF_TOP -> "Split-screen reaction camera pinned to top half (drag divider)"
    CameraLayoutMode.HALF_BOTTOM -> "Split-screen reaction camera pinned to bottom half (drag divider)"
    CameraLayoutMode.CORNER_LARGE -> "Large 1/3 corner reaction box — draggable anywhere"
}

internal fun CameraShape.icon(): ImageVector = when (this) {
    CameraShape.CIRCLE -> Icons.Rounded.Circle
    CameraShape.BOX -> Icons.Rounded.CropSquare
    CameraShape.PORTRAIT_CAPSULE -> Icons.Rounded.StayCurrentPortrait
    CameraShape.BORDERLESS_CUTOUT -> Icons.Rounded.PersonOutline
}

internal fun CameraRingStyle.icon(): ImageVector = when (this) {
    CameraRingStyle.NONE -> Icons.Rounded.DoNotDisturb
    CameraRingStyle.SOLID -> Icons.Rounded.RadioButtonUnchecked
    CameraRingStyle.GRADIENT_GLOW -> Icons.Rounded.AutoAwesome
    CameraRingStyle.VOICE_REACTIVE -> Icons.Rounded.Mic
}

internal fun BackgroundMode.icon(): ImageVector = when (this) {
    BackgroundMode.ORIGINAL -> Icons.Rounded.Videocam
    BackgroundMode.CUTOUT -> Icons.Rounded.PersonOutline
    BackgroundMode.SOLID_COLOR -> Icons.Rounded.Layers
    BackgroundMode.BLUR -> Icons.Rounded.BlurOn
}

internal fun BackgroundMode.explain(): String = when (this) {
    BackgroundMode.ORIGINAL -> "Direct Camera Lens (Recommended — coolest & lowest battery, zero CPU AI)"
    BackgroundMode.CUTOUT -> "AI removes background (transparent behind you, uses more battery)"
    BackgroundMode.SOLID_COLOR -> "AI replaces background with solid studio color (uses more battery)"
    BackgroundMode.BLUR -> "AI blurs background behind you (highest CPU/GPU heat)"
}

internal fun AudioMode.icon(): ImageVector = when (this) {
    AudioMode.MIC_INTERNAL_SFX -> Icons.Rounded.Mic
    AudioMode.MIC_SFX -> Icons.Rounded.GraphicEq
    AudioMode.MIC_ONLY -> Icons.Rounded.Mic
    AudioMode.INTERNAL_ONLY -> Icons.AutoMirrored.Rounded.VolumeUp
    AudioMode.MUTE -> Icons.Rounded.MicOff
}
