package com.example.ankigamified.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.ankigamified.data.LeaderboardDataSource
import com.example.ankigamified.data.local.CardEntity
import com.example.ankigamified.data.remote.LeaderboardEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class LeaderboardMetric(val title: String) {
    WEIGHTED_MASTERY("Maîtrise"),
    MATURE_RETENTION("Rétention"),
    VELOCITY("Vélocité"),
    REGULARITY("Régularité"),
    CONTRIBUTIONS("Contributeurs"),
}

data class LeaderboardUiState(
    val deckId: String? = null,
    val entries: List<LeaderboardEntry> = emptyList(),
    val difficultCards: List<CardEntity> = emptyList(),
    val metric: LeaderboardMetric = LeaderboardMetric.WEIGHTED_MASTERY,
    val loading: Boolean = false,
    val error: String? = null,
) {
    val rankedEntries: List<LeaderboardEntry> get() = LeaderboardRanking.sorted(entries, metric)
}

sealed interface LeaderboardUiEvent {
    data class Load(val deckId: String) : LeaderboardUiEvent
    data class SelectMetric(val metric: LeaderboardMetric) : LeaderboardUiEvent
}

object LeaderboardRanking {
    fun sorted(entries: List<LeaderboardEntry>, metric: LeaderboardMetric): List<LeaderboardEntry> = when (metric) {
        LeaderboardMetric.WEIGHTED_MASTERY -> entries.sortedWith(compareByDescending<LeaderboardEntry> { it.weightedMasteryScore }.thenBy { it.username.lowercase() })
        LeaderboardMetric.MATURE_RETENTION -> entries.sortedWith(compareByDescending<LeaderboardEntry> { it.matureRetentionRate ?: -1.0 }.thenBy { it.username.lowercase() })
        LeaderboardMetric.VELOCITY -> entries.sortedWith(compareBy<LeaderboardEntry> { it.medianResponseMs }.thenBy { it.username.lowercase() })
        LeaderboardMetric.REGULARITY -> entries.sortedWith(compareByDescending<LeaderboardEntry> { it.currentStreak }.thenByDescending { it.longestStreak }.thenBy { it.username.lowercase() })
        LeaderboardMetric.CONTRIBUTIONS -> entries.sortedWith(compareByDescending<LeaderboardEntry> { it.contributionScore }.thenBy { it.username.lowercase() })
    }
}

class LeaderboardViewModel(
    private val source: LeaderboardDataSource,
    initialEntries: List<LeaderboardEntry> = emptyList(),
) : ViewModel() {
    private val mutableState = MutableStateFlow(LeaderboardUiState(entries = initialEntries))
    val uiState: StateFlow<LeaderboardUiState> = mutableState.asStateFlow()

    fun onEvent(event: LeaderboardUiEvent) {
        when (event) {
            is LeaderboardUiEvent.SelectMetric -> mutableState.update { it.copy(metric = event.metric) }
            is LeaderboardUiEvent.Load -> load(event.deckId)
        }
    }

    private fun load(deckId: String) {
        viewModelScope.launch {
            mutableState.update { it.copy(deckId = deckId, loading = true, error = null) }
            runCatching { source.loadLeaderboard(deckId) to source.loadMostDifficultCards(deckId) }
                .onSuccess { (entries, cards) -> mutableState.update { it.copy(entries = entries, difficultCards = cards, loading = false) } }
                .onFailure { error -> mutableState.update { it.copy(loading = false, error = error.message ?: "Classement indisponible") } }
        }
    }

    class Factory(private val source: LeaderboardDataSource) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = LeaderboardViewModel(source) as T
    }
}
