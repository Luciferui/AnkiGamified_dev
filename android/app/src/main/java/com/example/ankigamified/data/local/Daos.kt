package com.example.ankigamified.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface DeckDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(deck: DeckEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertAll(decks: List<DeckEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertMembers(members: List<DeckMemberEntity>)
    @Query("SELECT * FROM decks ORDER BY title COLLATE NOCASE") suspend fun all(): List<DeckEntity>
}

@Dao
interface DeckMemberDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertAll(members: List<DeckMemberEntity>)
    @Query("SELECT * FROM deck_members WHERE user_id = :userId") suspend fun forUser(userId: String): List<DeckMemberEntity>
    @Query("SELECT * FROM deck_members WHERE deck_id = :deckId AND user_id = :userId") suspend fun get(deckId: String, userId: String): DeckMemberEntity?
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
    @Query("SELECT COUNT(*) FROM cards WHERE deck_id = :deckId AND status = 'active'") suspend fun activeCount(deckId: String): Int
    @Query("SELECT * FROM cards WHERE deck_id = :deckId AND status = 'active' ORDER BY global_difficulty DESC, total_reviews DESC LIMIT :limit")
    suspend fun mostDifficult(deckId: String, limit: Int = 5): List<CardEntity>
    @Query("SELECT anki_note_guid FROM cards WHERE deck_id = :deckId AND anki_note_guid IN (:guids)")
    suspend fun existingAnkiGuids(deckId: String, guids: List<String>): List<String>
    @Query("SELECT * FROM cards WHERE deck_id = :deckId AND anki_note_guid IS NOT NULL")
    suspend fun existingAnkiCards(deckId: String): List<CardEntity>
}

@Dao
interface UserCardStateDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertAll(states: List<UserCardStateEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsert(state: UserCardStateEntity)
    @Query("SELECT * FROM user_card_states WHERE user_id = :userId AND card_id IN (:cardIds)") suspend fun forCards(userId: String, cardIds: List<String>): List<UserCardStateEntity>
    @Query("""SELECT c.id AS cardId, c.deck_id AS deckId, c.card_type AS cardType, c.front_json AS frontJson, c.back_json AS backJson,
        c.global_difficulty AS globalDifficulty, COALESCE(u.state, 'new') AS state, COALESCE(u.stability, 0.0) AS stability,
        COALESCE(u.difficulty, c.global_difficulty) AS difficulty, COALESCE(u.reps, 0) AS reps, COALESCE(u.due_at, 0) AS dueAt
        FROM cards c LEFT JOIN user_card_states u ON u.card_id = c.id AND u.user_id = :userId
        WHERE c.deck_id = :deckId AND COALESCE(u.due_at, 0) <= :now AND c.status = 'active'
        ORDER BY COALESCE(u.due_at, 0) ASC, COALESCE(u.stability, 0.0) ASC, c.global_difficulty DESC""")
    suspend fun dueQueue(userId: String, deckId: String, now: Long): List<DueCardRow>
    @Query("""SELECT c.id AS cardId, c.deck_id AS deckId, c.card_type AS cardType, c.front_json AS frontJson, c.back_json AS backJson,
        c.global_difficulty AS globalDifficulty, COALESCE(u.state, 'new') AS state, COALESCE(u.stability, 0.0) AS stability,
        COALESCE(u.difficulty, c.global_difficulty) AS difficulty, COALESCE(u.reps, 0) AS reps, COALESCE(u.due_at, 0) AS dueAt
        FROM cards c LEFT JOIN user_card_states u ON u.card_id = c.id AND u.user_id = :userId
        WHERE c.deck_id = :deckId AND c.status = 'active'
        ORDER BY COALESCE(u.due_at, 0) ASC, COALESCE(u.stability, 0.0) ASC, c.global_difficulty DESC""")
    suspend fun allActiveQueue(userId: String, deckId: String): List<DueCardRow>
    @Query("SELECT COUNT(*) FROM cards c LEFT JOIN user_card_states u ON u.card_id = c.id AND u.user_id = :userId WHERE c.deck_id = :deckId AND c.status = 'active' AND COALESCE(u.due_at, 0) <= :now") suspend fun dueCount(userId: String, deckId: String, now: Long): Int
    @Query("SELECT COUNT(*) FROM cards c LEFT JOIN user_card_states u ON u.card_id = c.id AND u.user_id = :userId WHERE c.deck_id = :deckId AND c.status = 'active' AND COALESCE(u.reps, 0) = 0") suspend fun newCount(userId: String, deckId: String): Int
    @Query("SELECT COUNT(*) FROM cards c JOIN user_card_states u ON u.card_id = c.id AND u.user_id = :userId WHERE c.deck_id = :deckId AND c.status = 'active' AND u.reps > 0") suspend fun reviewedCount(userId: String, deckId: String): Int
    @Query("""SELECT COUNT(*) FROM user_card_states WHERE user_id = :userId AND deck_id = :deckId
        AND reps > 0 AND stability > 0 AND last_reviewed_at IS NOT NULL
        AND MAX(0.0, (:now - last_reviewed_at) / 86400000.0) <= stability""")
    suspend fun masteredCount(userId: String, deckId: String, now: Long): Int
}

@Dao
interface ReviewLogDao {
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insert(log: ReviewLogEntity)
    @Query("SELECT * FROM review_logs WHERE sync_status = 'PENDING_PUSH' ORDER BY reviewed_at ASC LIMIT :limit") suspend fun pending(limit: Int = 500): List<ReviewLogEntity>
    @Query("SELECT * FROM review_logs WHERE deck_id = :deckId AND sync_status = 'PENDING_PUSH' ORDER BY reviewed_at ASC LIMIT :limit") suspend fun pending(deckId: String, limit: Int): List<ReviewLogEntity>
    @Query("SELECT * FROM review_logs WHERE id = :id") suspend fun getById(id: String): ReviewLogEntity?
    @Query("SELECT COUNT(*) FROM review_logs WHERE deck_id = :deckId AND sync_status = 'PENDING_PUSH'") suspend fun pendingCount(deckId: String): Int
    @Query("UPDATE review_logs SET sync_status = 'SYNCED' WHERE id IN (:ids)") suspend fun markSynced(ids: List<String>)
}

@Dao
interface PendingCardMutationDao {
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insert(mutation: PendingCardMutationEntity)
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertAll(mutations: List<PendingCardMutationEntity>)
    @Query("SELECT * FROM pending_card_mutations WHERE deck_id = :deckId AND sync_status = 'PENDING_PUSH' ORDER BY created_at ASC") suspend fun pending(deckId: String): List<PendingCardMutationEntity>
    @Query("UPDATE pending_card_mutations SET sync_status = 'SYNCED' WHERE id IN (:ids)") suspend fun markSynced(ids: List<String>)
    @Query("SELECT COUNT(*) FROM pending_card_mutations WHERE deck_id = :deckId AND sync_status = 'PENDING_PUSH'") suspend fun pendingCount(deckId: String): Int
}

@Dao
interface SyncDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putCursor(cursor: SyncCursorEntity)
    @Query("SELECT * FROM sync_cursors WHERE deck_id = :deckId") suspend fun cursor(deckId: String): SyncCursorEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertMedia(media: LocalMediaEntity)
    @Query("SELECT * FROM local_media WHERE uploaded = 0") suspend fun pendingMedia(): List<LocalMediaEntity>
    @Query("UPDATE local_media SET uploaded = 1 WHERE fileName = :fileName") suspend fun markMediaUploaded(fileName: String)
}
