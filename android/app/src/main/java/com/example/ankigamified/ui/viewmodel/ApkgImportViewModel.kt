package com.example.ankigamified.ui.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.ankigamified.data.AppRepository
import com.example.ankigamified.data.ApkgImportProgress
import com.example.ankigamified.data.ApkgImportResult
import com.example.ankigamified.data.ApkgImportStage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class ApkgImportUiState(
    val selectedDeckId: String? = null,
    val createSharedDeck: Boolean = false,
    val newDeckTitle: String = "",
    val selectedFileName: String? = null,
    val progress: ApkgImportProgress? = null,
    val result: ApkgImportResult? = null,
    val running: Boolean = false,
    val error: String? = null,
)

sealed interface ApkgImportUiEvent {
    data class Open(val suggestedDeckId: String?) : ApkgImportUiEvent
    data class SelectDeck(val deckId: String) : ApkgImportUiEvent
    data class CreateSharedDeck(val enabled: Boolean) : ApkgImportUiEvent
    data class NewDeckTitleChanged(val title: String) : ApkgImportUiEvent
    data class SelectFile(val uri: Uri) : ApkgImportUiEvent
    data object ClearResult : ApkgImportUiEvent
}

class ApkgImportViewModel(private val app: Application, private val repository: AppRepository) : AndroidViewModel(app) {
    private val mutableState = MutableStateFlow(ApkgImportUiState())
    val uiState: StateFlow<ApkgImportUiState> = mutableState.asStateFlow()

    fun onEvent(event: ApkgImportUiEvent) {
        when (event) {
            is ApkgImportUiEvent.Open -> mutableState.value = ApkgImportUiState(selectedDeckId = event.suggestedDeckId)
            is ApkgImportUiEvent.SelectDeck -> mutableState.update { it.copy(selectedDeckId = event.deckId, createSharedDeck = false, error = null) }
            is ApkgImportUiEvent.CreateSharedDeck -> mutableState.update { it.copy(createSharedDeck = event.enabled, error = null) }
            is ApkgImportUiEvent.NewDeckTitleChanged -> mutableState.update { it.copy(newDeckTitle = event.title, error = null) }
            ApkgImportUiEvent.ClearResult -> mutableState.update { it.copy(result = null, progress = null, selectedFileName = null) }
            is ApkgImportUiEvent.SelectFile -> import(event.uri)
        }
    }

    private fun import(uri: Uri) {
        val selected = uiState.value
        if (selected.createSharedDeck && selected.newDeckTitle.isBlank()) {
            mutableState.update { it.copy(error = "Donnez un nom au nouveau paquet partagé.") }
            return
        }
        if (!selected.createSharedDeck && selected.selectedDeckId.isNullOrBlank()) {
            mutableState.update { it.copy(error = "Choisissez le paquet de destination.") }
            return
        }
        if (selected.running) return
        viewModelScope.launch {
            mutableState.update { it.copy(running = true, result = null, error = null, progress = ApkgImportProgress(ApkgImportStage.EXTRACTING)) }
            runCatching {
                val userId = repository.session()?.userId ?: error("Connectez-vous pour importer un paquet")
                val deckId = if (selected.createSharedDeck) {
                    repository.createDeck(selected.newDeckTitle.trim(), "Import Anki partagé", userId).deck.id
                } else selected.selectedDeckId!!
                val file = withContext(Dispatchers.IO) {
                    val name = app.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                        if (cursor.moveToFirst()) cursor.getString(0) else null
                    } ?: "import.apkg"
                    require(name.substringAfterLast('/').substringAfterLast('\\').endsWith(".apkg", true)) { "Sélectionnez un fichier .apkg" }
                    val safeName = name.substringAfterLast('/').substringAfterLast('\\')
                    val target = File(app.cacheDir, "${System.currentTimeMillis()}-$safeName")
                    app.contentResolver.openInputStream(uri).use { input -> requireNotNull(input) { "Fichier inaccessible" }.use { source -> target.outputStream().use(source::copyTo) } }
                    target
                }
                mutableState.update { it.copy(selectedFileName = file.name, selectedDeckId = deckId) }
                try { repository.importApkg(file, deckId, userId) { progress -> mutableState.update { it.copy(progress = progress) } } }
                finally { file.delete() }
            }.onSuccess { result -> mutableState.update { it.copy(running = false, result = result, progress = ApkgImportProgress(ApkgImportStage.COMPLETED, result.importedCards, result.importedCards + result.skippedDuplicates)) } }
                .onFailure { failure -> mutableState.update { it.copy(running = false, error = failure.message ?: "Import impossible") } }
        }
    }

    class Factory(private val app: Application, private val repository: AppRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = ApkgImportViewModel(app, repository) as T
    }
}
