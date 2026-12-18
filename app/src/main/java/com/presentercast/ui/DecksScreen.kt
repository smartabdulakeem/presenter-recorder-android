package com.presentercast.ui

import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.presentercast.decks.CalloutCard
import com.presentercast.decks.CalloutDeck
import com.presentercast.decks.DeckDecodeResult
import com.presentercast.decks.DeckRepository
import com.presentercast.decks.toDeckValue
import com.presentercast.security.ProEntitlements
import com.presentercast.settings.ArabicFontStyle
import com.presentercast.settings.CalloutAnimation
import com.presentercast.settings.CardPosition
import com.presentercast.settings.CardTheme
import com.presentercast.text.ArabicKeypadLayout
import com.presentercast.text.ArabicKeypadPanel
import com.presentercast.text.ArabicTypography
import com.presentercast.text.CalloutTextAnimator
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun DecksScreen(
    deckRepository: DeckRepository,
    defaultCardTheme: CardTheme,
    defaultCardPosition: CardPosition,
    arabicFontStyle: ArabicFontStyle,
    defaultCalloutAnimation: CalloutAnimation,
    defaultLoopAnimation: Boolean,
    entitlements: ProEntitlements,
    onOpenProActivation: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val decks by deckRepository.decks.collectAsState()

    var expandedDeckId by rememberSaveable { mutableStateOf<String?>(null) }
    var showCreateDeckDialog by remember { mutableStateOf(false) }
    var deckToRename by remember { mutableStateOf<CalloutDeck?>(null) }
    var deckToDelete by remember { mutableStateOf<CalloutDeck?>(null) }
    var cardEditorTarget by remember { mutableStateOf<Pair<CalloutDeck, CalloutCard?>?>(null) }
    var pendingExportDeckId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(decks) {
        if (decks.isNotEmpty() && (expandedDeckId == null || decks.none { it.deckId == expandedDeckId })) {
            expandedDeckId = decks.first().deckId
        }
    }

    val importJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        coroutineScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                val raw = runCatching {
                    context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
                        it.readText()
                    }
                }.getOrNull()
                if (raw == null) {
                    DeckDecodeResult.Error("Could not read selected file.")
                } else {
                    deckRepository.importJson(raw)
                }
            }
            when (outcome) {
                is DeckDecodeResult.Ok -> {
                    expandedDeckId = outcome.deck.deckId
                    onShowMessage("Imported \"${outcome.deck.title}\" (${outcome.deck.cards.size} cards).")
                }
                is DeckDecodeResult.Error -> {
                    onShowMessage("Import failed: ${outcome.reason}")
                }
            }
        }
    }

    val exportJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val deckId = pendingExportDeckId
        pendingExportDeckId = null
        if (uri == null || deckId == null) return@rememberLauncherForActivityResult

        coroutineScope.launch {
            val exported = withContext(Dispatchers.IO) {
                val json = deckRepository.exportJson(deckId) ?: return@withContext false
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.bufferedWriter(Charsets.UTF_8)?.use {
                        it.write(json)
                    } ?: return@withContext false
                    true
                }.getOrDefault(false)
            }
            if (exported) {
                onShowMessage("Deck exported as portable v1 JSON.")
            } else {
                onShowMessage("Failed to write exported deck JSON.")
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        DecksTopHeader(
            deckCount = decks.size,
            onCreateDeck = { showCreateDeckDialog = true },
            onImportJson = {
                importJsonLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
            }
        )

        if (decks.isEmpty()) {
            EmptyDecksState(
                onCreateDeck = { showCreateDeckDialog = true },
                onImportJson = {
                    importJsonLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                }
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(decks, key = { it.deckId }) { deck ->
                    val expanded = deck.deckId == expandedDeckId
                    DeckItemCard(
                        deck = deck,
                        expanded = expanded,
                        arabicFontStyle = arabicFontStyle,
                        onToggleExpand = {
                            expandedDeckId = if (expanded) null else deck.deckId
                        },
                        onRename = { deckToRename = deck },
                        onDelete = { deckToDelete = deck },
                        onExport = {
                            pendingExportDeckId = deck.deckId
                            exportJsonLauncher.launch("${DeckMutations.sanitizeExportFilename(deck.title)}.json")
                        },
                        onAddCard = { cardEditorTarget = deck to null },
                        onEditCard = { card -> cardEditorTarget = deck to card },
                        onMoveCardUp = { index ->
                            val updatedCards = DeckMutations.moveCardUp(deck.cards, index)
                            if (updatedCards !== deck.cards) {
                                coroutineScope.launch {
                                    withContext(Dispatchers.IO) {
                                        deckRepository.saveDeck(
                                            deck.copy(
                                                updatedAt = Instant.now().toString(),
                                                cards = updatedCards
                                            )
                                        )
                                    }
                                }
                            }
                        },
                        onMoveCardDown = { index ->
                            val updatedCards = DeckMutations.moveCardDown(deck.cards, index)
                            if (updatedCards !== deck.cards) {
                                coroutineScope.launch {
                                    withContext(Dispatchers.IO) {
                                        deckRepository.saveDeck(
                                            deck.copy(
                                                updatedAt = Instant.now().toString(),
                                                cards = updatedCards
                                            )
                                        )
                                    }
                                }
                            }
                        },
                        onDeleteCard = { card ->
                            val updatedCards = DeckMutations.removeCard(deck.cards, card.id)
                            coroutineScope.launch {
                                withContext(Dispatchers.IO) {
                                    deckRepository.saveDeck(
                                        deck.copy(
                                            updatedAt = Instant.now().toString(),
                                            cards = updatedCards
                                        )
                                    )
                                }
                                onShowMessage("Removed card from \"${deck.title}\".")
                            }
                        }
                    )
                }
            }
        }
    }

    if (showCreateDeckDialog) {
        DeckTitleDialog(
            dialogTitle = "Create Callout Deck",
            confirmLabel = "Create",
            initialTitle = "",
            onDismiss = { showCreateDeckDialog = false },
            onConfirm = { title ->
                val newDeck = CalloutDeck(
                    schemaVersion = CalloutDeck.CURRENT_SCHEMA_VERSION,
                    deckId = "deck-${UUID.randomUUID().toString().take(8)}",
                    title = title.trim(),
                    updatedAt = Instant.now().toString(),
                    cards = emptyList()
                )
                showCreateDeckDialog = false
                coroutineScope.launch {
                    withContext(Dispatchers.IO) {
                        deckRepository.saveDeck(newDeck)
                    }
                    expandedDeckId = newDeck.deckId
                    onShowMessage("Created deck \"${newDeck.title}\".")
                }
            }
        )
    }

    deckToRename?.let { target ->
        DeckTitleDialog(
            dialogTitle = "Rename Deck",
            confirmLabel = "Save",
            initialTitle = target.title,
            onDismiss = { deckToRename = null },
            onConfirm = { newTitle ->
                val trimmed = newTitle.trim()
                deckToRename = null
                coroutineScope.launch {
                    withContext(Dispatchers.IO) {
                        deckRepository.saveDeck(
                            target.copy(
                                title = trimmed,
                                updatedAt = Instant.now().toString()
                            )
                        )
                    }
                    onShowMessage("Renamed deck to \"$trimmed\".")
                }
            }
        )
    }

    deckToDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { deckToDelete = null },
            title = { Text("Delete Deck?") },
            text = {
                Text(
                    text = "Delete \"${target.title}\" and its ${target.cards.size} cards? This cannot be undone.",
                    style = LocalTextStyle.current.copy(textDirection = TextDirection.Content)
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        deckToDelete = null
                        coroutineScope.launch {
                            withContext(Dispatchers.IO) {
                                deckRepository.deleteDeck(target.deckId)
                            }
                            onShowMessage("Deleted \"${target.title}\".")
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { deckToDelete = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    cardEditorTarget?.let { (targetDeck, existingCard) ->
        CardEditorDialog(
            deckTitle = targetDeck.title,
            existingCard = existingCard,
            defaultTheme = defaultCardTheme,
            defaultPosition = defaultCardPosition,
            arabicFontStyle = arabicFontStyle,
            defaultCalloutAnimation = defaultCalloutAnimation,
            defaultLoopAnimation = defaultLoopAnimation,
            entitlements = entitlements,
            onOpenProActivation = onOpenProActivation,
            onDismiss = { cardEditorTarget = null },
            onSave = { savedCard ->
                val updatedCards = DeckMutations.upsertCard(targetDeck.cards, savedCard)
                cardEditorTarget = null
                coroutineScope.launch {
                    withContext(Dispatchers.IO) {
                        deckRepository.saveDeck(
                            targetDeck.copy(
                                updatedAt = Instant.now().toString(),
                                cards = updatedCards
                            )
                        )
                    }
                    onShowMessage(if (existingCard == null) "Card added." else "Card updated.")
                }
            }
        )
    }
}

@Composable
private fun DecksTopHeader(
    deckCount: Int,
    onCreateDeck: () -> Unit,
    onImportJson: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Callout Decks",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "$deckCount ${if (deckCount == 1) "deck" else "decks"} · Portable v1 JSON · Multilingual RTL",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Button(
                onClick = onCreateDeck,
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("New Deck")
            }
            OutlinedButton(
                onClick = onImportJson,
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Import JSON")
            }
        }
    }
}

@Composable
private fun EmptyDecksState(
    onCreateDeck: () -> Unit,
    onImportJson: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = Icons.Rounded.Layers,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(48.dp)
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = "No Callout Decks Yet",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Prepare bilingual or RTL talking points before recording, or import a portable v1 JSON deck.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = onCreateDeck) {
                Text("New Deck")
            }
            OutlinedButton(onClick = onImportJson) {
                Text("Import JSON")
            }
        }
    }
}

@Composable
private fun DeckItemCard(
    deck: CalloutDeck,
    expanded: Boolean,
    arabicFontStyle: ArabicFontStyle,
    onToggleExpand: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onExport: () -> Unit,
    onAddCard: () -> Unit,
    onEditCard: (CalloutCard) -> Unit,
    onMoveCardUp: (Int) -> Unit,
    onMoveCardDown: (Int) -> Unit,
    onDeleteCard: (CalloutCard) -> Unit
) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clickable(onClick = onToggleExpand)
                        .padding(end = 4.dp)
                ) {
                    Text(
                        text = deck.title,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold,
                            textDirection = TextDirection.Content
                        ),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${deck.cards.size} ${if (deck.cards.size == 1) "card" else "cards"} · ${formatIsoTimestamp(deck.updatedAt)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onExport) {
                    Icon(Icons.Rounded.FileDownload, contentDescription = "Export JSON")
                }
                IconButton(onClick = onRename) {
                    Icon(Icons.Rounded.Edit, contentDescription = "Rename Deck")
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        Icons.Rounded.Delete,
                        contentDescription = "Delete Deck",
                        tint = MaterialTheme.colorScheme.error
                    )
                }
                IconButton(onClick = onToggleExpand) {
                    Icon(
                        imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = if (expanded) "Collapse" else "Expand"
                    )
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier.padding(top = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    HorizontalDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Cards (${deck.cards.size})",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FilledTonalButton(onClick = onAddCard) {
                            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Add Card")
                        }
                    }

                    if (deck.cards.isEmpty()) {
                        OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = "No cards in this deck yet. Tap Add Card to write a callout in any language.",
                                modifier = Modifier.padding(14.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        deck.cards.forEachIndexed { index, card ->
                            CardPreviewItem(
                                card = card,
                                arabicFontStyle = arabicFontStyle,
                                canMoveUp = index > 0,
                                canMoveDown = index < deck.cards.lastIndex,
                                onMoveUp = { onMoveCardUp(index) },
                                onMoveDown = { onMoveCardDown(index) },
                                onEdit = { onEditCard(card) },
                                onDelete = { onDeleteCard(card) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CardPreviewItem(
    card: CalloutCard,
    arabicFontStyle: ArabicFontStyle,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CalloutCardVisualPreview(
                card = card,
                arabicFontStyle = arabicFontStyle
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val holdLabel = card.holdSeconds?.let { String.format(Locale.US, "%.1fs", it) } ?: "Default hold"
                val loopLabel = if (card.loopAnimation) " ↻" else ""
                Text(
                    text = "${card.cardPosition.displayLabel()} · ${card.cardTheme.displayLabel()} · ${card.calloutAnimation.displayLabel()}$loopLabel · $holdLabel",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onMoveUp, enabled = canMoveUp, modifier = Modifier.size(34.dp)) {
                        Icon(
                            Icons.Rounded.ArrowUpward,
                            contentDescription = "Move Up",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(onClick = onMoveDown, enabled = canMoveDown, modifier = Modifier.size(34.dp)) {
                        Icon(
                            Icons.Rounded.ArrowDownward,
                            contentDescription = "Move Down",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(onClick = onEdit, modifier = Modifier.size(34.dp)) {
                        Icon(
                            Icons.Rounded.Edit,
                            contentDescription = "Edit Card",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                        Icon(
                            Icons.Rounded.DeleteOutline,
                            contentDescription = "Delete Card",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CalloutCardVisualPreview(
    card: CalloutCard,
    arabicFontStyle: ArabicFontStyle
) {
    val palette = card.cardTheme.previewPalette()
    val parsed = remember(card.text) { CalloutTextAnimator.parseFocusSpans(card.text) }
    val hasArabic = remember(parsed.displayText) {
        parsed.isArabic || ArabicTypography.containsHarakat(parsed.displayText)
    }
    val fontFamily = remember(arabicFontStyle, hasArabic) {
        if (hasArabic) ArabicTypography.resolveComposeFontFamily(arabicFontStyle) else null
    }
    val lineMultiplier = remember(parsed.displayText) {
        ArabicTypography.recommendedLineHeightMultiplier(parsed.displayText)
    }
    val focusColor = remember(card.cardTheme) {
        when (card.cardTheme) {
            CardTheme.TAJWEED_GOLD -> Color(0xFFFDE047)
            CardTheme.LIGHT_CARD -> Color(0xFFD97706)
            else -> Color(0xFFFDE68A)
        }
    }
    val styledText = remember(parsed, focusColor) {
        buildAnnotatedString {
            append(parsed.displayText)
            parsed.focusRanges.forEach { range ->
                if (range.first in parsed.displayText.indices && range.last in parsed.displayText.indices) {
                    addStyle(
                        style = SpanStyle(
                            color = focusColor,
                            fontWeight = FontWeight.ExtraBold
                        ),
                        start = range.first,
                        end = range.last + 1
                    )
                }
            }
        }
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(palette.cornerDp.dp),
        color = palette.bgColor,
        border = BorderStroke(1.dp, palette.strokeColor)
    ) {
        Column(
            modifier = Modifier.padding(
                horizontal = 14.dp,
                vertical = if (hasArabic) 14.dp else 11.dp
            ),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val badgeText = card.badge?.trim().orEmpty()
            if (badgeText.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = palette.badgeBg
                ) {
                    Text(
                        text = badgeText,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            textDirection = TextDirection.Content
                        ),
                        color = palette.badgeText
                    )
                }
            }
            val baseFontSp = if (hasArabic) 18f else 15f
            Text(
                text = styledText,
                modifier = Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = fontFamily,
                    fontSize = baseFontSp.sp,
                    lineHeight = (baseFontSp * lineMultiplier).sp,
                    fontWeight = FontWeight.SemiBold,
                    textDirection = TextDirection.Content
                ),
                color = palette.textColor
            )
        }
    }
}

@Composable
private fun DeckTitleDialog(
    dialogTitle: String,
    confirmLabel: String,
    initialTitle: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var titleText by remember(initialTitle) { mutableStateOf(initialTitle) }
    val valid = titleText.isNotBlank()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(dialogTitle) },
        text = {
            OutlinedTextField(
                value = titleText,
                onValueChange = { titleText = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Deck title (any language)") },
                singleLine = true,
                textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Content)
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(titleText) },
                enabled = valid
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalComposeUiApi::class)
@Composable
private fun CardEditorDialog(
    deckTitle: String,
    existingCard: CalloutCard?,
    defaultTheme: CardTheme,
    defaultPosition: CardPosition,
    arabicFontStyle: ArabicFontStyle,
    defaultCalloutAnimation: CalloutAnimation,
    defaultLoopAnimation: Boolean,
    entitlements: ProEntitlements,
    onOpenProActivation: () -> Unit,
    onDismiss: () -> Unit,
    onSave: (CalloutCard) -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val textFocusRequester = remember { FocusRequester() }

    var textValue by remember(existingCard) {
        val initial = existingCard?.text.orEmpty()
        mutableStateOf(TextFieldValue(text = initial, selection = TextRange(initial.length)))
    }
    var badge by remember(existingCard) { mutableStateOf(existingCard?.badge.orEmpty()) }
    var position by remember(existingCard) {
        mutableStateOf(existingCard?.cardPosition ?: defaultPosition)
    }
    var theme by remember(existingCard) {
        val fallbackTheme = if (defaultTheme == CardTheme.TAJWEED_GOLD && !entitlements.canUseTajweedGoldTheme) {
            CardTheme.DARK_GLASS
        } else {
            defaultTheme
        }
        mutableStateOf(existingCard?.cardTheme ?: fallbackTheme)
    }
    var animation by remember(existingCard) {
        val fallbackAnim = if (entitlements.canUseAdvancedTextAnimations) {
            defaultCalloutAnimation
        } else {
            CalloutAnimation.POP
        }
        mutableStateOf(existingCard?.calloutAnimation ?: fallbackAnim)
    }
    var loopAnimation by remember(existingCard) {
        val fallbackLoop = defaultLoopAnimation && entitlements.canUseAdvancedTextAnimations
        mutableStateOf(existingCard?.loopAnimation ?: fallbackLoop)
    }
    var showArabicKeypad by remember { mutableStateOf(false) }
    var pendingShowSystemIme by remember { mutableStateOf(false) }
    var hasToggledKeypadMode by remember { mutableStateOf(false) }
    var useCustomHold by remember(existingCard) {
        mutableStateOf(existingCard?.holdSeconds != null)
    }
    var customHoldSeconds by remember(existingCard) {
        mutableFloatStateOf(existingCard?.holdSeconds ?: 4.0f)
    }

    LaunchedEffect(showArabicKeypad, pendingShowSystemIme) {
        if (showArabicKeypad) {
            hasToggledKeypadMode = true
            keyboardController?.hide()
            val imm = context.getSystemService(InputMethodManager::class.java)
            imm?.hideSoftInputFromWindow(view.windowToken, 0)
            // Force-clear focus and wait one frame so Compose tears down any live OS IME
            // PlatformTextInputSession before re-focusing under InterceptPlatformTextInput.
            focusManager.clearFocus(force = true)
            withFrameNanos { }
            textFocusRequester.requestFocus()
        } else if (pendingShowSystemIme || hasToggledKeypadMode) {
            pendingShowSystemIme = false
            hasToggledKeypadMode = false
            focusManager.clearFocus(force = true)
            withFrameNanos { }
            textFocusRequester.requestFocus()
            keyboardController?.show()
        }
    }

    val previewCard = CalloutCard(
        id = existingCard?.id ?: "preview",
        text = textValue.text.ifBlank { "Preview text — معاينة النص ✨" },
        position = position.toDeckValue(),
        theme = theme.toDeckValue(),
        holdSeconds = if (useCustomHold) customHoldSeconds else null,
        badge = badge.trim().ifBlank { null },
        animation = animation.toDeckValue(),
        loopAnimation = loopAnimation
    )

    val editorHasArabic = showArabicKeypad ||
        ArabicTypography.containsArabic(textValue.text) ||
        ArabicTypography.containsHarakat(textValue.text)
    val editorFontFamily = remember(arabicFontStyle, editorHasArabic) {
        if (editorHasArabic) ArabicTypography.resolveComposeFontFamily(arabicFontStyle) else null
    }
    val editorLineMultiplier = remember(textValue.text) {
        ArabicTypography.recommendedLineHeightMultiplier(textValue.text)
    }

    fun applyFocusWrap() {
        val res = ArabicKeypadLayout.wrapSelectionWithFocus(
            text = textValue.text,
            selStart = textValue.selection.start,
            selEnd = textValue.selection.end
        )
        textValue = TextFieldValue(
            text = res.text,
            selection = TextRange(res.selectionStart, res.selectionEnd)
        )
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .navigationBarsPadding()
                .imePadding()
                .heightIn(max = 760.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = if (existingCard == null) "Add Card to $deckTitle" else "Edit Card",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Live Card Preview (${arabicFontStyle.displayLabel()})",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    CalloutCardVisualPreview(
                        card = previewCard,
                        arabicFontStyle = arabicFontStyle
                    )

                    InterceptPlatformTextInput(
                        interceptor = { request, nextHandler ->
                            if (showArabicKeypad) {
                                awaitCancellation()
                            } else {
                                nextHandler.startInputMethod(request)
                            }
                        }
                    ) {
                        OutlinedTextField(
                            value = textValue,
                            onValueChange = { textValue = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(textFocusRequester),
                            label = { Text("Callout text (LTR, RTL, Harakat, **focus**)") },
                            minLines = 2,
                            maxLines = 4,
                            textStyle = LocalTextStyle.current.copy(
                                fontFamily = editorFontFamily,
                                fontSize = if (editorHasArabic) 17.sp else 15.sp,
                                lineHeight = ((if (editorHasArabic) 17f else 15f) * editorLineMultiplier).sp,
                                textDirection = TextDirection.Content
                            )
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilterChip(
                            selected = !showArabicKeypad,
                            onClick = {
                                if (showArabicKeypad) {
                                    showArabicKeypad = false
                                    pendingShowSystemIme = true
                                }
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Keyboard,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = { Text("EN ⌨") }
                        )
                        FilterChip(
                            selected = showArabicKeypad,
                            onClick = {
                                if (!showArabicKeypad) {
                                    pendingShowSystemIme = false
                                    showArabicKeypad = true
                                } else {
                                    showArabicKeypad = false
                                    pendingShowSystemIme = true
                                }
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Translate,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = { Text("عربي · Harakat") }
                        )
                        Spacer(modifier = Modifier.weight(1f))
                        FilledTonalButton(
                            onClick = ::applyFocusWrap,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("★ Focus", maxLines = 1)
                        }
                    }

                    AnimatedVisibility(visible = showArabicKeypad) {
                        ArabicKeypadPanel(
                            fontStyle = arabicFontStyle,
                            onInsertText = { insertion ->
                                val res = ArabicKeypadLayout.insertAtCursor(
                                    text = textValue.text,
                                    selStart = textValue.selection.start,
                                    selEnd = textValue.selection.end,
                                    insertion = insertion
                                )
                                textValue = TextFieldValue(
                                    text = res.text,
                                    selection = TextRange(res.selectionStart, res.selectionEnd)
                                )
                            },
                            onBackspace = {
                                val res = ArabicKeypadLayout.backspaceAtCursor(
                                    text = textValue.text,
                                    selStart = textValue.selection.start,
                                    selEnd = textValue.selection.end
                                )
                                textValue = TextFieldValue(
                                    text = res.text,
                                    selection = TextRange(res.selectionStart, res.selectionEnd)
                                )
                            },
                            onToggleFocusWrap = ::applyFocusWrap,
                            onSwitchToEnglishKeyboard = {
                                showArabicKeypad = false
                                pendingShowSystemIme = true
                            }
                        )
                    }

                    OutlinedTextField(
                        value = badge,
                        onValueChange = { badge = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { state ->
                                if (state.isFocused && showArabicKeypad) {
                                    hasToggledKeypadMode = false
                                    showArabicKeypad = false
                                }
                            },
                        label = { Text("Optional badge (e.g. Tip, Tajweed, ملاحظة)") },
                        singleLine = true,
                        textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Content)
                    )

                    Text(
                        text = "Screen Position",
                        style = MaterialTheme.typography.labelLarge
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        CardPosition.entries.forEach { option ->
                            FilterChip(
                                selected = option == position,
                                onClick = { position = option },
                                label = { Text(option.displayLabel()) }
                            )
                        }
                    }

                    Text(
                        text = "Card Theme",
                        style = MaterialTheme.typography.labelLarge
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        CardTheme.entries.forEach { option ->
                            val isProTheme = option == CardTheme.TAJWEED_GOLD
                            val locked = isProTheme && !entitlements.canUseTajweedGoldTheme
                            FilterChip(
                                selected = option == theme,
                                onClick = {
                                    if (locked) {
                                        onOpenProActivation()
                                    } else {
                                        theme = option
                                    }
                                },
                                label = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Text(option.displayLabel())
                                        if (locked) {
                                            ProBadgePill(unlocked = false)
                                        }
                                    }
                                }
                            )
                        }
                    }

                    Text(
                        text = "Callout Animation",
                        style = MaterialTheme.typography.labelLarge
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        CalloutAnimation.entries.forEach { option ->
                            val isProAnim = option != CalloutAnimation.POP
                            val locked = isProAnim && !entitlements.canUseAdvancedTextAnimations
                            FilterChip(
                                selected = option == animation,
                                onClick = {
                                    if (locked) {
                                        onOpenProActivation()
                                    } else {
                                        animation = option
                                    }
                                },
                                label = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Text(option.displayLabel())
                                        if (locked) {
                                            ProBadgePill(unlocked = false)
                                        }
                                    }
                                }
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                if (!entitlements.canUseAdvancedTextAnimations) {
                                    if (loopAnimation) {
                                        loopAnimation = false
                                    } else {
                                        onOpenProActivation()
                                    }
                                } else {
                                    loopAnimation = !loopAnimation
                                }
                            },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "Repeat Loop",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                if (!entitlements.canUseAdvancedTextAnimations) {
                                    ProBadgePill(unlocked = false)
                                }
                            }
                            Text(
                                text = "Keep animated text & spotlights repeating while visible",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = loopAnimation,
                            onCheckedChange = { checked ->
                                if (!entitlements.canUseAdvancedTextAnimations && checked) {
                                    onOpenProActivation()
                                } else {
                                    loopAnimation = checked
                                }
                            }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Custom hold duration",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = if (useCustomHold) {
                                    String.format(Locale.US, "Hold %.1f seconds", customHoldSeconds)
                                } else {
                                    "Uses Settings default"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = useCustomHold,
                            onCheckedChange = { useCustomHold = it }
                        )
                    }

                    if (useCustomHold) {
                        Slider(
                            value = customHoldSeconds,
                            onValueChange = { raw ->
                                customHoldSeconds = ((raw * 2f).roundToInt() / 2f).coerceIn(
                                    CalloutCard.MIN_HOLD_SECONDS,
                                    CalloutCard.MAX_HOLD_SECONDS
                                )
                            },
                            valueRange = CalloutCard.MIN_HOLD_SECONDS..CalloutCard.MAX_HOLD_SECONDS
                        )
                    }
                }

                HorizontalDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("Cancel")
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = {
                            val saved = CalloutCard(
                                id = existingCard?.id ?: "card-${UUID.randomUUID().toString().take(8)}",
                                text = textValue.text.trim(),
                                position = position.toDeckValue(),
                                theme = theme.toDeckValue(),
                                holdSeconds = if (useCustomHold) customHoldSeconds else null,
                                badge = badge.trim().ifBlank { null },
                                animation = animation.toDeckValue(),
                                loopAnimation = loopAnimation
                            )
                            onSave(saved)
                        },
                        enabled = textValue.text.isNotBlank()
                    ) {
                        Text("Save")
                    }
                }
            }
        }
    }
}

private data class CardPreviewPalette(
    val bgColor: Color,
    val strokeColor: Color,
    val textColor: Color,
    val badgeBg: Color,
    val badgeText: Color,
    val cornerDp: Int
)

private fun CardTheme.previewPalette(): CardPreviewPalette = when (this) {
    CardTheme.DARK_GLASS -> CardPreviewPalette(
        bgColor = Color(0xE8111827),
        strokeColor = Color(0x40FFFFFF),
        textColor = Color(0xFFF8FAFC),
        badgeBg = Color(0x3338BDF8),
        badgeText = Color(0xFFBAE6FD),
        cornerDp = 14
    )
    CardTheme.LIGHT_CARD -> CardPreviewPalette(
        bgColor = Color(0xFFFDFEFE),
        strokeColor = Color(0x260F172A),
        textColor = Color(0xFF0F172A),
        badgeBg = Color(0x1A2563EB),
        badgeText = Color(0xFF1D4ED8),
        cornerDp = 14
    )
    CardTheme.ACCENT_PILL -> CardPreviewPalette(
        bgColor = Color(0xF22563EB),
        strokeColor = Color(0x60FFFFFF),
        textColor = Color.White,
        badgeBg = Color(0x33FFFFFF),
        badgeText = Color.White,
        cornerDp = 22
    )
    CardTheme.TAJWEED_GOLD -> CardPreviewPalette(
        bgColor = Color(0xF21B150C),
        strokeColor = Color(0xFFD4AF37),
        textColor = Color(0xFFFFF8E7),
        badgeBg = Color(0x33D4AF37),
        badgeText = Color(0xFFFDE68A),
        cornerDp = 14
    )
}

internal fun CardPosition.displayLabel(): String = when (this) {
    CardPosition.TOP -> "Top"
    CardPosition.CENTER -> "Center"
    CardPosition.BOTTOM -> "Bottom"
}

internal fun CardTheme.displayLabel(): String = when (this) {
    CardTheme.DARK_GLASS -> "Dark Glass"
    CardTheme.LIGHT_CARD -> "Light Card"
    CardTheme.ACCENT_PILL -> "Accent Pill"
    CardTheme.TAJWEED_GOLD -> "Tajweed Gold"
}

private fun formatIsoTimestamp(iso: String): String {
    return runCatching {
        val instant = Instant.parse(iso)
        DateTimeFormatter.ofPattern("MMM d, HH:mm", Locale.getDefault())
            .withZone(ZoneId.systemDefault())
            .format(instant)
    }.getOrElse { iso.take(16) }
}

internal object DeckMutations {
    fun moveCardUp(cards: List<CalloutCard>, index: Int): List<CalloutCard> {
        if (index <= 0 || index >= cards.size) return cards
        val mutable = cards.toMutableList()
        val item = mutable[index]
        mutable[index] = mutable[index - 1]
        mutable[index - 1] = item
        return mutable
    }

    fun moveCardDown(cards: List<CalloutCard>, index: Int): List<CalloutCard> {
        if (index < 0 || index >= cards.lastIndex) return cards
        val mutable = cards.toMutableList()
        val item = mutable[index]
        mutable[index] = mutable[index + 1]
        mutable[index + 1] = item
        return mutable
    }

    fun upsertCard(cards: List<CalloutCard>, card: CalloutCard): List<CalloutCard> {
        val existingIdx = cards.indexOfFirst { it.id == card.id }
        return if (existingIdx >= 0) {
            cards.toMutableList().apply { set(existingIdx, card) }
        } else {
            cards + card
        }
    }

    fun removeCard(cards: List<CalloutCard>, cardId: String): List<CalloutCard> =
        cards.filterNot { it.id == cardId }

    fun sanitizeExportFilename(title: String): String {
        val cleaned = title.trim()
            .replace(Regex("[^A-Za-z0-9._-]+"), "_")
            .trim('_')
        return cleaned.ifEmpty { "presentercast-deck" }
    }
}
