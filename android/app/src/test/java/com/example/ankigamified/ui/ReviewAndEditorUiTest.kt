package com.example.ankigamified.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performScrollTo
import com.example.ankigamified.domain.fsrs.MemoryState
import com.example.ankigamified.domain.fsrs.ReviewRating
import com.example.ankigamified.ui.screens.CardEditorScreen
import com.example.ankigamified.ui.screens.ReviewScreen
import com.example.ankigamified.ui.viewmodel.CardEditorUiEvent
import com.example.ankigamified.ui.viewmodel.CardEditorUiState
import com.example.ankigamified.ui.viewmodel.ReviewCardUi
import com.example.ankigamified.ui.viewmodel.ReviewUiEvent
import com.example.ankigamified.ui.viewmodel.ReviewUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReviewAndEditorUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun noDueCardsOffersAdvanceReviewWhenTheDeckHasCards() {
        val state = ReviewUiState(deckId = "deck", totalCards = 0, availableCards = 3)
        var startedEarly = false
        compose.setContent {
            MaterialTheme {
                ReviewScreen(state, onEvent = { if (it == ReviewUiEvent.ReviewEarly) startedEarly = true })
            }
        }

        compose.onNodeWithText("Aucune carte n'est due aujourd'hui").assertIsDisplayed()
        compose.onNodeWithText("Réviser en avance").assertIsDisplayed().performClick()
        assertTrue(startedEarly)
    }

    @Test fun emptyDeckExplainsThatThereAreNoCardsToReview() {
        compose.setContent {
            MaterialTheme {
                ReviewScreen(ReviewUiState(deckId = "deck"), onEvent = {})
            }
        }

        compose.onNodeWithText("Ce paquet est vide").assertIsDisplayed()
        compose.onNodeWithText("Réviser en avance").assertDoesNotExist()
        assertFalse(ReviewUiState(deckId = "deck").earlyReviewMode)
    }

    @Test fun reviewFlipGoodIncrementsComboAndXpThenShowsNextCard() {
        val first = sampleCard("one", "Question one", "Answer one")
        val second = sampleCard("two", "Question two", "Answer two")
        var state by mutableStateOf(
            ReviewUiState(
                deckId = "deck", cards = listOf(first, second), totalCards = 2,
                intervalLabels = mapOf(ReviewRating.GOOD to "4 j", ReviewRating.AGAIN to "10 min", ReviewRating.HARD to "1 j", ReviewRating.EASY to "12 j"),
            ),
        )
        compose.setContent {
            MaterialTheme {
                ReviewScreen(state, onEvent = { event ->
                    state = when (event) {
                        ReviewUiEvent.Flip -> state.copy(showingAnswer = true)
                        is ReviewUiEvent.Rate -> state.copy(cards = state.cards.drop(1), combo = state.combo + 1, xp = state.xp + 25, showingAnswer = false, intervalLabels = emptyMap())
                        else -> state
                    }
                })
            }
        }
        compose.onNodeWithText("Afficher la réponse").assertIsDisplayed()
        compose.onNodeWithText("Afficher la réponse").performClick()
        compose.mainClock.advanceTimeBy(500)
        assertTrue(state.showingAnswer)
        compose.onNodeWithText("Bien", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Bien", substring = true).performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()

        assertEquals(1, state.combo)
        assertEquals(25, state.xp)
        compose.onNodeWithText("⚡ 25 XP").assertIsDisplayed()
        assertEquals("Question two", state.cards.first().frontText)
    }

    @Test fun collaborativeEditorEmitsSavedCardAfterFormSubmission() {
        var state by mutableStateOf(CardEditorUiState(deckId = "deck"))
        var createdFront = ""
        var createdBack = ""
        var savedCount = 0
        compose.setContent {
            MaterialTheme {
                CardEditorScreen(state, onEvent = { event ->
                    state = when (event) {
                        is CardEditorUiEvent.FrontChanged -> state.copy(front = event.value)
                        is CardEditorUiEvent.BackChanged -> state.copy(back = event.value)
                        is CardEditorUiEvent.TagsChanged -> state.copy(tags = event.value)
                        is CardEditorUiEvent.TypeChanged -> state.copy(type = event.value)
                        CardEditorUiEvent.Save -> state.copy(saved = true)
                        else -> state
                    }
                    if (event == CardEditorUiEvent.Save) {
                        createdFront = state.front
                        createdBack = state.back
                    }
                }, onSaved = { savedCount++ })
            }
        }

        compose.onNodeWithText("Recto").performTextInput("Question collaborative")
        compose.onNodeWithText("Verso / explication").performTextInput("Answer collaborative")
        compose.onNodeWithText("Enregistrer la carte").performClick()
        compose.waitForIdle()

        assertEquals("Question collaborative", createdFront)
        assertEquals("Answer collaborative", createdBack)
        assertEquals(1, savedCount)
    }

    private fun sampleCard(id: String, front: String, back: String) = ReviewCardUi(
        id = id, frontHtml = front, backHtml = back, frontText = front, backText = back,
        media = emptyList(), globalDifficulty = 8.4, memory = MemoryState(), lastReviewedAt = null,
    )
}
