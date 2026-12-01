package com.ankigamified.domain.gamification

import com.ankigamified.domain.fsrs.ReviewRating
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GamificationEngineTest {
    private val engine = GamificationEngine()

    @Test
    fun `correct quick review combines difficulty combo and speed`() {
        val result = engine.calculateXp(globalDifficulty = 8.0, rating = ReviewRating.GOOD, responseTimeMs = 4_999, previousStreak = 4)
        assertEquals(26, result.baseXp)
        assertEquals(5, result.combo.streak)
        assertEquals(1.5, result.combo.multiplier, 0.0)
        assertEquals(1.5, result.speedMultiplier, 0.0)
        assertEquals(59, result.earnedXp)
    }

    @Test
    fun `combo grows to x3 and caps there`() {
        assertEquals(1.1, engine.comboAfter(ReviewRating.GOOD, 0).multiplier, 1e-12)
        assertEquals(3.0, engine.comboAfter(ReviewRating.EASY, 100).multiplier, 0.0)
    }

    @Test
    fun `again resets combo and never receives speed bonus`() {
        val result = engine.calculateXp(globalDifficulty = 5.0, rating = ReviewRating.AGAIN, responseTimeMs = 100, previousStreak = 18)
        assertEquals(0, result.combo.streak)
        assertEquals(1.0, result.combo.multiplier, 0.0)
        assertEquals(1.0, result.speedMultiplier, 0.0)
        assertEquals(20, result.earnedXp)
    }

    @Test
    fun `speed bonus cutoff is strictly under five seconds`() {
        val fast = engine.calculateXp(5.0, ReviewRating.HARD, 4_999, 0)
        val boundary = engine.calculateXp(5.0, ReviewRating.HARD, 5_000, 0)
        assertTrue(fast.earnedXp > boundary.earnedXp)
        assertEquals(1.0, boundary.speedMultiplier, 0.0)
    }

    @Test
    fun `difficulty increases base xp`() {
        assertTrue(engine.calculateXp(9.0, ReviewRating.GOOD, 8_000, 0).baseXp >
            engine.calculateXp(2.0, ReviewRating.GOOD, 8_000, 0).baseXp)
    }

    @Test
    fun `mastery tiers follow weighted score thresholds`() {
        assertEquals(MasteryTier.NONE, MasteryTier.fromWeightedScore(24.99))
        assertEquals(MasteryTier.BRONZE, MasteryTier.fromWeightedScore(25.0))
        assertEquals(MasteryTier.SILVER, MasteryTier.fromWeightedScore(75.0))
        assertEquals(MasteryTier.GOLD, MasteryTier.fromWeightedScore(150.0))
        assertEquals(MasteryTier.PLATINUM, MasteryTier.fromWeightedScore(300.0))
        assertEquals(MasteryTier.DIAMOND, MasteryTier.fromWeightedScore(500.0))
    }
}
