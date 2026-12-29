package com.example.ankigamified.domain.fsrs

import kotlin.math.exp
import kotlin.math.pow

enum class ReviewRating(val value: Int) {
    AGAIN(1), HARD(2), GOOD(3), EASY(4),
}

enum class CardReviewState { NEW, LEARNING, REVIEW, RELEARNING }

data class MemoryState(
    val state: CardReviewState = CardReviewState.NEW,
    val stability: Double = 0.0,
    val difficulty: Double = 5.0,
    val reps: Int = 0,
    val lapses: Int = 0,
)

data class ScheduledReview(
    val memory: MemoryState,
    val retrievabilityBeforeReview: Double,
    val intervalDays: Double,
)

/** Deterministic FSRS-5 scheduler. It deliberately adds no fuzz to the calculated intervals. */
class FsrsScheduler(
    val requestRetention: Double = DEFAULT_RETENTION,
    val maximumIntervalDays: Double = DEFAULT_MAX_INTERVAL_DAYS,
    val enableShortTerm: Boolean = true,
) {
    init {
        require(requestRetention.isFinite() && requestRetention in 0.0..1.0 && requestRetention > 0.0) {
            "requestRetention must be in (0, 1]"
        }
        require(maximumIntervalDays.isFinite() && maximumIntervalDays > 0.0)
    }

    /** FSRS-4.5/5 forgetting curve; at t=S this returns exactly the requested 0.90 baseline. */
    fun retrievability(elapsedDays: Double, stability: Double): Double {
        require(elapsedDays.isFinite() && elapsedDays >= 0.0) { "elapsedDays must be finite and non-negative" }
        require(stability.isFinite() && stability > 0.0) { "stability must be finite and positive" }
        return (1.0 + FACTOR * elapsedDays / stability).pow(DECAY)
    }

    /** Initial stability S0(G), using the 19 FSRS-5 default weights. */
    fun initialStability(rating: ReviewRating): Double = weights[rating.value - 1]

    /** Official FSRS-5 D0(G); new personal cards are seeded from globalDifficulty instead. */
    fun initialDifficulty(rating: ReviewRating): Double =
        (weights[4] - exp(weights[5] * (rating.value - 1)) + 1.0).coerceIn(MIN_DIFFICULTY, MAX_DIFFICULTY)

    /** Optimal interval I(S, r), returned in fractional days without random fuzz. */
    fun intervalFor(stability: Double, targetRetention: Double = requestRetention): Double {
        require(stability.isFinite() && stability > 0.0) { "stability must be finite and positive" }
        require(targetRetention.isFinite() && targetRetention > 0.0 && targetRetention <= 1.0) {
            "targetRetention must be in (0, 1]"
        }
        if (targetRetention == 1.0) return 0.0
        return (stability / FACTOR * (targetRetention.pow(1.0 / DECAY) - 1.0))
            .coerceIn(0.0, maximumIntervalDays)
    }

    fun review(
        current: MemoryState,
        rating: ReviewRating,
        globalDifficulty: Double,
        elapsedDays: Double = 0.0,
        targetRetention: Double = requestRetention,
    ): ScheduledReview {
        require(elapsedDays.isFinite() && elapsedDays >= 0.0) { "elapsedDays must be finite and non-negative" }
        require(globalDifficulty.isFinite()) { "globalDifficulty must be finite" }
        require(current.difficulty.isFinite()) { "difficulty must be finite" }
        require(current.stability.isFinite()) { "stability must be finite" }
        require(current.reps >= 0 && current.lapses >= 0)

        val globalD = globalDifficulty.coerceIn(MIN_DIFFICULTY, MAX_DIFFICULTY)
        val isNew = current.state == CardReviewState.NEW || current.stability <= 0.0 || current.reps == 0
        val previousStability = if (isNew) 0.0 else current.stability.coerceAtLeast(MIN_STABILITY)
        val retrievability = if (isNew) 1.0 else retrievability(elapsedDays, previousStability)

        val nextDifficulty: Double
        val nextStability: Double
        if (isNew) {
            // Community-seeded D0 replaces FSRS' rating-only initial difficulty.
            nextDifficulty = globalD
            // Keep official S0(G), then make community difficulty visible on the first interval.
            nextStability = initialStability(rating) * communityStabilityScale(globalD)
        } else {
            nextDifficulty = nextDifficulty(current.difficulty, rating)
            nextStability = if (enableShortTerm && elapsedDays == 0.0) {
                previousStability * exp(weights[17] * (rating.value - 3 + weights[18]))
            } else if (rating == ReviewRating.AGAIN) {
                nextForgetStability(current.difficulty, previousStability, retrievability)
            } else {
                nextRecallStability(current.difficulty, previousStability, retrievability, rating)
            }
        }

        val safeStability = nextStability.coerceAtLeast(MIN_STABILITY)
        val isLearningStep = isNew || current.state == CardReviewState.LEARNING || current.state == CardReviewState.RELEARNING
        val nextMemory = MemoryState(
            state = if (rating == ReviewRating.AGAIN || (isLearningStep && rating == ReviewRating.HARD)) {
                CardReviewState.RELEARNING
            } else {
                CardReviewState.REVIEW
            },
            stability = safeStability,
            difficulty = nextDifficulty.coerceIn(MIN_DIFFICULTY, MAX_DIFFICULTY),
            reps = current.reps + 1,
            lapses = current.lapses + if (rating == ReviewRating.AGAIN) 1 else 0,
        )
        val fsrsInterval = intervalFor(safeStability, targetRetention)
        // Base learning-step intervals for new cards: 5 min -> 1h -> 5h -> 24h.
        // Ongoing learning/relearning cards keep 5 min (Again) and 1h (Hard),
        // while Good and Easy graduate to FSRS. The FSRS memory update is still recorded.
        val scheduledInterval = when {
            isNew -> when (rating) {
                ReviewRating.AGAIN -> LEARNING_AGAIN_INTERVAL_DAYS
                ReviewRating.HARD -> LEARNING_HARD_INTERVAL_DAYS
                ReviewRating.GOOD -> NEW_GOOD_INTERVAL_DAYS
                ReviewRating.EASY -> NEW_EASY_INTERVAL_DAYS
            }
            isLearningStep && rating == ReviewRating.AGAIN -> LEARNING_AGAIN_INTERVAL_DAYS
            isLearningStep && rating == ReviewRating.HARD -> LEARNING_HARD_INTERVAL_DAYS
            else -> fsrsInterval
        }
        return ScheduledReview(nextMemory, retrievability, scheduledInterval)
    }

    /** Returns the button preview intervals in rating order, before a response is recorded. */
    fun previewIntervals(
        current: MemoryState,
        globalDifficulty: Double,
        elapsedDays: Double = 0.0,
        targetRetention: Double = requestRetention,
    ): Map<ReviewRating, Double> = ReviewRating.entries.associateWith { rating ->
        review(current, rating, globalDifficulty, elapsedDays, targetRetention).intervalDays
    }

    /** Bounded community factor: global D=5 leaves S0 intact; harder cards get shorter first intervals. */
    private fun communityStabilityScale(globalDifficulty: Double): Double =
        ((11.0 - globalDifficulty) / 6.0).coerceIn(0.5, 1.5)

    private fun nextDifficulty(difficulty: Double, rating: ReviewRating): Double {
        val d = difficulty.coerceIn(MIN_DIFFICULTY, MAX_DIFFICULTY)
        val delta = -weights[6] * (rating.value - 3)
        val damped = d + delta * (10.0 - d) / 9.0
        val easyInitialDifficulty = initialDifficulty(ReviewRating.EASY)
        return (weights[7] * easyInitialDifficulty + (1.0 - weights[7]) * damped)
            .coerceIn(MIN_DIFFICULTY, MAX_DIFFICULTY)
    }

    private fun nextRecallStability(
        difficulty: Double,
        stability: Double,
        retrievability: Double,
        rating: ReviewRating,
    ): Double {
        val hardPenalty = if (rating == ReviewRating.HARD) weights[15] else 1.0
        val easyBonus = if (rating == ReviewRating.EASY) weights[16] else 1.0
        val increment = exp(weights[8]) * (11.0 - difficulty) * stability.pow(-weights[9]) *
            (exp(weights[10] * (1.0 - retrievability)) - 1.0) * hardPenalty * easyBonus
        return stability * (1.0 + increment)
    }

    private fun nextForgetStability(difficulty: Double, stability: Double, retrievability: Double): Double =
        weights[11] * difficulty.coerceIn(MIN_DIFFICULTY, MAX_DIFFICULTY).pow(-weights[12]) *
            ((stability + 1.0).pow(weights[13]) - 1.0) * exp(weights[14] * (1.0 - retrievability))

    companion object {
        const val DECAY = -0.5
        const val FACTOR = 19.0 / 81.0
        const val DEFAULT_RETENTION = 0.90
        const val DEFAULT_MAX_INTERVAL_DAYS = 36_500.0
        const val LEARNING_AGAIN_INTERVAL_DAYS = 5.0 / (24.0 * 60.0)
        const val LEARNING_HARD_INTERVAL_DAYS = 1.0 / 24.0
        const val NEW_GOOD_INTERVAL_DAYS = 5.0 / 24.0
        const val NEW_EASY_INTERVAL_DAYS = 1.0
        const val MIN_DIFFICULTY = 1.0
        const val MAX_DIFFICULTY = 10.0
        const val MIN_STABILITY = 0.001

        // FSRS-5 default parameters w0..w18 from open-spaced-repetition.
        val DEFAULT_WEIGHTS: List<Double> = listOf(
            0.40255, 1.18385, 3.173, 15.69105, 7.1949, 0.5345, 1.4604,
            0.0046, 1.54575, 0.1192, 1.01925, 1.9395, 0.11, 0.29605,
            2.2698, 0.2315, 2.9898, 0.51655, 0.6621,
        )

        private val weights get() = DEFAULT_WEIGHTS
    }
}
