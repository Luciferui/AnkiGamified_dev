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
import com.example.ankigamified.data.sync.DeltaSyncRepository
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DeltaSyncRepositoryTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()

    @After fun closeDb() = database.close()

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
}
