package com.example.ankigamified.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.ankigamified.data.local.AppDatabase
import com.example.ankigamified.data.local.CardEntity
import com.example.ankigamified.data.local.PendingCardMutationEntity
import com.example.ankigamified.data.local.ReviewLogEntity
import com.example.ankigamified.data.local.SyncStatus
import com.example.ankigamified.data.local.UserCardStateEntity
import com.example.ankigamified.data.remote.SupabaseConfig
import com.example.ankigamified.data.remote.SupabaseRemoteDataSource
import com.example.ankigamified.data.remote.SyncDeltaRequest
import com.example.ankigamified.data.sync.DeltaSyncRepository
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DeltaSyncRepositoryTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()

    @After fun closeDb() = database.close()

    @Test fun reviewQueuePlacesDueReviewedCardsBeforeNewCards() = runBlocking {
        val now = 1_000_000L
        val deckId = "queue-deck"
        val userId = "queue-user"
        database.cardDao().upsertAll(
            listOf(
                CardEntity("new", deckId, frontJson = "{\"text\":\"new\"}", backJson = "{\"text\":\"answer\"}", createdAt = 1, updatedAt = 1),
                CardEntity("reviewed", deckId, frontJson = "{\"text\":\"reviewed\"}", backJson = "{\"text\":\"answer\"}", createdAt = 2, updatedAt = 2),
            ),
        )
        database.userCardStateDao().upsertAll(
            listOf(
                UserCardStateEntity(userId, "new", deckId, reps = 0, dueAt = now - 20, updatedAt = 1),
                UserCardStateEntity(userId, "reviewed", deckId, reps = 2, stability = 2.0, dueAt = now - 10, updatedAt = 2),
            ),
        )

        val queue = database.userCardStateDao().dueQueue(userId, deckId, now)

        assertEquals(listOf("reviewed", "new"), queue.map { it.cardId })
    }

    @Test fun dailyIntroductionCountIncludesOnlyCardsFirstReviewedToday() = runBlocking {
        val dayStart = 500_000L
        fun log(id: String, cardId: String, reviewedAt: Long) = ReviewLogEntity(
            id = id, userId = "daily-user", cardId = cardId, deckId = "daily-deck",
            rating = 3, responseTimeMs = 1_000, reviewedAt = reviewedAt,
        )
        database.reviewLogDao().insert(log("old-review", "old-card", dayStart - 1))
        database.reviewLogDao().insert(log("old-card-today", "old-card", dayStart + 1))
        database.reviewLogDao().insert(log("new-card-first", "new-card", dayStart + 2))
        database.reviewLogDao().insert(log("new-card-again", "new-card", dayStart + 3))

        assertEquals(1, database.reviewLogDao().newCardsIntroducedSince("daily-user", "daily-deck", dayStart))
    }

    @Test fun dailyNewCardLimitIsStoredPerUserAndDeck() {
        val repository = AppRepository(
            context,
            database,
            SupabaseRemoteDataSource(SupabaseConfig("https://example.test", "anon") { "jwt" }),
            scheduleSyncWork = false,
        )
        val userId = "daily-limit-test-user"
        assertEquals(AppRepository.DEFAULT_DAILY_NEW_CARD_LIMIT, repository.dailyNewCardLimit(userId, "deck-a"))
        repository.setDailyNewCardLimit(userId, "deck-a", 7)
        assertEquals(7, repository.dailyNewCardLimit(userId, "deck-a"))
        assertEquals(AppRepository.DEFAULT_DAILY_NEW_CARD_LIMIT, repository.dailyNewCardLimit(userId, "deck-b"))
    }

    @Test fun catalogRpcDtosDecodeSnakeCaseAndCatalogJoinCachesDeckAndCardsInRoom() = runBlocking {
        val requests = mutableListOf<String>()
        val catalogJson = """[{"id":"catalog-deck","title":"Biology","description":"Cells","owner_id":"owner","owner_username":"Mina","member_count":7,"card_count":2,"is_member":false,"created_at":"2026-12-01T10:00:00Z","updated_at":"2026-12-01T11:00:00Z"}]"""
        val cardJson = """[{"id":"catalog-card","deck_id":"catalog-deck","author_id":"owner","anki_note_guid":null,"card_type":"basic","front_json":{"text":"Q"},"back_json":{"text":"A"},"tags":[],"global_difficulty":6.2,"total_reviews":3,"status":"active","version":1,"created_at":"2026-12-01T10:00:00Z","updated_at":"2026-12-01T11:00:00Z"}]"""
        val http = HttpClient(MockEngine { request ->
            requests += request.url.encodedPath
            val body = when (request.url.encodedPath) {
                "/rest/v1/rpc/get_decks_catalog" -> catalogJson
                "/rest/v1/rpc/join_deck_from_catalog" -> "true"
                "/rest/v1/cards" -> cardJson
                "/rest/v1/user_card_states" -> "[]"
                else -> error("Unexpected request ${request.url.encodedPath}")
            }
            respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }
        try {
            val remote = SupabaseRemoteDataSource(SupabaseConfig("https://example.test", "anon") { "jwt" }, http)
            val catalog = remote.decksCatalog("bio").single()
            assertEquals("Mina", catalog.ownerUsername)
            assertEquals(7L, catalog.memberCount)
            assertEquals(2L, catalog.cardCount)
            assertEquals(false, catalog.isMember)
            val globalEntry = Json.decodeFromString<com.example.ankigamified.data.remote.GlobalLeaderboardEntry>(
                """{"user_id":"u1","username":"Mina","avatar_url":null,"total_xp":321,"weighted_mastery_score":12.5,"mastered_cards_count":3,"total_cards_reviewed":5,"mature_retention_rate":0.9,"median_response_ms":1100,"current_streak":4,"longest_streak":8,"contribution_score":2,"decks_count":3}""",
            )
            assertEquals(321L, globalEntry.totalXp)
            assertEquals(3L, globalEntry.decksCount)

            val repository = AppRepository(context, database, remote, scheduleSyncWork = false)
            val summary = repository.joinDeckFromCatalog("catalog-deck", "user-1")
            assertEquals("catalog-deck", summary.deck.id)
            assertEquals("member", database.deckMemberDao().get("catalog-deck", "user-1")?.role)
            assertEquals("Q", database.cardDao().get("catalog-card")?.let { Json.parseToJsonElement(it.frontJson).jsonObject["text"]?.jsonPrimitive?.content })
            assertEquals(6.2, database.userCardStateDao().forCards("user-1", listOf("catalog-card")).single().difficulty, 0.0001)
            assertEquals(
                listOf("/rest/v1/rpc/get_decks_catalog", "/rest/v1/rpc/get_decks_catalog", "/rest/v1/rpc/join_deck_from_catalog", "/rest/v1/cards", "/rest/v1/user_card_states"),
                requests,
            )
        } finally {
            http.close()
        }
    }

    @Test fun offlineReviewsPushAndDeltaMergesCommunityDifficultyAndNewCard() = runBlocking {
        val deckId = "deck-1"
        val userId = "user-1"
        val now = System.currentTimeMillis()
        val cards = (1..10).map { number ->
            CardEntity("card-$number", deckId, frontJson = "{\"text\":\"Q$number\"}", backJson = "{}", createdAt = now, updatedAt = now)
        }
        database.cardDao().upsertAll(cards)
        for (number in 1..10) {
            val id = "card-$number"
            val logTime = now + number
            database.reviewLogDao().insert(ReviewLogEntity("review-$number", userId, id, deckId, 3, 900, reviewedAt = logTime))
            database.userCardStateDao().upsert(
                UserCardStateEntity(userId, id, deckId, "review", 3.2, 5.0, 1, 0, 3.2, now + 86_400_000, logTime, logTime),
            )
        }

        val delta = """
            {"server_time":"2026-12-01T15:00:00Z","cards":[
              {"id":"card-1","deck_id":"deck-1","author_id":"user-2","anki_note_guid":null,"card_type":"basic","front_json":{"text":"Q1"},"back_json":{"text":"A1"},"tags":[],"global_difficulty":4.72,"total_reviews":13,"status":"active","version":2,"created_at":"2026-12-01T14:00:00Z","updated_at":"2026-12-01T15:00:00Z"},
              {"id":"card-new","deck_id":"deck-1","author_id":"user-2","anki_note_guid":"new-note","card_type":"basic","front_json":{"text":"new"},"back_json":{"text":"answer"},"tags":["new"],"global_difficulty":5.0,"total_reviews":0,"status":"active","version":1,"created_at":"2026-12-01T14:30:00Z","updated_at":"2026-12-01T14:30:00Z"}
            ],"user_card_states":[]}
        """.trimIndent()
        var rpcCalls = 0
        val http = HttpClient(MockEngine { request ->
            assertEquals("/rest/v1/rpc/sync_delta", request.url.encodedPath)
            rpcCalls++
            respond(delta, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }
        val remote = SupabaseRemoteDataSource(SupabaseConfig("https://example.test", "anon") { "jwt" }, http)
        val repository = DeltaSyncRepository(context, database, remote, userId)

        repository.syncDeck(deckId)

        assertEquals(1, rpcCalls)
        assertTrue(database.reviewLogDao().pending().isEmpty())
        assertEquals(SyncStatus.SYNCED, database.reviewLogDao().getById("review-1")?.syncStatus)
        assertEquals(4.72, database.cardDao().get("card-1")?.globalDifficulty ?: 0.0, 0.0001)
        assertNotNull(database.cardDao().get("card-new"))
        assertEquals(java.time.Instant.parse("2026-12-01T15:00:00Z").toEpochMilli(), database.syncDao().cursor(deckId)?.lastSyncedAt)
        http.close()
    }

    @Test fun pendingReviewRemainsInRoomAfterRepositoryRecreationAndOfflineSyncFailure() = runBlocking {
        val deckId = "offline-deck"
        val userId = "offline-user"
        val now = System.currentTimeMillis()
        database.cardDao().upsert(CardEntity("offline-card", deckId, frontJson = "{}", backJson = "{}", createdAt = now, updatedAt = now))
        DeltaSyncRepository(
            context,
            database,
            SupabaseRemoteDataSource(SupabaseConfig("https://example.test", "anon") { "jwt" }),
            userId,
            scheduleWork = false,
        ).recordReview(
            ReviewLogEntity("offline-review", userId, "offline-card", deckId, 3, 900, reviewedAt = now),
            UserCardStateEntity(userId, "offline-card", deckId, state = "review", stability = 2.0, difficulty = 7.5, reps = 1, intervalDays = 2.0, dueAt = now + 86_400_000, lastReviewedAt = now, updatedAt = now),
        )

        val offlineHttp = HttpClient(MockEngine { throw IOException("offline") }) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }
        try {
            assertEquals(1, database.reviewLogDao().pendingCount(deckId))
            assertEquals(7.5, database.userCardStateDao().forCards(userId, listOf("offline-card")).single().difficulty, 0.0001)
            val repository = DeltaSyncRepository(
                context,
                database,
                SupabaseRemoteDataSource(SupabaseConfig("https://example.test", "anon") { "jwt" }, offlineHttp),
                userId,
                scheduleWork = false,
            )
            assertTrue(runCatching { repository.syncDeck(deckId) }.isFailure)
            assertEquals(1, database.reviewLogDao().pendingCount(deckId))
        } finally {
            offlineHttp.close()
        }
    }

    @Test fun remoteHttpErrorsAreRaisedAndMissingMediaCanBeUploaded() = runBlocking {
        var uploaded = false
        val http = HttpClient(MockEngine { request ->
            when {
                request.method.value == "HEAD" -> respond("{}", HttpStatusCode.NotFound, headersOf(HttpHeaders.ContentType, "application/json"))
                request.url.encodedPath.endsWith("/rpc/sync_delta") -> respond("{}", HttpStatusCode.Unauthorized, headersOf(HttpHeaders.ContentType, "application/json"))
                else -> {
                    uploaded = true
                    assertEquals("true", request.headers["x-upsert"])
                    respond("{}", HttpStatusCode.Created, headersOf(HttpHeaders.ContentType, "application/json"))
                }
            }
        }) {
            expectSuccess = true
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }
        val remote = SupabaseRemoteDataSource(SupabaseConfig("https://example.test", "anon") { "jwt" }, http)
        val mediaFile = java.io.File.createTempFile("image", ".png").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        try {
            remote.uploadMedia(mediaFile, "${"a".repeat(64)}.png", "image/png")
            assertTrue(uploaded)
            try {
                remote.syncDelta(SyncDeltaRequest("deck", "2026-12-01T00:00:00Z", emptyList(), emptyList()))
                fail("Expected a 401 HTTP response to be raised")
            } catch (error: ClientRequestException) {
                assertEquals(HttpStatusCode.Unauthorized, error.response.status)
            }
        } finally {
            mediaFile.delete()
            http.close()
        }
    }

    @Test fun profileRequestsAlwaysUseTheNewlyAuthenticatedUserToken() = runBlocking {
        val requests = mutableListOf<Pair<String, String?>>()
        val http = HttpClient(MockEngine { request ->
            requests += request.method.value to request.headers[HttpHeaders.Authorization]
            respond(
                "[{\"id\":\"user-1\",\"username\":\"Mina\"}]",
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }
        try {
            val remote = SupabaseRemoteDataSource(SupabaseConfig("https://example.test", "anon") { null }, http)
            remote.profile("user-1", "fresh-signup-token")
            remote.updateProfile("user-1", "Mina", "fresh-signup-token")

            assertEquals(
                listOf(
                    "GET" to "Bearer fresh-signup-token",
                    "PATCH" to "Bearer fresh-signup-token",
                ),
                requests,
            )
        } finally {
            http.close()
        }
    }

    @Test fun updateCardPersistsOfflineMutationIncrementingVersionAndPreservingMediaAndCss() = runBlocking {
        val deckId = "edit-deck"
        val cardId = "edit-card"
        val userId = "edit-user"
        val mediaRef = "d".repeat(64) + ".png"
        database.cardDao().upsert(
            CardEntity(
                id = cardId,
                deckId = deckId,
                authorId = userId,
                cardType = "basic",
                frontJson = """{"text":"Ancien recto","html":"<div class=\"k\"><b>Ancien</b> recto</div>","media":["$mediaRef"],"css":".k { color: red; }"}""",
                backJson = """{"text":"Ancien verso","html":"Ancien verso","media":[]}""",
                tagsJson = """["initial"]""",
                version = 2,
                createdAt = 100L,
                updatedAt = 100L,
            ),
        )
        val http = HttpClient(MockEngine { respond("", HttpStatusCode.OK) })
        context.getSharedPreferences("supabase-session", Context.MODE_PRIVATE).edit()
            .putString("access_token", "jwt")
            .putString("user_id", userId)
            .apply()
        try {
            val remote = SupabaseRemoteDataSource(SupabaseConfig("https://example.test", "anon") { "jwt" }, http)
            val repository = AppRepository(context, database, remote, scheduleSyncWork = false)

            val updated = repository.updateCard(
                UpdatedCardInput(
                    cardId = cardId,
                    front = """<div class="k"><b>Nouveau</b> recto</div>""",
                    back = "Nouveau verso\nligne 2",
                    tags = listOf("corrigé", "v2"),
                ),
                userId = userId,
            )

            assertEquals(3, updated.version)
            val frontObj = Json.parseToJsonElement(updated.frontJson).jsonObject
            val backObj = Json.parseToJsonElement(updated.backJson).jsonObject
            assertEquals("Nouveau recto", frontObj["text"]?.jsonPrimitive?.content)
            assertEquals("""<div class="k"><b>Nouveau</b> recto</div>""", frontObj["html"]?.jsonPrimitive?.content)
            assertTrue(frontObj["media"].toString().contains(mediaRef))
            assertEquals(".k { color: red; }", frontObj["css"]?.jsonPrimitive?.content)
            assertEquals("Nouveau verso\nligne 2", backObj["text"]?.jsonPrimitive?.content)
            assertEquals("Nouveau verso<br>ligne 2", backObj["html"]?.jsonPrimitive?.content)
            assertEquals("""["corrigé","v2"]""", updated.tagsJson)

            val mutations = database.pendingCardMutationDao().pending(deckId)
            assertEquals(1, mutations.size)
            assertEquals(cardId, mutations.first().cardId)
            assertTrue(mutations.first().payloadJson.contains("\"version\":3"))
        } finally {
            http.close()
        }
    }

    @Test fun syncDeckReassignsDeletedAuthorOnForeignKeyConflictAndIsolatesUserReviews() = runBlocking {
        val deckId = "recovery-deck"
        val activeUserId = "active-user"
        val deletedAuthorId = "deleted-author"
        val now = 2_000_000L
        database.cardDao().upsert(CardEntity("c1", deckId, authorId = deletedAuthorId, frontJson = """{"text":"Q"}""", backJson = """{"text":"A"}""", createdAt = now, updatedAt = now))
        database.pendingCardMutationDao().insert(
            PendingCardMutationEntity(
                id = "mut-1",
                deckId = deckId,
                cardId = "c1",
                payloadJson = """{"id":"c1","deck_id":"$deckId","author_id":"$deletedAuthorId","card_type":"basic","front_json":{"text":"Q"},"back_json":{"text":"A"},"tags":[]}""",
                createdAt = now,
            ),
        )
        database.reviewLogDao().insert(ReviewLogEntity("rev-active", activeUserId, "c1", deckId, 3, 1000, reviewedAt = now))
        database.reviewLogDao().insert(ReviewLogEntity("rev-other", deletedAuthorId, "c1", deckId, 3, 1000, reviewedAt = now + 1))

        val cardBodies = mutableListOf<String>()
        var syncDeltaBody = ""
        val http = HttpClient(MockEngine { request ->
            val body = (request.body as? OutgoingContent.ByteArrayContent)?.bytes()?.decodeToString().orEmpty()
            when (request.url.encodedPath) {
                "/rest/v1/cards" -> {
                    cardBodies += body
                    if (cardBodies.size == 1) {
                        respond(
                            """{"code":"23503","message":"insert or update on table \"cards\" violates foreign key constraint \"cards_author_id_fkey\""}""",
                            HttpStatusCode.Conflict,
                            headersOf(HttpHeaders.ContentType, "application/json"),
                        )
                    } else {
                        respond("", HttpStatusCode.Created, headersOf(HttpHeaders.ContentType, "application/json"))
                    }
                }
                "/rest/v1/rpc/sync_delta" -> {
                    syncDeltaBody = body
                    respond("""{"server_time":"2026-12-28T20:00:00Z","cards":[],"user_card_states":[]}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
                }
                else -> error("Unexpected path: ${request.url.encodedPath}")
            }
        }) {
            expectSuccess = true
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }
        try {
            val remote = SupabaseRemoteDataSource(SupabaseConfig("https://example.test", "anon") { "jwt" }, http)
            DeltaSyncRepository(context, database, remote, activeUserId, scheduleWork = false).syncDeck(deckId)

            assertEquals(2, cardBodies.size)
            assertTrue(cardBodies[0].contains(deletedAuthorId))
            assertTrue(cardBodies[1].contains(activeUserId))
            assertTrue(database.pendingCardMutationDao().pending(deckId).isEmpty())
            assertTrue(syncDeltaBody.contains("rev-active"))
            assertTrue(!syncDeltaBody.contains("rev-other"))
            assertEquals(SyncStatus.SYNCED, database.reviewLogDao().getById("rev-active")?.syncStatus)
            assertEquals(SyncStatus.PENDING_PUSH, database.reviewLogDao().getById("rev-other")?.syncStatus)
        } finally {
            http.close()
        }
    }

    @Test fun signOutClearsLocalDatabaseAndUpdateUsernameRecreatesDeletedProfile() = runBlocking {
        val userId = "recreate-user"
        val now = 3_000_000L
        database.cardDao().upsert(CardEntity("c-old", "d-old", frontJson = "{}", backJson = "{}", createdAt = now, updatedAt = now))
        val methods = mutableListOf<String>()
        val http = HttpClient(MockEngine { request ->
            methods += "${request.method.value} ${request.url.encodedPath}"
            val responseBody = if (request.method.value == "PATCH") "[]" else """[{"id":"$userId","username":"Marcel"}]"""
            respond(responseBody, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) }
        }
        try {
            val remote = SupabaseRemoteDataSource(SupabaseConfig("https://example.test", "anon") { "jwt" }, http)
            val repository = AppRepository(context, database, remote, scheduleSyncWork = false)

            val updated = repository.updateUsername(AppSession(userId, "a@b.c", "jwt", null, null), "Marcel")
            assertEquals("Marcel", updated.username)
            assertEquals(listOf("PATCH /rest/v1/profiles", "POST /rest/v1/profiles"), methods)

            repository.signOut()
            assertEquals(null, database.cardDao().get("c-old"))
            assertEquals(null, repository.session())
        } finally {
            http.close()
        }
    }
}
