package com.example.ankigamified.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface DeckDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(deck: DeckEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertMembers(members: List<DeckMemberEntity>)
    @Query("SELECT * FROM decks ORDER BY title COLLATE NOCASE") suspend fun all(): List<DeckEntity>
}

@Dao
interface CardDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertAll(cards: List<CardEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(card: CardEntity)
    @Query("SELECT * FROM cards WHERE id = :id") suspend fun get(id: String): CardEntity?
    @Query("UPDATE cards SET global_difficulty = :difficulty, total_reviews = :totalReviews, status = :status, version = :version, updated_at = :updatedAt WHERE id = :id")
    suspend fun updateServerFields(id: String, difficulty: Double, totalReviews: Int, status: String, version: Int, updatedAt: Long)
    @Query("SELECT COUNT(*) FROM cards WHERE deck_id = :deckId AND status = 'flagged'") suspend fun flaggedCount(deckId: String): Int
    @Query("SELECT * FROM cards WHERE deck_id = :deckId AND status = 'flagged' ORDER BY updated_at DESC") suspend fun flagged(deckId: String): List<CardEntity>
    @Query("SELECT COUNT(*) FROM cards WHERE deck_id = :deckId") suspend fun count(deckId: String): Int
}

@Dao
interface UserCardStateDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertAll(states: List<UserCardStateEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(state: UserCardStateEntity)
    @Query("SELECT * FROM user_card_states WHERE user_id = :userId AND card_id IN (:cardIds)") suspend fun forCards(userId: String, cardIds: List<String>): List<UserCardStateEntity>
    @Query("""SELECT c.id AS cardId, c.deck_id AS deckId, c.front_json AS frontJson, c.back_json AS backJson,
        c.global_difficulty AS globalDifficulty, u.state AS state, u.stability AS stability,
        u.difficulty AS difficulty, u.reps AS reps, u.due_at AS dueAt
        FROM user_card_states u JOIN cards c ON c.id = u.card_id
        WHERE u.user_id = :userId AND u.deck_id = :deckId AND u.due_at <= :now AND c.status = 'active'
        ORDER BY u.due_at ASC, u.stability ASC, c.global_difficulty DESC""")
    suspend fun dueQueue(userId: String, deckId: String, now: Long): List<DueCardRow>
    @Query("SELECT COUNT(*) FROM user_card_states WHERE user_id = :userId AND deck_id = :deckId AND due_at <= :now") suspend fun dueCount(userId: String, deckId: String, now: Long): Int
    @Query("SELECT COUNT(*) FROM user_card_states WHERE user_id = :userId AND deck_id = :deckId AND reps = 0") suspend fun newCount(userId: String, deckId: String): Int
    @Query("SELECT COUNT(*) FROM user_card_states WHERE user_id = :userId AND deck_id = :deckId AND reps > 0") suspend fun reviewedCount(userId: String, deckId: String): Int
}

@Dao
interface ReviewLogDao {
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insert(log: ReviewLogEntity)
    @Query("SELECT * FROM review_logs WHERE sync_status = 'PENDING_PUSH' ORDER BY reviewed_at ASC LIMIT :limit") suspend fun pending(limit: Int = 500): List<ReviewLogEntity>
    @Query("SELECT * FROM review_logs WHERE deck_id = :deckId AND sync_status = 'PENDING_PUSH' ORDER BY reviewed_at ASC LIMIT :limit") suspend fun pending(deckId: String, limit: Int): List<ReviewLogEntity>
    @Query("SELECT * FROM review_logs WHERE id = :id") suspend fun getById(id: String): ReviewLogEntity?
    @Query("UPDATE review_logs SET sync_status = 'SYNCED' WHERE id IN (:ids)") suspend fun markSynced(ids: List<String>)
}

@Dao
interface PendingCardMutationDao {
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insert(mutation: PendingCardMutationEntity)
    @Query("SELECT * FROM pending_card_mutations WHERE deck_id = :deckId AND sync_status = 'PENDING_PUSH' ORDER BY created_at ASC") suspend fun pending(deckId: String): List<PendingCardMutationEntity>
    @Query("UPDATE pending_card_mutations SET sync_status = 'SYNCED' WHERE id IN (:ids)") suspend fun markSynced(ids: List<String>)
}

@Dao
interface SyncDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putCursor(cursor: SyncCursorEntity)
    @Query("SELECT * FROM sync_cursors WHERE deck_id = :deckId") suspend fun cursor(deckId: String): SyncCursorEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertMedia(media: LocalMediaEntity)
    @Query("SELECT * FROM local_media WHERE uploaded = 0") suspend fun pendingMedia(): List<LocalMediaEntity>
    @Query("UPDATE local_media SET uploaded = 1 WHERE fileName = :fileName") suspend fun markMediaUploaded(fileName: String)
}
