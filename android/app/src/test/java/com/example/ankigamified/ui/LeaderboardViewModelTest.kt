package com.example.ankigamified.ui

import com.example.ankigamified.data.local.CardEntity
import com.example.ankigamified.data.LeaderboardDataSource
import com.example.ankigamified.data.remote.LeaderboardEntry
import com.example.ankigamified.data.remote.GlobalLeaderboardEntry
import com.example.ankigamified.ui.viewmodel.LeaderboardMetric
import com.example.ankigamified.ui.viewmodel.LeaderboardUiEvent
import com.example.ankigamified.ui.viewmodel.LeaderboardViewModel
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.Shadows.shadowOf
import android.os.Looper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LeaderboardViewModelTest {
    @Test fun globalLeaderboardDefaultsToXpAndDeckSelectionLoadsDeckMetrics() {
        val global = listOf(
            GlobalLeaderboardEntry("u1", "Mina", null, 300, 10.0, 3, 5, .9, 900.0, 5, 10, 2, 4),
            GlobalLeaderboardEntry("u2", "Noa", null, 500, 4.0, 1, 2, .8, 1200.0, 2, 8, 1, 2),
        )
        val deckRows = listOf(member("Deck member", 42.0, .95, 1_100.0, 4, 7, 3))
        val source = object : LeaderboardDataSource {
            override suspend fun loadLeaderboard(deckId: String) = deckRows
            override suspend fun loadMostDifficultCards(deckId: String) = emptyList<CardEntity>()
            override suspend fun loadGlobalLeaderboard() = global
        }
        val viewModel = LeaderboardViewModel(source)

        viewModel.onEvent(LeaderboardUiEvent.LoadGlobal)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(true, viewModel.uiState.value.globalMode)
        assertEquals(LeaderboardMetric.TOTAL_XP, viewModel.uiState.value.metric)
        assertEquals(listOf("Noa", "Mina"), viewModel.uiState.value.rankedEntries.map { it.username })
        assertEquals(500L, viewModel.uiState.value.rankedEntries.first().totalDeckXp)

        viewModel.onEvent(LeaderboardUiEvent.SelectDeck("deck-1"))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(false, viewModel.uiState.value.globalMode)
        assertEquals("deck-1", viewModel.uiState.value.deckId)
        assertEquals(LeaderboardMetric.WEIGHTED_MASTERY, viewModel.uiState.value.metric)
        assertEquals(listOf("Deck member"), viewModel.uiState.value.rankedEntries.map { it.username })
    }

    @Test fun selectingEachMetricUpdatesSelectionAndSortsMembers() {
        val entries = listOf(
            member("Alice", 100.0, .85, 5_000.0, 3, 10, 2),
            member("Bob", 80.0, .98, 2_000.0, 7, 7, 10),
            member("Cara", 120.0, null, 3_000.0, 5, 14, 5),
        )
        val source = object : LeaderboardDataSource {
            override suspend fun loadLeaderboard(deckId: String) = entries
            override suspend fun loadMostDifficultCards(deckId: String) = emptyList<CardEntity>()
        }
        val viewModel = LeaderboardViewModel(source, entries)
        val expected = mapOf(
            LeaderboardMetric.WEIGHTED_MASTERY to listOf("Cara", "Alice", "Bob"),
            LeaderboardMetric.MATURE_RETENTION to listOf("Bob", "Alice", "Cara"),
            LeaderboardMetric.VELOCITY to listOf("Bob", "Cara", "Alice"),
            LeaderboardMetric.REGULARITY to listOf("Bob", "Cara", "Alice"),
            LeaderboardMetric.CONTRIBUTIONS to listOf("Bob", "Cara", "Alice"),
        )

        expected.forEach { (metric, names) ->
            viewModel.onEvent(LeaderboardUiEvent.SelectMetric(metric))
            assertEquals(metric, viewModel.uiState.value.metric)
            assertEquals(names, viewModel.uiState.value.rankedEntries.map { it.username })
        }
    }

    @Test fun velocityPushesUnmeasuredZeroMedianPlayersToBottom() {
        val entries = listOf(
            member("Zero", 0.0, null, 0.0, 0, 0, 0),
            member("Fast", 10.0, null, 4_200.0, 1, 1, 0),
            member("Slow", 10.0, null, 18_500.0, 1, 1, 0),
        )
        val source = object : LeaderboardDataSource {
            override suspend fun loadLeaderboard(deckId: String) = entries
            override suspend fun loadMostDifficultCards(deckId: String) = emptyList<CardEntity>()
        }
        val viewModel = LeaderboardViewModel(source, entries)

        viewModel.onEvent(LeaderboardUiEvent.SelectMetric(LeaderboardMetric.VELOCITY))
        assertEquals(listOf("Fast", "Slow", "Zero"), viewModel.uiState.value.rankedEntries.map { it.username })
    }

    @Test fun retentionFallsBackToOverallRateWhenMatureRateIsMissing() {
        val entries = listOf(
            member("Alice", 10.0, null, 2_000.0, 1, 1, 0, overallRetention = .60),
            member("Bob", 10.0, null, 2_000.0, 1, 1, 0, overallRetention = .90),
            member("Cara", 10.0, null, 2_000.0, 1, 1, 0, overallRetention = null),
        )
        val source = object : LeaderboardDataSource {
            override suspend fun loadLeaderboard(deckId: String) = entries
            override suspend fun loadMostDifficultCards(deckId: String) = emptyList<CardEntity>()
        }
        val viewModel = LeaderboardViewModel(source, entries)

        viewModel.onEvent(LeaderboardUiEvent.SelectMetric(LeaderboardMetric.MATURE_RETENTION))
        assertEquals(listOf("Bob", "Alice", "Cara"), viewModel.uiState.value.rankedEntries.map { it.username })
    }

    private fun member(
        name: String,
        mastery: Double,
        retention: Double?,
        median: Double,
        streak: Int,
        record: Int,
        contributions: Long,
        overallRetention: Double? = null,
    ) = LeaderboardEntry(
        userId = "$name-id",
        username = name,
        avatarUrl = null,
        weightedMasteryScore = mastery,
        masteredCardsCount = 8,
        totalCardsReviewed = 12,
        matureRetentionRate = retention,
        overallRetentionRate = overallRetention,
        medianResponseMs = median,
        currentStreak = streak,
        longestStreak = record,
        contributionScore = contributions,
        totalDeckXp = 200,
    )
}
