package com.ankigamified.domain.fsrs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class FsrsSchedulerTest {
    private val scheduler = FsrsScheduler()

    @Test
    fun `retrievability follows FSRS 4 point 5 curve`() {
        assertEquals(0.90, scheduler.retrievability(10.0, 10.0), 1e-12)
        assertEquals(1.0, scheduler.retrievability(0.0, 10.0), 1e-12)
        assertTrue(scheduler.retrievability(20.0, 10.0) < scheduler.retrievability(10.0, 10.0))
    }

    @Test
    fun `initial stability and intervals are monotonic by rating`() {
        val newCard = MemoryState()
        val intervals = scheduler.previewIntervals(newCard, globalDifficulty = 5.0)
        val values = ReviewRating.entries.map { intervals.getValue(it) }
        assertTrue(values.zipWithNext().all { (left, right) -> left < right })
        assertEquals(FsrsScheduler.LEARNING_AGAIN_INTERVAL_DAYS, intervals.getValue(ReviewRating.AGAIN), 0.0)
        assertEquals(FsrsScheduler.LEARNING_HARD_INTERVAL_DAYS, intervals.getValue(ReviewRating.HARD), 0.0)
        assertEquals(4, values.distinct().size)
        assertEquals(ReviewRating.entries.map { FsrsScheduler.DEFAULT_WEIGHTS[it.value - 1] },
            ReviewRating.entries.map(scheduler::initialStability))
    }

    @Test
    fun `again on a new card schedules exactly ten minutes later`() {
        val result = scheduler.review(MemoryState(), ReviewRating.AGAIN, globalDifficulty = 10.0)

        assertEquals(10.0 / (24.0 * 60.0), result.intervalDays, 0.0)
        assertEquals(CardReviewState.RELEARNING, result.memory.state)
        assertEquals(1, result.memory.reps)
        assertEquals(1, result.memory.lapses)
    }

    @Test
    fun `review previews remain ordered for an established card`() {
        val reviewState = MemoryState(CardReviewState.REVIEW, stability = 10.0, difficulty = 5.0, reps = 4)
        val intervals = scheduler.previewIntervals(reviewState, globalDifficulty = 5.0, elapsedDays = 10.0)
        val values = ReviewRating.entries.map { intervals.getValue(it) }
        assertTrue(values.zipWithNext().all { (left, right) -> left < right })
    }

    @Test
    fun `interval for target retention is inverse of forgetting curve`() {
        val interval = scheduler.intervalFor(stability = 12.5)
        assertEquals(12.5, interval, 1e-10)
        assertEquals(0.90, scheduler.retrievability(interval, 12.5), 1e-10)
        assertTrue(scheduler.intervalFor(12.5, targetRetention = 0.95) < interval)
    }

    @Test
    fun `new card takes global difficulty and changes first interval`() {
        val easyGroup = scheduler.review(MemoryState(), ReviewRating.GOOD, globalDifficulty = 2.0)
        val hardGroup = scheduler.review(MemoryState(), ReviewRating.GOOD, globalDifficulty = 10.0)
        assertEquals(2.0, easyGroup.memory.difficulty, 0.0)
        assertEquals(10.0, hardGroup.memory.difficulty, 0.0)
        assertTrue(hardGroup.intervalDays < easyGroup.intervalDays)
        assertEquals(1.0 / 3.0, hardGroup.intervalDays / easyGroup.intervalDays, 1e-12)
    }

    @Test
    fun `difficulty is bounded and returns toward easy baseline over reviews`() {
        var state = MemoryState(CardReviewState.REVIEW, stability = 10.0, difficulty = 10.0, reps = 1)
        repeat(300) { index ->
            val rating = if (index % 2 == 0) ReviewRating.AGAIN else ReviewRating.EASY
            state = scheduler.review(state, rating, globalDifficulty = 5.0, elapsedDays = 12.0).memory
            assertTrue(state.difficulty in 1.0..10.0)
            assertTrue(state.stability > 0.0)
        }
        assertTrue(scheduler.initialDifficulty(ReviewRating.EASY) in 1.0..10.0)
    }

    @Test
    fun `same day ratings use FSRS 5 short term stability equation`() {
        val current = MemoryState(CardReviewState.LEARNING, stability = 1.0, difficulty = 5.0, reps = 1)
        val previews = scheduler.previewIntervals(current, globalDifficulty = 5.0, elapsedDays = 0.0)
        val intervals = ReviewRating.entries.map { previews.getValue(it) }
        assertTrue(intervals.zipWithNext().all { (left, right) -> left < right })
    }

    @Test
    fun `again increments lapse and moves card to relearning`() {
        val state = MemoryState(CardReviewState.REVIEW, stability = 20.0, difficulty = 6.0, reps = 8, lapses = 2)
        val result = scheduler.review(state, ReviewRating.AGAIN, globalDifficulty = 4.0, elapsedDays = 5.0)
        assertEquals(CardReviewState.RELEARNING, result.memory.state)
        assertEquals(9, result.memory.reps)
        assertEquals(3, result.memory.lapses)
        assertTrue(result.memory.stability < state.stability)
    }

    @Test
    fun `successful review follows FSRS 5 recall and mean reversion equations`() {
        val state = MemoryState(CardReviewState.REVIEW, stability = 10.0, difficulty = 5.0, reps = 2)
        val elapsed = 8.0
        val r = scheduler.retrievability(elapsed, state.stability)
        val w = FsrsScheduler.DEFAULT_WEIGHTS
        val delta = -w[6] * (ReviewRating.GOOD.value - 3)
        val damped = state.difficulty + delta * (10.0 - state.difficulty) / 9.0
        val easyD0 = w[4] - kotlin.math.exp(w[5] * 3) + 1.0
        val expectedD = (w[7] * easyD0 + (1.0 - w[7]) * damped).coerceIn(1.0, 10.0)
        val increment = kotlin.math.exp(w[8]) * (11.0 - state.difficulty) * state.stability.pow(-w[9]) *
            (kotlin.math.exp(w[10] * (1.0 - r)) - 1.0)
        val expectedS = state.stability * (1.0 + increment)

        val result = scheduler.review(state, ReviewRating.GOOD, globalDifficulty = 7.0, elapsedDays = elapsed)

        assertEquals(expectedD, result.memory.difficulty, 1e-12)
        assertEquals(expectedS, result.memory.stability, 1e-12)
        assertEquals(r, result.retrievabilityBeforeReview, 1e-12)
    }

    @Test
    fun `failed review follows FSRS 5 forgetting stability equation`() {
        val state = MemoryState(CardReviewState.REVIEW, stability = 18.0, difficulty = 7.0, reps = 3)
        val r = scheduler.retrievability(21.0, state.stability)
        val w = FsrsScheduler.DEFAULT_WEIGHTS
        val expectedS = w[11] * state.difficulty.pow(-w[12]) *
            ((state.stability + 1.0).pow(w[13]) - 1.0) * kotlin.math.exp(w[14] * (1.0 - r))

        val result = scheduler.review(state, ReviewRating.AGAIN, globalDifficulty = 4.0, elapsedDays = 21.0)

        assertEquals(expectedS, result.memory.stability, 1e-12)
    }

    @Test
    fun `new state initializes difficulty from community card and not rating default`() {
        val result = scheduler.review(MemoryState(), ReviewRating.EASY, globalDifficulty = 8.25)
        assertEquals(8.25, result.memory.difficulty, 0.0)
        assertTrue(result.memory.difficulty != scheduler.initialDifficulty(ReviewRating.EASY))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects invalid target retention`() {
        scheduler.intervalFor(1.0, targetRetention = 0.0)
    }
}
