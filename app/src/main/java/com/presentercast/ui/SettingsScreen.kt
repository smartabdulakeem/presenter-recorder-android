package com.presentercast.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.SpeakerNotes
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.VideoSettings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.presentercast.settings.AppSettings
import com.presentercast.settings.AudioMode
import com.presentercast.settings.BackgroundMode
import com.presentercast.settings.BitratePreset
import com.presentercast.settings.CameraResolution
import com.presentercast.settings.CameraRingStyle
import com.presentercast.settings.CameraShape
import com.presentercast.settings.CameraSizePreset
import com.presentercast.settings.CardPosition
import com.presentercast.settings.CardTheme
import com.presentercast.settings.EdgeSide
import com.presentercast.settings.OrientationMode
import com.presentercast.settings.SfxStyle
import com.presentercast.settings.TrailFeel
import com.presentercast.settings.VideoResolution
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

@Composable
fun SettingsScreen(
    settings: AppSettings,
    onUpdateSettings: ((AppSettings) -> AppSettings) -> Unit,
    onPreviewSfx: (SfxStyle, Float) -> Unit
) {
    val scrollState = rememberScrollState()
    var expandArrows by rememberSaveable { mutableStateOf(true) }
    var expandPopUp by rememberSaveable { mutableStateOf(true) }
    var expandCamera by rememberSaveable { mutableStateOf(true) }
    var expandRecording by rememberSaveable { mutableStateOf(true) }
    var showResetDialog by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Column {
            Text(
                text = "Settings",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "All options wired live — test any combo on your device",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // Section 1: Arrows & Gestures
        SettingsSectionCard(
            title = "1. Arrows & Gestures",
            subtitle = "Auto-fade, spring trail, Smart Auto-Gesture, pin & snap SFX",
            icon = Icons.Rounded.AutoFixHigh,
            expanded = expandArrows,
            onToggleExpand = { expandArrows = !expandArrows }
        ) {
            SettingSliderRow(
                label = "Auto-fade hold time",
                value = settings.fadeHoldSeconds,
                valueRange = 1.0f..10.0f,
                snapStep = 0.5f,
                formatValue = { String.format(Locale.US, "%.1fs", it) },
                onCommit = { v -> onUpdateSettings { it.copy(fadeHoldSeconds = v) } }
            )

            SettingChoiceGroup(
                label = "Smooth trail feel",
                options = TrailFeel.entries,
                selected = settings.trailFeel,
                labelFor = { it.displayLabel() },
                onSelect = { feel -> onUpdateSettings { it.copy(trailFeel = feel) } }
            )

            SettingSwitchRow(
                title = "Smart Auto-Gesture",
                subtitle = "Snap rough finger loops, lines & strokes into clean shapes",
                checked = settings.smartAutoGestureEnabled,
                onCheckedChange = { enabled ->
                    onUpdateSettings { it.copy(smartAutoGestureEnabled = enabled) }
                }
            )

            SettingSwitchRow(
                title = "Auto-arrow on Smart Circle",
                subtitle = "Attach a pointing arrow toward Smart-recognized circles",
                checked = settings.autoAttachArrowToSmartCircle,
                onCheckedChange = { enabled ->
                    onUpdateSettings { it.copy(autoAttachArrowToSmartCircle = enabled) }
                }
            )

            SettingSwitchRow(
                title = "Pin mode default",
                subtitle = "Keep placed annotations visible until Undo or Clear",
                checked = settings.pinModeEnabled,
                onCheckedChange = { enabled ->
                    onUpdateSettings { it.copy(pinModeEnabled = enabled) }
                }
            )

            SettingColorPresetRow(
                label = "Default stroke color",
                presets = STROKE_COLOR_PRESETS,
                selectedArgb = settings.defaultStrokeColorArgb,
                onSelect = { argb -> onUpdateSettings { it.copy(defaultStrokeColorArgb = argb) } }
            )

            SettingSliderRow(
                label = "Stroke thickness",
                value = settings.defaultStrokeWidthDp,
                valueRange = 1.0f..24.0f,
                snapStep = 1.0f,
                formatValue = { String.format(Locale.US, "%.0f dp", it) },
                onCommit = { v -> onUpdateSettings { it.copy(defaultStrokeWidthDp = v) } }
            )

            SettingSwitchRow(
                title = "Gesture snap SFX",
                subtitle = "Play subtle pop feedback when Smart Gesture snaps a shape",
                checked = settings.gestureSnapSfxEnabled,
                onCheckedChange = { enabled ->
                    onUpdateSettings { it.copy(gestureSnapSfxEnabled = enabled) }
                }
            )
        }

        // Section 2: Pop-Up Writer & Decks
        SettingsSectionCard(
            title = "2. Pop-Up Writer & Decks",
            subtitle = "Auto-pause behavior, card defaults & pop SFX",
            icon = Icons.AutoMirrored.Rounded.SpeakerNotes,
            expanded = expandPopUp,
            onToggleExpand = { expandPopUp = !expandPopUp }
        ) {
            SettingSwitchRow(
                title = "Auto-pause while typing",
                subtitle = "Pause capture when opening Live Writer keyboard (off = Live-Type)",
                checked = settings.autoPauseWhileTyping,
                onCheckedChange = { enabled ->
                    onUpdateSettings { it.copy(autoPauseWhileTyping = enabled) }
                }
            )

            SettingSwitchRow(
                title = "Auto-pause on menu / deck drawer",
                subtitle = "Hide Quick Bar and Saved Notes drawer from the recorded MP4",
                checked = settings.autoPauseOnMenu,
                onCheckedChange = { enabled ->
                    onUpdateSettings { it.copy(autoPauseOnMenu = enabled) }
                }
            )

            SettingSliderRow(
                label = "Default callout hold",
                value = settings.calloutHoldSeconds,
                valueRange = 2.0f..10.0f,
                snapStep = 0.5f,
                formatValue = { String.format(Locale.US, "%.1fs", it) },
                onCommit = { v -> onUpdateSettings { it.copy(calloutHoldSeconds = v) } }
            )

            SettingSwitchRow(
                title = "Manual tap-to-dismiss",
                subtitle = "Keep popped callout cards visible until tapped",
                checked = settings.calloutManualDismiss,
                onCheckedChange = { enabled ->
                    onUpdateSettings { it.copy(calloutManualDismiss = enabled) }
                }
            )

            SettingChoiceGroup(
                label = "Default card theme",
                options = CardTheme.entries,
                selected = settings.defaultCardTheme,
                labelFor = { it.displayLabel() },
                onSelect = { theme -> onUpdateSettings { it.copy(defaultCardTheme = theme) } }
            )

            SettingChoiceGroup(
                label = "Default card position",
                options = CardPosition.entries,
                selected = settings.defaultCardPosition,
                labelFor = { it.displayLabel() },
                onSelect = { pos -> onUpdateSettings { it.copy(defaultCardPosition = pos) } }
            )

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Pop SFX style",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    FilledTonalIconButton(
                        onClick = { onPreviewSfx(settings.popSfxStyle, settings.popSfxVolume) },
                        enabled = settings.popSfxStyle != SfxStyle.OFF,
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Rounded.VolumeUp,
                            contentDescription = "Preview Pop SFX",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                ChoiceChipWrap(
                    options = SfxStyle.entries,
                    selected = settings.popSfxStyle,
                    labelFor = { it.displayLabel() },
                    onSelect = { style -> onUpdateSettings { it.copy(popSfxStyle = style) } }
                )
            }

            SettingSliderRow(
                label = "Pop SFX volume",
                value = settings.popSfxVolume,
                valueRange = 0.0f..1.0f,
                snapStep = 0.05f,
                formatValue = { "${(it * 100f).roundToInt()}%" },
                onCommit = { v -> onUpdateSettings { it.copy(popSfxVolume = v) } }
            )
        }

        // Section 3: Camera & Background
        SettingsSectionCard(
            title = "3. Camera & Background",
            subtitle = "Shape, smart rings, presenter label & lazy MediaPipe cutout",
            icon = Icons.Rounded.Videocam,
            expanded = expandCamera,
            onToggleExpand = { expandCamera = !expandCamera }
        ) {
            SettingChoiceGroup(
                label = "Default camera",
                options = listOf(true, false),
                selected = settings.useFrontCamera,
                labelFor = { front -> if (front) "Front" else "Back" },
                onSelect = { front -> onUpdateSettings { it.copy(useFrontCamera = front) } }
            )

            SettingSwitchRow(
                title = "Mirror camera",
                subtitle = "Flip camera bubble horizontally",
                checked = settings.cameraMirror,
                onCheckedChange = { enabled ->
                    onUpdateSettings { it.copy(cameraMirror = enabled) }
                }
            )

            SettingChoiceGroup(
                label = "Bubble shape",
                options = CameraShape.entries,
                selected = settings.cameraShape,
                labelFor = { it.displayLabel() },
                onSelect = { shape -> onUpdateSettings { it.copy(cameraShape = shape) } }
            )

            SettingChoiceGroup(
                label = "Size preset",
                options = CameraSizePreset.entries,
                selected = settings.cameraSizePreset,
                labelFor = { it.displayLabel() },
                onSelect = { preset -> onUpdateSettings { it.copy(cameraSizePreset = preset) } }
            )

            SettingChoiceGroup(
                label = "Smart Ring style",
                options = CameraRingStyle.entries,
                selected = settings.cameraRingStyle,
                labelFor = { it.displayLabel() },
                onSelect = { style -> onUpdateSettings { it.copy(cameraRingStyle = style) } }
            )

            SettingColorPresetRow(
                label = "Ring accent color",
                presets = RING_COLOR_PRESETS,
                selectedArgb = settings.cameraRingColorArgb,
                onSelect = { argb -> onUpdateSettings { it.copy(cameraRingColorArgb = argb) } }
            )

            SettingSliderRow(
                label = "Ring thickness",
                value = settings.cameraRingWidthDp,
                valueRange = 0.5f..16.0f,
                snapStep = 0.5f,
                formatValue = { String.format(Locale.US, "%.1f dp", it) },
                onCommit = { v -> onUpdateSettings { it.copy(cameraRingWidthDp = v) } }
            )

            SettingSwitchRow(
                title = "Presenter Label badge",
                subtitle = "Show a compact name/topic pill at the camera rim",
                checked = settings.presenterLabelEnabled,
                onCheckedChange = { enabled ->
                    onUpdateSettings { it.copy(presenterLabelEnabled = enabled) }
                }
            )

            PresenterLabelField(
                persistedValue = settings.presenterLabel,
                onCommit = { text -> onUpdateSettings { it.copy(presenterLabel = text) } }
            )

            SettingChoiceGroup(
                label = "Background mode",
                options = BackgroundMode.entries,
                selected = settings.cameraBackgroundMode,
                labelFor = { it.displayLabel() },
                onSelect = { mode -> onUpdateSettings { it.copy(cameraBackgroundMode = mode) } }
            )

            SettingColorPresetRow(
                label = "Solid background color",
                presets = SOLID_BG_COLOR_PRESETS,
                selectedArgb = settings.cameraSolidBgColorArgb,
                onSelect = { argb -> onUpdateSettings { it.copy(cameraSolidBgColorArgb = argb) } }
            )

            SettingChoiceGroup(
                label = "Camera resolution",
                options = CameraResolution.entries,
                selected = settings.cameraResolution,
                labelFor = { it.displayLabel() },
                onSelect = { res -> onUpdateSettings { it.copy(cameraResolution = res) } }
            )

            SettingChoiceGroup(
                label = "Camera FPS cap",
                options = listOf(24, 30),
                selected = settings.cameraFpsCap,
                labelFor = { fps -> "$fps fps" },
                onSelect = { fps -> onUpdateSettings { it.copy(cameraFpsCap = fps) } }
            )
        }

        // Section 4: Recording & Overlay
        SettingsSectionCard(
            title = "4. Recording & Overlay",
            subtitle = "Orientation lock, MP4 quality, 5 audio mix modes & Edge Pill",
            icon = Icons.Rounded.VideoSettings,
            expanded = expandRecording,
            onToggleExpand = { expandRecording = !expandRecording }
        ) {
            SettingChoiceGroup(
                label = "Orientation mode",
                options = OrientationMode.entries,
                selected = settings.orientationMode,
                labelFor = { it.displayLabel() },
                onSelect = { mode -> onUpdateSettings { it.copy(orientationMode = mode) } }
            )

            SettingChoiceGroup(
                label = "Video resolution",
                options = VideoResolution.entries,
                selected = settings.videoResolution,
                labelFor = { it.displayLabel() },
                onSelect = { res -> onUpdateSettings { it.copy(videoResolution = res) } }
            )

            SettingChoiceGroup(
                label = "Video FPS",
                options = listOf(30, 60),
                selected = settings.videoFps,
                labelFor = { fps -> "$fps fps" },
                onSelect = { fps -> onUpdateSettings { it.copy(videoFps = fps) } }
            )

            SettingChoiceGroup(
                label = "Bitrate preset",
                options = BitratePreset.entries,
                selected = settings.bitratePreset,
                labelFor = { it.displayLabel() },
                onSelect = { preset -> onUpdateSettings { it.copy(bitratePreset = preset) } }
            )

            SettingChoiceGroup(
                label = "Audio mode",
                options = AudioMode.entries,
                selected = settings.audioMode,
                labelFor = { it.displayLabel() },
                onSelect = { mode -> onUpdateSettings { it.copy(audioMode = mode) } }
            )

            SettingSwitchRow(
                title = "Include app SFX in recording",
                subtitle = "Mix pop-up & gesture snap SFX directly into the MP4 audio track",
                checked = settings.includeAppSfxInRecording,
                onCheckedChange = { enabled ->
                    onUpdateSettings { it.copy(includeAppSfxInRecording = enabled) }
                }
            )

            SettingSliderRow(
                label = "Edge pill idle opacity",
                value = settings.edgePillOpacity,
                valueRange = 0.2f..1.0f,
                snapStep = 0.05f,
                formatValue = { "${(it * 100f).roundToInt()}%" },
                onCommit = { v -> onUpdateSettings { it.copy(edgePillOpacity = v) } }
            )

            SettingChoiceGroup(
                label = "Edge pill side",
                options = EdgeSide.entries,
                selected = settings.edgePillSide,
                labelFor = { it.displayLabel() },
                onSelect = { side -> onUpdateSettings { it.copy(edgePillSide = side) } }
            )

            SettingChoiceGroup(
                label = "Countdown before recording",
                options = listOf(0, 3, 5),
                selected = settings.countdownSeconds,
                labelFor = { sec -> if (sec == 0) "Off" else "${sec}s" },
                onSelect = { sec -> onUpdateSettings { it.copy(countdownSeconds = sec) } }
            )
        }

        OutlinedButton(
            onClick = { showResetDialog = true },
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Rounded.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text("Reset All Settings to Defaults")
        }

        Spacer(modifier = Modifier.height(8.dp))
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text("Reset Settings?") },
            text = { Text("Restore all 4 settings sections back to PresenterCast defaults?") },
            confirmButton = {
                Button(
                    onClick = {
                        showResetDialog = false
                        onUpdateSettings { AppSettings() }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text("Reset")
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpand),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "Collapse section" else "Expand section"
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier.padding(top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    HorizontalDivider()
                    content()
                }
            }
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

@Composable
private fun SettingSliderRow(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    snapStep: Float,
    formatValue: (Float) -> String,
    onCommit: (Float) -> Unit
) {
    var draft by remember(value) { mutableFloatStateOf(value) }

    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = formatValue(draft),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Slider(
            value = draft.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = { raw ->
                val snapped = (raw / snapStep).roundToInt() * snapStep
                draft = snapped.coerceIn(valueRange.start, valueRange.endInclusive)
            },
            onValueChangeFinished = {
                onCommit(draft)
            },
            valueRange = valueRange
        )
    }
}

@Composable
private fun <T> SettingChoiceGroup(
    label: String,
    options: List<T>,
    selected: T,
    labelFor: (T) -> String,
    onSelect: (T) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium
        )
        ChoiceChipWrap(
            options = options,
            selected = selected,
            labelFor = labelFor,
            onSelect = onSelect
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> ChoiceChipWrap(
    options: List<T>,
    selected: T,
    labelFor: (T) -> String,
    onSelect: (T) -> Unit
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        options.forEach { option ->
            FilterChip(
                selected = option == selected,
                onClick = { onSelect(option) },
                label = { Text(labelFor(option)) }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingColorPresetRow(
    label: String,
    presets: List<ColorPreset>,
    selectedArgb: Int,
    onSelect: (Int) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val selectedName = presets.firstOrNull { it.argb == selectedArgb }?.name
            ?: String.format(Locale.US, "#%06X", selectedArgb and 0x00FFFFFF)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = selectedName,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            presets.forEach { preset ->
                val isSelected = preset.argb == selectedArgb
                val swatchColor = Color(preset.argb)
                val checkTint = if (swatchColor.luminance() > 0.6f) Color(0xFF0F172A) else Color.White

                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(swatchColor)
                        .border(
                            BorderStroke(
                                width = if (isSelected) 3.dp else 1.dp,
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
                                }
                            ),
                            shape = CircleShape
                        )
                        .clickable { onSelect(preset.argb) },
                    contentAlignment = Alignment.Center
                ) {
                    if (isSelected) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = preset.name,
                            tint = checkTint,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Pure state tracker preventing blur/recomposition races from reverting [PresenterLabelField]
 * drafts to stale DataStore values while an asynchronous edit is in flight.
 */
internal class PresenterLabelSyncState(initialPersisted: String) {
    var draft: String = initialPersisted
        private set
    var lastCommittedValue: String = initialPersisted
        private set
    private var lastObservedPersisted: String = initialPersisted
    private val pendingCommits = ArrayDeque<String>()

    fun onDraftChanged(newDraft: String) {
        draft = newDraft
    }

    fun commitIfNeeded(value: String = draft): String? {
        if (value == lastCommittedValue) return null
        lastCommittedValue = value
        if (pendingCommits.size >= 32) {
            pendingCommits.removeFirst()
        }
        pendingCommits.addLast(value)
        return value
    }

    fun onPersistedChanged(persistedValue: String, isFocused: Boolean): Boolean {
        val previousPersisted = lastObservedPersisted
        lastObservedPersisted = persistedValue

        val matchIdx = pendingCommits.indexOf(persistedValue)
        if (matchIdx >= 0) {
            repeat(matchIdx + 1) { pendingCommits.removeFirst() }
            return false
        }
        if (pendingCommits.isNotEmpty()) {
            // Keep protecting the pending draft until our in-flight commit settles, unless
            // a round-trip edit already returned to previousPersisted and a new external value arrived.
            if (lastCommittedValue != previousPersisted || persistedValue == previousPersisted) {
                return false
            }
            pendingCommits.clear()
        }
        if (!isFocused && persistedValue != lastCommittedValue) {
            draft = persistedValue
            lastCommittedValue = persistedValue
            return true
        }
        return false
    }
}

@Composable
private fun PresenterLabelField(
    persistedValue: String,
    onCommit: (String) -> Unit
) {
    val syncState = remember { PresenterLabelSyncState(persistedValue) }
    var draft by remember { mutableStateOf(persistedValue) }
    var isFocused by remember { mutableStateOf(false) }

    val latestIsFocused by rememberUpdatedState(isFocused)
    val latestCommit by rememberUpdatedState(onCommit)

    fun flushCommit(value: String) {
        syncState.commitIfNeeded(value)?.let { committed ->
            latestCommit(committed)
        }
    }

    LaunchedEffect(persistedValue) {
        if (syncState.onPersistedChanged(persistedValue, latestIsFocused)) {
            draft = syncState.draft
        }
    }

    LaunchedEffect(draft) {
        if (draft != syncState.lastCommittedValue) {
            delay(150L)
            flushCommit(draft)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            flushCommit(syncState.draft)
        }
    }

    OutlinedTextField(
        value = draft,
        onValueChange = { next ->
            syncState.onDraftChanged(next)
            draft = next
        },
        modifier = Modifier
            .fillMaxWidth()
            .onFocusChanged { focusState ->
                val wasFocused = isFocused
                isFocused = focusState.isFocused
                if (wasFocused && !focusState.isFocused) {
                    flushCommit(draft)
                }
            },
        label = { Text("Presenter label text (name / topic / RTL)") },
        placeholder = { Text("e.g. Dr. Ali · الدرس ١") },
        singleLine = true,
        textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Content)
    )
}

internal data class ColorPreset(
    val name: String,
    val argb: Int
)

internal val STROKE_COLOR_PRESETS = listOf(
    ColorPreset("Red", 0xFFFF3B30.toInt()),
    ColorPreset("Cyan", 0xFF00D4FF.toInt()),
    ColorPreset("Cobalt", 0xFF2563EB.toInt()),
    ColorPreset("Yellow", 0xFFFACC15.toInt()),
    ColorPreset("Emerald", 0xFF10B981.toInt()),
    ColorPreset("Violet", 0xFFA855F7.toInt()),
    ColorPreset("White", 0xFFFFFFFF.toInt()),
    ColorPreset("Ink", 0xFF0F172A.toInt())
)

internal val RING_COLOR_PRESETS = listOf(
    ColorPreset("Cyan", 0xFF00D4FF.toInt()),
    ColorPreset("Cobalt", 0xFF2563EB.toInt()),
    ColorPreset("Emerald", 0xFF10B981.toInt()),
    ColorPreset("Amber", 0xFFF59E0B.toInt()),
    ColorPreset("Coral", 0xFFFF3B30.toInt()),
    ColorPreset("Violet", 0xFFA855F7.toInt()),
    ColorPreset("White", 0xFFFFFFFF.toInt())
)

internal val SOLID_BG_COLOR_PRESETS = listOf(
    ColorPreset("Midnight", 0xFF1A1A2E.toInt()),
    ColorPreset("Deep Slate", 0xFF0F172A.toInt()),
    ColorPreset("Studio Blue", 0xFF1E3A8A.toInt()),
    ColorPreset("Forest", 0xFF064E3B.toInt()),
    ColorPreset("Chroma Green", 0xFF00B140.toInt()),
    ColorPreset("Charcoal", 0xFF3F3F46.toInt()),
    ColorPreset("Soft White", 0xFFF8FAFC.toInt())
)

internal fun TrailFeel.displayLabel(): String = when (this) {
    TrailFeel.OFF -> "Off"
    TrailFeel.SUBTLE -> "Subtle"
    TrailFeel.SILKY -> "Silky"
}

internal fun SfxStyle.displayLabel(): String = when (this) {
    SfxStyle.CRISP_POP -> "Crisp Pop"
    SfxStyle.SOFT_POP -> "Soft Pop"
    SfxStyle.WHOOSH -> "Whoosh"
    SfxStyle.OFF -> "Off"
}

internal fun CameraSizePreset.displayLabel(): String = when (this) {
    CameraSizePreset.SMALL -> "Small"
    CameraSizePreset.MEDIUM -> "Medium"
    CameraSizePreset.LARGE -> "Large"
}

internal fun CameraRingStyle.displayLabel(): String = when (this) {
    CameraRingStyle.NONE -> "None"
    CameraRingStyle.SOLID -> "Solid"
    CameraRingStyle.GRADIENT_GLOW -> "Gradient Glow"
    CameraRingStyle.VOICE_REACTIVE -> "Voice-Reactive"
}

internal fun CameraResolution.displayLabel(): String = when (this) {
    CameraResolution.P480 -> "480p"
    CameraResolution.P720 -> "720p"
}

internal fun BitratePreset.displayLabel(): String = when (this) {
    BitratePreset.LIGHT -> "Light"
    BitratePreset.BALANCED -> "Balanced"
    BitratePreset.CRISP -> "Crisp"
}

internal fun EdgeSide.displayLabel(): String = when (this) {
    EdgeSide.LEFT -> "Left"
    EdgeSide.RIGHT -> "Right"
}
