package com.example.ankigamified.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.ankigamified.data.local.AppDatabase
import com.example.ankigamified.data.local.CardEntity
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
}
