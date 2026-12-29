package com.example.ankigamified.ui

import android.app.Application
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.ankigamified.data.AppRepository
import com.example.ankigamified.data.local.AppDatabase
import com.example.ankigamified.data.local.CardEntity
import com.example.ankigamified.data.local.DeckEntity
import com.example.ankigamified.data.local.DeckMemberEntity
import com.example.ankigamified.data.local.UserCardStateEntity
import com.example.ankigamified.data.remote.SupabaseConfig
import com.example.ankigamified.data.remote.SupabaseRemoteDataSource
import com.example.ankigamified.ui.screens.ManageCardsScreen
import com.example.ankigamified.ui.screens.ReviewScreen
import com.example.ankigamified.ui.viewmodel.DeckCardPreview
import com.example.ankigamified.ui.viewmodel.ManageCardsUiEvent
import com.example.ankigamified.ui.viewmodel.ManageCardsUiState
import com.example.ankigamified.ui.viewmodel.ManageCardsViewModel
import com.example.ankigamified.ui.viewmodel.ReviewUiEvent
import com.example.ankigamified.ui.viewmodel.ReviewViewModel
import com.example.ankigamified.ui.viewmodel.filterDeckCards
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ManageCardsUiAndViewModelTest {
    @get:Rule val compose = createComposeRule()

    @Test fun filterDeckCardsRanksFrontMatchesBeforeBackMatches() {
        val cards = listOf(
            DeckCardPreview("1", "basic", "Capitale du Japon", "Tokyo", "Capitale du Japon", "Tokyo"),
            DeckCardPreview("2", "basic", "Lyon", "Ancienne capitale des Gaules", "Lyon", "Ancienne capitale des Gaules"),
            DeckCardPreview("3", "basic", "Paris", "France", "Paris", "France"),
            DeckCardPreview("4", "basic", "Capitale de France", "Paris", "Capitale de France", "Paris"),
        )

        val result = filterDeckCards(cards, "capitale")
        assertEquals(listOf("1", "4", "2"), result.map { it.id })
    }

    @Test fun manageCardsScreenSupportsSearchLongPressSelectionDeleteAddAndOpeningCard() {
        val c1 = DeckCardPreview("c1", "basic", "Bonjour", "Hello", "Bonjour", "Hello")
        val c2 = DeckCardPreview("c2", "basic", "Merci", "Thanks", "Merci", "Thanks")
        var state by mutableStateOf(ManageCardsUiState(deckId = "deck-1", cards = listOf(c1, c2)))
        var openedCardId: String? = null
        var addClicked = false
        var deletedIds: Set<String> = emptySet()

        compose.setContent {
            MaterialTheme {
                ManageCardsScreen(
                    state = state,
                    deckTitle = "Français",
                    onEvent = { event ->
                        state = when (event) {
                            is ManageCardsUiEvent.SearchChanged -> state.copy(searchQuery = event.query)
                            is ManageCardsUiEvent.ToggleSelection -> {
                                val next = if (event.cardId in state.selectedIds) state.selectedIds - event.cardId else state.selectedIds + event.cardId
                                state.copy(selectedIds = next)
                            }
                            ManageCardsUiEvent.ClearSelection -> state.copy(selectedIds = emptySet())
                            ManageCardsUiEvent.DeleteSelected -> {
                                deletedIds = state.selectedIds
                                state.copy(cards = state.cards.filterNot { it.id in state.selectedIds }, selectedIds = emptySet())
                            }
                            else -> state
                        }
                    },
                    onAddCard = { addClicked = true },
                    onOpenCard = { openedCardId = it },
                    onBack = {},
                )
            }
        }

        compose.onNodeWithText("Gérer les cartes").assertIsDisplayed()
        compose.onNodeWithText("Ajouter une carte").assertIsDisplayed().assertIsEnabled()
        compose.onNodeWithText("Supprimer").assertIsDisplayed().assertIsNotEnabled()
        compose.onNodeWithText("Bonjour").assertIsDisplayed()
        compose.onNodeWithText("Merci").assertIsDisplayed()

        // Tap card when nothing is selected -> opens the card
        compose.onNodeWithText("Bonjour").performClick()
        assertEquals("c1", openedCardId)

        // Long-press card -> selects it and enables delete
        compose.onNodeWithText("Merci").performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onNodeWithText("1 sélectionnée(s)").assertIsDisplayed()
        compose.onNodeWithText("Supprimer (1)").assertIsEnabled().performClick()
        compose.waitForIdle()

        // Confirm deletion dialog
        compose.onNodeWithText("Supprimer 1 carte ?").assertIsDisplayed()
        compose.onNodeWithText("Supprimer").performClick()
        compose.waitForIdle()

        assertEquals(setOf("c2"), deletedIds)
        compose.onNodeWithText("Merci").assertDoesNotExist()
        compose.onNodeWithText("Bonjour").assertIsDisplayed()

        // Search filters cards
        compose.onNodeWithText("🔍 Rechercher une carte…").performTextInput("Hello")
        compose.waitForIdle()
        compose.onNodeWithText("Bonjour").assertIsDisplayed()

        // Bottom Add button triggers onAddCard
        compose.onNodeWithText("Ajouter une carte").performClick()
        assertTrue(addClicked)
    }

    @Test fun manageCardsViewModelDeletesCardsOfflineFirstAndLoadCardOpensSingleCardReview(): Unit = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).allowMainThreadQueries().build()
        val prefs = app.getSharedPreferences("supabase-session", Context.MODE_PRIVATE)
        prefs.edit()
            .clear()
            .putString("user_id", "user-1")
            .putString("access_token", "token-1")
            .commit()

        try {
            val now = System.currentTimeMillis()
            db.deckDao().upsert(DeckEntity("deck-1", "Test Deck", ownerId = "user-1", createdAt = now, updatedAt = now))
            db.deckMemberDao().upsertAll(listOf(DeckMemberEntity("deck-1", "user-1", joinedAt = now)))
            db.cardDao().upsertAll(
                listOf(
                    CardEntity(
                        id = "card-1",
                        deckId = "deck-1",
                        authorId = "user-1",
                        frontJson = """{"text":"Pomme","html":"Pomme","media":[]}""",
                        backJson = """{"text":"Apple","html":"Apple","media":[]}""",
                        globalDifficulty = 6.5,
                        createdAt = now,
                        updatedAt = now,
                    ),
                    CardEntity(
                        id = "card-2",
                        deckId = "deck-1",
                        authorId = "user-1",
                        frontJson = """{"text":"Poire","html":"Poire","media":[]}""",
                        backJson = """{"text":"Pear","html":"Pear","media":[]}""",
                        globalDifficulty = 4.0,
                        createdAt = now + 1,
                        updatedAt = now + 1,
                    ),
                ),
            )
            // Schedule card-1 far in the future so it is NOT due in normal review, yet inspectable via LoadCard.
            db.userCardStateDao().upsert(
                UserCardStateEntity(
                    userId = "user-1",
                    cardId = "card-1",
                    deckId = "deck-1",
                    state = "review",
                    stability = 10.0,
                    difficulty = 6.5,
                    reps = 2,
                    dueAt = now + 86_400_000L * 5,
                    lastReviewedAt = now - 86_400_000L,
                    updatedAt = now,
                ),
            )

            val remote = SupabaseRemoteDataSource(SupabaseConfig("https://example.invalid", "anon") { null })
            val repository = AppRepository(app, db, remote, scheduleSyncWork = false)
            val manageVm = ManageCardsViewModel(repository)
            val reviewVm = ReviewViewModel(repository)

            manageVm.onEvent(ManageCardsUiEvent.Load("deck-1"))
            awaitUntil { !manageVm.uiState.value.loading && manageVm.uiState.value.cards.size == 2 }
            assertEquals(listOf("card-1", "card-2"), manageVm.uiState.value.cards.map { it.id })

            // Inspect card-1 in ReviewViewModel
            reviewVm.onEvent(ReviewUiEvent.LoadCard("deck-1", "card-1"))
            awaitUntil { !reviewVm.uiState.value.loading && reviewVm.uiState.value.cards.size == 1 }
            val reviewState = reviewVm.uiState.value
            assertTrue(reviewState.singleCardMode)
            assertEquals(1, reviewState.cards.size)
            assertEquals("card-1", reviewState.current?.id)
            assertEquals(4, reviewState.intervalLabels.size)

            // Delete card-2 offline-first
            manageVm.onEvent(ManageCardsUiEvent.ToggleSelection("card-2"))
            manageVm.onEvent(ManageCardsUiEvent.DeleteSelected)
            awaitUntil { !manageVm.uiState.value.deleting && manageVm.uiState.value.cards.size == 1 }

            assertEquals(listOf("card-1"), manageVm.uiState.value.cards.map { it.id })
            assertEquals("archived", db.cardDao().get("card-2")?.status)
            assertEquals(1, db.pendingCardMutationDao().pendingCount("deck-1"))
            assertEquals(1, db.cardDao().count("deck-1"))
            assertNull(manageVm.uiState.value.error)

            // Render single card in ReviewScreen and verify 4 rating buttons + edit button work
            compose.setContent {
                val liveReviewState by reviewVm.uiState.collectAsState()
                MaterialTheme {
                    ReviewScreen(liveReviewState, reviewVm::onEvent)
                }
            }
            compose.onNodeWithText("Pomme").assertIsDisplayed()
            compose.onNodeWithContentDescription("Modifier la carte").assertIsDisplayed()
            compose.onNodeWithText("Afficher la réponse").performClick()
            compose.mainClock.advanceTimeBy(500)
            compose.waitForIdle()

            compose.onNodeWithText("Apple").assertIsDisplayed()
            compose.onNodeWithText("À revoir", substring = true).assertIsDisplayed()
            compose.onNodeWithText("Difficile", substring = true).assertIsDisplayed()
            compose.onNodeWithText("Bien", substring = true).assertIsDisplayed()
            compose.onNodeWithText("Facile", substring = true).assertIsDisplayed()
        } finally {
            prefs.edit().clear().commit()
            db.close()
        }
    }

    private suspend fun awaitUntil(timeoutMs: Long = 5_000, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!predicate()) {
            if (System.currentTimeMillis() > deadline) {
                throw AssertionError("Timed out waiting for expected state")
            }
            ShadowLooper.runUiThreadTasksIncludingDelayedTasks()
            delay(10)
        }
    }
}
