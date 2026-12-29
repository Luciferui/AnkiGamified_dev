package com.example.ankigamified.domain

import com.example.ankigamified.domain.fsrs.CardReviewState
import com.example.ankigamified.domain.fsrs.FsrsScheduler
import com.example.ankigamified.domain.fsrs.MemoryState
import com.example.ankigamified.domain.fsrs.ReviewRating
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FsrsSchedulerLearningTest {
    private val scheduler = FsrsScheduler()

    @Test
    fun `new card buttons show distinct ordered intervals of 5m 1h 5h 24h`() {
        val intervals = scheduler.previewIntervals(MemoryState(), globalDifficulty = 10.0)
        val ordered = ReviewRating.entries.map { intervals.getValue(it) }

        assertTrue(ordered.zipWithNext().all { (left, right) -> left < right })
        assertEquals(4, ordered.distinct().size)
        assertEquals(5.0 / (24.0 * 60.0), intervals.getValue(ReviewRating.AGAIN), 0.0)
        assertEquals(1.0 / 24.0, intervals.getValue(ReviewRating.HARD), 0.0)
        assertEquals(5.0 / 24.0, intervals.getValue(ReviewRating.GOOD), 0.0)
        assertEquals(1.0, intervals.getValue(ReviewRating.EASY), 0.0)
    }

    @Test
    fun `recording again on a new card schedules five minutes`() {
        val scheduled = scheduler.review(MemoryState(), ReviewRating.AGAIN, globalDifficulty = 10.0)

        assertEquals(5.0 / (24.0 * 60.0), scheduled.intervalDays, 0.0)
        assertEquals(CardReviewState.RELEARNING, scheduled.memory.state)
    }

    @Test
    fun `hard on a new card repeats the learning step after one hour`() {
        val scheduled = scheduler.review(MemoryState(), ReviewRating.HARD, globalDifficulty = 10.0)

        assertEquals(1.0 / 24.0, scheduled.intervalDays, 0.0)
        assertEquals(CardReviewState.RELEARNING, scheduled.memory.state)
    }

    @Test
    fun `good and easy on a new card schedule five hours and twenty four hours`() {
        val good = scheduler.review(MemoryState(), ReviewRating.GOOD, globalDifficulty = 5.0)
        val easy = scheduler.review(MemoryState(), ReviewRating.EASY, globalDifficulty = 5.0)

        assertEquals(5.0 / 24.0, good.intervalDays, 0.0)
        assertEquals(CardReviewState.REVIEW, good.memory.state)
        assertEquals(1.0, easy.intervalDays, 0.0)
        assertEquals(CardReviewState.REVIEW, easy.memory.state)
    }

    @Test
    fun `reviewed card graduates beyond base new card intervals`() {
        val reviewed = MemoryState(CardReviewState.REVIEW, stability = 10.0, difficulty = 5.0, reps = 3)
        val good = scheduler.review(reviewed, ReviewRating.GOOD, globalDifficulty = 5.0, elapsedDays = 10.0)

        assertTrue(good.intervalDays > 1.0)
    }
}
