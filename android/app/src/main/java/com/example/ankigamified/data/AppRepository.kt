package com.example.ankigamified.data

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.example.ankigamified.BuildConfig
import com.example.ankigamified.data.local.AppDatabase
import com.example.ankigamified.data.local.CardEntity
import com.example.ankigamified.data.local.DeckEntity
import com.example.ankigamified.data.local.DeckMemberEntity
import com.example.ankigamified.data.local.DeckLocalStats
import com.example.ankigamified.data.local.ReviewLogEntity
import com.example.ankigamified.data.local.SyncStatus
import com.example.ankigamified.data.local.UserCardStateEntity
import com.example.ankigamified.data.local.PendingCardMutationEntity
import com.example.ankigamified.data.remote.LeaderboardEntry
import com.example.ankigamified.data.remote.GlobalLeaderboardEntry
import com.example.ankigamified.data.remote.CatalogDeckDto
import com.example.ankigamified.data.remote.AuthSessionDto
import com.example.ankigamified.data.remote.CardFlagRequest
import com.example.ankigamified.data.remote.CardDto
import com.example.ankigamified.data.remote.DeckCreateRequest
import com.example.ankigamified.data.remote.DeckDto
import com.example.ankigamified.data.remote.DeckMemberDto
import com.example.ankigamified.data.remote.RemoteStateDto
import com.example.ankigamified.data.remote.SupabaseConfig
import com.example.ankigamified.data.remote.SupabaseRemoteDataSource
import com.example.ankigamified.data.sync.DeltaSyncRepository
import com.example.ankigamified.domain.fsrs.CardReviewState
import com.example.ankigamified.domain.fsrs.MemoryState
import com.example.ankigamified.domain.fsrs.ScheduledReview
import com.ankigamified.parser.AnkiPackageParser
import com.ankigamified.parser.AnkiCardType
import com.ankigamified.parser.importGuid
import com.ankigamified.parser.AnkiParseStage
import com.ankigamified.parser.toJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.File
import java.time.Instant
import java.util.UUID

data class AppSession(val userId: String, val email: String?, val accessToken: String, val refreshToken: String?)

data class DeckSummary(
    val deck: DeckEntity,
    val dueCount: Int,
    val totalCards: Int,
    val masteredCount: Int,
    val streak: Int,
    val pendingCount: Int,
) {
    val masteryProgress: Float get() = if (totalCards == 0) 0f else masteredCount.toFloat() / totalCards
}

data class ReviewCommit(val xp: Int, val combo: Int, val nextState: UserCardStateEntity)

data class CreatedCardInput(
    val deckId: String,
    val type: String,
    val front: String,
    val back: String,
    val tags: List<String>,
    val mediaUris: List<Uri>,
    val answerFields: List<AnswerField> = emptyList(),
)

enum class ApkgImportStage { EXTRACTING, DEDUPLICATING_MEDIA, INSERTING_ROOM, SYNCING, COMPLETED }
data class ApkgImportProgress(val stage: ApkgImportStage, val current: Int = 0, val total: Int = 0)
data class ApkgImportResult(val deckId: String, val importedCards: Int, val skippedDuplicates: Int, val synced: Boolean)

interface LeaderboardDataSource {
    suspend fun loadLeaderboard(deckId: String): List<LeaderboardEntry>
    suspend fun loadMostDifficultCards(deckId: String): List<CardEntity>
    suspend fun loadGlobalLeaderboard(): List<GlobalLeaderboardEntry> = emptyList()
}

interface ExploreDataSource {
    fun currentUserId(): String?
    suspend fun loadDecksCatalog(search: String?): List<CatalogDeckDto>
    suspend fun joinDeckFromCatalog(deckId: String, userId: String): DeckSummary
}

class AppRepository(
    private val context: Context,
    val database: AppDatabase,
    private val remote: SupabaseRemoteDataSource,
    private val scheduleSyncWork: Boolean = true,
    private val ankiParser: AnkiPackageParser = AnkiPackageParser(),
) : LeaderboardDataSource, ExploreDataSource {
    private val preferences = context.getSharedPreferences("supabase-session", Context.MODE_PRIVATE)

    fun session(): AppSession? {
        val token = preferences.getString("access_token", null) ?: return null
        val userId = preferences.getString("user_id", null) ?: return null
        return AppSession(userId, preferences.getString("email", null), token, preferences.getString("refresh_token", null))
    }

    override fun currentUserId(): String? = session()?.userId

    suspend fun signIn(email: String, password: String): AppSession = saveSession(remote.signIn(email, password))

    suspend fun signUp(email: String, password: String): AppSession = saveSession(remote.signUp(email, password))

    fun googleAuthUrl(): String = remote.googleAuthUrl("ankigamified://auth/callback")

    suspend fun acceptGoogleToken(accessToken: String): AppSession {
        val user = remote.currentUser(accessToken)
        val session = AppSession(user.id, user.email, accessToken, null)
        persistSession(session)
        return session
    }

    fun signOut() { preferences.edit().clear().apply() }

    private fun saveSession(value: AuthSessionDto): AppSession = AppSession(
        userId = value.user.id,
        email = value.user.email,
        accessToken = value.accessToken,
        refreshToken = value.refreshToken,
    ).also(::persistSession)

    private fun persistSession(session: AppSession) {
        preferences.edit()
            .putString("user_id", session.userId)
            .putString("email", session.email)
            .putString("access_token", session.accessToken)
            .putString("refresh_token", session.refreshToken)
            .apply()
    }

    suspend fun refreshDecks(userId: String): List<DeckSummary> {
        val remoteDecks = remote.decksForUser(userId)
        val members = remote.membersForUser(userId)
        database.withTransaction {
            database.deckDao().upsertAll(remoteDecks.map { it.toEntity() })
            database.deckMemberDao().upsertAll(members.map { it.toEntity() })
        }
        remoteDecks.forEach { deck ->
            val cards = remote.cardsForDeck(deck.id)
            val states = remote.statesForDeck(deck.id)
            database.withTransaction {
                database.cardDao().upsertAll(cards.map { it.toEntity() })
                database.userCardStateDao().upsertAll(states.map { it.toEntity() })
                val knownIds = states.map { it.cardId }.toSet()
                val now = System.currentTimeMillis()
                database.userCardStateDao().upsertAll(cards.filterNot { it.id in knownIds }.map { card ->
                    UserCardStateEntity(userId, card.id, deck.id, difficulty = card.globalDifficulty, dueAt = now, updatedAt = now)
                })
            }
        }
        return localDecks(userId)
    }

    suspend fun localDecks(userId: String): List<DeckSummary> {
        val now = System.currentTimeMillis()
        val memberList = database.deckMemberDao().forUser(userId).associateBy { it.deckId }
        return database.deckDao().all().map { deck ->
            val cardCount = database.cardDao().count(deck.id)
            DeckSummary(
                deck = deck,
                dueCount = database.userCardStateDao().dueCount(userId, deck.id, now),
                totalCards = cardCount,
                masteredCount = database.userCardStateDao().masteredCount(userId, deck.id, now),
                streak = memberList[deck.id]?.currentStreak ?: 0,
                pendingCount = database.reviewLogDao().pendingCount(deck.id) + database.pendingCardMutationDao().pendingCount(deck.id),
            )
        }
    }

    suspend fun createDeck(title: String, description: String, userId: String): DeckSummary {
        val dto = remote.createDeck(DeckCreateRequest(title.trim(), description.trim(), userId))
        val member = remote.membersForUser(userId).firstOrNull { it.deckId == dto.id }
            ?: DeckMemberDto(dto.id, userId, role = "owner", joinedAt = Instant.now().toString())
        database.withTransaction {
            database.deckDao().upsert(dto.toEntity())
            database.deckMemberDao().upsertAll(listOf(member.toEntity()))
        }
        return localDecks(userId).first { it.deck.id == dto.id }
    }

    suspend fun joinDeck(inviteCode: String, userId: String): DeckSummary {
        val dto = remote.joinDeck(inviteCode.trim(), userId)
        val member = DeckMemberDto(dto.id, userId, role = "member", joinedAt = Instant.now().toString())
        database.withTransaction {
            database.deckDao().upsert(dto.toEntity())
            database.deckMemberDao().upsertAll(listOf(member.toEntity()))
        }
        runCatching { refreshDecks(userId) }
        return localDecks(userId).first { it.deck.id == dto.id }
    }

    override suspend fun loadGlobalLeaderboard(): List<GlobalLeaderboardEntry> = remote.globalLeaderboard()

    override suspend fun loadDecksCatalog(search: String?): List<CatalogDeckDto> = remote.decksCatalog(search)

    override suspend fun joinDeckFromCatalog(deckId: String, userId: String): DeckSummary {
        val catalogDeck = remote.decksCatalog().firstOrNull { it.id == deckId }
            ?: error("Paquet introuvable dans le catalogue")
        check(remote.joinDeckById(deckId)) { "Impossible de rejoindre ce paquet" }

        val now = System.currentTimeMillis()
        database.withTransaction {
            database.deckDao().upsert(
                DeckEntity(
                    id = catalogDeck.id,
                    title = catalogDeck.title,
                    description = catalogDeck.description,
                    ownerId = catalogDeck.ownerId,
                    createdAt = catalogDeck.createdAt.toMillis(),
                    updatedAt = catalogDeck.updatedAt.toMillis(),
                ),
            )
            database.deckMemberDao().upsertAll(
                listOf(DeckMemberEntity(catalogDeck.id, userId, role = "member", joinedAt = now)),
            )
        }

        val cards = remote.cardsForDeck(deckId)
        val states = remote.statesForDeck(deckId)
        database.withTransaction {
            database.cardDao().upsertAll(cards.map { it.toEntity() })
            database.userCardStateDao().upsertAll(states.map { it.toEntity() })
            val knownIds = states.map { it.cardId }.toSet()
            database.userCardStateDao().upsertAll(
                cards.filterNot { it.id in knownIds }.map { card ->
                    UserCardStateEntity(userId, card.id, deckId, difficulty = card.globalDifficulty, dueAt = now, updatedAt = now)
                },
            )
        }
        return localDecks(userId).first { it.deck.id == deckId }
    }

    suspend fun createSync(): DeltaSyncRepository {
        val userId = session()?.userId ?: error("Session absente")
        return DeltaSyncRepository(context, database, remote, userId, scheduleSyncWork)
    }

    suspend fun reviewQueue(userId: String, deckId: String) = database.userCardStateDao().dueQueue(userId, deckId, System.currentTimeMillis())

    suspend fun earlyReviewQueue(userId: String, deckId: String) = database.userCardStateDao().allActiveQueue(userId, deckId)

    suspend fun activeCardCount(deckId: String) = database.cardDao().activeCount(deckId)

    suspend fun state(userId: String, cardId: String) = database.userCardStateDao().forCards(userId, listOf(cardId)).firstOrNull()

    suspend fun recordReview(
        userId: String,
        cardId: String,
        rating: Int,
        responseTimeMs: Int,
        previousCombo: Int,
        xp: Int,
        scheduled: ScheduledReview,
    ): ReviewCommit {
        val card = database.cardDao().get(cardId) ?: error("Carte absente")
        val old = state(userId, cardId) ?: UserCardStateEntity(userId, cardId, card.deckId, difficulty = card.globalDifficulty, dueAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis())
        val now = System.currentTimeMillis()
        val due = now + (scheduled.intervalDays * DAY_MS).toLong()
        val next = UserCardStateEntity(
            userId = userId, cardId = cardId, deckId = card.deckId,
            state = scheduled.memory.state.name.lowercase(), stability = scheduled.memory.stability,
            difficulty = scheduled.memory.difficulty, reps = scheduled.memory.reps, lapses = scheduled.memory.lapses,
            intervalDays = scheduled.intervalDays, dueAt = due, lastReviewedAt = now, updatedAt = now,
        )
        val combo = if (rating == 1) 0 else previousCombo + 1
        val log = ReviewLogEntity(
            id = UUID.randomUUID().toString(), userId = userId, cardId = cardId, deckId = card.deckId,
            rating = rating, responseTimeMs = responseTimeMs, comboCount = combo, xpEarned = xp,
            scheduledDays = scheduled.intervalDays,
            elapsedDays = old.lastReviewedAt?.let { ((now - it).coerceAtLeast(0) / DAY_MS).toDouble() } ?: 0.0,
            reviewedAt = now, syncStatus = SyncStatus.PENDING_PUSH,
        )
        (createSync()).recordReview(log, next)
        return ReviewCommit(xp, combo, next)
    }

    suspend fun createCard(input: CreatedCardInput, userId: String): CardEntity {
        val mediaRefs = input.mediaUris.map { saveMedia(it) }
        val type = input.type.lowercase()
        val frontContent = when (type) {
            "multiple" -> CardContentSchema.multipleFront(input.front, input.answerFields)
            "audio", "drawing" -> CardContentSchema.textContent(input.front)
            else -> legacyContent(input.front, type, mediaRefs)
        }
        val backContent = when (type) {
            "multiple" -> CardContentSchema.multipleBack(input.answerFields)
            "audio", "drawing" -> CardContentSchema.textContent(input.back, mediaRefs)
            else -> legacyContent(input.back, type, emptyList())
        }
        require(type in setOf("basic", "cloze", "multiple", "audio", "drawing")) { "Modèle de carte inconnu" }
        val cardId = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val card = CardEntity(
            id = cardId, deckId = input.deckId, authorId = userId, cardType = input.type.lowercase(),
            frontJson = frontContent.toString(), backJson = backContent.toString(), tagsJson = kotlinx.serialization.json.Json.encodeToString(input.tags),
            globalDifficulty = 5.0, createdAt = now, updatedAt = now,
        )
        val payload = buildJsonObject {
            put("id", cardId); put("deck_id", input.deckId); put("author_id", userId)
            put("card_type", input.type.lowercase())
            put("front_json", frontContent)
            put("back_json", backContent)
            putJsonArray("tags") { input.tags.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } }
        }.toString()
        createSync().recordCardMutation(card, payload)
        database.userCardStateDao().upsert(UserCardStateEntity(userId, cardId, input.deckId, dueAt = now, updatedAt = now, difficulty = card.globalDifficulty))
        return card
    }

    private suspend fun saveMedia(uri: Uri): String {
        val extension = context.contentResolver.getType(uri)?.substringAfter('/')?.takeIf { it.matches(Regex("[a-zA-Z0-9]{1,10}")) } ?: "bin"
        val temp = File(context.cacheDir, "picked-${UUID.randomUUID()}.$extension")
        if (uri.scheme == "file") File(requireNotNull(uri.path)).inputStream().use { source -> temp.outputStream().use(source::copyTo) }
        else context.contentResolver.openInputStream(uri).use { input ->
            requireNotNull(input) { "Fichier média illisible" }.use { source -> temp.outputStream().use(source::copyTo) }
        }
        val name = createSync().registerLocalMedia(temp, context.contentResolver.getType(uri) ?: "application/octet-stream")
        temp.delete()
        return name
    }

    private fun legacyContent(value: String, cardType: String, media: List<String>) = buildJsonObject {
        val text = value.trim()
        put("text", text)
        put("html", if (cardType.equals("cloze", true)) text else text.replace("\n", "<br>"))
        putJsonArray("media") { media.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } }
    }

    suspend fun reportCard(cardId: String, userId: String, reason: String) = remote.flagCard(CardFlagRequest(cardId, userId, reason))

    suspend fun cacheMedia(fileName: String) = remote.downloadMedia(fileName, File(context.cacheDir, "card-media"))

    suspend fun syncDeck(deckId: String) = createSync().syncDeck(deckId)

    override suspend fun loadLeaderboard(deckId: String): List<LeaderboardEntry> = remote.leaderboard(deckId)

    override suspend fun loadMostDifficultCards(deckId: String): List<CardEntity> = database.cardDao().mostDifficult(deckId, 5)

    suspend fun importApkg(
        file: File,
        deckId: String,
        userId: String,
        onProgress: (ApkgImportProgress) -> Unit,
    ): ApkgImportResult {
        onProgress(ApkgImportProgress(ApkgImportStage.EXTRACTING))
        val parsed = withContext(Dispatchers.IO) {
            ankiParser.parse(file) { parseProgress ->
                val stage = when (parseProgress.stage) {
                    AnkiParseStage.EXTRACTING -> ApkgImportStage.EXTRACTING
                    AnkiParseStage.DEDUPLICATING_MEDIA -> ApkgImportStage.DEDUPLICATING_MEDIA
                }
                onProgress(ApkgImportProgress(stage, parseProgress.current, parseProgress.total))
            }
        }
        parsed.use { packageData ->
            require(packageData.cards.isNotEmpty()) { "Aucune carte n'a été trouvée dans ce paquet Anki" }
            val sync = createSync()
            val uniqueCards = packageData.cards.distinctBy { it.importGuid }
            val existingByGuid = database.cardDao().existingAnkiCards(deckId).associateBy { it.ankiNoteGuid }
            val now = System.currentTimeMillis()
            val states = mutableListOf<UserCardStateEntity>()
            val payloads = mutableListOf<Pair<CardEntity, String>>()
            val referencedMedia = mutableSetOf<String>()

            uniqueCards.forEach { parsedCard ->
                val guid = parsedCard.importGuid
                val newType = if (parsedCard.type == AnkiCardType.CLOZE) "cloze" else "basic"
                val newFrontJson = parsedCard.front.toJson()
                val newBackJson = parsedCard.back.toJson()
                val newTagsJson = kotlinx.serialization.json.Json.encodeToString(parsedCard.tags)
                val existing = existingByGuid[guid]
                if (existing != null &&
                    existing.cardType == newType &&
                    existing.frontJson == newFrontJson &&
                    existing.backJson == newBackJson &&
                    existing.tagsJson == newTagsJson
                ) {
                    return@forEach
                }
                referencedMedia += parsedCard.front.media
                referencedMedia += parsedCard.back.media
                val cardId = existing?.id ?: UUID.randomUUID().toString()
                val card = CardEntity(
                    id = cardId,
                    deckId = deckId,
                    authorId = existing?.authorId ?: userId,
                    ankiNoteGuid = guid,
                    cardType = newType,
                    frontJson = newFrontJson,
                    backJson = newBackJson,
                    tagsJson = newTagsJson,
                    globalDifficulty = existing?.globalDifficulty ?: 5.0,
                    totalReviews = existing?.totalReviews ?: 0,
                    difficultySum = existing?.difficultySum ?: 0.0,
                    status = existing?.status ?: "active",
                    flagCount = existing?.flagCount ?: 0,
                    version = (existing?.version ?: 0) + 1,
                    createdAt = existing?.createdAt ?: now,
                    updatedAt = now,
                )
                val payload = buildJsonObject {
                    put("id", cardId); put("deck_id", deckId); put("author_id", card.authorId ?: userId); put("anki_note_guid", guid)
                    put("card_type", card.cardType)
                    put("front_json", kotlinx.serialization.json.Json.parseToJsonElement(card.frontJson))
                    put("back_json", kotlinx.serialization.json.Json.parseToJsonElement(card.backJson))
                    putJsonArray("tags") { parsedCard.tags.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } }
                }.toString()
                payloads += card to payload
                if (existing == null) {
                    states += UserCardStateEntity(userId, card.id, deckId, dueAt = now, updatedAt = now, difficulty = card.globalDifficulty)
                }
            }

            packageData.media.filter { it.reference in referencedMedia }.forEach { media ->
                withContext(Dispatchers.IO) { sync.registerLocalMedia(media.path.toFile(), mimeTypeFor(media.extension)) }
            }
            onProgress(ApkgImportProgress(ApkgImportStage.INSERTING_ROOM, 0, payloads.size))
            sync.recordCardMutations(payloads, states)
            onProgress(ApkgImportProgress(ApkgImportStage.INSERTING_ROOM, payloads.size, payloads.size))
            onProgress(ApkgImportProgress(ApkgImportStage.SYNCING))
            val synced = runCatching { sync.syncDeck(deckId) }.isSuccess
            onProgress(ApkgImportProgress(ApkgImportStage.COMPLETED, payloads.size, uniqueCards.size))
            return ApkgImportResult(deckId, payloads.size, uniqueCards.size - payloads.size, synced)
        }
    }

    private fun mimeTypeFor(extension: String) = when (extension.lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "mp3" -> "audio/mpeg"
        "wav" -> "audio/wav"
        "ogg", "opus" -> "audio/ogg"
        else -> "application/octet-stream"
    }

    private fun DeckDto.toEntity() = DeckEntity(
        id, title, description, ownerId, inviteCode, isPublic, createdAt.toMillis(), updatedAt.toMillis(),
    )

    private fun DeckMemberDto.toEntity() = DeckMemberEntity(
        deckId, userId, role, dailyGoal, currentStreak, longestStreak, lastStudiedDate,
        joinedAt.toMillis(),
    )

    private fun CardDto.toEntity() = CardEntity(
        id, deckId, authorId, ankiNoteGuid, cardType, frontJson.toString(), backJson.toString(),
        kotlinx.serialization.json.Json.encodeToString(tags), globalDifficulty, totalReviews, difficultySum,
        createdAt = createdAt.toMillis(), updatedAt = updatedAt.toMillis(), status = status, version = version,
        flagCount = flagCount,
    )

    private fun RemoteStateDto.toEntity() = com.example.ankigamified.data.local.UserCardStateEntity(
        userId, cardId, deckId, state, stability, difficulty, reps, lapses, intervalDays,
        dueAt.toMillis(), lastReviewedAt?.toMillis(), updatedAt.toMillis(),
    )

    private fun String.toMillis() = Instant.parse(this).toEpochMilli()

    companion object {
        const val DAY_MS = 86_400_000.0
        fun create(context: Context): AppRepository {
            val app = context.applicationContext
            val database = androidx.room.Room.databaseBuilder(app, AppDatabase::class.java, "anki-gamified.db").build()
            val preferences = app.getSharedPreferences("supabase-session", Context.MODE_PRIVATE)
            val remote = SupabaseRemoteDataSource(SupabaseConfig(BuildConfig.SUPABASE_URL, BuildConfig.SUPABASE_ANON_KEY) {
                preferences.getString("access_token", null)
            })
            return AppRepository(app, database, remote)
        }
    }
}
