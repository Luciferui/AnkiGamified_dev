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
    @Query("DELETE FROM decks WHERE id = :deckId") suspend fun delete(deckId: String)
}

@Dao
interface DeckMemberDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertAll(members: List<DeckMemberEntity>)
    @Query("SELECT * FROM deck_members WHERE user_id = :userId") suspend fun forUser(userId: String): List<DeckMemberEntity>
    @Query("SELECT * FROM deck_members WHERE deck_id = :deckId AND user_id = :userId") suspend fun get(deckId: String, userId: String): DeckMemberEntity?
    @Query("DELETE FROM deck_members WHERE deck_id = :deckId AND user_id = :userId") suspend fun delete(deckId: String, userId: String)
    @Query("DELETE FROM deck_members WHERE user_id = :userId") suspend fun deleteAllForUser(userId: String)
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
    @Query("SELECT COUNT(*) FROM cards WHERE deck_id = :deckId AND status = 'active'") suspend fun count(deckId: String): Int
    @Query("SELECT COUNT(*) FROM cards WHERE deck_id = :deckId AND status = 'active'") suspend fun activeCount(deckId: String): Int
    @Query("SELECT * FROM cards WHERE deck_id = :deckId AND status = 'active' ORDER BY created_at ASC, id ASC")
    suspend fun activeForDeck(deckId: String): List<CardEntity>
    @Query("SELECT * FROM cards WHERE id IN (:ids)")
    suspend fun forIds(ids: List<String>): List<CardEntity>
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
    @Query("DELETE FROM user_card_states WHERE user_id = :userId AND card_id = :cardId") suspend fun delete(userId: String, cardId: String)
    @Query("SELECT * FROM user_card_states WHERE user_id = :userId AND card_id IN (:cardIds)") suspend fun forCards(userId: String, cardIds: List<String>): List<UserCardStateEntity>
    @Query("""SELECT c.id AS cardId, c.deck_id AS deckId, c.card_type AS cardType, c.front_json AS frontJson, c.back_json AS backJson,
        c.global_difficulty AS globalDifficulty, COALESCE(u.state, 'new') AS state, COALESCE(u.stability, 0.0) AS stability,
        COALESCE(u.difficulty, c.global_difficulty) AS difficulty, COALESCE(u.reps, 0) AS reps, COALESCE(u.due_at, 0) AS dueAt
        FROM cards c LEFT JOIN user_card_states u ON u.card_id = c.id AND u.user_id = :userId
        WHERE c.deck_id = :deckId AND COALESCE(u.due_at, 0) <= :now AND c.status = 'active'
        ORDER BY CASE WHEN COALESCE(u.reps, 0) > 0 THEN 0 ELSE 1 END ASC,
            COALESCE(u.due_at, 0) ASC, COALESCE(u.stability, 0.0) ASC,
            c.global_difficulty DESC, c.created_at ASC""")
    suspend fun dueQueue(userId: String, deckId: String, now: Long): List<DueCardRow>
    @Query("""SELECT c.id AS cardId, c.deck_id AS deckId, c.card_type AS cardType, c.front_json AS frontJson, c.back_json AS backJson,
        c.global_difficulty AS globalDifficulty, COALESCE(u.state, 'new') AS state, COALESCE(u.stability, 0.0) AS stability,
        COALESCE(u.difficulty, c.global_difficulty) AS difficulty, COALESCE(u.reps, 0) AS reps, COALESCE(u.due_at, 0) AS dueAt
        FROM cards c LEFT JOIN user_card_states u ON u.card_id = c.id AND u.user_id = :userId
        WHERE c.deck_id = :deckId AND c.status = 'active'
        ORDER BY CASE WHEN COALESCE(u.reps, 0) > 0 THEN 0 ELSE 1 END ASC,
            COALESCE(u.due_at, 0) ASC, COALESCE(u.stability, 0.0) ASC,
            c.global_difficulty DESC, c.created_at ASC""")
    suspend fun allActiveQueue(userId: String, deckId: String): List<DueCardRow>
    @Query("SELECT COUNT(*) FROM cards c LEFT JOIN user_card_states u ON u.card_id = c.id AND u.user_id = :userId WHERE c.deck_id = :deckId AND c.status = 'active' AND COALESCE(u.due_at, 0) <= :now") suspend fun dueCount(userId: String, deckId: String, now: Long): Int
    @Query("SELECT COUNT(*) FROM cards c JOIN user_card_states u ON u.card_id = c.id AND u.user_id = :userId WHERE c.deck_id = :deckId AND c.status = 'active' AND u.reps > 0 AND u.due_at <= :now") suspend fun dueReviewedCount(userId: String, deckId: String, now: Long): Int
    @Query("SELECT COUNT(*) FROM cards c LEFT JOIN user_card_states u ON u.card_id = c.id AND u.user_id = :userId WHERE c.deck_id = :deckId AND c.status = 'active' AND COALESCE(u.reps, 0) = 0") suspend fun newCount(userId: String, deckId: String): Int
    @Query("""SELECT
        COALESCE(SUM(CASE WHEN COALESCE(u.state, 'new') = 'new' THEN 1 ELSE 0 END), 0) AS newCount,
        COALESCE(SUM(CASE WHEN COALESCE(u.state, 'new') = 'learning' THEN 1 ELSE 0 END), 0) AS learningCount,
        COALESCE(SUM(CASE WHEN COALESCE(u.state, 'new') = 'review' THEN 1 ELSE 0 END), 0) AS reviewCount,
        COALESCE(SUM(CASE WHEN COALESCE(u.state, 'new') = 'relearning' THEN 1 ELSE 0 END), 0) AS relearningCount
        FROM cards c LEFT JOIN user_card_states u ON u.card_id = c.id AND u.user_id = :userId
        WHERE c.deck_id = :deckId AND c.status = 'active'""")
    suspend fun cardTypeCounts(userId: String, deckId: String): DeckCardTypeCounts
    @Query("SELECT COUNT(*) FROM cards c JOIN user_card_states u ON u.card_id = c.id AND u.user_id = :userId WHERE c.deck_id = :deckId AND c.status = 'active' AND u.reps > 0") suspend fun reviewedCount(userId: String, deckId: String): Int
    @Query("""SELECT COUNT(*) FROM user_card_states u
        JOIN cards c ON c.id = u.card_id
        WHERE u.user_id = :userId AND u.deck_id = :deckId AND c.status = 'active'
        AND u.reps > 0 AND u.stability > 0 AND u.last_reviewed_at IS NOT NULL
        AND MAX(0.0, (:now - u.last_reviewed_at) / 86400000.0) <= u.stability""")
    suspend fun masteredCount(userId: String, deckId: String, now: Long): Int
}

@Dao
interface ReviewLogDao {
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insert(log: ReviewLogEntity)
    @Query("SELECT * FROM review_logs WHERE sync_status = 'PENDING_PUSH' ORDER BY reviewed_at ASC LIMIT :limit") suspend fun pending(limit: Int = 500): List<ReviewLogEntity>
    @Query("SELECT * FROM review_logs WHERE deck_id = :deckId AND sync_status = 'PENDING_PUSH' ORDER BY reviewed_at ASC LIMIT :limit") suspend fun pending(deckId: String, limit: Int): List<ReviewLogEntity>
    @Query("SELECT * FROM review_logs WHERE user_id = :userId AND deck_id = :deckId AND sync_status = 'PENDING_PUSH' ORDER BY reviewed_at ASC LIMIT :limit") suspend fun pendingForUser(userId: String, deckId: String, limit: Int): List<ReviewLogEntity>
    @Query("SELECT * FROM review_logs WHERE id = :id") suspend fun getById(id: String): ReviewLogEntity?
    @Query("SELECT COUNT(*) FROM review_logs WHERE deck_id = :deckId AND sync_status = 'PENDING_PUSH'") suspend fun pendingCount(deckId: String): Int
    @Query("SELECT COUNT(*) FROM review_logs WHERE user_id = :userId AND deck_id = :deckId AND sync_status = 'PENDING_PUSH'") suspend fun pendingCountForUser(userId: String, deckId: String): Int
    @Query("""SELECT COUNT(DISTINCT r.card_id) FROM review_logs r
        WHERE r.user_id = :userId AND r.deck_id = :deckId AND r.reviewed_at >= :dayStart
        AND NOT EXISTS (
            SELECT 1 FROM review_logs earlier
            WHERE earlier.user_id = r.user_id AND earlier.card_id = r.card_id
                AND earlier.reviewed_at < :dayStart
        )""")
    suspend fun newCardsIntroducedSince(userId: String, deckId: String, dayStart: Long): Int
    @Query("DELETE FROM review_logs WHERE id = :id") suspend fun deleteById(id: String)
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
