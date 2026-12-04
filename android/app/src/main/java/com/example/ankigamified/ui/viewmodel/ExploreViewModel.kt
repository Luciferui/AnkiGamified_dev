package com.example.ankigamified.ui.viewmodel

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.ankigamified.data.ExploreDataSource
import com.example.ankigamified.data.remote.CatalogDeckDto
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ExploreUiState(
    val search: String = "",
    val decks: List<CatalogDeckDto> = emptyList(),
    val loading: Boolean = false,
    val joiningDeckId: String? = null,
    val online: Boolean = false,
    val error: String? = null,
    val notice: String? = null,
    val joinedDeckId: String? = null,
)

sealed interface ExploreUiEvent {
    data class SearchChanged(val value: String) : ExploreUiEvent
    data class Join(val deckId: String) : ExploreUiEvent
    data object Retry : ExploreUiEvent
    data object JoinedHandled : ExploreUiEvent
}

object CatalogDeckOrdering {
    fun sort(decks: List<CatalogDeckDto>) = decks.sortedWith(
        compareByDescending<CatalogDeckDto> { it.memberCount }
            .thenByDescending { it.cardCount }
            .thenByDescending { it.createdAt },
    )
}

object ExploreCatalogFilter {
    fun apply(decks: List<CatalogDeckDto>, search: String) = decks.filter {
        search.isBlank() || it.title.contains(search.trim(), ignoreCase = true)
    }
}

class ExploreViewModel(
    private val app: Application,
    private val source: ExploreDataSource,
) : AndroidViewModel(app) {
    private val mutableState = MutableStateFlow(ExploreUiState(online = online()))
    val uiState: StateFlow<ExploreUiState> = mutableState.asStateFlow()
    private var searchJob: Job? = null

    init { load() }

    fun onEvent(event: ExploreUiEvent) {
        when (event) {
            is ExploreUiEvent.SearchChanged -> {
                mutableState.update { it.copy(search = event.value, error = null) }
                searchJob?.cancel()
                searchJob = viewModelScope.launch {
                    delay(250)
                    load(event.value)
                }
            }
            is ExploreUiEvent.Join -> join(event.deckId)
            ExploreUiEvent.Retry -> load(uiState.value.search)
            ExploreUiEvent.JoinedHandled -> mutableState.update { it.copy(joinedDeckId = null) }
        }
    }

    private fun load(search: String = uiState.value.search) {
        viewModelScope.launch {
            mutableState.update { it.copy(loading = true, error = null, online = online()) }
            runCatching { source.loadDecksCatalog(search.trim().ifBlank { null }) }
                .onSuccess { decks -> mutableState.update { it.copy(decks = CatalogDeckOrdering.sort(ExploreCatalogFilter.apply(decks, search)), loading = false, online = online()) } }
                .onFailure { failure ->
                    mutableState.update {
                        it.copy(loading = false, online = online(), error = failure.message ?: "Catalogue indisponible")
                    }
                }
        }
    }

    private fun join(deckId: String) {
        val userId = source.currentUserId()
            ?: return mutableState.update { it.copy(error = "Connectez-vous pour rejoindre un paquet") }
        viewModelScope.launch {
            mutableState.update { it.copy(joiningDeckId = deckId, error = null, notice = null) }
            runCatching { source.joinDeckFromCatalog(deckId, userId) }
                .onSuccess {
                    mutableState.update { it.copy(joiningDeckId = null, notice = "Paquet rejoint et synchronisé", joinedDeckId = deckId) }
                    load()
                }
                .onFailure { failure -> mutableState.update { it.copy(joiningDeckId = null, error = failure.message ?: "Impossible de rejoindre ce paquet") } }
        }
    }

    private fun online(): Boolean {
        val manager = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = manager.activeNetwork ?: return false
        return manager.getNetworkCapabilities(network)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

    class Factory(private val app: Application, private val source: ExploreDataSource) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T = ExploreViewModel(app, source) as T
    }
}
