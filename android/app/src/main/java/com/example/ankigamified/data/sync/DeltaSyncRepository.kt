package com.example.ankigamified.data.sync

import androidx.room.withTransaction
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import android.content.Context
import com.example.ankigamified.data.local.AppDatabase
import com.example.ankigamified.data.local.CardEntity
import com.example.ankigamified.data.local.DeckLocalStats
import com.example.ankigamified.data.local.LocalMediaEntity
import com.example.ankigamified.data.local.PendingCardMutationEntity
import com.example.ankigamified.data.local.ReviewLogEntity
import com.example.ankigamified.data.local.SyncCursorEntity
import com.example.ankigamified.data.local.SyncStatus
import com.example.ankigamified.data.local.UserCardStateEntity
import com.example.ankigamified.BuildConfig
import com.example.ankigamified.data.remote.CardDto
import com.example.ankigamified.data.remote.RemoteStateDto
import com.example.ankigamified.data.remote.ReviewDto
import com.example.ankigamified.data.remote.SupabaseRemoteDataSource
import com.example.ankigamified.data.remote.SyncDeltaRequest
import com.example.ankigamified.data.remote.UserCardStateDto
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.time.Instant
import java.util.UUID
import java.util.concurrent.TimeUnit

class DeltaSyncRepository(
    private val context: Context,
    private val database: AppDatabase,
    private val remote: SupabaseRemoteDataSource,
    private val userId: String,
    private val scheduleWork: Boolean = true,
) {
    suspend fun recordReview(log: ReviewLogEntity, state: UserCardStateEntity) {
        require(log.syncStatus == SyncStatus.PENDING_PUSH)
        database.withTransaction {
            database.reviewLogDao().insert(log)
            database.userCardStateDao().upsert(state)
        }
        if (scheduleWork) enqueue(context)
    }

    suspend fun recordCardMutation(card: CardEntity, payloadJson: String) {
        recordCardMutations(listOf(card to payloadJson), emptyList())
    }

    suspend fun recordCardMutations(cards: List<Pair<CardEntity, String>>, states: List<UserCardStateEntity>) {
        if (cards.isEmpty()) return
        database.withTransaction {
            database.cardDao().upsertAll(cards.map { it.first })
            database.userCardStateDao().upsertAll(states)
            database.pendingCardMutationDao().insertAll(cards.map { (card, payloadJson) ->
                PendingCardMutationEntity(
                    id = UUID.randomUUID().toString(), deckId = card.deckId, cardId = card.id,
                    payloadJson = payloadJson, createdAt = System.currentTimeMillis(),
                )
            })
        }
        if (scheduleWork) enqueue(context)
    }

    suspend fun localStats(userId: String, deckId: String): DeckLocalStats {
        val now = System.currentTimeMillis()
        val stateDao = database.userCardStateDao()
        return DeckLocalStats(
            totalCards = database.cardDao().count(deckId),
            dueCards = stateDao.dueCount(userId, deckId, now),
            newCards = stateDao.newCount(userId, deckId),
            reviewedCards = stateDao.reviewedCount(userId, deckId),
            flaggedCards = database.cardDao().flaggedCount(deckId),
        )
    }

    suspend fun syncDeck(deckId: String) {
        // Media always arrives before cards that reference it.
        database.syncDao().pendingMedia().forEach { media ->
            val file = File(media.localPath)
            check(file.exists()) { "Local media is missing: ${media.fileName}" }
            remote.uploadMedia(file, media.fileName, media.contentType)
            database.syncDao().markMediaUploaded(media.fileName)
        }

        val mutations = database.pendingCardMutationDao().pending(deckId)
        mutations.forEach { mutation ->
            try {
                remote.uploadCard(mutation.payloadJson)
            } catch (error: ClientRequestException) {
                val body = runCatching { error.response.bodyAsText() }.getOrDefault("")
                if (error.response.status == HttpStatusCode.Conflict &&
                    (body.contains("23503") || body.contains("cards_author_id_fkey"))
                ) {
                    // Recover if an offline mutation references an author whose profile was deleted.
                    remote.uploadCard(reassignAuthor(mutation.payloadJson, userId))
                } else {
                    throw error
                }
            }
            database.pendingCardMutationDao().markSynced(listOf(mutation.id))
        }

        val cursor = database.syncDao().cursor(deckId)?.lastSyncedAt ?: 0L
        var pullSince = cursor
        var pendingReviews: List<ReviewLogEntity>
        var response: com.example.ankigamified.data.remote.SyncDeltaResponse
        do {
            pendingReviews = database.reviewLogDao().pendingForUser(userId, deckId, 500)
            val states = if (pendingReviews.isEmpty()) emptyList() else
                database.userCardStateDao().forCards(userId, pendingReviews.map { it.cardId }.distinct())
            response = remote.syncDelta(
                SyncDeltaRequest(
                    deckId = deckId,
                    since = pullSince.toIso(),
                    reviews = pendingReviews.map(ReviewLogEntity::toDto),
                    states = states.map(UserCardStateEntity::toDto),
                ),
            )
            if (pendingReviews.isNotEmpty()) {
                database.reviewLogDao().markSynced(pendingReviews.map { it.id })
            }
            database.withTransaction {
                database.cardDao().upsertAll(response.cards.map(CardDto::toEntity))
                database.userCardStateDao().upsertAll(response.states.map(RemoteStateDto::toEntity))
                database.syncDao().putCursor(SyncCursorEntity(deckId, response.serverTime.toEpochMillis()))
            }
            pullSince = response.serverTime.toEpochMillis()
        } while (pendingReviews.size == 500)

        // A successful RPC confirms the idempotent review inserts and state upserts.
    }

    suspend fun cacheMedia(fileName: String): File = remote.downloadMedia(fileName, File(context.cacheDir, "card-media"))

    suspend fun registerLocalMedia(file: File, contentType: String): String {
        val hash = file.inputStream().use { input ->
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(8192)
            while (true) { val read = input.read(buffer); if (read < 0) break; digest.update(buffer, 0, read) }
            digest.digest().joinToString("") { "%02x".format(it) }
        }
        val extension = file.extension.lowercase().takeIf { it.matches(Regex("[a-z0-9]{1,10}")) } ?: "bin"
        val target = File(context.filesDir, "card-media/$hash.$extension")
        target.parentFile?.mkdirs()
        if (!target.exists()) file.copyTo(target)
        database.syncDao().upsertMedia(LocalMediaEntity("$hash.$extension", target.absolutePath, false, contentType))
        return "$hash.$extension"
    }

    private fun reassignAuthor(payloadJson: String, fallbackUserId: String): String {
        val obj = Json.parseToJsonElement(payloadJson).jsonObject
        return buildJsonObject {
            obj.forEach { (key, value) ->
                if (key == "author_id") put(key, fallbackUserId) else put(key, value)
            }
            if ("author_id" !in obj) put("author_id", fallbackUserId)
        }.toString()
    }

    companion object {
        fun enqueue(context: Context) {
            val work = OneTimeWorkRequestBuilder<DeltaSyncWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("delta-sync", ExistingWorkPolicy.KEEP, work)
        }

        fun scheduleAutomatic(context: Context) {
            val work = PeriodicWorkRequestBuilder<DeltaSyncWorker>(6, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "delta-sync-periodic", androidx.work.ExistingPeriodicWorkPolicy.KEEP, work,
            )
        }
    }
}

internal fun ReviewLogEntity.toDto() = ReviewDto(
    id, cardId, rating, responseTimeMs, comboCount, xpEarned, scheduledDays, elapsedDays, reviewedAt.toIso(),
)

internal fun UserCardStateEntity.toDto() = UserCardStateDto(
    cardId, state, stability, difficulty, reps, lapses, intervalDays, dueAt.toIso(), lastReviewedAt?.toIso(), updatedAt.toIso(),
)

internal fun CardDto.toEntity() = CardEntity(
    id = id, deckId = deckId, authorId = authorId, ankiNoteGuid = ankiNoteGuid, cardType = cardType,
    frontJson = frontJson.toString(), backJson = backJson.toString(), tagsJson = Json.encodeToString(tags),
    globalDifficulty = globalDifficulty, totalReviews = totalReviews, difficultySum = difficultySum,
    status = status, flagCount = flagCount, version = version,
    createdAt = createdAt.toEpochMillis(), updatedAt = updatedAt.toEpochMillis(),
)

internal fun RemoteStateDto.toEntity() = UserCardStateEntity(
    userId, cardId, deckId, state, stability, difficulty, reps, lapses, intervalDays,
    dueAt.toEpochMillis(), lastReviewedAt?.toEpochMillis(), updatedAt.toEpochMillis(),
)

internal fun Long.toIso(): String = Instant.ofEpochMilli(this).toString()
internal fun String.toEpochMillis(): Long = Instant.parse(this).toEpochMilli()

class DeltaSyncWorker(appContext: Context, params: androidx.work.WorkerParameters) : androidx.work.CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result = runCatching {
        val preferences = applicationContext.getSharedPreferences("supabase-session", Context.MODE_PRIVATE)
        val userId = preferences.getString("user_id", null) ?: error("No authenticated user")
        val config = SupabaseRemoteDataSource.sessionConfig(
            applicationContext,
            BuildConfig.SUPABASE_URL,
            BuildConfig.SUPABASE_ANON_KEY,
        )
        val db = androidx.room.Room.databaseBuilder(applicationContext, AppDatabase::class.java, "anki-gamified.db").build()
        val repo = DeltaSyncRepository(applicationContext, db, SupabaseRemoteDataSource(config), userId)
        val memberDeckIds = db.deckMemberDao().forUser(userId).map { it.deckId }.toSet()
        val decks = db.deckDao().all().filter { it.id in memberDeckIds }
        decks.forEach { repo.syncDeck(it.id) }
        db.close()
        Result.success()
    }.getOrElse { if (runAttemptCount < 5) Result.retry() else Result.failure() }
}
