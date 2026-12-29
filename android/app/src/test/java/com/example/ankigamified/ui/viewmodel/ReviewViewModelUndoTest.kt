package com.example.ankigamified.ui.viewmodel

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.ankigamified.data.AppRepository
import com.example.ankigamified.data.local.AppDatabase
import com.example.ankigamified.data.local.CardEntity
import com.example.ankigamified.data.local.DeckEntity
import com.example.ankigamified.data.local.DeckMemberEntity
import com.example.ankigamified.data.local.ReviewLogEntity
import com.example.ankigamified.data.local.SyncStatus
import com.example.ankigamified.data.local.UserCardStateEntity
import com.example.ankigamified.data.remote.SupabaseConfig
import com.example.ankigamified.data.remote.SupabaseRemoteDataSource
import com.example.ankigamified.domain.fsrs.ReviewRating
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReviewViewModelUndoTest {
    private lateinit var context: Context
    private lateinit var database: AppDatabase
    private lateinit var repository: AppRepository
    private val userId = "undo-user"
    private val deckId = "undo-deck"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("supabase-session", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .putString("user_id", userId)
            .putString("access_token", "test-token")
            .commit()
        context.getSharedPreferences("deck-study-settings", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val remote = SupabaseRemoteDataSource(SupabaseConfig("https://example.test", "anon") { "test-token" })
        repository = AppRepository(context, database, remote, scheduleSyncWork = false)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun undoRestoresRoomLogAndStateComboXpAndCountersEvenAfterLastCard() = runBlocking {
        val now = 1_000_000L
        database.deckDao().upsert(DeckEntity(deckId, "Deck", "", userId, createdAt = now, updatedAt = now))
        database.deckMemberDao().upsertAll(listOf(DeckMemberEntity(deckId, userId, joinedAt = now)))
        database.cardDao().upsertAll(
            listOf(
                CardEntity("card-1", deckId, frontJson = """{"text":"Q1"}""", backJson = """{"text":"A1"}""", createdAt = 1, updatedAt = 1),
                CardEntity("card-2", deckId, frontJson = """{"text":"Q2"}""", backJson = """{"text":"A2"}""", createdAt = 2, updatedAt = 2),
            ),
        )
        val initialReviewedState = UserCardStateEntity(
            userId = userId,
            cardId = "card-1",
            deckId = deckId,
            state = "review",
            stability = 4.0,
            difficulty = 5.0,
            reps = 2,
            lapses = 0,
            intervalDays = 4.0,
            dueAt = now - 10_000L,
            lastReviewedAt = now - 4 * 86_400_000L,
            updatedAt = now - 4 * 86_400_000L,
        )
        database.userCardStateDao().upsert(initialReviewedState)
        database.reviewLogDao().insert(
            ReviewLogEntity(
                id = "prior-log-card-1",
                userId = userId,
                cardId = "card-1",
                deckId = deckId,
                rating = 3,
                responseTimeMs = 1_200,
                reviewedAt = 1_000L,
                syncStatus = SyncStatus.SYNCED,
            ),
        )

        val viewModel = ReviewViewModel(repository)
        viewModel.onEvent(ReviewUiEvent.Load(deckId))
        awaitUntil { !viewModel.uiState.value.loading && viewModel.uiState.value.cards.size == 2 }

        assertFalse(viewModel.uiState.value.canUndo)
        assertEquals("card-1", viewModel.uiState.value.current?.id)

        // Rate card-1 (previously reviewed) with GOOD
        viewModel.onEvent(ReviewUiEvent.Flip)
        viewModel.onEvent(ReviewUiEvent.Rate(ReviewRating.GOOD))
        awaitUntil { !viewModel.uiState.value.loading && viewModel.uiState.value.current?.id == "card-2" }

        assertTrue(viewModel.uiState.value.canUndo)
        assertEquals(1, viewModel.uiState.value.combo)
        assertTrue(viewModel.uiState.value.xp > 0)
        assertEquals(1, database.reviewLogDao().pendingCountForUser(userId, deckId))
        assertEquals(0, repository.newCardsIntroducedToday(userId, deckId))
        assertEquals(
            mapOf(
                ReviewRating.AGAIN to "5 min",
                ReviewRating.HARD to "1 h",
                ReviewRating.GOOD to "5 h",
                ReviewRating.EASY to "1 j",
            ),
            viewModel.uiState.value.intervalLabels,
        )

        val xpAfterCard1 = viewModel.uiState.value.xp
        val newRemainingBeforeCard2 = viewModel.uiState.value.newCardsRemainingToday
        val newWaitingBeforeCard2 = viewModel.uiState.value.newCardsWaiting

        // Rate card-2 (brand new card with no prior UserCardStateEntity) with AGAIN -> reaches finished screen
        viewModel.onEvent(ReviewUiEvent.Flip)
        viewModel.onEvent(ReviewUiEvent.Rate(ReviewRating.AGAIN))
        awaitUntil { !viewModel.uiState.value.loading && viewModel.uiState.value.finished }

        assertTrue(viewModel.uiState.value.canUndo)
        assertEquals(0, viewModel.uiState.value.combo)
        assertEquals(2, database.reviewLogDao().pendingCountForUser(userId, deckId))
        assertEquals(newRemainingBeforeCard2 - 1, viewModel.uiState.value.newCardsRemainingToday)
        assertEquals(newWaitingBeforeCard2 - 1, viewModel.uiState.value.newCardsWaiting)
        assertEquals(1, repository.newCardsIntroducedToday(userId, deckId))

        // First undo: brings back card-2 from finished screen and deletes its null prior state + review log
        viewModel.onEvent(ReviewUiEvent.Undo)
        awaitUntil { !viewModel.uiState.value.loading && viewModel.uiState.value.current?.id == "card-2" }

        assertFalse(viewModel.uiState.value.finished)
        assertTrue(viewModel.uiState.value.showingAnswer)
        assertTrue(viewModel.uiState.value.canUndo)
        assertEquals(1, viewModel.uiState.value.combo)
        assertEquals(xpAfterCard1, viewModel.uiState.value.xp)
        assertEquals(newRemainingBeforeCard2, viewModel.uiState.value.newCardsRemainingToday)
        assertEquals(newWaitingBeforeCard2, viewModel.uiState.value.newCardsWaiting)
        assertEquals(1, database.reviewLogDao().pendingCountForUser(userId, deckId))
        assertEquals(0, repository.newCardsIntroducedToday(userId, deckId))
        assertNull(database.userCardStateDao().forCards(userId, listOf("card-2")).firstOrNull())

        // Second undo: brings back card-1 and restores exact initialReviewedState
        viewModel.onEvent(ReviewUiEvent.Undo)
        awaitUntil { !viewModel.uiState.value.loading && viewModel.uiState.value.current?.id == "card-1" }

        assertFalse(viewModel.uiState.value.canUndo)
        assertTrue(viewModel.uiState.value.showingAnswer)
        assertEquals(0, viewModel.uiState.value.combo)
        assertEquals(0, viewModel.uiState.value.xp)
        assertEquals(0, database.reviewLogDao().pendingCountForUser(userId, deckId))
        assertEquals(initialReviewedState, database.userCardStateDao().forCards(userId, listOf("card-1")).single())
    }

    private fun awaitUntil(timeoutMs: Long = 5_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!predicate()) {
            if (System.currentTimeMillis() > deadline) {
                throw AssertionError("Timed out waiting for condition")
            }
            ShadowLooper.idleMainLooper()
            Thread.sleep(10)
        }
    }
}
