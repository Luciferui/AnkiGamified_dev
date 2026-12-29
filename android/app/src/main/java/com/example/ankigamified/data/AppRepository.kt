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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

data class AppSession(val userId: String, val email: String?, val accessToken: String, val refreshToken: String?, val username: String? = null)

data class DeckSummary(
    val deck: DeckEntity,
    val dueCount: Int,
    val totalCards: Int,
    val masteredCount: Int,
    val streak: Int,
    val pendingCount: Int,
    val reviewableCount: Int = dueCount,
    val newCardCount: Int = 0,
    val learningCardCount: Int = 0,
    val reviewCardCount: Int = 0,
    val relearningCardCount: Int = 0,
) {
    val masteryProgress: Float get() = if (totalCards == 0) 0f else masteredCount.toFloat() / totalCards
}

data class ReviewCommit(
    val xp: Int,
    val combo: Int,
    val nextState: UserCardStateEntity,
    val logId: String = "",
    val previousState: UserCardStateEntity? = null,
)

data class CreatedCardInput(
    val deckId: String,
    val type: String,
    val front: String,
    val back: String,
    val tags: List<String>,
    val mediaUris: List<Uri>,
    val answerFields: List<AnswerField> = emptyList(),
)

data class UpdatedCardInput(
    val cardId: String,
    val front: String,
    val back: String,
    val tags: List<String>,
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
    private val studyPreferences = context.getSharedPreferences("deck-study-settings", Context.MODE_PRIVATE)

    fun session(): AppSession? {
        val token = preferences.getString("access_token", null) ?: return null
        val userId = preferences.getString("user_id", null) ?: return null
        return AppSession(userId, preferences.getString("email", null), token, preferences.getString("refresh_token", null), preferences.getString("username", null))
    }

    override fun currentUserId(): String? = session()?.userId

    suspend fun signIn(email: String, password: String): AppSession = saveSession(remote.signIn(email, password))

    suspend fun signUp(email: String, password: String, username: String): AppSession {
        val session = saveSession(remote.signUp(email, password))
        return updateUsername(session, username)
    }

    suspend fun refreshProfile(session: AppSession): AppSession {
        val profile = remote.profile(session.userId, session.accessToken)
        val updated = session.copy(username = profile?.username)
        persistSession(updated)
        return updated
    }

    suspend fun updateUsername(session: AppSession, username: String): AppSession {
        val normalized = username.trim()
        require(normalized.length in 2..32) { "Le pseudo doit contenir entre 2 et 32 caractères." }
        val profile = try {
            remote.updateProfile(session.userId, normalized, session.accessToken)
        } catch (error: IllegalStateException) {
            if (error.message?.contains("Profil introuvable") == true) {
                remote.saveProfile(session.userId, normalized, session.accessToken)
            } else {
                throw error
            }
        }
        val updated = session.copy(username = profile.username)
        persistSession(updated)
        return updated
    }

    suspend fun signOut() {
        remote.clearAuthCache()
        preferences.edit().clear().apply()
        withContext(Dispatchers.IO) { database.clearAllTables() }
    }

    private suspend fun saveSession(value: AuthSessionDto): AppSession {
        val previousUserId = preferences.getString("user_id", null)
        val switchedAccount = previousUserId != null && previousUserId != value.user.id
        remote.clearAuthCache()
        if (switchedAccount) {
            preferences.edit().clear().apply()
            withContext(Dispatchers.IO) { database.clearAllTables() }
        }
        val username = if (switchedAccount) null else preferences.getString("username", null)
        return AppSession(
            userId = value.user.id,
            email = value.user.email,
            accessToken = value.accessToken,
            refreshToken = value.refreshToken,
            username = username,
        ).also { persistSession(it, replaceTokens = true) }
    }

    private fun persistSession(session: AppSession, replaceTokens: Boolean = false) {
        val accessToken = if (replaceTokens) session.accessToken else preferences.getString("access_token", null) ?: session.accessToken
        val refreshToken = if (replaceTokens) session.refreshToken else preferences.getString("refresh_token", null) ?: session.refreshToken
        preferences.edit()
            .putString("user_id", session.userId)
            .putString("email", session.email)
            .putString("access_token", accessToken)
            .putString("refresh_token", refreshToken)
            .putString("username", session.username)
            .apply()
    }

    suspend fun refreshDecks(userId: String): List<DeckSummary> {
        val remoteDecks = remote.decksForUser(userId)
        val members = remote.membersForUser(userId)
        database.withTransaction {
            database.deckDao().upsertAll(remoteDecks.map { it.toEntity() })
            database.deckMemberDao().deleteAllForUser(userId)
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
        return database.deckDao().all().filter { it.id in memberList }.map { deck ->
            val cardCount = database.cardDao().count(deck.id)
            val cardTypes = database.userCardStateDao().cardTypeCounts(userId, deck.id)
            val newIntroducedToday = newCardsIntroducedToday(userId, deck.id)
            val newCardsAllowedToday = (dailyNewCardLimit(userId, deck.id) - newIntroducedToday).coerceAtLeast(0)
            val newCardsToReview = minOf(cardTypes.newCount, newCardsAllowedToday)
            val dueReviewed = database.userCardStateDao().dueReviewedCount(userId, deck.id, now)
            DeckSummary(
                deck = deck,
                dueCount = database.userCardStateDao().dueCount(userId, deck.id, now),
                totalCards = cardCount,
                masteredCount = database.userCardStateDao().masteredCount(userId, deck.id, now),
                streak = memberList[deck.id]?.currentStreak ?: 0,
                pendingCount = database.reviewLogDao().pendingCountForUser(userId, deck.id) + database.pendingCardMutationDao().pendingCount(deck.id),
                reviewableCount = dueReviewed + newCardsToReview,
                newCardCount = cardTypes.newCount,
                learningCardCount = cardTypes.learningCount,
                reviewCardCount = cardTypes.reviewCount,
                relearningCardCount = cardTypes.relearningCount,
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

    suspend fun removeDeck(deckId: String, userId: String, deleteDeck: Boolean) {
        if (deleteDeck) remote.deleteDeck(deckId) else remote.leaveDeck(deckId, userId)
        database.withTransaction {
            if (deleteDeck) database.deckDao().delete(deckId)
            database.deckMemberDao().delete(deckId, userId)
        }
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

    fun dailyNewCardLimit(userId: String, deckId: String): Int =
        studyPreferences.getInt(dailyNewCardLimitKey(userId, deckId), DEFAULT_DAILY_NEW_CARD_LIMIT)

    fun setDailyNewCardLimit(userId: String, deckId: String, limit: Int) {
        require(limit in 0..MAX_DAILY_NEW_CARD_LIMIT) { "La limite doit être comprise entre 0 et $MAX_DAILY_NEW_CARD_LIMIT." }
        studyPreferences.edit().putInt(dailyNewCardLimitKey(userId, deckId), limit).apply()
    }

    suspend fun newCardsIntroducedToday(userId: String, deckId: String): Int {
        val dayStart = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        return database.reviewLogDao().newCardsIntroducedSince(userId, deckId, dayStart)
    }

    suspend fun remainingNewCards(userId: String, deckId: String): Int = database.userCardStateDao().newCount(userId, deckId)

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
        val existingState = state(userId, cardId)
        val old = existingState ?: UserCardStateEntity(userId, cardId, card.deckId, difficulty = card.globalDifficulty, dueAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis())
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
            elapsedDays = old.lastReviewedAt?.let { (now - it).coerceAtLeast(0).toDouble() / DAY_MS.toDouble() } ?: 0.0,
            reviewedAt = now, syncStatus = SyncStatus.PENDING_PUSH,
        )
        (createSync()).recordReview(log, next)
        return ReviewCommit(xp, combo, next, logId = log.id, previousState = existingState)
    }

    suspend fun undoReview(
        userId: String,
        cardId: String,
        logId: String,
        previousState: UserCardStateEntity?,
    ) {
        database.withTransaction {
            database.reviewLogDao().deleteById(logId)
            if (previousState != null) {
                database.userCardStateDao().upsert(previousState)
            } else {
                database.userCardStateDao().delete(userId, cardId)
            }
        }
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

    suspend fun getCard(cardId: String): CardEntity? = database.cardDao().get(cardId)

    suspend fun activeCards(deckId: String): List<CardEntity> = database.cardDao().activeForDeck(deckId)

    suspend fun deleteCards(deckId: String, cardIds: List<String>, userId: String): Int {
        val uniqueIds = cardIds.distinct()
        if (uniqueIds.isEmpty()) return 0
        val existingCards = database.cardDao().forIds(uniqueIds)
            .filter { it.deckId == deckId && it.status != "archived" }
        if (existingCards.isEmpty()) return 0
        val now = System.currentTimeMillis()
        val mutations = existingCards.map { existing ->
            val archivedCard = existing.copy(
                status = "archived",
                version = existing.version + 1,
                updatedAt = now,
            )
            val tagsList = runCatching { Json.decodeFromString<List<String>>(existing.tagsJson) }.getOrDefault(emptyList())
            val payload = buildJsonObject {
                put("id", existing.id)
                put("deck_id", existing.deckId)
                put("author_id", existing.authorId ?: userId)
                existing.ankiNoteGuid?.let { put("anki_note_guid", it) }
                put("card_type", existing.cardType.lowercase())
                put("front_json", Json.parseToJsonElement(existing.frontJson))
                put("back_json", Json.parseToJsonElement(existing.backJson))
                putJsonArray("tags") { tagsList.forEach { add(JsonPrimitive(it)) } }
                put("status", "archived")
                put("version", archivedCard.version)
            }.toString()
            archivedCard to payload
        }
        createSync().recordCardMutations(mutations, emptyList())
        return mutations.size
    }

    suspend fun updateCard(input: UpdatedCardInput, userId: String): CardEntity {
        val existing = database.cardDao().get(input.cardId) ?: error("Carte introuvable")
        val type = existing.cardType.lowercase()
        require(type in setOf("basic", "cloze", "multiple", "audio", "drawing")) { "Modèle de carte inconnu" }
        val existingFront = runCatching { Json.parseToJsonElement(existing.frontJson).jsonObject }.getOrNull() ?: JsonObject(emptyMap())
        val existingBack = runCatching { Json.parseToJsonElement(existing.backJson).jsonObject }.getOrNull() ?: JsonObject(emptyMap())
        val frontMedia = existingFront["media"]?.jsonArray?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
        val backMedia = existingBack["media"]?.jsonArray?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()

        val frontContent = when (type) {
            "multiple" -> {
                require(CardContentSchema.isValidMultiple(input.front, input.answerFields)) {
                    "La consigne et au moins deux champs avec libellé et réponse sont requis."
                }
                CardContentSchema.multipleFront(input.front, input.answerFields)
            }
            "audio", "drawing" -> {
                require(input.front.isNotBlank()) { "La consigne est requise." }
                CardContentSchema.textContent(input.front, frontMedia)
            }
            else -> {
                require(input.front.isNotBlank()) { "Le recto et le verso sont requis." }
                updatedLegacySideContent(
                    rawValue = input.front,
                    cardType = type,
                    media = frontMedia,
                    css = existingFront["css"]?.jsonPrimitive?.contentOrNull,
                    typeAnswer = existingFront["type_answer"]?.jsonPrimitive?.contentOrNull,
                    cloze = existingFront["cloze"],
                )
            }
        }
        val backContent = when (type) {
            "multiple" -> CardContentSchema.multipleBack(input.answerFields)
            "audio", "drawing" -> CardContentSchema.textContent(input.back, backMedia)
            else -> {
                require(input.back.isNotBlank()) { "Le recto et le verso sont requis." }
                updatedLegacySideContent(
                    rawValue = input.back,
                    cardType = type,
                    media = backMedia,
                    css = existingBack["css"]?.jsonPrimitive?.contentOrNull,
                    typeAnswer = existingBack["type_answer"]?.jsonPrimitive?.contentOrNull,
                    cloze = existingBack["cloze"],
                )
            }
        }

        val now = System.currentTimeMillis()
        val updatedCard = existing.copy(
            frontJson = frontContent.toString(),
            backJson = backContent.toString(),
            tagsJson = Json.encodeToString(input.tags),
            version = existing.version + 1,
            updatedAt = now,
        )
        val payload = buildJsonObject {
            put("id", existing.id)
            put("deck_id", existing.deckId)
            put("author_id", existing.authorId ?: userId)
            existing.ankiNoteGuid?.let { put("anki_note_guid", it) }
            put("card_type", type)
            put("front_json", frontContent)
            put("back_json", backContent)
            putJsonArray("tags") { input.tags.forEach { add(JsonPrimitive(it)) } }
            put("version", updatedCard.version)
        }.toString()
        createSync().recordCardMutation(updatedCard, payload)
        return updatedCard
    }

    private fun updatedLegacySideContent(
        rawValue: String,
        cardType: String,
        media: List<String>,
        css: String?,
        typeAnswer: String?,
        cloze: JsonElement?,
    ) = buildJsonObject {
        val trimmed = rawValue.trim()
        val hasHtmlTags = HTML_TAG_REGEX.containsMatchIn(trimmed)
        val html = when {
            hasHtmlTags -> trimmed
            cardType.equals("cloze", true) -> trimmed
            else -> trimmed.replace("\n", "<br>")
        }
        val text = if (hasHtmlTags) htmlToPlainText(trimmed) else trimmed
        put("text", text)
        put("html", html)
        putJsonArray("media") { media.forEach { add(JsonPrimitive(it)) } }
        if (!css.isNullOrBlank()) put("css", css)
        if (!typeAnswer.isNullOrBlank()) put("type_answer", typeAnswer)
        if (cloze != null) put("cloze", cloze)
    }

    private fun htmlToPlainText(html: String): String = html
        .replace(STYLE_OR_SCRIPT_REGEX, "")
        .replace(ANKI_MEDIA_REGEX, "")
        .replace(BR_TAG_REGEX, "\n")
        .replace(BLOCK_CLOSE_REGEX, "\n")
        .replace(ANY_TAG_REGEX, "")
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace(Regex("[ \\t]+\\n"), "\n")
        .replace(Regex("\\n{3,}"), "\n\n")
        .trim()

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
        const val DEFAULT_DAILY_NEW_CARD_LIMIT = 20
        const val MAX_DAILY_NEW_CARD_LIMIT = 500
        private val HTML_TAG_REGEX = Regex("</?[a-zA-Z][a-zA-Z0-9:-]*(?:\\s+[^>]*)?>")
        private val STYLE_OR_SCRIPT_REGEX = Regex("<(style|script)\\b[^>]*>.*?</\\1>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val ANKI_MEDIA_REGEX = Regex("<anki-media\\b[^>]*>(?:</anki-media>)?", RegexOption.IGNORE_CASE)
        private val BR_TAG_REGEX = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE)
        private val BLOCK_CLOSE_REGEX = Regex("</(?:p|div|li|tr|h[1-6]|blockquote)>", RegexOption.IGNORE_CASE)
        private val ANY_TAG_REGEX = Regex("<[^>]+>")
        private fun dailyNewCardLimitKey(userId: String, deckId: String) = "daily-new-card-limit:$userId:$deckId"
        fun create(context: Context): AppRepository {
            val app = context.applicationContext
            val database = androidx.room.Room.databaseBuilder(app, AppDatabase::class.java, "anki-gamified.db").build()
            val remote = SupabaseRemoteDataSource(
                SupabaseRemoteDataSource.sessionConfig(app, BuildConfig.SUPABASE_URL, BuildConfig.SUPABASE_ANON_KEY),
            )
            return AppRepository(app, database, remote)
        }
    }
}
