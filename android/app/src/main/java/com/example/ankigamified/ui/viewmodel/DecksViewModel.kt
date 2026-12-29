package com.example.ankigamified.ui.viewmodel

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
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
enum class AppRoute { DECKS, REVIEW, EDITOR, LEADERBOARD, APKG_IMPORT, MANAGE_CARDS }
enum class DeckDialog { CREATE, JOIN }

data class DecksUiState(
    val session: AppSession? = null,
    val email: String = "",
    val password: String = "",
    val usernameInput: String = "",
    val decks: List<DeckSummary> = emptyList(),
    val route: AppRoute = AppRoute.DECKS,
    val mainTab: MainTab = MainTab.MY_DECKS,
    val selectedDeckId: String? = null,
    val selectedInspectCardId: String? = null,
    val returnToManageCards: Boolean = false,
    val dialog: DeckDialog? = null,
    val loading: Boolean = false,
    val syncingDeckId: String? = null,
    val dailyNewCardLimit: Int = AppRepository.DEFAULT_DAILY_NEW_CARD_LIMIT,
    val online: Boolean = false,
    val error: String? = null,
    val notice: String? = null,
)

sealed interface DecksUiEvent {
    data class EmailChanged(val value: String) : DecksUiEvent
    data class PasswordChanged(val value: String) : DecksUiEvent
    data class UsernameChanged(val value: String) : DecksUiEvent
    data object SaveUsername : DecksUiEvent
    data object SignIn : DecksUiEvent
    data object SignUp : DecksUiEvent
    data object SignOut : DecksUiEvent
    data class OpenDeck(val deckId: String) : DecksUiEvent
    data class SelectTab(val tab: MainTab) : DecksUiEvent
    data object StartReview : DecksUiEvent
    data object OpenManageCards : DecksUiEvent
    data class InspectCard(val cardId: String) : DecksUiEvent
    data object OpenEditor : DecksUiEvent
    data object OpenLeaderboard : DecksUiEvent
    data object OpenApkgImport : DecksUiEvent
    data object BackToDecks : DecksUiEvent
    data class ShowDialog(val value: DeckDialog?) : DecksUiEvent
    data class CreateDeck(val title: String, val description: String) : DecksUiEvent
    data class JoinDeck(val code: String) : DecksUiEvent
    data class SyncDeck(val deckId: String) : DecksUiEvent
    data class SetDailyNewCardLimit(val deckId: String, val limit: Int) : DecksUiEvent
    data class RemoveDeck(val deckId: String) : DecksUiEvent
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
            is DecksUiEvent.UsernameChanged -> mutableState.update { it.copy(usernameInput = event.value, error = null) }
            DecksUiEvent.SaveUsername -> saveUsername()
            DecksUiEvent.SignIn -> authenticate(signUp = false)
            DecksUiEvent.SignUp -> authenticate(signUp = true)
            DecksUiEvent.SignOut -> viewModelScope.launch {
                repository.signOut()
                mutableState.value = DecksUiState(online = online())
            }
            is DecksUiEvent.OpenDeck -> mutableState.update {
                val userId = it.session?.userId
                it.copy(
                    selectedDeckId = event.deckId,
                    dailyNewCardLimit = userId?.let { id -> repository.dailyNewCardLimit(id, event.deckId) }
                        ?: AppRepository.DEFAULT_DAILY_NEW_CARD_LIMIT,
                    route = AppRoute.DECKS, error = null, notice = null,
                )
            }
            is DecksUiEvent.SelectTab -> mutableState.update { it.copy(mainTab = event.tab, selectedDeckId = null, selectedInspectCardId = null, returnToManageCards = false, route = AppRoute.DECKS, dialog = null, error = null, notice = null) }
            DecksUiEvent.StartReview -> mutableState.update { it.copy(route = AppRoute.REVIEW, selectedInspectCardId = null, returnToManageCards = false) }
            DecksUiEvent.OpenManageCards -> mutableState.update { it.copy(route = AppRoute.MANAGE_CARDS, selectedInspectCardId = null, returnToManageCards = false) }
            is DecksUiEvent.InspectCard -> mutableState.update { it.copy(route = AppRoute.REVIEW, selectedInspectCardId = event.cardId, returnToManageCards = true) }
            DecksUiEvent.OpenEditor -> mutableState.update { it.copy(route = AppRoute.EDITOR, returnToManageCards = it.route == AppRoute.MANAGE_CARDS) }
            DecksUiEvent.OpenLeaderboard -> mutableState.update { it.copy(route = AppRoute.LEADERBOARD) }
            DecksUiEvent.OpenApkgImport -> mutableState.update { it.copy(route = AppRoute.APKG_IMPORT) }
            DecksUiEvent.BackToDecks -> mutableState.update {
                when {
                    it.route != AppRoute.DECKS && it.returnToManageCards && it.route in setOf(AppRoute.EDITOR, AppRoute.REVIEW) -> {
                        it.copy(route = AppRoute.MANAGE_CARDS, selectedInspectCardId = null, returnToManageCards = false, dialog = null, error = null)
                    }
                    it.route != AppRoute.DECKS -> {
                        it.copy(route = AppRoute.DECKS, selectedInspectCardId = null, returnToManageCards = false, dialog = null, error = null)
                    }
                    else -> {
                        it.copy(selectedDeckId = null, selectedInspectCardId = null, returnToManageCards = false, dialog = null, error = null, notice = null)
                    }
                }
            }
            is DecksUiEvent.ShowDialog -> mutableState.update { it.copy(dialog = event.value, error = null) }
            is DecksUiEvent.CreateDeck -> viewModelScope.launch { runAction { repository.createDeck(event.title, event.description, requireUser()); refresh(); mutableState.update { it.copy(dialog = null, notice = "Paquet créé") } } }
            is DecksUiEvent.JoinDeck -> viewModelScope.launch { runAction { repository.joinDeck(event.code, requireUser()); refresh(); mutableState.update { it.copy(dialog = null, notice = "Paquet rejoint") } } }
            is DecksUiEvent.SyncDeck -> sync(event.deckId)
            is DecksUiEvent.SetDailyNewCardLimit -> {
                val userId = uiState.value.session?.userId
                if (userId != null) runCatching { repository.setDailyNewCardLimit(userId, event.deckId, event.limit) }
                    .onSuccess { mutableState.update { it.copy(dailyNewCardLimit = event.limit, notice = "Limite quotidienne mise à jour", error = null) } }
                    .onFailure { failure -> mutableState.update { it.copy(error = failure.message ?: "Limite invalide") } }
            }
            is DecksUiEvent.RemoveDeck -> viewModelScope.launch {
                runAction {
                    val userId = requireUser()
                    val deck = mutableState.value.decks.firstOrNull { it.deck.id == event.deckId }?.deck
                        ?: error("Paquet introuvable")
                    val deleting = deck.ownerId == userId
                    repository.removeDeck(event.deckId, userId, deleteDeck = deleting)
                    refresh()
                    mutableState.update {
                        it.copy(
                            selectedDeckId = null,
                            notice = if (deleting) "Paquet supprimé" else "Paquet quitté",
                        )
                    }
                }
            }
            DecksUiEvent.ClearMessage -> mutableState.update { it.copy(notice = null, error = null) }
        }
    }

    fun refresh() {
        val session = repository.session()
        mutableState.update { it.copy(session = session, online = online(), loading = session != null) }
        if (session == null) return
        viewModelScope.launch {
            runCatching { repository.refreshProfile(session) }
                .onSuccess { refreshed -> mutableState.update { it.copy(session = refreshed, usernameInput = refreshed.username.orEmpty()) } }
            runCatching { repository.refreshDecks(session.userId) }
                .onSuccess { decks -> mutableState.update { it.copy(session = it.session ?: session, decks = decks, loading = false, online = online(), error = null) } }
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
        if (signUp && current.usernameInput.trim().length !in 2..32) {
            mutableState.update { it.copy(error = "Le pseudo doit contenir entre 2 et 32 caractères.") }
            return
        }
        viewModelScope.launch {
            mutableState.update { it.copy(loading = true, error = null) }
            runCatching { if (signUp) repository.signUp(current.email.trim(), current.password, current.usernameInput.trim()) else repository.signIn(current.email.trim(), current.password) }
                .onSuccess { session -> mutableState.update { it.copy(session = session, password = "", loading = false) }; refresh() }
                .onFailure { failure -> mutableState.update { it.copy(loading = false, error = failure.message ?: "Authentification impossible") } }
        }
    }

    private fun saveUsername() {
        val session = uiState.value.session ?: return
        val username = uiState.value.usernameInput.trim()
        if (username.length !in 2..32) {
            mutableState.update { it.copy(error = "Le pseudo doit contenir entre 2 et 32 caractères.") }
            return
        }
        viewModelScope.launch {
            mutableState.update { it.copy(loading = true, error = null) }
            runCatching { repository.updateUsername(session, username) }
                .onSuccess { updated -> mutableState.update { it.copy(session = updated, usernameInput = updated.username.orEmpty(), loading = false, notice = "Pseudo mis à jour") } }
                .onFailure { failure -> mutableState.update { it.copy(loading = false, error = if (failure.message?.contains("23505") == true || failure.message?.contains("duplicate", true) == true || failure.message?.contains("409") == true) "Ce pseudo est déjà utilisé." else failure.message ?: "Impossible d’enregistrer le pseudo." ) } }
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
