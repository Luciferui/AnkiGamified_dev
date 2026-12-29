package com.example.ankigamified.ui.viewmodel

import com.example.ankigamified.data.local.DueCardRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import kotlin.random.Random

class ReviewQueueSelectionTest {
    @Test fun newCardsAreShuffledBeforeTheDailyLimitIsApplied() {
        val queue = listOf(
            card("reviewed", reps = 2),
            card("new-1", reps = 0),
            card("new-2", reps = 0),
            card("new-3", reps = 0),
            card("new-4", reps = 0),
        )
        val random = Random(42)

        val selected = selectReviewCards(queue, newCardsLimit = 2, random)

        assertEquals("reviewed", selected.first().cardId)
        assertEquals(queue.filter { it.reps == 0 }.shuffled(Random(42)).take(2).map { it.cardId }, selected.drop(1).map { it.cardId })
        assertNotEquals(queue.filter { it.reps == 0 }.take(2).map { it.cardId }, selected.drop(1).map { it.cardId })
        assertEquals(3, selected.size)
    }

    private fun card(id: String, reps: Int) = DueCardRow(
        cardId = id,
        deckId = "deck",
        cardType = "basic",
        frontJson = "{}",
        backJson = "{}",
        globalDifficulty = 5.0,
        state = if (reps == 0) "new" else "review",
        stability = 1.0,
        difficulty = 5.0,
        reps = reps,
        dueAt = 0,
    )
}
