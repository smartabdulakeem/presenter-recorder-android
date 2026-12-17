package com.presentercast.decks

import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * File-backed local repository storing one UTF-8 `<safeFileName>.json` file per [CalloutDeck]
 * inside [decksDir] with atomic temp-file writes and path-traversal guards.
 */
class DeckRepository(private val decksDir: File) {

    private val lock = Any()
    private val _decks = MutableStateFlow<List<CalloutDeck>>(loadDecksFromDisk())
    val decks: StateFlow<List<CalloutDeck>> = _decks.asStateFlow()

    fun saveDeck(deck: CalloutDeck) {
        require(isValidDeckId(deck.deckId)) { "Invalid deckId: ${deck.deckId}" }
        require(deck.schemaVersion == CalloutDeck.CURRENT_SCHEMA_VERSION) {
            "Unsupported schemaVersion: ${deck.schemaVersion}"
        }
        require(deck.title.isNotBlank()) { "Deck title must not be blank." }
        require(deck.cards.none { it.text.isBlank() }) { "Deck cards must not have blank text." }

        val normalizedDeck = deck.copy(
            cards = deck.cards.map { card ->
                val clamped = card.clampedHoldSeconds()
                if (clamped == card.holdSeconds) card else card.copy(holdSeconds = clamped)
            }
        )

        synchronized(lock) {
            val targetFile = safeDeckFile(normalizedDeck.deckId)
            writeUtf8Atomically(targetFile, DeckJsonCodec.encode(normalizedDeck))
            val updated = _decks.value
                .filterNot { it.deckId == normalizedDeck.deckId } + normalizedDeck
            _decks.value = sortDecks(updated)
        }
    }

    fun deleteDeck(deckId: String) {
        if (!isValidDeckId(deckId)) return

        synchronized(lock) {
            val targetFile = safeDeckFile(deckId)
            if (targetFile.exists()) {
                targetFile.delete()
            }
            _decks.value = _decks.value.filterNot { it.deckId == deckId }
        }
    }

    fun appendCard(deckId: String, card: CalloutCard) {
        require(isValidDeckId(deckId)) { "Invalid deckId: $deckId" }
        require(card.text.isNotBlank()) { "Card text must not be blank." }

        val normalizedCard = card.clampedHoldSeconds().let { clamped ->
            if (clamped == card.holdSeconds) card else card.copy(holdSeconds = clamped)
        }

        synchronized(lock) {
            val existing = _decks.value.firstOrNull { it.deckId == deckId }
                ?: throw IllegalArgumentException("Deck not found: $deckId")
            val updatedDeck = existing.copy(
                updatedAt = Instant.now().toString(),
                cards = existing.cards + normalizedCard
            )
            val targetFile = safeDeckFile(deckId)
            writeUtf8Atomically(targetFile, DeckJsonCodec.encode(updatedDeck))
            val updated = _decks.value
                .filterNot { it.deckId == deckId } + updatedDeck
            _decks.value = sortDecks(updated)
        }
    }

    fun importJson(json: String): DeckDecodeResult {
        val result = DeckJsonCodec.decode(json)
        if (result !is DeckDecodeResult.Ok) return result
        if (!isValidDeckId(result.deck.deckId)) {
            return DeckDecodeResult.Error("Invalid deckId: path traversal or reserved characters are not allowed.")
        }
        saveDeck(result.deck)
        return result
    }

    fun exportJson(deckId: String): String? {
        if (!isValidDeckId(deckId)) return null
        val deck = synchronized(lock) {
            _decks.value.firstOrNull { it.deckId == deckId }
        } ?: return null
        return DeckJsonCodec.encode(deck)
    }

    private fun loadDecksFromDisk(): List<CalloutDeck> {
        if (!decksDir.exists() || !decksDir.isDirectory) return emptyList()
        val files = decksDir.listFiles { file ->
            file.isFile && file.extension.equals("json", ignoreCase = true)
        } ?: return emptyList()

        val loaded = LinkedHashMap<String, CalloutDeck>()
        for (file in files) {
            val raw = try {
                file.readText(StandardCharsets.UTF_8)
            } catch (_: IOException) {
                continue
            }
            val result = DeckJsonCodec.decode(raw)
            if (result is DeckDecodeResult.Ok && isValidDeckId(result.deck.deckId)) {
                loaded[result.deck.deckId] = result.deck
            }
        }
        return sortDecks(loaded.values.toList())
    }

    private fun sortDecks(list: List<CalloutDeck>): List<CalloutDeck> =
        list.sortedWith(
            compareByDescending<CalloutDeck> { it.updatedAt }
                .thenBy { it.title }
                .thenBy { it.deckId }
        )

    private fun safeDeckFile(deckId: String): File {
        require(isValidDeckId(deckId)) { "Invalid deckId: $deckId" }
        val baseName = if (isDirectSafeAsciiName(deckId)) {
            deckId
        } else {
            val slug = deckId.replace(Regex("[^A-Za-z0-9._-]"), "_")
                .trim('_')
                .ifEmpty { "deck" }
                .take(40)
            "${slug}_${shortSha256(deckId)}"
        }
        val dirPath = decksDir.toPath().toAbsolutePath().normalize()
        val candidate = dirPath.resolve("$baseName.json").normalize()
        require(candidate.parent == dirPath) { "Resolved deck path escapes decks directory." }
        return candidate.toFile()
    }

    private fun writeUtf8Atomically(targetFile: File, content: String) {
        if (!decksDir.exists() && !decksDir.mkdirs()) {
            throw IOException("Unable to create decks directory: $decksDir")
        }
        val tempFile = File.createTempFile("deck-", ".tmp", decksDir)
        try {
            tempFile.writeText(content, StandardCharsets.UTF_8)
            val source = tempFile.toPath()
            val target = targetFile.toPath()
            try {
                Files.move(
                    source,
                    target,
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(source, target, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: IOException) {
                // Windows-safe fallback if target is locked or exists
                if (targetFile.exists() && !targetFile.delete()) {
                    throw IOException("Unable to replace existing deck file: $targetFile")
                }
                Files.move(source, target, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            if (tempFile.exists()) {
                tempFile.delete()
            }
        }
    }

    companion object {
        private val DIRECT_SAFE_REGEX = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,120}$")
        private val WINDOWS_RESERVED_NAMES = setOf(
            "CON", "PRN", "AUX", "NUL",
            "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
            "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9"
        )

        private fun isValidDeckId(deckId: String): Boolean {
            if (deckId.isBlank()) return false
            if (deckId == "." || deckId.contains("..")) return false
            if (deckId.contains('/') || deckId.contains('\\')) return false
            if (deckId.contains('\u0000') || deckId.contains(':')) return false
            return true
        }

        private fun isDirectSafeAsciiName(deckId: String): Boolean {
            if (!DIRECT_SAFE_REGEX.matches(deckId)) return false
            return deckId.substringBefore('.').uppercase() !in WINDOWS_RESERVED_NAMES
        }

        private fun shortSha256(value: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(value.toByteArray(StandardCharsets.UTF_8))
            return digest.take(6).joinToString("") { "%02x".format(it) }
        }
    }
}
