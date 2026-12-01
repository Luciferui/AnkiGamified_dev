package com.example.ankigamified.data.remote

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.android.Android
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.auth.Auth
import io.ktor.client.plugins.auth.providers.BearerTokens
import io.ktor.client.plugins.auth.providers.bearer
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.get
import io.ktor.client.request.head
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.File

data class SupabaseConfig(val url: String, val anonKey: String, val accessToken: suspend () -> String?)

@Serializable
data class SyncDeltaRequest(
    @SerialName("p_deck_id") val deckId: String,
    @SerialName("p_since") val since: String,
    @SerialName("p_reviews") val reviews: List<ReviewDto>,
    @SerialName("p_states") val states: List<UserCardStateDto>,
)

@Serializable
data class ReviewDto(
    val id: String,
    @SerialName("card_id") val cardId: String,
    val rating: Int,
    @SerialName("response_time_ms") val responseTimeMs: Int,
    @SerialName("combo_count") val comboCount: Int,
    @SerialName("xp_earned") val xpEarned: Int,
    @SerialName("scheduled_days") val scheduledDays: Double,
    @SerialName("elapsed_days") val elapsedDays: Double,
    @SerialName("reviewed_at") val reviewedAt: String,
)

@Serializable
data class UserCardStateDto(
    @SerialName("card_id") val cardId: String,
    val state: String,
    val stability: Double,
    val difficulty: Double,
    val reps: Int,
    val lapses: Int,
    @SerialName("interval_days") val intervalDays: Double,
    @SerialName("due_at") val dueAt: String,
    @SerialName("last_reviewed_at") val lastReviewedAt: String?,
    @SerialName("updated_at") val updatedAt: String,
)

@Serializable
data class SyncDeltaResponse(
    @SerialName("server_time") val serverTime: String,
    val cards: List<CardDto> = emptyList(),
    @SerialName("user_card_states") val states: List<RemoteStateDto> = emptyList(),
)

@Serializable
data class CardDto(
    val id: String,
    @SerialName("deck_id") val deckId: String,
    @SerialName("author_id") val authorId: String? = null,
    @SerialName("anki_note_guid") val ankiNoteGuid: String? = null,
    @SerialName("card_type") val cardType: String,
    @SerialName("front_json") val frontJson: JsonObject,
    @SerialName("back_json") val backJson: JsonObject,
    val tags: List<String> = emptyList(),
    @SerialName("global_difficulty") val globalDifficulty: Double,
    @SerialName("total_reviews") val totalReviews: Int,
    val status: String,
    val version: Int,
    @SerialName("created_at") val createdAt: String,
    @SerialName("updated_at") val updatedAt: String,
)

@Serializable
data class RemoteStateDto(
    @SerialName("user_id") val userId: String,
    @SerialName("card_id") val cardId: String,
    @SerialName("deck_id") val deckId: String,
    val state: String,
    val stability: Double,
    val difficulty: Double,
    val reps: Int,
    val lapses: Int,
    @SerialName("interval_days") val intervalDays: Double,
    @SerialName("due_at") val dueAt: String,
    @SerialName("last_reviewed_at") val lastReviewedAt: String? = null,
    @SerialName("updated_at") val updatedAt: String,
)

@Serializable
data class LeaderboardEntry(
    @SerialName("user_id") val userId: String,
    val username: String,
    @SerialName("avatar_url") val avatarUrl: String? = null,
    @SerialName("weighted_mastery_score") val weightedMasteryScore: Double,
    @SerialName("mastered_cards_count") val masteredCardsCount: Long,
    @SerialName("total_cards_reviewed") val totalCardsReviewed: Long,
    @SerialName("mature_retention_rate") val matureRetentionRate: Double? = null,
    @SerialName("median_response_ms") val medianResponseMs: Double,
    @SerialName("current_streak") val currentStreak: Int,
    @SerialName("longest_streak") val longestStreak: Int,
    @SerialName("contribution_score") val contributionScore: Long,
    @SerialName("total_deck_xp") val totalDeckXp: Long,
)

class SupabaseRemoteDataSource(
    private val config: SupabaseConfig,
    private val client: HttpClient = createClient(config),
) {
    private val root = config.url.trimEnd('/')

    suspend fun syncDelta(request: SyncDeltaRequest): SyncDeltaResponse = client.post("$root/rest/v1/rpc/sync_delta") {
        contentType(ContentType.Application.Json)
        setBody(request)
    }.body()

    suspend fun leaderboard(deckId: String): List<LeaderboardEntry> = client.post("$root/rest/v1/rpc/get_deck_leaderboard") {
        contentType(ContentType.Application.Json)
        setBody(mapOf("p_deck_id" to deckId))
    }.body()

    suspend fun uploadCard(payloadJson: String) {
        val response = client.post("$root/rest/v1/cards") {
            header("Prefer", "resolution=merge-duplicates,return=minimal")
            contentType(ContentType.Application.Json)
            setBody(Json.parseToJsonElement(payloadJson))
        }
        check(response.status.isSuccess()) { "Card upload failed: ${response.status}" }
    }

    suspend fun uploadMedia(file: File, fileName: String, contentType: String) {
        val url = "$root/storage/v1/object/card-media/$fileName"
        if (client.head(url).status.isSuccess()) return
        val response = client.post(url) {
            header("x-upsert", "true")
            header(HttpHeaders.ContentType, contentType)
            setBody(file.readBytes())
        }
        check(response.status.isSuccess()) { "Media upload failed: ${response.status}" }
    }

    suspend fun downloadMedia(fileName: String, cacheDirectory: File): File {
        val output = File(cacheDirectory, fileName)
        if (output.exists() && output.length() > 0) return output
        output.parentFile?.mkdirs()
        val bytes: ByteArray = client.get("$root/storage/v1/object/public/card-media/$fileName").body()
        output.writeBytes(bytes)
        return output
    }

    companion object {
        fun createClient(config: SupabaseConfig): HttpClient = HttpClient(Android) {
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
            install(HttpTimeout) { requestTimeoutMillis = 60_000; connectTimeoutMillis = 15_000; socketTimeoutMillis = 60_000 }
            install(Auth) {
                bearer {
                    loadTokens { config.accessToken()?.let { BearerTokens(it, "") } }
                    sendWithoutRequest { request -> request.url.host == config.url.substringAfter("://").substringBefore('/') }
                }
            }
            defaultRequest {
                header("apikey", config.anonKey)
                header(HttpHeaders.Accept, ContentType.Application.Json)
            }
        }
    }
}
