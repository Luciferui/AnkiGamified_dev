package com.example.ankigamified.ui.viewmodel

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.ankigamified.data.AppRepository
import com.example.ankigamified.data.AppSession
import com.example.ankigamified.data.DeckSummary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class MainTab { MY_DECKS, LEADERBOARD, EXPLORE }
enum class AppRoute { DECKS, REVIEW, EDITOR, LEADERBOARD, APKG_IMPORT }
enum class DeckDialog { CREATE, JOIN }

data class DecksUiState(
    val session: AppSession? = null,
    val email: String = "",
    val password: String = "",
    val decks: List<DeckSummary> = emptyList(),
    val route: AppRoute = AppRoute.DECKS,
    val mainTab: MainTab = MainTab.MY_DECKS,
    val selectedDeckId: String? = null,
    val dialog: DeckDialog? = null,
    val loading: Boolean = false,
    val syncingDeckId: String? = null,
    val online: Boolean = false,
    val error: String? = null,
    val notice: String? = null,
)

sealed interface DecksUiEvent {
    data class EmailChanged(val value: String) : DecksUiEvent
    data class PasswordChanged(val value: String) : DecksUiEvent
    data object SignIn : DecksUiEvent
    data object SignUp : DecksUiEvent
    data object GoogleSignIn : DecksUiEvent
    data object SignOut : DecksUiEvent
    data class GoogleCallback(val accessToken: String) : DecksUiEvent
    data class OpenDeck(val deckId: String) : DecksUiEvent
    data class SelectTab(val tab: MainTab) : DecksUiEvent
    data object StartReview : DecksUiEvent
    data object OpenEditor : DecksUiEvent
    data object OpenLeaderboard : DecksUiEvent
    data object OpenApkgImport : DecksUiEvent
    data object BackToDecks : DecksUiEvent
    data class ShowDialog(val value: DeckDialog?) : DecksUiEvent
    data class CreateDeck(val title: String, val description: String) : DecksUiEvent
    data class JoinDeck(val code: String) : DecksUiEvent
    data class SyncDeck(val deckId: String) : DecksUiEvent
    data object ClearMessage : DecksUiEvent
}

class DecksViewModel(private val app: Application, private val repository: AppRepository) : AndroidViewModel(app) {
    private val mutableState = MutableStateFlow(DecksUiState(session = repository.session(), online = online()))
    val uiState: StateFlow<DecksUiState> = mutableState.asStateFlow()

    init { refresh() }

    fun onEvent(event: DecksUiEvent) {
        when (event) {
            is DecksUiEvent.EmailChanged -> mutableState.update { it.copy(email = event.value, error = null) }
            is DecksUiEvent.PasswordChanged -> mutableState.update { it.copy(password = event.value, error = null) }
            DecksUiEvent.SignIn -> authenticate(signUp = false)
            DecksUiEvent.SignUp -> authenticate(signUp = true)
            DecksUiEvent.GoogleSignIn -> mutableState.update { it.copy(notice = repository.googleAuthUrl()) }
            DecksUiEvent.SignOut -> { repository.signOut(); mutableState.value = DecksUiState(online = online()) }
            is DecksUiEvent.GoogleCallback -> viewModelScope.launch { runAction { repository.acceptGoogleToken(event.accessToken); refresh() } }
            is DecksUiEvent.OpenDeck -> mutableState.update { it.copy(selectedDeckId = event.deckId, route = AppRoute.DECKS, error = null, notice = null) }
            is DecksUiEvent.SelectTab -> mutableState.update { it.copy(mainTab = event.tab, selectedDeckId = null, route = AppRoute.DECKS, dialog = null, error = null, notice = null) }
            DecksUiEvent.StartReview -> mutableState.update { it.copy(route = AppRoute.REVIEW) }
            DecksUiEvent.OpenEditor -> mutableState.update { it.copy(route = AppRoute.EDITOR) }
            DecksUiEvent.OpenLeaderboard -> mutableState.update { it.copy(route = AppRoute.LEADERBOARD) }
            DecksUiEvent.OpenApkgImport -> mutableState.update { it.copy(route = AppRoute.APKG_IMPORT) }
            DecksUiEvent.BackToDecks -> mutableState.update {
                if (it.route != AppRoute.DECKS) {
                    it.copy(route = AppRoute.DECKS, dialog = null, error = null)
                } else {
                    it.copy(selectedDeckId = null, dialog = null, error = null, notice = null)
                }
            }
            is DecksUiEvent.ShowDialog -> mutableState.update { it.copy(dialog = event.value, error = null) }
            is DecksUiEvent.CreateDeck -> viewModelScope.launch { runAction { repository.createDeck(event.title, event.description, requireUser()); refresh(); mutableState.update { it.copy(dialog = null, notice = "Paquet créé") } } }
            is DecksUiEvent.JoinDeck -> viewModelScope.launch { runAction { repository.joinDeck(event.code, requireUser()); refresh(); mutableState.update { it.copy(dialog = null, notice = "Paquet rejoint") } } }
            is DecksUiEvent.SyncDeck -> sync(event.deckId)
            DecksUiEvent.ClearMessage -> mutableState.update { it.copy(notice = null, error = null) }
        }
    }

    fun refresh() {
        val session = repository.session()
        mutableState.update { it.copy(session = session, online = online(), loading = session != null) }
        if (session == null) return
        viewModelScope.launch {
            runCatching { repository.refreshDecks(session.userId) }
                .onSuccess { decks -> mutableState.update { it.copy(session = session, decks = decks, loading = false, online = online(), error = null) } }
                .onFailure {
                    val local = runCatching { repository.localDecks(session.userId) }.getOrDefault(emptyList())
                    mutableState.update { it.copy(decks = local, loading = false, online = online(), error = if (local.isEmpty()) "Connexion indisponible. Réessayez lorsque le réseau revient." else null) }
                }
        }
    }

    private fun authenticate(signUp: Boolean) {
        val current = uiState.value
        if (current.email.isBlank() || current.password.length < 6) {
            mutableState.update { it.copy(error = "Saisissez un email et un mot de passe d'au moins 6 caractères.") }
            return
        }
        viewModelScope.launch {
            mutableState.update { it.copy(loading = true, error = null) }
            runCatching { if (signUp) repository.signUp(current.email.trim(), current.password) else repository.signIn(current.email.trim(), current.password) }
                .onSuccess { session -> mutableState.update { it.copy(session = session, password = "", loading = false) }; refresh() }
                .onFailure { failure -> mutableState.update { it.copy(loading = false, error = failure.message ?: "Authentification impossible") } }
        }
    }

    private fun sync(deckId: String) {
        viewModelScope.launch {
            mutableState.update { it.copy(syncingDeckId = deckId, error = null) }
            runCatching { repository.syncDeck(deckId) }
                .onSuccess { refresh(); mutableState.update { it.copy(syncingDeckId = null, notice = "Synchronisation terminée") } }
                .onFailure { failure -> mutableState.update { it.copy(syncingDeckId = null, error = failure.message ?: "Échec de la synchronisation") } }
        }
    }

    private suspend fun runAction(block: suspend () -> Unit) {
        mutableState.update { it.copy(loading = true, error = null) }
        runCatching { block() }.onFailure { failure -> mutableState.update { it.copy(loading = false, error = failure.message ?: "Une erreur est survenue") } }
        if (mutableState.value.loading) mutableState.update { it.copy(loading = false) }
    }

    private fun requireUser() = repository.session()?.userId ?: error("Connectez-vous pour continuer")

    private fun online(): Boolean {
        val manager = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = manager.activeNetwork ?: return false
        return manager.getNetworkCapabilities(network)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

    class Factory(private val app: Application, private val repository: AppRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = DecksViewModel(app, repository) as T
    }
}
