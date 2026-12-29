package com.example.ankigamified.ui

import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.ankigamified.data.AppRepository
import com.example.ankigamified.data.AppSession
import com.example.ankigamified.data.DeckSummary
import com.example.ankigamified.data.local.AppDatabase
import com.example.ankigamified.data.local.DeckEntity
import com.example.ankigamified.data.remote.SupabaseConfig
import com.example.ankigamified.data.remote.SupabaseRemoteDataSource
import com.example.ankigamified.ui.screens.DecksScreen
import com.example.ankigamified.ui.viewmodel.AppRoute
import com.example.ankigamified.ui.viewmodel.DecksUiEvent
import com.example.ankigamified.ui.viewmodel.DecksUiState
import com.example.ankigamified.ui.viewmodel.DecksViewModel
import com.example.ankigamified.ui.viewmodel.MainTab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DecksScreenUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun deckDetailDisplaysInviteCodeCopiesItAndBackReturnsToMainMenu() {
        val summary = DeckSummary(
            deck = DeckEntity(
                id = "deck-1",
                title = "Japonais N5 — Vocabulaire essentiel",
                description = "Mots du quotidien",
                ownerId = "user-1",
                inviteCode = "ab12cd34ef56",
                createdAt = 1_000L,
                updatedAt = 2_000L,
            ),
            dueCount = 4,
            totalCards = 20,
            masteredCount = 10,
            streak = 3,
            pendingCount = 0,
            reviewableCount = 7,
            newCardCount = 5,
            learningCardCount = 2,
            reviewCardCount = 10,
            relearningCardCount = 3,
        )
        var state by mutableStateOf(
            DecksUiState(
                session = AppSession("user-1", "test@example.com", "token", null, "Mina"),
                decks = listOf(summary),
                online = true,
            ),
        )
        compose.setContent {
            MaterialTheme {
                DecksScreen(
                    state = state,
                    onEvent = { event ->
                        state = when (event) {
                            is DecksUiEvent.OpenDeck -> state.copy(selectedDeckId = event.deckId, route = AppRoute.DECKS)
                            DecksUiEvent.BackToDecks -> state.copy(selectedDeckId = null, route = AppRoute.DECKS)
                            else -> state
                        }
                    },
                    onStart = {},
                    onManageCards = {},
                    onImport = {},
                )
            }
        }

        compose.onNodeWithText("Mes paquets").assertIsDisplayed()
        compose.onNodeWithText("Mina").assertIsDisplayed()
        assertTrue(compose.onAllNodesWithText("test@example.com").fetchSemanticsNodes().isEmpty())
        compose.onNodeWithText("Modifier mon pseudo").performClick()
        compose.onNodeWithText("Votre pseudo").assertIsDisplayed()
        compose.onNodeWithText("Annuler").performClick()
        compose.onNodeWithText(summary.deck.title, substring = true).performClick()
        compose.waitForIdle()

        compose.onNodeWithText("Réviser · 7 cartes").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Gérer les cartes").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("+ Ajouter une carte").assertDoesNotExist()
        compose.onNodeWithText("🏆 Classement du paquet").assertDoesNotExist()
        compose.onNodeWithContentDescription("Progression maîtrisée : 50 %").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Orange · Apprentissage : 2 cartes").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Rouge · Réapprentissage : 3 cartes").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Révision : 10 cartes").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Nouvelles : 5 cartes").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Code d'invitation").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("ab12cd34ef56").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Copier").performScrollTo().assertIsDisplayed().performClick()
        compose.waitForIdle()

        val clipboard = ApplicationProvider.getApplicationContext<Context>()
            .getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        assertEquals("ab12cd34ef56", clipboard.primaryClip?.getItemAt(0)?.text?.toString())
        compose.onNodeWithText("Copié ✓").assertIsDisplayed()

        compose.onNodeWithText("‹ Retour").assertIsDisplayed().performClick()
        compose.waitForIdle()

        assertNull(state.selectedDeckId)
        compose.onNodeWithText("Mes paquets").assertIsDisplayed()
    }

    @Test fun backToDecksStepsBackFromSubRouteToDeckDetailThenToMainMenu() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).allowMainThreadQueries().build()
        try {
            val remote = SupabaseRemoteDataSource(SupabaseConfig("https://example.invalid", "anon") { null })
            val viewModel = DecksViewModel(app, AppRepository(app, db, remote, scheduleSyncWork = false))

            viewModel.onEvent(DecksUiEvent.OpenDeck("deck-1"))
            viewModel.onEvent(DecksUiEvent.StartReview)
            assertEquals(AppRoute.REVIEW, viewModel.uiState.value.route)
            assertEquals("deck-1", viewModel.uiState.value.selectedDeckId)

            viewModel.onEvent(DecksUiEvent.BackToDecks)
            assertEquals(AppRoute.DECKS, viewModel.uiState.value.route)
            assertEquals("deck-1", viewModel.uiState.value.selectedDeckId)

            viewModel.onEvent(DecksUiEvent.BackToDecks)
            assertEquals(AppRoute.DECKS, viewModel.uiState.value.route)
            assertNull(viewModel.uiState.value.selectedDeckId)
        } finally {
            db.close()
        }
    }

    @Test fun manageCardsNavigationReturnsFromEditorAndInspectCardToManageCards() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).allowMainThreadQueries().build()
        try {
            val remote = SupabaseRemoteDataSource(SupabaseConfig("https://example.invalid", "anon") { null })
            val viewModel = DecksViewModel(app, AppRepository(app, db, remote, scheduleSyncWork = false))

            viewModel.onEvent(DecksUiEvent.OpenDeck("deck-1"))
            viewModel.onEvent(DecksUiEvent.OpenManageCards)
            assertEquals(AppRoute.MANAGE_CARDS, viewModel.uiState.value.route)

            viewModel.onEvent(DecksUiEvent.InspectCard("card-42"))
            assertEquals(AppRoute.REVIEW, viewModel.uiState.value.route)
            assertEquals("card-42", viewModel.uiState.value.selectedInspectCardId)

            viewModel.onEvent(DecksUiEvent.BackToDecks)
            assertEquals(AppRoute.MANAGE_CARDS, viewModel.uiState.value.route)
            assertNull(viewModel.uiState.value.selectedInspectCardId)

            viewModel.onEvent(DecksUiEvent.OpenEditor)
            assertEquals(AppRoute.EDITOR, viewModel.uiState.value.route)

            viewModel.onEvent(DecksUiEvent.BackToDecks)
            assertEquals(AppRoute.MANAGE_CARDS, viewModel.uiState.value.route)

            viewModel.onEvent(DecksUiEvent.BackToDecks)
            assertEquals(AppRoute.DECKS, viewModel.uiState.value.route)
            assertEquals("deck-1", viewModel.uiState.value.selectedDeckId)
        } finally {
            db.close()
        }
    }

    @Test fun selectingMainTabClearsDeckDetailAndImmersiveRoute() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).allowMainThreadQueries().build()
        try {
            val remote = SupabaseRemoteDataSource(SupabaseConfig("https://example.invalid", "anon") { null })
            val viewModel = DecksViewModel(app, AppRepository(app, db, remote, scheduleSyncWork = false))

            viewModel.onEvent(DecksUiEvent.OpenDeck("deck-1"))
            viewModel.onEvent(DecksUiEvent.OpenLeaderboard)
            viewModel.onEvent(DecksUiEvent.SelectTab(MainTab.EXPLORE))

            assertEquals(MainTab.EXPLORE, viewModel.uiState.value.mainTab)
            assertEquals(AppRoute.DECKS, viewModel.uiState.value.route)
            assertNull(viewModel.uiState.value.selectedDeckId)
        } finally {
            db.close()
        }
    }
}
