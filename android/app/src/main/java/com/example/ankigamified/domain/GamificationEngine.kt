package com.example.ankigamified.domain.gamification

import com.example.ankigamified.domain.fsrs.ReviewRating
import kotlin.math.roundToInt

data class ComboResult(
    val streak: Int,
    val multiplier: Double,
)

data class XpResult(
    val baseXp: Int,
    val combo: ComboResult,
    val speedMultiplier: Double,
    val earnedXp: Int,
)

enum class MasteryTier(val minimumWeightedScore: Double) {
    NONE(0.0),
    BRONZE(25.0),
    SILVER(75.0),
    GOLD(150.0),
    PLATINUM(300.0),
    DIAMOND(500.0),
    ;

    companion object {
        fun fromWeightedScore(score: Double): MasteryTier {
            require(score.isFinite() && score >= 0.0) { "weighted mastery score must be finite and non-negative" }
            return entries.lastOrNull { score >= it.minimumWeightedScore } ?: NONE
        }
    }
}

/** Pure, deterministic XP, no clock or network access. */
class GamificationEngine(
    private val fastAnswerThresholdMs: Long = 5_000,
    private val speedBonusMultiplier: Double = 1.5,
    private val maximumComboMultiplier: Double = 3.0,
    private val multiplierPerComboStep: Double = 0.1,
) {
    init {
        require(fastAnswerThresholdMs > 0)
        require(speedBonusMultiplier >= 1.0 && speedBonusMultiplier.isFinite())
        require(maximumComboMultiplier >= 1.0 && maximumComboMultiplier.isFinite())
        require(multiplierPerComboStep > 0.0 && multiplierPerComboStep.isFinite())
    }

    fun comboAfter(rating: ReviewRating, previousStreak: Int): ComboResult {
        require(previousStreak >= 0)
        val streak = if (rating == ReviewRating.AGAIN) 0 else previousStreak + 1
        val multiplier = (1.0 + streak * multiplierPerComboStep).coerceAtMost(maximumComboMultiplier)
        return ComboResult(streak, multiplier)
    }

    /** Base XP grows with community card difficulty; only correct fast answers get the speed bonus. */
    fun calculateXp(
        globalDifficulty: Double,
        rating: ReviewRating,
        responseTimeMs: Long,
        previousStreak: Int,
    ): XpResult {
        require(globalDifficulty.isFinite()) { "globalDifficulty must be finite" }
        require(responseTimeMs >= 0) { "responseTimeMs must be non-negative" }
        val difficulty = globalDifficulty.coerceIn(1.0, 10.0)
        val base = (10.0 + 2.0 * difficulty).roundToInt()
        val combo = comboAfter(rating, previousStreak)
        val speed = if (rating != ReviewRating.AGAIN && responseTimeMs < fastAnswerThresholdMs) {
            speedBonusMultiplier
        } else {
            1.0
        }
        return XpResult(base, combo, speed, (base * combo.multiplier * speed).roundToInt())
    }
}
