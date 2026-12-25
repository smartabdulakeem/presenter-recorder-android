package com.presentercast.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.presentercast.decks.CalloutDeck
import com.presentercast.recording.RecordingState
import com.presentercast.security.AccessTier
import com.presentercast.security.IntegrityStatus
import com.presentercast.security.ProEntitlements
import com.presentercast.security.ProLicenseManager
import com.presentercast.settings.AppSettings
import com.presentercast.settings.ArabicFontStyle
import com.presentercast.settings.AudioMode
import com.presentercast.settings.BackgroundMode
import com.presentercast.settings.CalloutAnimation
import com.presentercast.settings.CameraLayoutMode
import com.presentercast.settings.CameraShape
import com.presentercast.settings.OrientationMode
import com.presentercast.settings.VideoResolution
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun HomeScreen(
    permissions: PermissionStatus,
    isOverlayRunning: Boolean,
    recordingState: RecordingState,
    countdownRemaining: Int,
    settings: AppSettings,
    decks: List<CalloutDeck>,
    lastSavedUri: Uri?,
    entitlements: ProEntitlements,
    integrityStatus: IntegrityStatus,
    onOpenProActivation: () -> Unit,
    onOpenPcCamera: () -> Unit,
    onLaunchOverlay: () -> Unit,
    onStopOverlay: () -> Unit,
    onStopRecording: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onOpenOverlayPermission: () -> Unit,
    onRequestMicrophone: () -> Unit,
    onRequestNotifications: () -> Unit,
    onRequestCamera: () -> Unit,
    onOpenRecording: (Uri) -> Unit,
    onShareRecording: (Uri) -> Unit,
    onNavigateToDecks: () -> Unit,
    onNavigateToSettings: () -> Unit
) {
    val scrollState = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        HomeHeader(
            isOverlayRunning = isOverlayRunning,
            recordingState = recordingState,
            countdownRemaining = countdownRemaining,
            entitlements = entitlements,
            integrityStatus = integrityStatus,
            onOpenProActivation = onOpenProActivation
        )

        if (!permissions.canDrawOverlays) {
            Android13OnboardingCard(
                onOpenAppInfo = onOpenAppInfo,
                onOpenOverlayPermission = onOpenOverlayPermission
            )
        }

        PrimaryOverlayControlCard(
            canDrawOverlays = permissions.canDrawOverlays,
            isOverlayRunning = isOverlayRunning,
            recordingState = recordingState,
            countdownRemaining = countdownRemaining,
            onLaunchOverlay = onLaunchOverlay,
            onStopOverlay = onStopOverlay,
            onStopRecording = onStopRecording
        )

        PcCameraCompanionCard(onOpenPcCamera = onOpenPcCamera)

        SmartCastProStatusCard(
            entitlements = entitlements,
            integrityStatus = integrityStatus,
            onOpenProActivation = onOpenProActivation
        )

        PermissionsCard(
            permissions = permissions,
            onOpenOverlayPermission = onOpenOverlayPermission,
            onRequestMicrophone = onRequestMicrophone,
            onRequestNotifications = onRequestNotifications,
            onRequestCamera = onRequestCamera
        )

        if (lastSavedUri != null) {
            LastSavedRecordingCard(
                uri = lastSavedUri,
                onOpen = { onOpenRecording(lastSavedUri) },
                onShare = { onShareRecording(lastSavedUri) }
            )
        }

        SessionSummaryCard(
            settings = settings,
            entitlements = entitlements,
            decks = decks,
            onNavigateToDecks = onNavigateToDecks,
            onNavigateToSettings = onNavigateToSettings
        )

        Spacer(modifier = Modifier.height(6.dp))
    }
}

@Composable
private fun HomeHeader(
    isOverlayRunning: Boolean,
    recordingState: RecordingState,
    countdownRemaining: Int,
    entitlements: ProEntitlements,
    integrityStatus: IntegrityStatus,
    onOpenProActivation: () -> Unit
) {
    val (statusLabel, containerColor, contentColor) = when {
        recordingState == RecordingState.RECORDING -> Triple(
            "Recording",
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer
        )
        recordingState == RecordingState.PAUSED -> Triple(
            "Paused",
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer
        )
        recordingState == RecordingState.COUNTDOWN -> Triple(
            if (countdownRemaining > 0) "Starting ${countdownRemaining}s" else "Starting",
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer
        )
        isOverlayRunning -> Triple(
            "Pill Active",
            MaterialTheme.colorScheme.tertiaryContainer,
            MaterialTheme.colorScheme.onTertiaryContainer
        )
        else -> Triple(
            "Ready",
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "SmartCast",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Floating arrows, callouts & clean MP4 capture",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = containerColor
            ) {
                Text(
                    text = statusLabel,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = contentColor
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ProBadgePill(
                unlocked = entitlements.isPro,
                accessTier = entitlements.accessTier,
                trialRemainingMs = entitlements.trialRemainingMs,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable(onClick = onOpenProActivation)
            )
            IntegrityBadgePill(status = integrityStatus)
        }
    }
}

@Composable
private fun SmartCastProStatusCard(
    entitlements: ProEntitlements,
    integrityStatus: IntegrityStatus,
    onOpenProActivation: () -> Unit
) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.WorkspacePremium,
                        contentDescription = null,
                        tint = if (entitlements.isPro) {
                            androidx.compose.ui.graphics.Color(0xFF10B981)
                        } else {
                            androidx.compose.ui.graphics.Color(0xFFD4AF37)
                        }
                    )
                    Text(
                        text = when (entitlements.accessTier) {
                            AccessTier.PAID_PRO -> "SmartCast Pro Active"
                            AccessTier.FREE_TRIAL -> "3-Day Free Trial Active"
                            AccessTier.FREE_EXPIRED -> "SmartCast Pro (${ProLicenseManager.PRO_PRICE_DISPLAY})"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
                ProBadgePill(
                    unlocked = entitlements.isPro,
                    accessTier = entitlements.accessTier,
                    trialRemainingMs = entitlements.trialRemainingMs
                )
            }

            Text(
                text = when (entitlements.accessTier) {
                    AccessTier.PAID_PRO -> "Pro license verified. Half-Screen Reaction Camera, AI Background Cutout, 6 Animated Callouts, Tajweed Gold & Biometric App Lock are unlocked."
                    AccessTier.FREE_TRIAL -> "All Pro creator features are unlocked free (${ProLicenseManager.formatTrialRemaining(entitlements.trialRemainingMs)}). Upgrade anytime via Paystack for ${ProLicenseManager.PRO_PRICE_DISPLAY} (Lifetime Smart System Key)."
                    AccessTier.FREE_EXPIRED -> "Your 3-day free trial ended. Upgrade for ${ProLicenseManager.PRO_PRICE_DISPLAY} via Paystack to unlock Reaction Camera, AI Cutout, Animated Callouts, Tajweed Gold & Biometric Lock."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IntegrityBadgePill(status = integrityStatus)
                when (entitlements.accessTier) {
                    AccessTier.PAID_PRO -> OutlinedButton(onClick = onOpenProActivation) {
                        Text("Manage Key")
                    }
                    AccessTier.FREE_TRIAL -> FilledTonalButton(onClick = onOpenProActivation) {
                        Text("Upgrade · ${ProLicenseManager.PRO_PRICE_DISPLAY}")
                    }
                    AccessTier.FREE_EXPIRED -> FilledTonalButton(onClick = onOpenProActivation) {
                        Text("Unlock Pro · ${ProLicenseManager.PRO_PRICE_DISPLAY}")
                    }
                }
            }
        }
    }
}

@Composable
private fun Android13OnboardingCard(
    onOpenAppInfo: () -> Unit,
    onOpenOverlayPermission: () -> Unit
) {
    ElevatedCard(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.LockOpen,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column {
                    Text(
                        text = "Enable Floating Overlay (Android 13+ Direct APK)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Text(
                        text = "Sideloaded APKs require unlocking Restricted Settings once before toggling Display over other apps.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
                    )
                }
            }

            OnboardingStepRow(
                stepNumber = "1",
                instruction = "Tap Open App Info → tap ⋮ (top-right) → Allow restricted settings",
                buttonLabel = "Open App Info",
                onClick = onOpenAppInfo
            )

            OnboardingStepRow(
                stepNumber = "2",
                instruction = "Tap Enable Overlay → toggle SmartCast ON",
                buttonLabel = "Enable Overlay",
                onClick = onOpenOverlayPermission
            )
        }
    }
}

@Composable
private fun OnboardingStepRow(
    stepNumber: String,
    instruction: String,
    buttonLabel: String,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stepNumber,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimary
                )
            }
            Text(
                text = instruction,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            FilledTonalButton(onClick = onClick) {
                Text(text = buttonLabel, maxLines = 1)
            }
        }
    }
}

@Composable
private fun PrimaryOverlayControlCard(
    canDrawOverlays: Boolean,
    isOverlayRunning: Boolean,
    recordingState: RecordingState,
    countdownRemaining: Int,
    onLaunchOverlay: () -> Unit,
    onStopOverlay: () -> Unit,
    onStopRecording: () -> Unit
) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = if (isOverlayRunning) {
                    "Floating Presenter Pill is live"
                } else {
                    "Ready to teach & record over any app"
                },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = if (isOverlayRunning) {
                    "Switch to your PDF, slide deck, or browser. Single-tap the edge pill for Record, Tools, Notes, or Camera; long-press to draw immediately."
                } else {
                    "Launch the edge pill, then open any app. The pill stays ready between takes without forcing you back here."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Button(
                onClick = if (isOverlayRunning) onStopOverlay else onLaunchOverlay,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                colors = if (isOverlayRunning) {
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                } else {
                    ButtonDefaults.buttonColors()
                }
            ) {
                Icon(
                    imageVector = if (isOverlayRunning) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                    contentDescription = null
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (isOverlayRunning) {
                        "Stop Presenter Pill"
                    } else {
                        "Launch Floating Presenter Pill"
                    },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
            }

            if (!canDrawOverlays && !isOverlayRunning) {
                Text(
                    text = "Overlay permission required above before launching the floating pill.",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }

            if (recordingState != RecordingState.IDLE) {
                HorizontalDivider()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    val recText = when (recordingState) {
                        RecordingState.COUNTDOWN ->
                            if (countdownRemaining > 0) "Countdown: ${countdownRemaining}s…" else "Preparing recorder…"
                        RecordingState.RECORDING -> "Recording screen to Movies/SmartCast"
                        RecordingState.PAUSED -> "Recording paused (resume from Edge Pill)"
                        RecordingState.IDLE -> ""
                    }
                    Text(
                        text = recText,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    OutlinedButton(onClick = onStopRecording) {
                        Text(if (recordingState == RecordingState.COUNTDOWN) "Cancel" else "Stop Rec")
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionsCard(
    permissions: PermissionStatus,
    onOpenOverlayPermission: () -> Unit,
    onRequestMicrophone: () -> Unit,
    onRequestNotifications: () -> Unit,
    onRequestCamera: () -> Unit
) {
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Permissions",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PermissionChipTile(
                    modifier = Modifier.weight(1f),
                    icon = Icons.Rounded.Layers,
                    title = "Overlay",
                    granted = permissions.canDrawOverlays,
                    subtitle = if (permissions.canDrawOverlays) "Granted" else "Required",
                    onClick = onOpenOverlayPermission
                )
                PermissionChipTile(
                    modifier = Modifier.weight(1f),
                    icon = Icons.Rounded.Mic,
                    title = "Microphone",
                    granted = permissions.hasRecordAudio,
                    subtitle = if (permissions.hasRecordAudio) "Granted" else "Tap to allow",
                    onClick = onRequestMicrophone
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PermissionChipTile(
                    modifier = Modifier.weight(1f),
                    icon = Icons.Rounded.Notifications,
                    title = "Notifications",
                    granted = permissions.hasNotifications,
                    subtitle = if (permissions.hasNotifications) "Granted" else "Tap to allow",
                    onClick = onRequestNotifications
                )
                PermissionChipTile(
                    modifier = Modifier.weight(1f),
                    icon = Icons.Rounded.Videocam,
                    title = "Camera",
                    granted = permissions.hasCamera,
                    subtitle = if (permissions.hasCamera) "Granted" else "Optional",
                    optional = true,
                    onClick = onRequestCamera
                )
            }
        }
    }
}

@Composable
private fun PermissionChipTile(
    modifier: Modifier = Modifier,
    icon: ImageVector,
    title: String,
    granted: Boolean,
    subtitle: String,
    optional: Boolean = false,
    onClick: () -> Unit
) {
    val bgColor = when {
        granted -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.65f)
        optional -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
        else -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
    }
    val tint = when {
        granted -> MaterialTheme.colorScheme.onTertiaryContainer
        optional -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.onErrorContainer
    }

    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = bgColor,
        border = BorderStroke(
            width = 1.dp,
            color = tint.copy(alpha = 0.25f)
        )
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = if (granted) Icons.Rounded.CheckCircle else if (optional) icon else Icons.Rounded.WarningAmber,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = tint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = tint.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun LastSavedRecordingCard(
    uri: Uri,
    onOpen: () -> Unit,
    onShare: () -> Unit
) {
    val context = LocalContext.current
    var displayName by remember(uri) { mutableStateOf("SmartCast MP4") }

    LaunchedEffect(uri) {
        displayName = queryDisplayName(context, uri) ?: "SmartCast MP4"
    }

    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Last Saved Recording",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = displayName,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "Saved in Movies/SmartCast",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FilledTonalButton(
                    onClick = onOpen,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Open")
                }
                OutlinedButton(
                    onClick = onShare,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Share")
                }
            }
        }
    }
}

@Composable
private fun SessionSummaryCard(
    settings: AppSettings,
    entitlements: ProEntitlements,
    decks: List<CalloutDeck>,
    onNavigateToDecks: () -> Unit,
    onNavigateToSettings: () -> Unit
) {
    val totalCards = remember(decks) { decks.sumOf { it.cards.size } }
    val firstDeckTitle = decks.firstOrNull()?.title
    val effectiveLayout = if (entitlements.canUseReactionCamera) settings.cameraLayoutMode else CameraLayoutMode.BUBBLE
    val effectiveBg = if (entitlements.canUseAiBackgroundRemoval) settings.cameraBackgroundMode else BackgroundMode.ORIGINAL
    val effectiveAnim = if (entitlements.canUseAdvancedTextAnimations) settings.defaultCalloutAnimation else CalloutAnimation.POP
    val effectiveLoop = settings.calloutLoopAnimation && entitlements.canUseAdvancedTextAnimations

    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Session Summary",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Row {
                    TextButton(onClick = onNavigateToDecks) {
                        Icon(Icons.Rounded.Layers, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Decks")
                    }
                    TextButton(onClick = onNavigateToSettings) {
                        Icon(Icons.Rounded.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Settings")
                    }
                }
            }

            SummaryLine(
                label = "Note Decks",
                value = if (firstDeckTitle != null) {
                    "${decks.size} ${if (decks.size == 1) "deck" else "decks"} · $totalCards cards (Latest: $firstDeckTitle)"
                } else {
                    "0 decks · Create or import JSON in Decks"
                }
            )
            SummaryLine(
                label = "Audio Mix",
                value = settings.audioMode.displayLabel()
            )
            SummaryLine(
                label = "Video Output",
                value = "${settings.videoResolution.displayLabel()} · ${settings.videoFps} fps · ${settings.orientationMode.displayLabel()}"
            )
            SummaryLine(
                label = "Camera Style",
                value = "${if (settings.useFrontCamera) "Front" else "Back"} · ${effectiveLayout.displayLabel()} · ${settings.cameraShape.displayLabel()} · ${effectiveBg.displayLabel()}"
            )
            SummaryLine(
                label = "Text & Arabic",
                value = "${settings.arabicFontStyle.displayLabel()} · ${effectiveAnim.displayLabel()}${if (effectiveLoop) " ↻" else ""}"
            )
        }
    }
}

@Composable
private fun SummaryLine(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(104.dp)
        )
        Text(
            text = value,
            style = TextStyle(
                fontSize = MaterialTheme.typography.bodySmall.fontSize,
                fontWeight = FontWeight.Medium,
                textDirection = TextDirection.Content
            ),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private suspend fun queryDisplayName(context: Context, uri: Uri): String? =
    withContext(Dispatchers.IO) {
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else {
                    null
                }
            }
        }.getOrNull()
    }

internal fun AudioMode.displayLabel(): String = when (this) {
    AudioMode.MIC_INTERNAL_SFX -> "Mic + Internal + SFX"
    AudioMode.MIC_SFX -> "Mic + SFX"
    AudioMode.MIC_ONLY -> "Mic Only"
    AudioMode.INTERNAL_ONLY -> "Internal Audio Only"
    AudioMode.MUTE -> "Muted"
}

internal fun VideoResolution.displayLabel(): String = when (this) {
    VideoResolution.P720 -> "720p"
    VideoResolution.P1080 -> "1080p"
}

internal fun OrientationMode.displayLabel(): String = when (this) {
    OrientationMode.LOCK_CURRENT -> "Lock Current"
    OrientationMode.FORCE_PORTRAIT -> "Portrait"
    OrientationMode.FORCE_LANDSCAPE -> "Landscape"
}

internal fun CameraShape.displayLabel(): String = when (this) {
    CameraShape.CIRCLE -> "Circle"
    CameraShape.BOX -> "Box"
    CameraShape.PORTRAIT_CAPSULE -> "Portrait Capsule"
    CameraShape.BORDERLESS_CUTOUT -> "Borderless Cutout"
}

internal fun BackgroundMode.displayLabel(): String = when (this) {
    BackgroundMode.ORIGINAL -> "Original"
    BackgroundMode.CUTOUT -> "Cutout"
    BackgroundMode.SOLID_COLOR -> "Solid Color"
    BackgroundMode.BLUR -> "Blur"
}

internal fun CameraLayoutMode.displayLabel(): String = when (this) {
    CameraLayoutMode.BUBBLE -> "Bubble"
    CameraLayoutMode.HALF_TOP -> "Half Top"
    CameraLayoutMode.HALF_BOTTOM -> "Half Bot"
    CameraLayoutMode.CORNER_LARGE -> "1/3 Box"
}

internal fun ArabicFontStyle.displayLabel(): String = when (this) {
    ArabicFontStyle.AMIRI_QURAN -> "Amiri Quran"
    ArabicFontStyle.AMIRI_BOLD -> "Amiri Bold"
    ArabicFontStyle.SCHEHERAZADE_NEW -> "Scheherazade New"
    ArabicFontStyle.SYSTEM_DEFAULT -> "System Default"
}

internal fun CalloutAnimation.displayLabel(): String = when (this) {
    CalloutAnimation.POP -> "Pop & Hold"
    CalloutAnimation.TYPEWRITER -> "Typewriter"
    CalloutAnimation.WORD_SPOTLIGHT -> "Word Spotlight"
    CalloutAnimation.PULSE_LOOP -> "Pulse Loop"
    CalloutAnimation.FLOAT_BOUNCE -> "Float Bounce"
    CalloutAnimation.KINETIC_DROP -> "Kinetic Drop"
    CalloutAnimation.FOCUS_PART -> "Focus Part"
}

@Composable
private fun PcCameraCompanionCard(onOpenPcCamera: () -> Unit) {
    OutlinedCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
        colors = CardDefaults.outlinedCardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.QrCodeScanner,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Use Phone as PC Camera",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Stream straight to SmartCast Desktop over Hotspot, Wi-Fi, or USB — zero browser popups.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            FilledTonalButton(
                onClick = onOpenPcCamera,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = Icons.Rounded.QrCodeScanner,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text("Scan Desktop QR / Stream to PC", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
