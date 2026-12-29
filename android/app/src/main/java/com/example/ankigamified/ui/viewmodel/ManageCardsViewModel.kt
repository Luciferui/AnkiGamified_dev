package com.example.ankigamified.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.ankigamified.data.AppRepository
import com.example.ankigamified.data.CardContentSchema
import com.example.ankigamified.data.local.CardEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class DeckCardPreview(
    val id: String,
    val cardType: String,
    val frontPreview: String,
    val backPreview: String,
    val frontSearchText: String,
    val backSearchText: String,
    val mediaCount: Int = 0,
    val tags: List<String> = emptyList(),
)

data class ManageCardsUiState(
    val deckId: String? = null,
    val cards: List<DeckCardPreview> = emptyList(),
    val searchQuery: String = "",
    val selectedIds: Set<String> = emptySet(),
    val loading: Boolean = false,
    val deleting: Boolean = false,
    val error: String? = null,
) {
    val filteredCards: List<DeckCardPreview>
        get() = filterDeckCards(cards, searchQuery)
}

sealed interface ManageCardsUiEvent {
    data class Load(val deckId: String) : ManageCardsUiEvent
    data class SearchChanged(val query: String) : ManageCardsUiEvent
    data class ToggleSelection(val cardId: String) : ManageCardsUiEvent
    data object ClearSelection : ManageCardsUiEvent
    data object DeleteSelected : ManageCardsUiEvent
}

/** Searches front text first, then falls back to back text for remaining cards. */
internal fun filterDeckCards(
    cards: List<DeckCardPreview>,
    query: String,
): List<DeckCardPreview> {
    val trimmed = query.trim()
    if (trimmed.isEmpty()) return cards
    val frontMatches = mutableListOf<DeckCardPreview>()
    val backMatches = mutableListOf<DeckCardPreview>()
    for (card in cards) {
        when {
            card.frontSearchText.contains(trimmed, ignoreCase = true) -> frontMatches += card
            card.backSearchText.contains(trimmed, ignoreCase = true) -> backMatches += card
        }
    }
    return frontMatches + backMatches
}

class ManageCardsViewModel(private val repository: AppRepository) : ViewModel() {
    private val mutableState = MutableStateFlow(ManageCardsUiState())
    val uiState: StateFlow<ManageCardsUiState> = mutableState.asStateFlow()

    fun onEvent(event: ManageCardsUiEvent) {
        when (event) {
            is ManageCardsUiEvent.Load -> load(event.deckId)
            is ManageCardsUiEvent.SearchChanged -> mutableState.update { it.copy(searchQuery = event.query) }
            is ManageCardsUiEvent.ToggleSelection -> mutableState.update { state ->
                if (state.deleting) return@update state
                val next = if (event.cardId in state.selectedIds) state.selectedIds - event.cardId else state.selectedIds + event.cardId
                state.copy(selectedIds = next)
            }
            ManageCardsUiEvent.ClearSelection -> mutableState.update { it.copy(selectedIds = emptySet()) }
            ManageCardsUiEvent.DeleteSelected -> deleteSelected()
        }
    }

    private fun load(deckId: String) {
        val sameDeck = uiState.value.deckId == deckId
        mutableState.update { state ->
            state.copy(
                deckId = deckId,
                searchQuery = if (sameDeck) state.searchQuery else "",
                selectedIds = if (sameDeck) state.selectedIds else emptySet(),
                loading = true,
                error = null,
            )
        }
        viewModelScope.launch {
            runCatching {
                repository.activeCards(deckId).map(::toPreview)
            }.onSuccess { previews ->
                val validIds = previews.map { it.id }.toSet()
                mutableState.update { state ->
                    if (state.deckId != deckId) state
                    else state.copy(
                        cards = previews,
                        selectedIds = state.selectedIds.intersect(validIds),
                        loading = false,
                        error = null,
                    )
                }
            }.onFailure { failure ->
                mutableState.update { state ->
                    if (state.deckId != deckId) state
                    else state.copy(loading = false, error = failure.message ?: "Chargement des cartes impossible")
                }
            }
        }
    }

    private fun deleteSelected() {
        val state = uiState.value
        val deckId = state.deckId ?: return
        val ids = state.selectedIds.toList()
        if (ids.isEmpty() || state.deleting) return
        mutableState.update { it.copy(deleting = true, error = null) }
        viewModelScope.launch {
            runCatching {
                val userId = repository.session()?.userId ?: error("Connectez-vous pour supprimer des cartes")
                repository.deleteCards(deckId, ids, userId)
                repository.activeCards(deckId).map(::toPreview)
            }.onSuccess { remaining ->
                mutableState.update { current ->
                    if (current.deckId != deckId) current
                    else current.copy(
                        cards = remaining,
                        selectedIds = emptySet(),
                        deleting = false,
                        error = null,
                    )
                }
            }.onFailure { failure ->
                mutableState.update { current ->
                    current.copy(deleting = false, error = failure.message ?: "Suppression impossible")
                }
            }
        }
    }

    internal fun toPreview(entity: CardEntity): DeckCardPreview {
        val frontObj = parseJsonObject(entity.frontJson)
        val backObj = parseJsonObject(entity.backJson)
        val frontSide = extractSide(frontObj)
        val backSide = extractSide(backObj)
        val multipleSummary = if (entity.cardType == "multiple") {
            CardContentSchema.multipleAnswers(frontObj, backObj)
                .joinToString("\n") { (label, answer) -> "$label : $answer" }
        } else {
            ""
        }
        val rawBack = backSide.text.ifBlank { multipleSummary }
        val frontDisplay = frontSide.text.ifBlank {
            if (frontSide.media.isNotEmpty()) "[Média]" else "—"
        }
        val backDisplay = rawBack.ifBlank {
            when {
                backSide.media.isNotEmpty() -> "[Média]"
                entity.cardType in setOf("audio", "drawing") -> "Réponse libre"
                else -> "—"
            }
        }
        val frontSearch = buildString {
            append(frontSide.text)
            if (entity.cardType == "cloze") {
                val unwrapped = CLOZE_REGEX.replace(frontSide.text) { it.groupValues[1] }
                if (unwrapped != frontSide.text) {
                    append('\n')
                    append(unwrapped)
                }
            }
        }
        val tags = runCatching { Json.decodeFromString<List<String>>(entity.tagsJson) }.getOrDefault(emptyList())
        return DeckCardPreview(
            id = entity.id,
            cardType = entity.cardType,
            frontPreview = frontDisplay,
            backPreview = backDisplay,
            frontSearchText = frontSearch,
            backSearchText = rawBack,
            mediaCount = (frontSide.media + backSide.media).distinct().size,
            tags = tags,
        )
    }

    private fun parseJsonObject(raw: String): JsonElement =
        runCatching { Json.parseToJsonElement(raw) }.getOrElse { JsonObject(emptyMap()) }

    private fun extractSide(element: JsonElement): SideContent {
        val obj = element as? JsonObject ?: return SideContent("", emptyList())
        val text = obj["text"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val html = obj["html"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val media = obj["media"]?.jsonArray?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
        val cleanText = text.ifBlank { stripHtml(html) }
        return SideContent(cleanText, media)
    }

    private fun stripHtml(html: String): String = html
        .replace(STYLE_OR_SCRIPT_REGEX, "")
        .replace(ANKI_MEDIA_REGEX, "")
        .replace(BR_TAG_REGEX, "\n")
        .replace(BLOCK_CLOSE_REGEX, "\n")
        .replace(ANY_TAG_REGEX, "")
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace(Regex("[ \\t]+\\n"), "\n")
        .replace(Regex("\\n{3,}"), "\n\n")
        .trim()

    private data class SideContent(val text: String, val media: List<String>)

    class Factory(private val repository: AppRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = ManageCardsViewModel(repository) as T
    }

    private companion object {
        val CLOZE_REGEX = Regex("\\{\\{c\\d+::(.*?)(?:::(.*?))?\\}\\}", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val STYLE_OR_SCRIPT_REGEX = Regex("<(style|script)\\b[^>]*>.*?</\\1>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val ANKI_MEDIA_REGEX = Regex("<anki-media\\b[^>]*>(?:</anki-media>)?", RegexOption.IGNORE_CASE)
        val BR_TAG_REGEX = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE)
        val BLOCK_CLOSE_REGEX = Regex("</(?:p|div|li|tr|h[1-6]|blockquote)>", RegexOption.IGNORE_CASE)
        val ANY_TAG_REGEX = Regex("<[^>]+>")
    }
}
