package com.example.ankigamified.data.remote

import android.content.Context
import android.content.SharedPreferences
import io.ktor.client.plugins.auth.providers.BearerTokens
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Shared token storage used by foreground requests and WorkManager syncs. */
internal class SupabaseSessionTokenStore(context: Context) {
    private val preferences: SharedPreferences = context.applicationContext
        .getSharedPreferences("supabase-session", Context.MODE_PRIVATE)

    fun accessToken(): String? = preferences.getString("access_token", null)

    fun refreshToken(): String? = preferences.getString("refresh_token", null)

    suspend fun refresh(
        oldTokens: BearerTokens,
        refreshSession: suspend (String) -> AuthSessionDto,
    ): BearerTokens? = refreshMutex.withLock {
        val currentAccessToken = accessToken()
        val currentRefreshToken = refreshToken()

        // Another client (for example a WorkManager run) may have already rotated this token.
        if (!currentAccessToken.isNullOrBlank() && currentAccessToken != oldTokens.accessToken) {
            val latestRefreshToken = currentRefreshToken ?: return@withLock null
            return@withLock BearerTokens(currentAccessToken, latestRefreshToken)
        }

        val tokenToRefresh = currentRefreshToken ?: oldTokens.refreshToken?.takeIf { it.isNotBlank() }
            ?: return@withLock null
        val session = refreshSession(tokenToRefresh)
        val newRefreshToken = session.refreshToken?.takeIf(String::isNotBlank) ?: return@withLock null

        // Store both values together because Supabase rotates refresh tokens on use.
        preferences.edit()
            .putString("access_token", session.accessToken)
            .putString("refresh_token", newRefreshToken)
            .apply()
        BearerTokens(session.accessToken, newRefreshToken)
    }

    private companion object {
        // Refresh tokens are single use; serialize rotations across app and worker clients.
        val refreshMutex = Mutex()
    }
}
