package com.example.ankigamified.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.ankigamified.data.AppRepository
import com.example.ankigamified.data.CreatedCardInput
import com.example.ankigamified.data.AnswerField
import com.example.ankigamified.data.CardContentSchema
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CardEditorUiState(
    val deckId: String = "",
    val type: String = "basic",
    val front: String = "",
    val back: String = "",
    val tags: String = "",
    val media: List<Uri> = emptyList(),
    val answerFields: List<AnswerField> = listOf(AnswerField("answer-1", "Réponse 1", ""), AnswerField("answer-2", "Réponse 2", "")),
    val saving: Boolean = false,
    val saved: Boolean = false,
    val error: String? = null,
)

sealed interface CardEditorUiEvent {
    data class Open(val deckId: String) : CardEditorUiEvent
    data class TypeChanged(val value: String) : CardEditorUiEvent
    data class FrontChanged(val value: String) : CardEditorUiEvent
    data class BackChanged(val value: String) : CardEditorUiEvent
    data class TagsChanged(val value: String) : CardEditorUiEvent
    data class MediaAdded(val uri: Uri) : CardEditorUiEvent
    data class MediaRemoved(val uri: Uri) : CardEditorUiEvent
    data class FieldLabelChanged(val id: String, val value: String) : CardEditorUiEvent
    data class FieldAnswerChanged(val id: String, val value: String) : CardEditorUiEvent
    data object AddField : CardEditorUiEvent
    data class RemoveField(val id: String) : CardEditorUiEvent
    data class MoveField(val id: String, val delta: Int) : CardEditorUiEvent
    data object Save : CardEditorUiEvent
}

class CardEditorViewModel(private val repository: AppRepository) : ViewModel() {
    private val mutableState = MutableStateFlow(CardEditorUiState())
    val uiState: StateFlow<CardEditorUiState> = mutableState.asStateFlow()

    fun onEvent(event: CardEditorUiEvent) {
        when (event) {
            is CardEditorUiEvent.Open -> mutableState.value = CardEditorUiState(deckId = event.deckId)
            is CardEditorUiEvent.TypeChanged -> mutableState.update { it.copy(type = event.value, error = null) }
            is CardEditorUiEvent.FrontChanged -> mutableState.update { it.copy(front = event.value, error = null) }
            is CardEditorUiEvent.BackChanged -> mutableState.update { it.copy(back = event.value, error = null) }
            is CardEditorUiEvent.TagsChanged -> mutableState.update { it.copy(tags = event.value, error = null) }
            is CardEditorUiEvent.MediaAdded -> mutableState.update { it.copy(media = it.media + event.uri, error = null) }
            is CardEditorUiEvent.MediaRemoved -> mutableState.update { it.copy(media = it.media - event.uri) }
            is CardEditorUiEvent.FieldLabelChanged -> mutableState.update { state -> state.copy(answerFields = state.answerFields.map { if (it.id == event.id) it.copy(label = event.value) else it }, error = null) }
            is CardEditorUiEvent.FieldAnswerChanged -> mutableState.update { state -> state.copy(answerFields = state.answerFields.map { if (it.id == event.id) it.copy(answer = event.value) else it }, error = null) }
            CardEditorUiEvent.AddField -> mutableState.update { it.copy(answerFields = it.answerFields + AnswerField(java.util.UUID.randomUUID().toString(), "", ""), error = null) }
            is CardEditorUiEvent.RemoveField -> mutableState.update { it.copy(answerFields = it.answerFields.filterNot { field -> field.id == event.id }, error = null) }
            is CardEditorUiEvent.MoveField -> mutableState.update { state ->
                val index = state.answerFields.indexOfFirst { it.id == event.id }
                val target = index + event.delta
                if (index < 0 || target !in state.answerFields.indices) state else state.copy(answerFields = state.answerFields.toMutableList().also { fields ->
                    val item = fields.removeAt(index); fields.add(target, item)
                })
            }
            CardEditorUiEvent.Save -> save()
        }
    }

    private fun save() {
        val state = uiState.value
        val valid = when (state.type) {
            "multiple" -> CardContentSchema.isValidMultiple(state.front, state.answerFields)
            "audio", "drawing" -> state.front.isNotBlank()
            else -> state.front.isNotBlank() && state.back.isNotBlank()
        }
        if (!valid) {
            val message = if (state.type == "multiple") "La consigne et au moins deux champs avec libellé et réponse sont requis." else if (state.type in listOf("audio", "drawing")) "La consigne est requise." else "Le recto et le verso sont requis."
            mutableState.update { it.copy(error = message) }
            return
        }
        viewModelScope.launch {
            mutableState.update { it.copy(saving = true, error = null) }
            runCatching {
                val userId = repository.session()?.userId ?: error("Connectez-vous pour ajouter une carte")
                repository.createCard(
                    CreatedCardInput(
                        deckId = state.deckId, type = state.type, front = state.front, back = state.back,
                        tags = state.tags.split(Regex("[,\\s]+" )).filter(String::isNotBlank).distinct(), mediaUris = state.media,
                        answerFields = state.answerFields,
                    ),
                    userId,
                )
            }.onSuccess { mutableState.update { it.copy(saving = false, saved = true) } }
                .onFailure { failure -> mutableState.update { it.copy(saving = false, error = failure.message ?: "Création impossible") } }
        }
    }

    class Factory(private val repository: AppRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST") override fun <T : ViewModel> create(modelClass: Class<T>): T = CardEditorViewModel(repository) as T
    }
}
