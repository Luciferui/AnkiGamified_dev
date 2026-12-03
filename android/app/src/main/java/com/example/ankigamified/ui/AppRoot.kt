package com.example.ankigamified.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.example.ankigamified.ui.screens.AuthScreen
import com.example.ankigamified.ui.screens.CardEditorScreen
import com.example.ankigamified.ui.screens.DecksScreen
import com.example.ankigamified.ui.screens.ReviewScreen
import com.example.ankigamified.ui.screens.LeaderboardScreen
import com.example.ankigamified.ui.screens.ApkgImportScreen
import com.example.ankigamified.ui.theme.AnkiGamifiedTheme
import com.example.ankigamified.ui.viewmodel.AppRoute
import com.example.ankigamified.ui.viewmodel.CardEditorUiEvent
import com.example.ankigamified.ui.viewmodel.CardEditorViewModel
import com.example.ankigamified.ui.viewmodel.DecksUiEvent
import com.example.ankigamified.ui.viewmodel.DecksViewModel
import com.example.ankigamified.ui.viewmodel.ReviewUiEvent
import com.example.ankigamified.ui.viewmodel.ReviewViewModel
import com.example.ankigamified.ui.viewmodel.LeaderboardUiEvent
import com.example.ankigamified.ui.viewmodel.LeaderboardViewModel
import com.example.ankigamified.ui.viewmodel.ApkgImportUiEvent
import com.example.ankigamified.ui.viewmodel.ApkgImportViewModel

@Composable
fun AnkiGamifiedApp(decksViewModel: DecksViewModel, reviewViewModel: ReviewViewModel, editorViewModel: CardEditorViewModel, leaderboardViewModel: LeaderboardViewModel, importViewModel: ApkgImportViewModel) {
    val decks by decksViewModel.uiState.collectAsState()
    val review by reviewViewModel.uiState.collectAsState()
    val editor by editorViewModel.uiState.collectAsState()
    val leaderboard by leaderboardViewModel.uiState.collectAsState()
    val importState by importViewModel.uiState.collectAsState()
    LaunchedEffect(decks.route, decks.selectedDeckId) {
        val deckId = decks.selectedDeckId ?: return@LaunchedEffect
        when (decks.route) {
            AppRoute.REVIEW -> reviewViewModel.onEvent(ReviewUiEvent.Load(deckId))
            AppRoute.EDITOR -> editorViewModel.onEvent(CardEditorUiEvent.Open(deckId))
            AppRoute.LEADERBOARD -> leaderboardViewModel.onEvent(LeaderboardUiEvent.Load(deckId))
            AppRoute.APKG_IMPORT -> importViewModel.onEvent(ApkgImportUiEvent.Open(deckId))
            AppRoute.DECKS -> Unit
        }
    }
    val canNavigateBack = decks.session != null &&
        (decks.route != AppRoute.DECKS || decks.selectedDeckId != null) &&
        !(decks.route == AppRoute.APKG_IMPORT && importState.running)
    BackHandler(enabled = canNavigateBack) {
        if (decks.route == AppRoute.REVIEW || decks.route == AppRoute.APKG_IMPORT) {
            decksViewModel.refresh()
        }
        decksViewModel.onEvent(DecksUiEvent.BackToDecks)
    }
    AnkiGamifiedTheme {
        when {
            decks.session == null -> AuthScreen(decks, decksViewModel::onEvent)
            decks.route == AppRoute.REVIEW -> ReviewScreen(review, reviewViewModel::onEvent) {
                decksViewModel.refresh()
                decksViewModel.onEvent(DecksUiEvent.BackToDecks)
            }
            decks.route == AppRoute.EDITOR -> CardEditorScreen(
                state = editor,
                onEvent = editorViewModel::onEvent,
                onSaved = {
                    decksViewModel.refresh()
                    decksViewModel.onEvent(DecksUiEvent.BackToDecks)
                },
                onBack = { decksViewModel.onEvent(DecksUiEvent.BackToDecks) },
            )
            decks.route == AppRoute.LEADERBOARD -> LeaderboardScreen(leaderboard, leaderboardViewModel::onEvent) { decksViewModel.onEvent(DecksUiEvent.BackToDecks) }
            decks.route == AppRoute.APKG_IMPORT -> ApkgImportScreen(importState, decks.decks, importViewModel::onEvent) {
                decksViewModel.refresh()
                decksViewModel.onEvent(DecksUiEvent.BackToDecks)
            }
            else -> DecksScreen(
                state = decks,
                onEvent = decksViewModel::onEvent,
                onStart = { decksViewModel.onEvent(DecksUiEvent.OpenDeck(it)); decksViewModel.onEvent(DecksUiEvent.StartReview) },
                onAddCard = { decksViewModel.onEvent(DecksUiEvent.OpenDeck(it)); decksViewModel.onEvent(DecksUiEvent.OpenEditor) },
                onLeaderboard = { decksViewModel.onEvent(DecksUiEvent.OpenDeck(it)); decksViewModel.onEvent(DecksUiEvent.OpenLeaderboard) },
                onImport = { decksViewModel.onEvent(DecksUiEvent.OpenDeck(it)); decksViewModel.onEvent(DecksUiEvent.OpenApkgImport) },
            )
        }
    }
}
