package com.example.ankigamified.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.sqlite.driver.AndroidSQLiteDriver
import com.ankigamified.parser.AnkiPackageParser
import com.example.ankigamified.data.local.AppDatabase
import com.example.ankigamified.data.remote.SupabaseConfig
import com.example.ankigamified.data.remote.SupabaseRemoteDataSource
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ApkgImportIntegrationTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    private val preferences = context.getSharedPreferences("supabase-session", Context.MODE_PRIVATE)

    @After fun closeDb() { database.close(); preferences.edit().clear().commit() }

    @Test fun sampleAnkiPackageIsImportedLocallyAndRepeatedImportSkipsExistingNotes() = runBlocking {
        preferences.edit().putString("access_token", "jwt").putString("user_id", "importer").commit()
        var cardPushCount = 0
        val http = HttpClient(MockEngine { request ->
            when {
                request.url.encodedPath.endsWith("/rpc/sync_delta") -> respond(
                    """{"server_time":"${Instant.now()}" ,"cards":[],"user_card_states":[]}""",
                    HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"),
                )
                request.method == HttpMethod.Head -> respond("", HttpStatusCode.NotFound)
                request.url.encodedPath == "/rest/v1/cards" -> { cardPushCount++; respond("", HttpStatusCode.Created) }
                else -> respond("", HttpStatusCode.OK)
            }
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        val remote = SupabaseRemoteDataSource(SupabaseConfig("https://example.test", "anon") { "jwt" }, http)
        val repository = AppRepository(context, database, remote, scheduleSyncWork = false, ankiParser = AnkiPackageParser(AndroidSQLiteDriver()))
        val fixture = sequenceOf(
            File("../tests/fixtures/sample_deck.apkg"),
            File("../../tests/fixtures/sample_deck.apkg"),
            File("tests/fixtures/sample_deck.apkg"),
        ).firstOrNull(File::isFile) ?: error("sample_deck.apkg fixture not found")
        val stages = mutableListOf<com.example.ankigamified.data.ApkgImportStage>()

        val first = repository.importApkg(fixture, "deck-import", "importer") { stages += it.stage }
        val localCards = database.cardDao().count("deck-import")
        val second = repository.importApkg(fixture, "deck-import", "importer") {}

        assertTrue(first.importedCards > 0)
        assertEquals(first.importedCards, localCards)
        assertTrue(first.synced)
        assertEquals(0, second.importedCards)
        assertEquals(first.importedCards, second.skippedDuplicates)
        assertTrue(stages.containsAll(listOf(ApkgImportStage.EXTRACTING, ApkgImportStage.DEDUPLICATING_MEDIA, ApkgImportStage.INSERTING_ROOM, ApkgImportStage.SYNCING, ApkgImportStage.COMPLETED)))
        assertEquals(first.importedCards, cardPushCount)
        assertTrue(database.pendingCardMutationDao().pending("deck-import").isEmpty())
        http.close()
    }

    @Test fun modernJapanesePackageImportsItsRealCardsAndTypeAnswerTemplate() = runBlocking {
        preferences.edit().putString("access_token", "jwt").putString("user_id", "importer").commit()
        val http = HttpClient(MockEngine { request ->
            when {
                request.url.encodedPath.endsWith("/rpc/sync_delta") -> respond(
                    """{"server_time":"${Instant.now()}" ,"cards":[],"user_card_states":[]}""",
                    HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"),
                )
                request.method == HttpMethod.Head -> respond("", HttpStatusCode.NotFound)
                else -> respond("", HttpStatusCode.Created)
            }
        }) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        val remote = SupabaseRemoteDataSource(SupabaseConfig("https://example.test", "anon") { "jwt" }, http)
        val repository = AppRepository(context, database, remote, scheduleSyncWork = false, ankiParser = AnkiPackageParser())
        val sample = sequenceOf(
            File("../tests/fixtures/sample_deck.apkg"),
            File("../../tests/fixtures/sample_deck.apkg"),
            File("tests/fixtures/sample_deck.apkg"),
        ).firstOrNull(File::isFile) ?: error("sample_deck.apkg fixture not found")
        val japanese = sample.resolveSibling("Japonais.apkg")

        val result = repository.importApkg(japanese, "deck-japonais", "importer") {}

        assertEquals(178, result.importedCards)
        assertEquals(178, database.cardDao().count("deck-japonais"))
        assertTrue(result.synced)
        assertTrue(database.pendingCardMutationDao().pending("deck-japonais").isEmpty())
        val firstCard = database.cardDao().existingAnkiCards("deck-japonais").first()
        assertTrue(firstCard.frontJson.contains("\"type_answer\":\"まいにち\""))
        assertTrue(firstCard.frontJson.contains("\"css\":"))

        val secondResult = repository.importApkg(japanese, "deck-japonais", "importer") {}
        assertEquals(0, secondResult.importedCards)
        assertEquals(178, secondResult.skippedDuplicates)
        http.close()
    }
}
