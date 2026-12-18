package com.presentercast.text

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.presentercast.settings.ArabicFontStyle

private val FocusGoldBg = Color(0x33D4AF37)
private val FocusGoldBorder = Color(0xFFD4AF37)

/**
 * Embedded Jetpack Compose Arabic + Harakat + Tajweed keypad for `DecksScreen`.
 */
@Composable
fun ArabicKeypadPanel(
    fontStyle: ArabicFontStyle,
    onInsertText: (String) -> Unit,
    onBackspace: () -> Unit,
    onToggleFocusWrap: () -> Unit,
    onSwitchToEnglishKeyboard: () -> Unit,
    modifier: Modifier = Modifier
) {
    val arabicFontFamily = remember(fontStyle) {
        ArabicTypography.resolveComposeFontFamily(fontStyle)
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Surface(
            modifier = modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                // Top control strip: EN switch | scrollable Tajweed presets | Focus wrapper
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    KeypadActionChip(
                        label = "EN ⌨",
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
                        description = "Switch to English keyboard",
                        onClick = onSwitchToEnglishKeyboard
                    )

                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ArabicKeypadLayout.tajweedPresets.forEach { preset ->
                            KeypadPresetChip(
                                key = preset,
                                fontFamily = arabicFontFamily,
                                onClick = { onInsertText(preset.insertText) }
                            )
                        }
                    }

                    KeypadActionChip(
                        label = "★ Focus",
                        containerColor = FocusGoldBg,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        borderColor = FocusGoldBorder,
                        description = "Wrap or unwrap selection with Focus markers",
                        onClick = onToggleFocusWrap
                    )
                }

                // 12 Harakat & Tajweed marks in 2 rows of 6 for immediate 1-tap access
                ArabicKeypadLayout.harakatStrip.chunked(6).forEach { harakatRow ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        harakatRow.forEach { key ->
                            Surface(
                                onClick = { onInsertText(key.insertText) },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(34.dp)
                                    .semantics {
                                        if (key.description.isNotEmpty()) {
                                            contentDescription = key.description
                                        }
                                    },
                                shape = RoundedCornerShape(8.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f),
                                border = BorderStroke(
                                    0.5.dp,
                                    MaterialTheme.colorScheme.secondary.copy(alpha = 0.25f)
                                )
                            ) {
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = key.label,
                                        fontFamily = arabicFontFamily,
                                        fontSize = 17.sp,
                                        lineHeight = 24.sp,
                                        maxLines = 1,
                                        softWrap = false,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                }
                            }
                        }
                    }
                }

                // 3 Arabic letter rows (all 28 letters + hamza/alef/ligature forms)
                ArabicKeypadLayout.letterRows.forEach { rowKeys ->
                    val isCompactRow = rowKeys.size >= 13
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        rowKeys.forEach { key ->
                            Surface(
                                onClick = { onInsertText(key.insertText) },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(38.dp)
                                    .semantics {
                                        if (key.description.isNotEmpty()) {
                                            contentDescription = key.description
                                        }
                                    },
                                shape = RoundedCornerShape(7.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = key.label,
                                        fontFamily = arabicFontFamily,
                                        fontSize = when {
                                            key.label.length > 1 -> 13.5.sp
                                            isCompactRow -> 15.5.sp
                                            else -> 17.sp
                                        },
                                        lineHeight = 22.sp,
                                        maxLines = 1,
                                        softWrap = false,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    }
                }

                // Bottom row: Newline | Space | Backspace
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Surface(
                        onClick = { onInsertText("\n") },
                        modifier = Modifier
                            .weight(0.18f)
                            .height(36.dp)
                            .semantics { contentDescription = "New line" },
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = "↵",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    Surface(
                        onClick = { onInsertText(" ") },
                        modifier = Modifier
                            .weight(0.60f)
                            .height(36.dp)
                            .semantics { contentDescription = "Space" },
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = "مسافة · Space",
                                fontFamily = arabicFontFamily,
                                fontSize = 13.sp,
                                maxLines = 1,
                                softWrap = false,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Surface(
                        onClick = onBackspace,
                        modifier = Modifier
                            .weight(0.22f)
                            .height(36.dp)
                            .semantics { contentDescription = "Backspace" },
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                        border = BorderStroke(
                            0.5.dp,
                            MaterialTheme.colorScheme.error.copy(alpha = 0.35f)
                        )
                    ) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = "⌫",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun KeypadActionChip(
    label: String,
    containerColor: Color,
    contentColor: Color,
    borderColor: Color,
    description: String,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        modifier = Modifier
            .height(32.dp)
            .semantics { contentDescription = description },
        shape = RoundedCornerShape(8.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 9.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
                color = contentColor
            )
        }
    }
}

@Composable
private fun KeypadPresetChip(
    key: KeypadKey,
    fontFamily: FontFamily,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        modifier = Modifier
            .height(32.dp)
            .semantics {
                if (key.description.isNotEmpty()) {
                    contentDescription = key.description
                }
            },
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(0.8.dp, FocusGoldBorder.copy(alpha = 0.55f))
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = key.label,
                fontFamily = fontFamily,
                fontSize = 15.sp,
                lineHeight = 22.sp,
                maxLines = 1,
                softWrap = false,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
