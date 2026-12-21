package com.presentercast.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Gavel
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.presentercast.R
import com.presentercast.security.AccessTier
import com.presentercast.security.IntegrityStatus
import com.presentercast.security.LegalPolicyContent
import com.presentercast.security.LicenseVerificationResult
import com.presentercast.security.ProEntitlements
import com.presentercast.security.ProLicenseManager
import com.presentercast.settings.AppSettings
import kotlinx.coroutines.launch

enum class LaunchGateStage {
    SPLASH,
    TERMS_CONSENT,
    APP_LOCK,
    READY
}

/**
 * Pure JVM launch gate state resolver enforcing Splash -> Terms & Policy -> Optional App Lock -> Ready.
 *
 * Guarantees zero lockout when the device lacks enrolled biometric/PIN credentials or when Pro is not active.
 */
object LaunchGateResolver {

    fun resolve(
        splashDone: Boolean,
        settings: AppSettings,
        isUnlockedThisSession: Boolean,
        deviceSupportsLock: Boolean
    ): LaunchGateStage {
        if (!splashDone) return LaunchGateStage.SPLASH
        if (settings.termsAcceptedVersion < LegalPolicyContent.CURRENT_POLICY_VERSION) {
            return LaunchGateStage.TERMS_CONSENT
        }
        val entitlements = ProLicenseManager.resolveEntitlements(settings)
        val shouldLock = settings.appLockEnabled &&
            entitlements.canUseAppLock &&
            deviceSupportsLock &&
            !isUnlockedThisSession
        return if (shouldLock) LaunchGateStage.APP_LOCK else LaunchGateStage.READY
    }
}

private val BrandNavyDeep = Color(0xFF060E21)
private val BrandNavyMid = Color(0xFF0E2356)
private val BrandElectricBlue = Color(0xFF1D4ED8)
private val BrandCyanGlow = Color(0xFF38BDF8)
private val ProGold = Color(0xFFD4AF37)
private val ProGoldText = Color(0xFFFEF3C7)
private val ProGoldDark = Color(0xFF2B2108)

@Composable
fun SmartCastLaunchSplash(
    modifier: Modifier = Modifier
) {
    val scaleAnim = remember { Animatable(0.86f) }
    val alphaAnim = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        scaleAnim.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 520, easing = FastOutSlowInEasing)
        )
    }
    LaunchedEffect(Unit) {
        alphaAnim.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing)
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                brush = Brush.verticalGradient(
                    colors = listOf(BrandNavyDeep, BrandNavyMid, BrandElectricBlue)
                )
            )
            .systemBarsPadding()
            .padding(horizontal = 24.dp, vertical = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .scale(scaleAnim.value)
                .alpha(alphaAnim.value),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Surface(
                modifier = Modifier.size(112.dp),
                shape = RoundedCornerShape(28.dp),
                color = Color(0xFF0A1D4D),
                border = BorderStroke(1.5.dp, BrandCyanGlow.copy(alpha = 0.7f)),
                shadowElevation = 12.dp
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_smartcast_brand),
                    contentDescription = "SmartCast SC Logo",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "SmartCast",
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color.White,
                    letterSpacing = 0.5.sp
                )
                Text(
                    text = "Teach, Point, React — 100% Offline",
                    style = MaterialTheme.typography.bodyLarge,
                    color = Color(0xFFDBEAFE),
                    textAlign = TextAlign.Center
                )
            }
        }

        Surface(
            modifier = Modifier.align(Alignment.BottomCenter),
            shape = RoundedCornerShape(999.dp),
            color = Color(0x26FFFFFF),
            border = BorderStroke(1.dp, Color(0x44FFFFFF))
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = ProGoldText,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = "v1.1.2",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }
        }
    }
}

@Composable
fun TermsAndPolicyConsentScreen(
    onAccepted: () -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var acceptedChecked by rememberSaveable { mutableStateOf(false) }

    val activeTitle = if (selectedTab == 0) {
        LegalPolicyContent.termsTitle
    } else {
        LegalPolicyContent.privacyTitle
    }
    val activeBody = if (selectedTab == 0) {
        LegalPolicyContent.termsBody
    } else {
        LegalPolicyContent.privacyBody
    }

    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Gavel,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier
                                .padding(10.dp)
                                .size(22.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "Welcome to SmartCast",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Please review and accept our offline Terms & Privacy Policy",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Tab selector: Terms & Conditions | Privacy & Policy of Use
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    LegalTabButton(
                        label = "Terms & Conditions",
                        selected = selectedTab == 0,
                        modifier = Modifier.weight(1f),
                        onClick = { selectedTab = 0 }
                    )
                    LegalTabButton(
                        label = "Privacy & Policy",
                        selected = selectedTab == 1,
                        modifier = Modifier.weight(1f),
                        onClick = { selectedTab = 1 }
                    )
                }
            }

            ElevatedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = activeTitle,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer
                        ) {
                            Text(
                                text = "Policy v${LegalPolicyContent.CURRENT_POLICY_VERSION}",
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                    }
                    HorizontalDivider()
                    Text(
                        text = activeBody,
                        style = MaterialTheme.typography.bodyMedium,
                        lineHeight = 22.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { acceptedChecked = !acceptedChecked },
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                border = BorderStroke(
                    width = 1.dp,
                    color = if (acceptedChecked) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.outlineVariant
                    }
                )
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = acceptedChecked,
                        onCheckedChange = { acceptedChecked = it }
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "I have read and agree to the SmartCast Terms & Policy of Use",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            Button(
                onClick = onAccepted,
                enabled = acceptedChecked,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
            ) {
                Text(
                    text = "Accept & Continue",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun LegalTabButton(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(40.dp),
        shape = RoundedCornerShape(10.dp),
        color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) {
                    MaterialTheme.colorScheme.onPrimary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
        }
    }
}

@Composable
fun AppLockScreen(
    onUnlockClicked: () -> Unit,
    statusMessage: String? = null,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                brush = Brush.verticalGradient(
                    colors = listOf(BrandNavyDeep, BrandNavyMid)
                )
            )
            .systemBarsPadding()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        ElevatedCard(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Surface(
                    modifier = Modifier.size(68.dp),
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Lock,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(34.dp)
                        )
                    }
                }

                Text(
                    text = "SmartCast Locked",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = "Confirm your fingerprint, face, or device PIN to access saved decks and presenter settings.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )

                if (!statusMessage.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f)
                    ) {
                        Text(
                            text = statusMessage,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            textAlign = TextAlign.Center
                        )
                    }
                }

                Button(
                    onClick = onUnlockClicked,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Fingerprint,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Unlock SmartCast",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
fun ProActivationDialog(
    currentKey: String,
    entitlements: ProEntitlements,
    onActivate: suspend (String) -> LicenseVerificationResult,
    onBuyViaPaystack: () -> Unit,
    onClearKey: () -> Unit,
    onDismiss: () -> Unit
) {
    val coroutineScope = rememberCoroutineScope()
    var keyDraft by remember(currentKey) { mutableStateOf(currentKey) }
    var isVerifying by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var successMessage by remember { mutableStateOf<String?>(null) }

    val isPaidPro = entitlements.accessTier == AccessTier.PAID_PRO
    val isTrial = entitlements.accessTier == AccessTier.FREE_TRIAL
    val trialText = ProLicenseManager.formatTrialRemaining(entitlements.trialRemainingMs)

    AlertDialog(
        onDismissRequest = { if (!isVerifying) onDismiss() },
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.WorkspacePremium,
                    contentDescription = null,
                    tint = if (isPaidPro) Color(0xFF10B981) else ProGold
                )
                Text(
                    text = when (entitlements.accessTier) {
                        AccessTier.PAID_PRO -> "SmartCast Pro Active"
                        AccessTier.FREE_TRIAL -> "3-Day Free Trial Active"
                        AccessTier.FREE_EXPIRED -> "Upgrade to SmartCast Pro"
                    },
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = when (entitlements.accessTier) {
                        AccessTier.PAID_PRO -> Color(0xFF064E3B).copy(alpha = 0.16f)
                        AccessTier.FREE_TRIAL -> Color(0xFF0284C7).copy(alpha = 0.14f)
                        AccessTier.FREE_EXPIRED -> ProGold.copy(alpha = 0.14f)
                    },
                    border = BorderStroke(
                        1.dp,
                        when (entitlements.accessTier) {
                            AccessTier.PAID_PRO -> Color(0xFF10B981)
                            AccessTier.FREE_TRIAL -> BrandCyanGlow
                            AccessTier.FREE_EXPIRED -> ProGold
                        }
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = when (entitlements.accessTier) {
                                AccessTier.PAID_PRO -> if (entitlements.isCloudLicense) {
                                    "Smart System Pro Key Verified (Cached Offline)"
                                } else {
                                    "Offline Pro Key Verified — Lifetime Access"
                                }
                                AccessTier.FREE_TRIAL -> "Free Trial · $trialText (Lifetime Pro: ${ProLicenseManager.PRO_PRICE_DISPLAY})"
                                AccessTier.FREE_EXPIRED -> "3-Day Trial Ended · Lifetime Pro: ${ProLicenseManager.PRO_PRICE_DISPLAY}"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "• Half-Screen Top/Bot & 1/3 Reaction Camera + live split handle\n" +
                                "• AI Camera Background Cutout, Solid Color & Blur\n" +
                                "• 6 Animated Callout Effects + Focus Part emphasis\n" +
                                "• Tajweed Gold Calligraphy Theme & Biometric/PIN App Lock",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            lineHeight = 18.sp
                        )
                    }
                }

                if (!isPaidPro) {
                    Button(
                        onClick = onBuyViaPaystack,
                        enabled = !isVerifying,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF16A34A),
                            contentColor = Color.White
                        )
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Buy Pro Key (${ProLicenseManager.PRO_PRICE_DISPLAY} · Paystack)",
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                OutlinedTextField(
                    value = keyDraft,
                    onValueChange = {
                        keyDraft = it
                        errorMessage = null
                    },
                    enabled = !isVerifying,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Smart System or Pro License Key") },
                    placeholder = { Text("SC-PRO-3650D-XXXXXX") },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = FontFamily.Monospace
                    ),
                    trailingIcon = {
                        if (keyDraft.isNotEmpty() && !isVerifying) {
                            IconButton(onClick = {
                                keyDraft = ""
                                errorMessage = null
                            }) {
                                Icon(Icons.Rounded.Clear, contentDescription = "Clear input")
                            }
                        }
                    }
                )

                if (isVerifying) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                        Text(
                            text = "Verifying key with Smart System…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                if (!errorMessage.isNullOrBlank()) {
                    Text(
                        text = errorMessage!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Medium
                    )
                }

                if (!successMessage.isNullOrBlank()) {
                    Text(
                        text = successMessage!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF059669),
                        fontWeight = FontWeight.SemiBold
                    )
                }

                if (isPaidPro || currentKey.isNotBlank()) {
                    OutlinedButton(
                        onClick = {
                            onClearKey()
                            keyDraft = ""
                            errorMessage = null
                            successMessage = null
                        },
                        enabled = !isVerifying,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        )
                    ) {
                        Text("Remove / Deactivate License Key")
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (isVerifying) return@Button
                    isVerifying = true
                    errorMessage = null
                    successMessage = null
                    coroutineScope.launch {
                        val result = onActivate(keyDraft)
                        isVerifying = false
                        when (result) {
                            is LicenseVerificationResult.Valid -> {
                                keyDraft = result.normalizedKey
                                errorMessage = null
                                successMessage = if (result.isCloudKey) {
                                    "Smart System Pro key verified & cached offline: ${result.normalizedKey}"
                                } else {
                                    "Offline Pro key verified & unlocked: ${result.normalizedKey}"
                                }
                            }
                            is LicenseVerificationResult.Invalid -> {
                                successMessage = null
                                errorMessage = result.reason
                            }
                        }
                    }
                },
                enabled = keyDraft.isNotBlank() && !isVerifying
            ) {
                Text(if (isPaidPro) "Verify Key" else if (isTrial) "Activate Key" else "Unlock Pro")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isVerifying) {
                Text(if (entitlements.isPro) "Done" else "Cancel")
            }
        }
    )
}

@Composable
fun LegalDocumentDialog(
    title: String,
    body: String,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = title,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodySmall,
                    lineHeight = 20.sp
                )
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Text("Close")
            }
        }
    )
}

@Composable
internal fun ProBadgePill(
    unlocked: Boolean = false,
    accessTier: AccessTier = if (unlocked) AccessTier.PAID_PRO else AccessTier.FREE_EXPIRED,
    trialRemainingMs: Long = 0L,
    modifier: Modifier = Modifier
) {
    val (label, bgColor, borderColor, textColor) = when (accessTier) {
        AccessTier.PAID_PRO -> Quad(
            "PRO ACTIVE",
            Color(0xFF065F46),
            Color(0xFF10B981),
            Color(0xFFD1FAE5)
        )
        AccessTier.FREE_TRIAL -> Quad(
            if (trialRemainingMs > 0L) "TRIAL · ${ProLicenseManager.formatTrialRemaining(trialRemainingMs)}" else "FREE TRIAL",
            Color(0xFF0C4A6E),
            BrandCyanGlow,
            Color(0xFFE0F2FE)
        )
        AccessTier.FREE_EXPIRED -> Quad(
            "PRO",
            ProGoldDark,
            ProGold,
            ProGoldText
        )
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = bgColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.ExtraBold,
            color = textColor,
            letterSpacing = 0.4.sp
        )
    }
}

@Composable
internal fun IntegrityBadgePill(
    status: IntegrityStatus,
    modifier: Modifier = Modifier
) {
    val (label, icon, bg, tint) = when (status) {
        IntegrityStatus.VERIFIED_OFFICIAL -> Quad(
            "APK Verified",
            Icons.Rounded.VerifiedUser,
            Color(0xFF064E3B).copy(alpha = 0.16f),
            Color(0xFF047857)
        )
        IntegrityStatus.DEBUG_BUILD -> Quad(
            "Debug Build",
            Icons.Rounded.Shield,
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
            MaterialTheme.colorScheme.onSecondaryContainer
        )
        IntegrityStatus.UNVERIFIED_TAMPERED -> Quad(
            "Unverified APK",
            Icons.Rounded.WarningAmber,
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.onErrorContainer
        )
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = bg,
        border = BorderStroke(0.8.dp, tint.copy(alpha = 0.4f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(13.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = tint
            )
        }
    }
}

private data class Quad<A, B, C, D>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D
)
