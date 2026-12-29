package com.example.ankigamified.data.local

import androidx.room.Entity
import androidx.room.ColumnInfo
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "decks", indices = [Index(value = ["owner_id"])])
data class DeckEntity(
    @PrimaryKey val id: String,
    val title: String,
    val description: String = "",
    @ColumnInfo(name = "owner_id")
    val ownerId: String,
    @ColumnInfo(name = "invite_code")
    val inviteCode: String = "",
    @ColumnInfo(name = "is_public")
    val isPublic: Boolean = false,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,
)

@Entity(tableName = "deck_members", primaryKeys = ["deck_id", "user_id"])
data class DeckMemberEntity(
    @ColumnInfo(name = "deck_id") val deckId: String,
    @ColumnInfo(name = "user_id") val userId: String,
    val role: String = "editor",
    @ColumnInfo(name = "daily_goal")
    val dailyGoal: Int = 20,
    @ColumnInfo(name = "current_streak")
    val currentStreak: Int = 0,
    @ColumnInfo(name = "longest_streak")
    val longestStreak: Int = 0,
    @ColumnInfo(name = "last_studied_date")
    val lastStudiedDate: String? = null,
    @ColumnInfo(name = "joined_at")
    val joinedAt: Long,
)

@Entity(tableName = "cards", indices = [Index(value = ["deck_id", "updated_at"]), Index("deck_id")])
data class CardEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "deck_id") val deckId: String,
    @ColumnInfo(name = "author_id")
    val authorId: String? = null,
    @ColumnInfo(name = "anki_note_guid")
    val ankiNoteGuid: String? = null,
    @ColumnInfo(name = "card_type")
    val cardType: String = "basic",
    @ColumnInfo(name = "front_json")
    val frontJson: String,
    @ColumnInfo(name = "back_json")
    val backJson: String,
    @ColumnInfo(name = "tags")
    val tagsJson: String = "[]",
    @ColumnInfo(name = "global_difficulty")
    val globalDifficulty: Double = 5.0,
    @ColumnInfo(name = "total_reviews")
    val totalReviews: Int = 0,
    @ColumnInfo(name = "difficulty_sum")
    val difficultySum: Double = 0.0,
    val status: String = "active",
    @ColumnInfo(name = "flag_count")
    val flagCount: Int = 0,
    val version: Int = 1,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,
)

@Entity(
    tableName = "user_card_states",
    primaryKeys = ["user_id", "card_id"],
    indices = [Index(value = ["user_id", "deck_id", "due_at"]), Index(value = ["deck_id", "user_id"])],
)
data class UserCardStateEntity(
    @ColumnInfo(name = "user_id") val userId: String,
    @ColumnInfo(name = "card_id") val cardId: String,
    @ColumnInfo(name = "deck_id") val deckId: String,
    val state: String = "new",
    val stability: Double = 0.0,
    val difficulty: Double = 5.0,
    val reps: Int = 0,
    val lapses: Int = 0,
    @ColumnInfo(name = "interval_days") val intervalDays: Double = 0.0,
    @ColumnInfo(name = "due_at") val dueAt: Long,
    @ColumnInfo(name = "last_reviewed_at") val lastReviewedAt: Long? = null,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

enum class SyncStatus { SYNCED, PENDING_PUSH }

@Entity(
    tableName = "review_logs",
    indices = [Index(value = ["deck_id", "user_id", "reviewed_at"]), Index("card_id"), Index("sync_status")],
)
data class ReviewLogEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "user_id") val userId: String,
    @ColumnInfo(name = "card_id") val cardId: String,
    @ColumnInfo(name = "deck_id") val deckId: String,
    val rating: Int,
    @ColumnInfo(name = "response_time_ms")
    val responseTimeMs: Int,
    @ColumnInfo(name = "combo_count")
    val comboCount: Int = 0,
    @ColumnInfo(name = "xp_earned")
    val xpEarned: Int = 0,
    @ColumnInfo(name = "scheduled_days")
    val scheduledDays: Double = 0.0,
    @ColumnInfo(name = "elapsed_days")
    val elapsedDays: Double = 0.0,
    @ColumnInfo(name = "reviewed_at")
    val reviewedAt: Long,
    @ColumnInfo(name = "sync_status")
    val syncStatus: SyncStatus = SyncStatus.PENDING_PUSH,
)

@Entity(tableName = "pending_card_mutations", indices = [Index(value = ["deck_id", "sync_status"])])
data class PendingCardMutationEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "deck_id")
    val deckId: String,
    @ColumnInfo(name = "card_id")
    val cardId: String,
    @ColumnInfo(name = "payload_json")
    val payloadJson: String,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "sync_status")
    val syncStatus: SyncStatus = SyncStatus.PENDING_PUSH,
)

@Entity(tableName = "sync_cursors")
data class SyncCursorEntity(@PrimaryKey @ColumnInfo(name = "deck_id") val deckId: String, @ColumnInfo(name = "last_synced_at") val lastSyncedAt: Long)

@Entity(tableName = "local_media", indices = [Index("uploaded")])
data class LocalMediaEntity(
    @PrimaryKey val fileName: String,
    val localPath: String,
    val uploaded: Boolean = false,
    val contentType: String = "application/octet-stream",
)

data class DueCardRow(
    val cardId: String,
    val deckId: String,
    val cardType: String,
    val frontJson: String,
    val backJson: String,
    val globalDifficulty: Double,
    val state: String,
    val stability: Double,
    val difficulty: Double,
    val reps: Int,
    val dueAt: Long,
)

data class DeckLocalStats(val totalCards: Int, val dueCards: Int, val newCards: Int, val reviewedCards: Int, val flaggedCards: Int)

data class DeckCardTypeCounts(
    val newCount: Int,
    val learningCount: Int,
    val reviewCount: Int,
    val relearningCount: Int,
)
