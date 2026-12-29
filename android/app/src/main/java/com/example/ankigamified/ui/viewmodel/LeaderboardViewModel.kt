package com.example.ankigamified.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.ankigamified.data.LeaderboardDataSource
import com.example.ankigamified.data.local.CardEntity
import com.example.ankigamified.data.remote.LeaderboardEntry
import com.example.ankigamified.data.remote.GlobalLeaderboardEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class LeaderboardMetric(val title: String) {
    TOTAL_XP("XP"),
    WEIGHTED_MASTERY("Maîtrise"),
    MATURE_RETENTION("Rétention"),
    VELOCITY("Vélocité"),
    REGULARITY("Régularité"),
    CONTRIBUTIONS("Contributeurs"),
}

data class LeaderboardUiState(
    val deckId: String? = null,
    val globalMode: Boolean = false,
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
    data object LoadGlobal : LeaderboardUiEvent
    data class SelectDeck(val deckId: String?) : LeaderboardUiEvent
    data class SelectMetric(val metric: LeaderboardMetric) : LeaderboardUiEvent
}

object LeaderboardRanking {
    fun sorted(entries: List<LeaderboardEntry>, metric: LeaderboardMetric): List<LeaderboardEntry> = when (metric) {
        LeaderboardMetric.TOTAL_XP -> entries.sortedWith(compareByDescending<LeaderboardEntry> { it.totalDeckXp }.thenByDescending { it.weightedMasteryScore }.thenBy { it.username.lowercase() })
        LeaderboardMetric.WEIGHTED_MASTERY -> entries.sortedWith(compareByDescending<LeaderboardEntry> { it.weightedMasteryScore }.thenBy { it.username.lowercase() })
        LeaderboardMetric.MATURE_RETENTION -> entries.sortedWith(compareByDescending<LeaderboardEntry> { it.matureRetentionRate ?: it.overallRetentionRate ?: -1.0 }.thenBy { it.username.lowercase() })
        LeaderboardMetric.VELOCITY -> entries.sortedWith(compareBy<LeaderboardEntry> { if (it.medianResponseMs > 0.0) it.medianResponseMs else Double.POSITIVE_INFINITY }.thenBy { it.username.lowercase() })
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
            LeaderboardUiEvent.LoadGlobal -> loadGlobal()
            is LeaderboardUiEvent.SelectDeck -> if (event.deckId == null) loadGlobal() else load(event.deckId)
        }
    }

    private fun loadGlobal() {
        viewModelScope.launch {
            mutableState.update { it.copy(deckId = null, globalMode = true, metric = LeaderboardMetric.TOTAL_XP, loading = true, error = null, difficultCards = emptyList()) }
            runCatching { source.loadGlobalLeaderboard() }
                .onSuccess { entries -> mutableState.update { it.copy(entries = entries.map { it.toLeaderboardEntry() }, loading = false) } }
                .onFailure { error -> mutableState.update { it.copy(loading = false, error = error.message ?: "Classement global indisponible") } }
        }
    }

    private fun load(deckId: String) {
        viewModelScope.launch {
            mutableState.update { it.copy(deckId = deckId, globalMode = false, metric = if (it.metric == LeaderboardMetric.TOTAL_XP) LeaderboardMetric.WEIGHTED_MASTERY else it.metric, loading = true, error = null) }
            runCatching { source.loadLeaderboard(deckId) to source.loadMostDifficultCards(deckId) }
                .onSuccess { (entries, cards) -> mutableState.update { it.copy(entries = entries, difficultCards = cards, loading = false) } }
                .onFailure { error -> mutableState.update { it.copy(loading = false, error = error.message ?: "Classement indisponible") } }
        }
    }

    private fun GlobalLeaderboardEntry.toLeaderboardEntry() = LeaderboardEntry(
        userId = userId,
        username = username,
        avatarUrl = avatarUrl,
        weightedMasteryScore = weightedMasteryScore,
        masteredCardsCount = masteredCardsCount,
        totalCardsReviewed = totalCardsReviewed,
        matureRetentionRate = matureRetentionRate,
        overallRetentionRate = overallRetentionRate,
        medianResponseMs = medianResponseMs,
        currentStreak = currentStreak,
        longestStreak = longestStreak,
        contributionScore = contributionScore,
        totalDeckXp = totalXp,
    )

    class Factory(private val source: LeaderboardDataSource) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = LeaderboardViewModel(source) as T
    }
}
