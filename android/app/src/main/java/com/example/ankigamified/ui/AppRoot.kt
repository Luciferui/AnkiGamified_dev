package com.example.ankigamified.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.example.ankigamified.ui.screens.AuthScreen
import com.example.ankigamified.ui.screens.CardEditorScreen
import com.example.ankigamified.ui.screens.DecksScreen
import com.example.ankigamified.ui.screens.ReviewScreen
import com.example.ankigamified.ui.theme.AnkiGamifiedTheme
import com.example.ankigamified.ui.viewmodel.AppRoute
import com.example.ankigamified.ui.viewmodel.CardEditorUiEvent
import com.example.ankigamified.ui.viewmodel.CardEditorViewModel
import com.example.ankigamified.ui.viewmodel.DecksUiEvent
import com.example.ankigamified.ui.viewmodel.DecksViewModel
import com.example.ankigamified.ui.viewmodel.ReviewUiEvent
import com.example.ankigamified.ui.viewmodel.ReviewViewModel

@Composable
fun AnkiGamifiedApp(decksViewModel: DecksViewModel, reviewViewModel: ReviewViewModel, editorViewModel: CardEditorViewModel) {
    val decks by decksViewModel.uiState.collectAsState()
    val review by reviewViewModel.uiState.collectAsState()
    val editor by editorViewModel.uiState.collectAsState()
    LaunchedEffect(decks.route, decks.selectedDeckId) {
        val deckId = decks.selectedDeckId ?: return@LaunchedEffect
        when (decks.route) {
            AppRoute.REVIEW -> reviewViewModel.onEvent(ReviewUiEvent.Load(deckId))
            AppRoute.EDITOR -> editorViewModel.onEvent(CardEditorUiEvent.Open(deckId))
            AppRoute.DECKS -> Unit
        }
    }
    AnkiGamifiedTheme {
        when {
            decks.session == null -> AuthScreen(decks, decksViewModel::onEvent)
            decks.route == AppRoute.REVIEW -> ReviewScreen(review, reviewViewModel::onEvent) { decksViewModel.onEvent(DecksUiEvent.BackToDecks) }
            decks.route == AppRoute.EDITOR -> CardEditorScreen(editor, editorViewModel::onEvent) {
                decksViewModel.refresh()
                decksViewModel.onEvent(DecksUiEvent.BackToDecks)
            }
            else -> DecksScreen(
                state = decks,
                onEvent = decksViewModel::onEvent,
                onStart = { decksViewModel.onEvent(DecksUiEvent.OpenDeck(it)); decksViewModel.onEvent(DecksUiEvent.StartReview) },
                onAddCard = { decksViewModel.onEvent(DecksUiEvent.OpenDeck(it)); decksViewModel.onEvent(DecksUiEvent.OpenEditor) },
            )
        }
    }
}
