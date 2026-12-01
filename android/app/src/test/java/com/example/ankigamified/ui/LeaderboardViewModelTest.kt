package com.example.ankigamified.ui

import com.example.ankigamified.data.local.CardEntity
import com.example.ankigamified.data.LeaderboardDataSource
import com.example.ankigamified.data.remote.LeaderboardEntry
import com.example.ankigamified.ui.viewmodel.LeaderboardMetric
import com.example.ankigamified.ui.viewmodel.LeaderboardUiEvent
import com.example.ankigamified.ui.viewmodel.LeaderboardViewModel
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LeaderboardViewModelTest {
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

    private fun member(name: String, mastery: Double, retention: Double?, median: Double, streak: Int, record: Int, contributions: Long) =
        LeaderboardEntry("$name-id", name, null, mastery, 8, 12, retention, median, streak, record, contributions, 200)
}
