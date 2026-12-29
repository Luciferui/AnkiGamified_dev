package com.example.ankigamified.data.remote

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.android.Android
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.plugins.auth.Auth
import io.ktor.client.plugins.auth.authProviders
import io.ktor.client.plugins.auth.providers.BearerAuthProvider
import io.ktor.client.plugins.auth.providers.BearerTokens
import io.ktor.client.plugins.auth.providers.bearer
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.get
import io.ktor.client.request.delete
import io.ktor.client.request.head
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.request.parameter
import io.ktor.client.request.patch
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.File

data class SupabaseConfig(
    val url: String,
    val anonKey: String,
    val refreshToken: suspend () -> String? = { null },
    val refreshTokens: suspend (BearerTokens) -> BearerTokens? = { null },
    val accessToken: suspend () -> String? = { null },
)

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
    @SerialName("difficulty_sum") val difficultySum: Double = 0.0,
    val status: String,
    @SerialName("flag_count") val flagCount: Int = 0,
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
    @SerialName("overall_retention_rate") val overallRetentionRate: Double? = null,
)

@Serializable
data class GlobalLeaderboardEntry(
    @SerialName("user_id") val userId: String,
    val username: String,
    @SerialName("avatar_url") val avatarUrl: String? = null,
    @SerialName("total_xp") val totalXp: Long,
    @SerialName("weighted_mastery_score") val weightedMasteryScore: Double,
    @SerialName("mastered_cards_count") val masteredCardsCount: Long,
    @SerialName("total_cards_reviewed") val totalCardsReviewed: Long,
    @SerialName("mature_retention_rate") val matureRetentionRate: Double? = null,
    @SerialName("median_response_ms") val medianResponseMs: Double,
    @SerialName("current_streak") val currentStreak: Int,
    @SerialName("longest_streak") val longestStreak: Int,
    @SerialName("contribution_score") val contributionScore: Long,
    @SerialName("decks_count") val decksCount: Long,
    @SerialName("overall_retention_rate") val overallRetentionRate: Double? = null,
)

@Serializable
data class CatalogDeckDto(
    val id: String,
    val title: String,
    val description: String = "",
    @SerialName("owner_id") val ownerId: String,
    @SerialName("owner_username") val ownerUsername: String,
    @SerialName("member_count") val memberCount: Long,
    @SerialName("card_count") val cardCount: Long,
    @SerialName("is_member") val isMember: Boolean,
    @SerialName("created_at") val createdAt: String,
    @SerialName("updated_at") val updatedAt: String,
)

@Serializable
data class AuthUserDto(val id: String, val email: String? = null)

@Serializable
data class ProfileDto(val id: String, val username: String)

@Serializable
data class ProfileUpsertDto(val id: String, val username: String)

@Serializable
data class ProfileUpdateDto(val username: String)

@Serializable
data class AuthSessionDto(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String? = null,
    @SerialName("expires_in") val expiresIn: Long = 3600,
    val user: AuthUserDto,
)

@Serializable
data class DeckDto(
    val id: String,
    val title: String,
    val description: String = "",
    @SerialName("owner_id") val ownerId: String,
    @SerialName("invite_code") val inviteCode: String = "",
    @SerialName("is_public") val isPublic: Boolean = false,
    @SerialName("created_at") val createdAt: String,
    @SerialName("updated_at") val updatedAt: String,
)

@Serializable
data class DeckMemberDto(
    @SerialName("deck_id") val deckId: String,
    @SerialName("user_id") val userId: String,
    val role: String = "editor",
    @SerialName("daily_goal") val dailyGoal: Int = 20,
    @SerialName("current_streak") val currentStreak: Int = 0,
    @SerialName("longest_streak") val longestStreak: Int = 0,
    @SerialName("last_studied_date") val lastStudiedDate: String? = null,
    @SerialName("joined_at") val joinedAt: String,
)

@Serializable
data class DeckCreateRequest(
    val title: String,
    val description: String,
    @SerialName("owner_id") val ownerId: String,
    @SerialName("is_public") val isPublic: Boolean = false,
)

@Serializable
data class DeckMemberRequest(
    @SerialName("deck_id") val deckId: String,
    @SerialName("user_id") val userId: String,
    val role: String = "owner",
)

@Serializable
data class CardFlagRequest(
    @SerialName("card_id") val cardId: String,
    @SerialName("user_id") val userId: String,
    val reason: String,
)

class SupabaseRemoteDataSource(
    private val config: SupabaseConfig,
    private val client: HttpClient = createClient(config),
) {
    private val root = config.url.trimEnd('/')

    /** Clears cached bearer tokens so account switches reload the active session tokens. */
    fun clearAuthCache() {
        client.authProviders.filterIsInstance<BearerAuthProvider>().forEach {
            it.clearToken()
        }
    }

    suspend fun signIn(email: String, password: String): AuthSessionDto {
        val response = client.post("$root/auth/v1/token?grant_type=password") {
            contentType(ContentType.Application.Json)
            setBody(mapOf("email" to email, "password" to password))
        }
        check(response.status.isSuccess()) { "Sign-in failed: ${response.status}" }
        return response.body()
    }

    suspend fun signUp(email: String, password: String): AuthSessionDto {
        val response = client.post("$root/auth/v1/signup") {
            contentType(ContentType.Application.Json)
            setBody(mapOf("email" to email, "password" to password))
        }
        check(response.status.isSuccess()) { "Sign-up failed: ${response.status}" }
        return response.body()
    }

    suspend fun profile(userId: String, accessToken: String): ProfileDto? = client.get("$root/rest/v1/profiles") {
        header(HttpHeaders.Authorization, "Bearer $accessToken")
        parameter("select", "id,username")
        parameter("id", "eq.$userId")
    }.body<List<ProfileDto>>().firstOrNull()

    suspend fun saveProfile(userId: String, username: String, accessToken: String): ProfileDto {
        val response = client.post("$root/rest/v1/profiles") {
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            header("Prefer", "resolution=merge-duplicates,return=representation")
            contentType(ContentType.Application.Json)
            setBody(ProfileUpsertDto(userId, username))
        }
        check(response.status.isSuccess()) { "Impossible d’enregistrer le pseudo : ${response.status}" }
        return response.body<List<ProfileDto>>().first()
    }

    suspend fun updateProfile(userId: String, username: String, accessToken: String): ProfileDto {
        val response = client.patch("$root/rest/v1/profiles") {
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            header("Prefer", "return=representation")
            parameter("id", "eq.$userId")
            contentType(ContentType.Application.Json)
            setBody(ProfileUpdateDto(username))
        }
        check(response.status.isSuccess()) { "Impossible de modifier le pseudo : ${response.status}" }
        return response.body<List<ProfileDto>>().firstOrNull()
            ?: error("Profil introuvable pour cet utilisateur")
    }

    suspend fun decksForUser(userId: String): List<DeckDto> {
        val memberships: List<DeckMemberDto> = client.get("$root/rest/v1/deck_members") {
            parameter("select", "deck_id,user_id,role,daily_goal,current_streak,longest_streak,last_studied_date,joined_at")
            parameter("user_id", "eq.$userId")
        }.body()
        val ids = memberships.map { it.deckId }.distinct()
        if (ids.isEmpty()) return emptyList()
        return client.get("$root/rest/v1/decks") {
            parameter("select", "id,title,description,owner_id,invite_code,is_public,created_at,updated_at")
            parameter("id", "in.(${ids.joinToString(",")})")
            parameter("order", "updated_at.desc")
        }.body()
    }

    suspend fun membersForUser(userId: String): List<DeckMemberDto> = client.get("$root/rest/v1/deck_members") {
        parameter("select", "deck_id,user_id,role,daily_goal,current_streak,longest_streak,last_studied_date,joined_at")
        parameter("user_id", "eq.$userId")
    }.body()

    suspend fun createDeck(request: DeckCreateRequest): DeckDto {
        val response = client.post("$root/rest/v1/decks") {
            header("Prefer", "return=representation")
            contentType(ContentType.Application.Json)
            setBody(request)
        }
        check(response.status.isSuccess()) { "Deck creation failed: ${response.status}" }
        val deck = response.body<List<DeckDto>>().first()
        val membership = client.post("$root/rest/v1/deck_members") {
            header("Prefer", "resolution=merge-duplicates,return=minimal")
            contentType(ContentType.Application.Json)
            setBody(DeckMemberRequest(deck.id, request.ownerId, "owner"))
        }
        check(membership.status.isSuccess()) { "Deck membership creation failed: ${membership.status}" }
        return deck
    }

    suspend fun joinDeck(inviteCode: String, userId: String): DeckDto {
        val matching: List<DeckDto> = client.get("$root/rest/v1/decks") {
            parameter("select", "id,title,description,owner_id,invite_code,is_public,created_at,updated_at")
            parameter("invite_code", "eq.$inviteCode")
        }.body()
        val deck = matching.firstOrNull() ?: error("Code d'invitation inconnu")
        val response = client.post("$root/rest/v1/deck_members") {
            header("Prefer", "resolution=merge-duplicates,return=minimal")
            contentType(ContentType.Application.Json)
            setBody(DeckMemberRequest(deck.id, userId, "member"))
        }
        check(response.status.isSuccess()) { "Joining deck failed: ${response.status}" }
        return deck
    }

    suspend fun leaveDeck(deckId: String, userId: String) {
        val response = client.delete("$root/rest/v1/deck_members") {
            parameter("deck_id", "eq.$deckId")
            parameter("user_id", "eq.$userId")
        }
        check(response.status.isSuccess()) { "Impossible de quitter ce paquet: ${response.status}" }
    }

    suspend fun deleteDeck(deckId: String) {
        val response = client.delete("$root/rest/v1/decks") {
            parameter("id", "eq.$deckId")
        }
        check(response.status.isSuccess()) { "Impossible de supprimer ce paquet: ${response.status}" }
    }

    suspend fun cardsForDeck(deckId: String): List<CardDto> = client.get("$root/rest/v1/cards") {
        parameter("select", "id,deck_id,author_id,anki_note_guid,card_type,front_json,back_json,tags,global_difficulty,total_reviews,difficulty_sum,status,flag_count,version,created_at,updated_at")
        parameter("deck_id", "eq.$deckId")
        parameter("status", "eq.active")
        parameter("order", "created_at.asc")
    }.body()

    suspend fun statesForDeck(deckId: String): List<RemoteStateDto> = client.get("$root/rest/v1/user_card_states") {
        parameter("select", "user_id,card_id,deck_id,state,stability,difficulty,reps,lapses,interval_days,due_at,last_reviewed_at,updated_at")
        parameter("deck_id", "eq.$deckId")
    }.body()

    suspend fun flagCard(request: CardFlagRequest) {
        val response = client.post("$root/rest/v1/card_flags") {
            contentType(ContentType.Application.Json)
            setBody(request)
        }
        check(response.status.isSuccess()) { "Card report failed: ${response.status}" }
    }

    suspend fun syncDelta(request: SyncDeltaRequest): SyncDeltaResponse = client.post("$root/rest/v1/rpc/sync_delta") {
        contentType(ContentType.Application.Json)
        setBody(request)
    }.body()

    suspend fun leaderboard(deckId: String): List<LeaderboardEntry> = client.post("$root/rest/v1/rpc/get_deck_leaderboard") {
        contentType(ContentType.Application.Json)
        setBody(mapOf("p_deck_id" to deckId))
    }.body()

    suspend fun globalLeaderboard(): List<GlobalLeaderboardEntry> = client.post("$root/rest/v1/rpc/get_global_leaderboard") {
        contentType(ContentType.Application.Json)
        setBody(emptyMap<String, String>())
    }.body()

    suspend fun decksCatalog(search: String? = null): List<CatalogDeckDto> = client.post("$root/rest/v1/rpc/get_decks_catalog") {
        contentType(ContentType.Application.Json)
        setBody(mapOf("p_search" to search))
    }.body()

    suspend fun joinDeckById(deckId: String): Boolean = client.post("$root/rest/v1/rpc/join_deck_from_catalog") {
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
        require(MEDIA_REFERENCE.matches(fileName)) { "Invalid content-addressed media name" }
        val url = "$root/storage/v1/object/card-media/$fileName"
        val existing = try {
            client.head(url)
        } catch (error: ClientRequestException) {
            if (error.response.status == HttpStatusCode.NotFound) null else throw error
        }
        if (existing?.status?.isSuccess() == true) return
        if (existing != null && existing.status != HttpStatusCode.NotFound) {
            error("Media existence check failed: ${existing.status}")
        }
        val response = client.post(url) {
            header("x-upsert", "true")
            header(HttpHeaders.ContentType, contentType)
            setBody(file.readBytes())
        }
        check(response.status.isSuccess()) { "Media upload failed: ${response.status}" }
    }

    suspend fun downloadMedia(fileName: String, cacheDirectory: File): File {
        require(MEDIA_REFERENCE.matches(fileName)) { "Invalid content-addressed media name" }
        val output = File(cacheDirectory, fileName)
        if (output.exists() && output.length() > 0) return output
        output.parentFile?.mkdirs()
        val bytes: ByteArray = client.get("$root/storage/v1/object/public/card-media/$fileName").body()
        output.writeBytes(bytes)
        return output
    }

    companion object {
        fun sessionConfig(context: android.content.Context, url: String, anonKey: String): SupabaseConfig {
            val store = SupabaseSessionTokenStore(context)
            return SupabaseConfig(
                url = url,
                anonKey = anonKey,
                accessToken = store::accessToken,
                refreshToken = store::refreshToken,
                refreshTokens = { old ->
                    store.refresh(old) { refreshToken -> refreshSessionWithoutSession(url, anonKey, refreshToken) }
                },
            )
        }

        private suspend fun refreshSessionWithoutSession(url: String, anonKey: String, refreshToken: String): AuthSessionDto {
            val refreshClient = HttpClient(Android) {
                expectSuccess = true
                install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
                install(HttpTimeout) { requestTimeoutMillis = 30_000; connectTimeoutMillis = 15_000; socketTimeoutMillis = 30_000 }
                defaultRequest { header("apikey", anonKey) }
            }
            return try {
                refreshClient.post("${url.trimEnd('/')}/auth/v1/token?grant_type=refresh_token") {
                    contentType(ContentType.Application.Json)
                    setBody(mapOf("refresh_token" to refreshToken))
                }.body()
            } finally {
                refreshClient.close()
            }
        }

        fun createClient(config: SupabaseConfig): HttpClient = HttpClient(Android) {
            expectSuccess = true
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
            install(HttpTimeout) { requestTimeoutMillis = 60_000; connectTimeoutMillis = 15_000; socketTimeoutMillis = 60_000 }
            install(Auth) {
                bearer {
                    loadTokens {
                        val accessToken = config.accessToken()
                        val refreshToken = config.refreshToken()
                        accessToken?.let { BearerTokens(it, refreshToken.orEmpty()) }
                    }
                    refreshTokens {
                        val old = oldTokens ?: return@refreshTokens null
                        config.refreshTokens(old)
                    }
                    sendWithoutRequest { request -> request.url.host == config.url.substringAfter("://").substringBefore('/') }
                }
            }
            defaultRequest {
                header("apikey", config.anonKey)
                header(HttpHeaders.Accept, ContentType.Application.Json)
            }
        }

        private val MEDIA_REFERENCE = Regex("^[0-9a-f]{64}\\.[a-z0-9]{1,10}$")
    }
}
