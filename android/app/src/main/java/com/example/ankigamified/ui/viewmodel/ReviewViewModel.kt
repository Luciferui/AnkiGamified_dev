package com.example.ankigamified.ui.viewmodel

import com.example.ankigamified.data.AppRepository
import com.example.ankigamified.data.CardContentSchema
import com.example.ankigamified.data.remote.ReviewDto
import com.example.ankigamified.domain.fsrs.CardReviewState
import com.example.ankigamified.domain.fsrs.FsrsScheduler
import com.example.ankigamified.domain.fsrs.MemoryState
import com.example.ankigamified.domain.fsrs.ReviewRating
import com.example.ankigamified.domain.gamification.GamificationEngine
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.contentOrNull
import kotlin.math.ceil
import kotlin.math.roundToInt

data class ReviewCardUi(
    val id: String,
    val cardType: String = "basic",
    val frontHtml: String,
    val backHtml: String,
    val frontText: String,
    val backText: String,
    val media: List<String>,
    val typeAnswer: String?,
    val multipleFields: List<Pair<String, String>> = emptyList(),
    val multipleAnswers: List<Pair<String, String>> = emptyList(),
    val frontCss: String? = null,
    val backCss: String? = null,
    val globalDifficulty: Double,
    val memory: MemoryState,
    val lastReviewedAt: Long?,
)

data class ReviewUiState(
    val deckId: String? = null,
    val cards: List<ReviewCardUi> = emptyList(),
    val totalCards: Int = 0,
    val availableCards: Int = 0,
    val earlyReviewMode: Boolean = false,
    val index: Int = 0,
    val showingAnswer: Boolean = false,
    val combo: Int = 0,
    val xp: Int = 0,
    val floatingXp: Int? = null,
    val loading: Boolean = false,
    val showFlagDialog: Boolean = false,
    val reporting: Boolean = false,
    val reportSent: Boolean = false,
    val intervalLabels: Map<ReviewRating, String> = emptyMap(),
    val error: String? = null,
) {
    val current: ReviewCardUi? get() = cards.getOrNull(index)
    val progress: Float get() = if (totalCards == 0) 1f else (totalCards - cards.size).toFloat() / totalCards
    val finished: Boolean get() = !loading && error == null && cards.isEmpty()
}

sealed interface ReviewUiEvent {
    data class Load(val deckId: String) : ReviewUiEvent
    data object ReviewEarly : ReviewUiEvent
    data object Flip : ReviewUiEvent
    data class Rate(val rating: ReviewRating) : ReviewUiEvent
    data object OpenFlag : ReviewUiEvent
    data object CloseFlag : ReviewUiEvent
    data class SubmitFlag(val reason: String) : ReviewUiEvent
    data object ClearFloatingXp : ReviewUiEvent
}

class ReviewViewModel(private val repository: AppRepository) : ViewModel() {
    private val scheduler = FsrsScheduler()
    private val gamification = GamificationEngine()
    private val mutableState = MutableStateFlow(ReviewUiState())
    val uiState: StateFlow<ReviewUiState> = mutableState.asStateFlow()
    private var shownAt = System.currentTimeMillis()

    fun onEvent(event: ReviewUiEvent) {
        when (event) {
            is ReviewUiEvent.Load -> load(event.deckId)
            ReviewUiEvent.ReviewEarly -> uiState.value.deckId?.let { load(it, early = true) }
            ReviewUiEvent.Flip -> mutableState.update { it.copy(showingAnswer = !it.showingAnswer) }
            is ReviewUiEvent.Rate -> rate(event.rating)
            ReviewUiEvent.OpenFlag -> mutableState.update { it.copy(showFlagDialog = true) }
            ReviewUiEvent.CloseFlag -> mutableState.update { it.copy(showFlagDialog = false) }
            is ReviewUiEvent.SubmitFlag -> report(event.reason)
            ReviewUiEvent.ClearFloatingXp -> mutableState.update { it.copy(floatingXp = null) }
        }
    }

    private fun load(deckId: String, early: Boolean = false) {
        if (uiState.value.loading && uiState.value.deckId == deckId && uiState.value.earlyReviewMode == early) return
        viewModelScope.launch {
            mutableState.value = ReviewUiState(deckId = deckId, loading = true, earlyReviewMode = early)
            runCatching {
                val userId = repository.session()?.userId ?: error("Connectez-vous pour réviser")
                val available = repository.activeCardCount(deckId)
                val queue = if (early) repository.earlyReviewQueue(userId, deckId) else repository.reviewQueue(userId, deckId)
                val cards = queue.map { row ->
                    val entity = repository.state(userId, row.cardId)
                    val front = parseContent(row.frontJson)
                    val back = parseContent(row.backJson)
                    ReviewCardUi(
                        id = row.cardId, cardType = row.cardType, frontHtml = front.html, backHtml = back.html,
                        frontText = front.text, backText = back.text, media = (front.media + back.media).distinct(),
                        typeAnswer = front.typeAnswer ?: back.typeAnswer,
                        multipleFields = front.fields,
                        multipleAnswers = CardContentSchema.multipleAnswers(front.raw, back.raw),
                        frontCss = front.css,
                        backCss = back.css ?: front.css,
                        globalDifficulty = row.globalDifficulty,
                        memory = MemoryState(
                            state = entity?.state?.let { runCatching { CardReviewState.valueOf(it.uppercase()) }.getOrNull() } ?: CardReviewState.NEW,
                            stability = entity?.stability ?: 0.0,
                            difficulty = if (row.reps == 0) row.globalDifficulty else entity?.difficulty ?: row.globalDifficulty,
                            reps = row.reps, lapses = entity?.lapses ?: 0,
                        ),
                        lastReviewedAt = entity?.lastReviewedAt,
                    )
                }
                cards to available
            }.onSuccess { cards ->
                val (queue, available) = cards
                mutableState.value = ReviewUiState(
                    deckId = deckId,
                    cards = queue,
                    totalCards = queue.size,
                    availableCards = available,
                    earlyReviewMode = early,
                    intervalLabels = queue.firstOrNull()?.let(::intervals) ?: emptyMap(),
                )
                shownAt = System.currentTimeMillis()
                viewModelScope.launch { queue.flatMap { it.media }.distinct().forEach { file -> runCatching { repository.cacheMedia(file) } } }
            }.onFailure { failure -> mutableState.value = ReviewUiState(deckId = deckId, error = failure.message ?: "Chargement impossible") }
        }
    }

    private fun rate(rating: ReviewRating) {
        val state = uiState.value
        val card = state.current ?: return
        if (!state.showingAnswer) return
        viewModelScope.launch {
            mutableState.update { it.copy(loading = true, error = null) }
            val now = System.currentTimeMillis()
            val elapsedDays = card.lastReviewedAt?.let { ((now - it).coerceAtLeast(0) / AppRepository.DAY_MS).toDouble() } ?: 0.0
            runCatching {
                val scheduled = scheduler.review(card.memory, rating, card.globalDifficulty, elapsedDays)
                val earned = gamification.calculateXp(card.globalDifficulty, rating, now - shownAt, state.combo)
                val userId = repository.session()?.userId ?: error("Session absente")
                repository.recordReview(userId, card.id, rating.value, (now - shownAt).coerceAtLeast(0).toInt(), state.combo, earned.earnedXp, scheduled)
                earned
            }.onSuccess { earned ->
                val nextCards = state.cards.filterNotIndexed { index, _ -> index == state.index }
                mutableState.value = state.copy(
                    cards = nextCards, index = state.index.coerceAtMost((nextCards.size - 1).coerceAtLeast(0)),
                    showingAnswer = false, combo = earned.combo.streak, xp = state.xp + earned.earnedXp,
                    floatingXp = earned.earnedXp, loading = false,
                    intervalLabels = nextCards.firstOrNull()?.let(::intervals) ?: emptyMap(),
                )
                shownAt = System.currentTimeMillis()
            }.onFailure { failure -> mutableState.update { it.copy(loading = false, error = failure.message ?: "Révision non enregistrée") } }
        }
    }

    private fun report(reason: String) {
        val card = uiState.value.current ?: return
        viewModelScope.launch {
            mutableState.update { it.copy(reporting = true, error = null) }
            runCatching {
                repository.reportCard(card.id, repository.session()?.userId ?: error("Session absente"), reason)
            }.onSuccess { mutableState.update { it.copy(reporting = false, reportSent = true, showFlagDialog = false) } }
                .onFailure { failure -> mutableState.update { it.copy(reporting = false, error = failure.message ?: "Signalement impossible") } }
        }
    }

    fun intervals(card: ReviewCardUi): Map<ReviewRating, String> {
        val elapsed = card.lastReviewedAt?.let { ((System.currentTimeMillis() - it).coerceAtLeast(0) / AppRepository.DAY_MS).toDouble() } ?: 0.0
        return scheduler.previewIntervals(card.memory, card.globalDifficulty, elapsed).mapValues { formatInterval(it.value) }
    }

    private fun formatInterval(days: Double): String = when {
        days < 1.0 / 24 -> "${ceil(days * 24 * 60).toInt().coerceAtLeast(1)} min"
        days < 1.0 -> "${ceil(days * 24).toInt()} h"
        days < 30 -> "${days.roundToInt().coerceAtLeast(1)} j"
        else -> "${(days / 30).roundToInt().coerceAtLeast(1)} mois"
    }

    private fun parseContent(raw: String): Content {
        val obj = Json.parseToJsonElement(raw).jsonObject
        return Content(
            text = obj["text"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            html = obj["html"]?.jsonPrimitive?.contentOrNull ?: obj["text"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            media = obj["media"]?.jsonArray?.map { it.jsonPrimitive.content } ?: emptyList(),
            typeAnswer = obj["type_answer"]?.jsonPrimitive?.contentOrNull,
            css = obj["css"]?.jsonPrimitive?.contentOrNull,
            fields = ((obj["fields"] as? kotlinx.serialization.json.JsonArray).orEmpty()).mapNotNull { item ->
                val field = item as? kotlinx.serialization.json.JsonObject ?: return@mapNotNull null
                val id = field["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                (id to (field["label"]?.jsonPrimitive?.contentOrNull ?: id))
            },
            raw = obj,
        )
    }

    private data class Content(
        val text: String,
        val html: String,
        val media: List<String>,
        val typeAnswer: String?,
        val css: String?,
        val fields: List<Pair<String, String>>,
        val raw: JsonElement,
    )

    class Factory(private val repository: AppRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST") override fun <T : ViewModel> create(modelClass: Class<T>): T = ReviewViewModel(repository) as T
    }
}

private inline fun <T> List<T>.filterNotIndexed(predicate: (Int, T) -> Boolean): List<T> = filterIndexed { index, value -> !predicate(index, value) }
