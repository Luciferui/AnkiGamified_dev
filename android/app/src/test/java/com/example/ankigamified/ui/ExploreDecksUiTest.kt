package com.example.ankigamified.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.example.ankigamified.data.remote.CatalogDeckDto
import com.example.ankigamified.ui.components.DuoBottomNavigation
import com.example.ankigamified.ui.components.DuoTab
import com.example.ankigamified.ui.screens.ExploreDecksScreen
import com.example.ankigamified.ui.viewmodel.CatalogDeckOrdering
import com.example.ankigamified.ui.viewmodel.ExploreUiEvent
import com.example.ankigamified.ui.viewmodel.ExploreUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ExploreDecksUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun catalogSortsByMembersThenCardsAndSearchIsSentFromSearchField() {
        val source = listOf(
            deck("few", "Astronomy", 1, 200),
            deck("many", "Biology", 9, 20),
            deck("cards", "Botany", 9, 50),
        )
        assertEquals(listOf("cards", "many", "few"), CatalogDeckOrdering.sort(source).map { it.id })

        val events = mutableListOf<ExploreUiEvent>()
        compose.setContent {
            MaterialTheme {
                ExploreDecksScreen(
                    state = ExploreUiState(decks = CatalogDeckOrdering.sort(source), online = true),
                    onEvent = events::add,
                )
            }
        }

        compose.onNodeWithText("Botany").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextInput("Bio")
        compose.waitForIdle()
        assertEquals("Bio", (events.last() as ExploreUiEvent.SearchChanged).value)
    }

    @Test fun catalogCardShowsMemberCountAndJoinActionAndEmitsJoinEvent() {
        val events = mutableListOf<ExploreUiEvent>()
        compose.setContent {
            MaterialTheme {
                ExploreDecksScreen(
                    state = ExploreUiState(decks = listOf(deck("deck-1", "Biology", 4, 33)), online = true),
                    onEvent = events::add,
                )
            }
        }

        compose.onNodeWithText("👥 4").assertIsDisplayed()
        compose.onNodeWithText("Rejoindre").performClick()
        compose.waitForIdle()
        assertEquals(ExploreUiEvent.Join("deck-1"), events.last())
    }

    @Test fun bottomNavigationShowsThreeLabelsAndSelectsTheRequestedTab() {
        val selected = mutableStateOf(DuoTab.MY_DECKS)
        compose.setContent {
            MaterialTheme {
                DuoBottomNavigation(selected.value, onSelect = { selected.value = it })
            }
        }

        listOf("Mes paquets", "Classements", "Explorer").forEach { label ->
            compose.onNodeWithText(label).assertIsDisplayed()
        }
        compose.onNodeWithText("🌍").performClick()
        assertEquals(DuoTab.EXPLORE, selected.value)
    }

    private fun deck(id: String, title: String, members: Long, cards: Long) = CatalogDeckDto(
        id = id,
        title = title,
        description = "Deck description",
        ownerId = "owner",
        ownerUsername = "Mina",
        memberCount = members,
        cardCount = cards,
        isMember = false,
        createdAt = "2026-12-01T10:00:00Z",
        updatedAt = "2026-12-01T10:00:00Z",
    )
}
