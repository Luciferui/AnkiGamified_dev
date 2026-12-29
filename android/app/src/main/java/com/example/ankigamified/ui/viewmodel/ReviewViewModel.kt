package com.example.ankigamified.ui.viewmodel

import com.example.ankigamified.data.AnswerField
import com.example.ankigamified.data.AppRepository
import com.example.ankigamified.data.CardContentSchema
import com.example.ankigamified.data.ReviewCommit
import com.example.ankigamified.data.UpdatedCardInput
import com.example.ankigamified.data.local.DueCardRow
import com.example.ankigamified.data.local.UserCardStateEntity
import com.example.ankigamified.domain.gamification.XpResult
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
import kotlin.random.Random

internal fun selectReviewCards(
    queue: List<DueCardRow>,
    newCardsLimit: Int,
    random: Random = Random.Default,
): List<DueCardRow> {
    val distinctQueue = queue.distinctBy { it.cardId }
    val reviewedCards = distinctQueue.filter { it.reps > 0 }
    val newCards = distinctQueue.filter { it.reps == 0 }.shuffled(random).take(newCardsLimit)
    return reviewedCards + newCards
}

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
    val intervalDays: Double = 0.0,
)

data class ReviewCardEditState(
    val cardId: String,
    val cardType: String,
    val front: String,
    val back: String,
    val tags: String = "",
    val answerFields: List<AnswerField> = emptyList(),
    val saving: Boolean = false,
    val error: String? = null,
)

data class ReviewUiState(
    val deckId: String? = null,
    val cards: List<ReviewCardUi> = emptyList(),
    val totalCards: Int = 0,
    val availableCards: Int = 0,
    val dailyNewCardLimit: Int = AppRepository.DEFAULT_DAILY_NEW_CARD_LIMIT,
    val newCardsRemainingToday: Int = 0,
    val newCardsWaiting: Int = 0,
    val earlyReviewMode: Boolean = false,
    val singleCardMode: Boolean = false,
    val index: Int = 0,
    val showingAnswer: Boolean = false,
    val combo: Int = 0,
    val xp: Int = 0,
    val floatingXp: Int? = null,
    val loading: Boolean = false,
    val canUndo: Boolean = false,
    val editState: ReviewCardEditState? = null,
    val intervalLabels: Map<ReviewRating, String> = emptyMap(),
    val error: String? = null,
) {
    val current: ReviewCardUi? get() = cards.getOrNull(index)
    val progress: Float get() = if (totalCards == 0) 1f else (totalCards - cards.size).toFloat() / totalCards
    val finished: Boolean get() = !loading && error == null && cards.isEmpty()
    val dailyLimitReached: Boolean get() = finished && newCardsWaiting > 0 && newCardsRemainingToday == 0
}

sealed interface ReviewUiEvent {
    data class Load(val deckId: String) : ReviewUiEvent
    data class LoadCard(val deckId: String, val cardId: String) : ReviewUiEvent
    data object ReviewEarly : ReviewUiEvent
    data object Flip : ReviewUiEvent
    data class Rate(val rating: ReviewRating) : ReviewUiEvent
    data object Undo : ReviewUiEvent
    data object OpenEdit : ReviewUiEvent
    data object CloseEdit : ReviewUiEvent
    data class EditFrontChanged(val value: String) : ReviewUiEvent
    data class EditBackChanged(val value: String) : ReviewUiEvent
    data class EditTagsChanged(val value: String) : ReviewUiEvent
    data class EditFieldLabelChanged(val id: String, val value: String) : ReviewUiEvent
    data class EditFieldAnswerChanged(val id: String, val value: String) : ReviewUiEvent
    data object EditAddField : ReviewUiEvent
    data class EditRemoveField(val id: String) : ReviewUiEvent
    data class EditMoveField(val id: String, val delta: Int) : ReviewUiEvent
    data object SaveEdit : ReviewUiEvent
    data object ClearFloatingXp : ReviewUiEvent
}

class ReviewViewModel(private val repository: AppRepository) : ViewModel() {
    private val scheduler = FsrsScheduler()
    private val gamification = GamificationEngine()
    private val mutableState = MutableStateFlow(ReviewUiState())
    val uiState: StateFlow<ReviewUiState> = mutableState.asStateFlow()
    private val undoStack = ArrayDeque<ReviewUndoEntry>()
    private var shownAt = System.currentTimeMillis()
    private var answerTimeMs: Long? = null

    fun onEvent(event: ReviewUiEvent) {
        when (event) {
            is ReviewUiEvent.Load -> load(event.deckId)
            is ReviewUiEvent.LoadCard -> loadSingleCard(event.deckId, event.cardId)
            ReviewUiEvent.ReviewEarly -> uiState.value.deckId?.let { load(it, early = true) }
            ReviewUiEvent.Flip -> mutableState.update { state ->
                if (!state.loading && !state.showingAnswer) {
                    answerTimeMs = (System.currentTimeMillis() - shownAt).coerceAtLeast(0)
                    state.copy(showingAnswer = true)
                } else state
            }
            is ReviewUiEvent.Rate -> rate(event.rating)
            ReviewUiEvent.Undo -> undo()
            ReviewUiEvent.OpenEdit -> openEdit()
            ReviewUiEvent.CloseEdit -> mutableState.update { it.copy(editState = null) }
            is ReviewUiEvent.EditFrontChanged -> updateEdit { it.copy(front = event.value, error = null) }
            is ReviewUiEvent.EditBackChanged -> updateEdit { it.copy(back = event.value, error = null) }
            is ReviewUiEvent.EditTagsChanged -> updateEdit { it.copy(tags = event.value, error = null) }
            is ReviewUiEvent.EditFieldLabelChanged -> updateEdit { state ->
                state.copy(answerFields = state.answerFields.map { if (it.id == event.id) it.copy(label = event.value) else it }, error = null)
            }
            is ReviewUiEvent.EditFieldAnswerChanged -> updateEdit { state ->
                state.copy(answerFields = state.answerFields.map { if (it.id == event.id) it.copy(answer = event.value) else it }, error = null)
            }
            ReviewUiEvent.EditAddField -> updateEdit {
                it.copy(answerFields = it.answerFields + AnswerField(java.util.UUID.randomUUID().toString(), "", ""), error = null)
            }
            is ReviewUiEvent.EditRemoveField -> updateEdit {
                it.copy(answerFields = it.answerFields.filterNot { field -> field.id == event.id }, error = null)
            }
            is ReviewUiEvent.EditMoveField -> updateEdit { state ->
                val idx = state.answerFields.indexOfFirst { it.id == event.id }
                val target = idx + event.delta
                if (idx < 0 || target !in state.answerFields.indices) state else state.copy(
                    answerFields = state.answerFields.toMutableList().also { fields ->
                        val item = fields.removeAt(idx); fields.add(target, item)
                    },
                )
            }
            ReviewUiEvent.SaveEdit -> saveEdit()
            ReviewUiEvent.ClearFloatingXp -> mutableState.update { it.copy(floatingXp = null) }
        }
    }

    private fun load(deckId: String, early: Boolean = false) {
        if (uiState.value.loading && uiState.value.deckId == deckId && uiState.value.earlyReviewMode == early) return
        undoStack.clear()
        viewModelScope.launch {
            mutableState.value = ReviewUiState(deckId = deckId, loading = true, earlyReviewMode = early)
            runCatching {
                val userId = repository.session()?.userId ?: error("Connectez-vous pour réviser")
                val available = repository.activeCardCount(deckId)
                val dailyLimit = repository.dailyNewCardLimit(userId, deckId)
                val introducedToday = repository.newCardsIntroducedToday(userId, deckId)
                val newWaiting = repository.remainingNewCards(userId, deckId)
                val newRemainingToday = (dailyLimit - introducedToday).coerceAtLeast(0)
                val queue = if (early) repository.earlyReviewQueue(userId, deckId) else repository.reviewQueue(userId, deckId)
                val cards = selectReviewCards(queue, newRemainingToday).map { row ->
                    val entity = repository.state(userId, row.cardId)
                    buildReviewCard(
                        cardId = row.cardId,
                        cardType = row.cardType,
                        frontJson = row.frontJson,
                        backJson = row.backJson,
                        globalDifficulty = row.globalDifficulty,
                        reps = row.reps,
                        stateEntity = entity,
                    )
                }
                ReviewLoad(cards, available, dailyLimit, newRemainingToday, newWaiting)
            }.onSuccess { cards ->
                mutableState.value = ReviewUiState(
                    deckId = deckId,
                    cards = cards.cards,
                    totalCards = cards.cards.size,
                    availableCards = cards.available,
                    dailyNewCardLimit = cards.dailyNewCardLimit,
                    newCardsRemainingToday = cards.newCardsRemainingToday,
                    newCardsWaiting = cards.newCardsWaiting,
                    earlyReviewMode = early,
                    intervalLabels = cards.cards.firstOrNull()?.let { intervals(it, early) } ?: emptyMap(),
                )
                shownAt = System.currentTimeMillis()
                answerTimeMs = null
                viewModelScope.launch { cards.cards.flatMap { it.media }.distinct().forEach { file -> runCatching { repository.cacheMedia(file) } } }
            }.onFailure { failure -> mutableState.value = ReviewUiState(deckId = deckId, error = failure.message ?: "Chargement impossible") }
        }
    }

    private fun loadSingleCard(deckId: String, cardId: String) {
        undoStack.clear()
        viewModelScope.launch {
            mutableState.value = ReviewUiState(deckId = deckId, loading = true, singleCardMode = true)
            runCatching {
                val userId = repository.session()?.userId ?: error("Connectez-vous pour réviser")
                val cardEntity = repository.getCard(cardId) ?: error("Carte introuvable")
                val stateEntity = repository.state(userId, cardId)
                buildReviewCard(
                    cardId = cardEntity.id,
                    cardType = cardEntity.cardType,
                    frontJson = cardEntity.frontJson,
                    backJson = cardEntity.backJson,
                    globalDifficulty = cardEntity.globalDifficulty,
                    reps = stateEntity?.reps ?: 0,
                    stateEntity = stateEntity,
                )
            }.onSuccess { card ->
                mutableState.value = ReviewUiState(
                    deckId = deckId,
                    cards = listOf(card),
                    totalCards = 1,
                    availableCards = 1,
                    singleCardMode = true,
                    intervalLabels = intervals(card, earlyReviewMode = false),
                )
                shownAt = System.currentTimeMillis()
                answerTimeMs = null
                viewModelScope.launch { card.media.distinct().forEach { file -> runCatching { repository.cacheMedia(file) } } }
            }.onFailure { failure ->
                mutableState.value = ReviewUiState(deckId = deckId, singleCardMode = true, error = failure.message ?: "Chargement impossible")
            }
        }
    }

    private fun buildReviewCard(
        cardId: String,
        cardType: String,
        frontJson: String,
        backJson: String,
        globalDifficulty: Double,
        reps: Int,
        stateEntity: UserCardStateEntity?,
    ): ReviewCardUi {
        val front = parseContent(frontJson)
        val back = parseContent(backJson)
        return ReviewCardUi(
            id = cardId,
            cardType = cardType,
            frontHtml = front.html,
            backHtml = back.html,
            frontText = front.text,
            backText = back.text,
            media = (front.media + back.media).distinct(),
            typeAnswer = front.typeAnswer ?: back.typeAnswer,
            multipleFields = front.fields,
            multipleAnswers = CardContentSchema.multipleAnswers(front.raw, back.raw),
            frontCss = front.css,
            backCss = back.css ?: front.css,
            globalDifficulty = globalDifficulty,
            memory = MemoryState(
                state = stateEntity?.state?.let { runCatching { CardReviewState.valueOf(it.uppercase()) }.getOrNull() } ?: CardReviewState.NEW,
                stability = stateEntity?.stability ?: 0.0,
                difficulty = if (reps == 0) globalDifficulty else stateEntity?.difficulty ?: globalDifficulty,
                reps = reps,
                lapses = stateEntity?.lapses ?: 0,
            ),
            lastReviewedAt = stateEntity?.lastReviewedAt,
            intervalDays = stateEntity?.intervalDays ?: 0.0,
        )
    }

    private fun rate(rating: ReviewRating) {
        val state = uiState.value
        val card = state.current ?: return
        if (state.loading || !state.showingAnswer) return
        // Lock synchronously before launching the database write so rapid taps cannot
        // submit the same card more than once.
        mutableState.update { current ->
            if (current.current?.id == card.id && !current.loading) current.copy(loading = true, error = null) else current
        }
        if (!uiState.value.loading) return
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val responseTimeMs = (answerTimeMs ?: (now - shownAt)).coerceAtLeast(0)
            val elapsedDays = elapsedDays(card, state.earlyReviewMode, now)
            runCatching {
                val scheduled = scheduler.review(card.memory, rating, card.globalDifficulty, elapsedDays)
                val earned = gamification.calculateXp(card.globalDifficulty, rating, responseTimeMs, state.combo)
                val userId = repository.session()?.userId ?: error("Session absente")
                val commit = repository.recordReview(
                    userId,
                    card.id,
                    rating.value,
                    responseTimeMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                    state.combo,
                    earned.earnedXp,
                    scheduled,
                )
                RateOutcome(earned, commit)
            }.onSuccess { (earned, commit) ->
                mutableState.update { current ->
                    if (current.current?.id != card.id) return@update current.copy(loading = false)
                    undoStack.addLast(
                        ReviewUndoEntry(
                            card = card,
                            logId = commit.logId,
                            previousState = commit.previousState,
                            previousCombo = current.combo,
                            previousXp = current.xp,
                            previousNewCardsRemainingToday = current.newCardsRemainingToday,
                            previousNewCardsWaiting = current.newCardsWaiting,
                        ),
                    )
                    val nextCards = current.cards.filterNot { it.id == card.id }
                    val newlyIntroduced = if (card.memory.reps == 0) 1 else 0
                    current.copy(
                        cards = nextCards, index = 0,
                        showingAnswer = false, combo = earned.combo.streak, xp = current.xp + earned.earnedXp,
                        floatingXp = earned.earnedXp, loading = false,
                        newCardsRemainingToday = (current.newCardsRemainingToday - newlyIntroduced).coerceAtLeast(0),
                        newCardsWaiting = (current.newCardsWaiting - newlyIntroduced).coerceAtLeast(0),
                        canUndo = undoStack.isNotEmpty(),
                        intervalLabels = nextCards.firstOrNull()?.let { intervals(it, current.earlyReviewMode) } ?: emptyMap(),
                    )
                }
                shownAt = System.currentTimeMillis()
                answerTimeMs = null
            }.onFailure { failure -> mutableState.update { it.copy(loading = false, error = failure.message ?: "Révision non enregistrée") } }
        }
    }

    private fun undo() {
        val state = uiState.value
        if (state.loading) return
        val entry = undoStack.lastOrNull() ?: return
        mutableState.update { current ->
            if (!current.loading) current.copy(loading = true, error = null) else current
        }
        if (!uiState.value.loading) return
        viewModelScope.launch {
            runCatching {
                val userId = repository.session()?.userId ?: error("Session absente")
                repository.undoReview(userId, entry.card.id, entry.logId, entry.previousState)
            }.onSuccess {
                undoStack.removeLastOrNull()
                mutableState.update { current ->
                    val restoredCards = listOf(entry.card) + current.cards.filterNot { it.id == entry.card.id }
                    current.copy(
                        cards = restoredCards,
                        index = 0,
                        showingAnswer = true,
                        combo = entry.previousCombo,
                        xp = entry.previousXp,
                        floatingXp = null,
                        loading = false,
                        newCardsRemainingToday = entry.previousNewCardsRemainingToday,
                        newCardsWaiting = entry.previousNewCardsWaiting,
                        canUndo = undoStack.isNotEmpty(),
                        editState = null,
                        intervalLabels = intervals(entry.card, current.earlyReviewMode),
                        error = null,
                    )
                }
                shownAt = System.currentTimeMillis()
                answerTimeMs = null
            }.onFailure { failure ->
                mutableState.update { it.copy(loading = false, error = failure.message ?: "Annulation impossible") }
            }
        }
    }

    private inline fun updateEdit(crossinline transform: (ReviewCardEditState) -> ReviewCardEditState) {
        mutableState.update { state ->
            val currentEdit = state.editState ?: return@update state
            if (currentEdit.saving) state else state.copy(editState = transform(currentEdit))
        }
    }

    private fun openEdit() {
        val card = uiState.value.current ?: return
        val answerFields = if (card.cardType == "multiple") {
            val answersByLabel = card.multipleAnswers.toMap()
            card.multipleFields.map { (id, label) ->
                AnswerField(id = id, label = label, answer = answersByLabel[label].orEmpty())
            }
        } else {
            emptyList()
        }
        val initialEdit = ReviewCardEditState(
            cardId = card.id,
            cardType = card.cardType,
            front = editableSideValue(card.frontHtml, card.frontText),
            back = editableSideValue(card.backHtml, card.backText),
            answerFields = answerFields,
        )
        mutableState.update { it.copy(editState = initialEdit) }
        viewModelScope.launch {
            val entity = runCatching { repository.getCard(card.id) }.getOrNull() ?: return@launch
            val tagsList = runCatching { Json.decodeFromString<List<String>>(entity.tagsJson) }.getOrDefault(emptyList())
            mutableState.update { current ->
                val active = current.editState ?: return@update current
                if (active.cardId != card.id || active.tags.isNotBlank()) current
                else current.copy(editState = active.copy(tags = tagsList.joinToString(", ")))
            }
        }
    }

    private fun saveEdit() {
        val edit = uiState.value.editState ?: return
        val valid = when (edit.cardType) {
            "multiple" -> CardContentSchema.isValidMultiple(edit.front, edit.answerFields)
            "audio", "drawing" -> edit.front.isNotBlank()
            else -> edit.front.isNotBlank() && edit.back.isNotBlank()
        }
        if (!valid) {
            val message = when {
                edit.cardType == "multiple" -> "La consigne et au moins deux champs avec libellé et réponse sont requis."
                edit.cardType in listOf("audio", "drawing") -> "La consigne est requise."
                else -> "Le recto et le verso sont requis."
            }
            mutableState.update { it.copy(editState = edit.copy(error = message)) }
            return
        }
        viewModelScope.launch {
            mutableState.update { current ->
                current.copy(editState = current.editState?.copy(saving = true, error = null))
            }
            runCatching {
                val userId = repository.session()?.userId ?: error("Connectez-vous pour modifier une carte")
                val tags = edit.tags.split(Regex("[,\\s]+")).filter(String::isNotBlank).distinct()
                repository.updateCard(
                    UpdatedCardInput(
                        cardId = edit.cardId,
                        front = edit.front,
                        back = edit.back,
                        tags = tags,
                        answerFields = edit.answerFields,
                    ),
                    userId,
                )
            }.onSuccess { updatedEntity ->
                val front = parseContent(updatedEntity.frontJson)
                val back = parseContent(updatedEntity.backJson)
                mutableState.update { current ->
                    val updatedCards = current.cards.map { existing ->
                        if (existing.id != updatedEntity.id) existing
                        else existing.copy(
                            cardType = updatedEntity.cardType,
                            frontHtml = front.html,
                            backHtml = back.html,
                            frontText = front.text,
                            backText = back.text,
                            media = (front.media + back.media).distinct(),
                            typeAnswer = front.typeAnswer ?: back.typeAnswer,
                            multipleFields = front.fields,
                            multipleAnswers = CardContentSchema.multipleAnswers(front.raw, back.raw),
                            frontCss = front.css,
                            backCss = back.css ?: front.css,
                        )
                    }
                    current.copy(cards = updatedCards, editState = null, error = null)
                }
            }.onFailure { failure ->
                mutableState.update { current ->
                    current.copy(editState = current.editState?.copy(saving = false, error = failure.message ?: "Modification impossible"))
                }
            }
        }
    }

    internal fun editableSideValue(html: String, text: String): String {
        val normalizedHtml = html.replace(BR_TAG_REGEX, "\n").trim()
        if (normalizedHtml == text.trim() || !ANY_HTML_TAG_REGEX.containsMatchIn(normalizedHtml)) {
            return text.ifBlank { normalizedHtml }
        }
        return html
    }

    fun intervals(card: ReviewCardUi, earlyReviewMode: Boolean = false): Map<ReviewRating, String> {
        val elapsed = elapsedDays(card, earlyReviewMode, System.currentTimeMillis())
        return scheduler.previewIntervals(card.memory, card.globalDifficulty, elapsed).mapValues { formatInterval(it.value) }
    }

    private fun elapsedDays(card: ReviewCardUi, earlyReviewMode: Boolean, now: Long): Double {
        val actualElapsed = card.lastReviewedAt
            ?.let { (now - it).coerceAtLeast(0).toDouble() / AppRepository.DAY_MS.toDouble() }
            ?: 0.0
        return if (earlyReviewMode) maxOf(actualElapsed, card.intervalDays) else actualElapsed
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

    private data class RateOutcome(
        val earned: XpResult,
        val commit: ReviewCommit,
    )

    private data class ReviewUndoEntry(
        val card: ReviewCardUi,
        val logId: String,
        val previousState: UserCardStateEntity?,
        val previousCombo: Int,
        val previousXp: Int,
        val previousNewCardsRemainingToday: Int,
        val previousNewCardsWaiting: Int,
    )

    private data class ReviewLoad(
        val cards: List<ReviewCardUi>,
        val available: Int,
        val dailyNewCardLimit: Int,
        val newCardsRemainingToday: Int,
        val newCardsWaiting: Int,
    )

    class Factory(private val repository: AppRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST") override fun <T : ViewModel> create(modelClass: Class<T>): T = ReviewViewModel(repository) as T
    }

    private companion object {
        val BR_TAG_REGEX = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE)
        val ANY_HTML_TAG_REGEX = Regex("<[^>]+>")
    }
}

private inline fun <T> List<T>.filterNotIndexed(predicate: (Int, T) -> Boolean): List<T> = filterIndexed { index, value -> !predicate(index, value) }
