package com.example.ankigamified.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.example.ankigamified.ui.components.DuoBottomNavigation
import com.example.ankigamified.ui.components.DuoTab
import com.example.ankigamified.ui.screens.ApkgImportScreen
import com.example.ankigamified.ui.screens.AuthScreen
import com.example.ankigamified.ui.screens.CardEditorScreen
import com.example.ankigamified.ui.screens.DecksScreen
import com.example.ankigamified.ui.screens.ExploreDecksScreen
import com.example.ankigamified.ui.screens.LeaderboardScreen
import com.example.ankigamified.ui.screens.ReviewScreen
import com.example.ankigamified.ui.theme.AnkiGamifiedTheme
import com.example.ankigamified.ui.viewmodel.ApkgImportUiEvent
import com.example.ankigamified.ui.viewmodel.ApkgImportViewModel
import com.example.ankigamified.ui.viewmodel.AppRoute
import com.example.ankigamified.ui.viewmodel.CardEditorUiEvent
import com.example.ankigamified.ui.viewmodel.CardEditorViewModel
import com.example.ankigamified.ui.viewmodel.DecksUiEvent
import com.example.ankigamified.ui.viewmodel.DecksViewModel
import com.example.ankigamified.ui.viewmodel.ExploreUiEvent
import com.example.ankigamified.ui.viewmodel.ExploreViewModel
import com.example.ankigamified.ui.viewmodel.LeaderboardUiEvent
import com.example.ankigamified.ui.viewmodel.LeaderboardViewModel
import com.example.ankigamified.ui.viewmodel.MainTab
import com.example.ankigamified.ui.viewmodel.ReviewUiEvent
import com.example.ankigamified.ui.viewmodel.ReviewViewModel

@Composable
fun AnkiGamifiedApp(
    decksViewModel: DecksViewModel,
    reviewViewModel: ReviewViewModel,
    editorViewModel: CardEditorViewModel,
    leaderboardViewModel: LeaderboardViewModel,
    importViewModel: ApkgImportViewModel,
    exploreViewModel: ExploreViewModel,
) {
    val decks by decksViewModel.uiState.collectAsState()
    val review by reviewViewModel.uiState.collectAsState()
    val editor by editorViewModel.uiState.collectAsState()
    val leaderboard by leaderboardViewModel.uiState.collectAsState()
    val importState by importViewModel.uiState.collectAsState()
    val explore by exploreViewModel.uiState.collectAsState()

    LaunchedEffect(decks.route, decks.selectedDeckId, decks.mainTab) {
        when {
            decks.route == AppRoute.REVIEW -> decks.selectedDeckId?.let { reviewViewModel.onEvent(ReviewUiEvent.Load(it)) }
            decks.route == AppRoute.EDITOR -> decks.selectedDeckId?.let { editorViewModel.onEvent(CardEditorUiEvent.Open(it)) }
            decks.route == AppRoute.LEADERBOARD -> decks.selectedDeckId?.let { leaderboardViewModel.onEvent(LeaderboardUiEvent.Load(it)) }
            decks.route == AppRoute.APKG_IMPORT -> decks.selectedDeckId?.let { importViewModel.onEvent(ApkgImportUiEvent.Open(it)) }
            decks.route == AppRoute.DECKS && decks.mainTab == MainTab.LEADERBOARD && decks.selectedDeckId == null -> leaderboardViewModel.onEvent(LeaderboardUiEvent.LoadGlobal)
            decks.route == AppRoute.DECKS && decks.mainTab == MainTab.EXPLORE -> exploreViewModel.onEvent(ExploreUiEvent.Retry)
        }
    }
    LaunchedEffect(explore.joinedDeckId) {
        if (explore.joinedDeckId != null) {
            decksViewModel.refresh()
            decksViewModel.onEvent(DecksUiEvent.SelectTab(MainTab.MY_DECKS))
            exploreViewModel.onEvent(ExploreUiEvent.JoinedHandled)
        }
    }

    val showMainTabs = decks.session != null && decks.route == AppRoute.DECKS && decks.selectedDeckId == null
    val canNavigateBack = decks.session != null &&
        (decks.route != AppRoute.DECKS || decks.selectedDeckId != null || decks.mainTab != MainTab.MY_DECKS) &&
        !(decks.route == AppRoute.APKG_IMPORT && importState.running)
    BackHandler(enabled = canNavigateBack) {
        if (decks.route != AppRoute.DECKS) {
            if (decks.route == AppRoute.REVIEW || decks.route == AppRoute.APKG_IMPORT) decksViewModel.refresh()
            decksViewModel.onEvent(DecksUiEvent.BackToDecks)
        } else if (decks.selectedDeckId != null) {
            decksViewModel.onEvent(DecksUiEvent.BackToDecks)
        } else {
            decksViewModel.onEvent(DecksUiEvent.SelectTab(MainTab.MY_DECKS))
        }
    }

    AnkiGamifiedTheme {
        if (showMainTabs) {
            Scaffold(
                bottomBar = {
                    DuoBottomNavigation(
                        selected = when (decks.mainTab) {
                            MainTab.MY_DECKS -> DuoTab.MY_DECKS
                            MainTab.LEADERBOARD -> DuoTab.LEADERBOARD
                            MainTab.EXPLORE -> DuoTab.EXPLORE
                        },
                        onSelect = { tab ->
                            val mainTab = when (tab) {
                                DuoTab.MY_DECKS -> MainTab.MY_DECKS
                                DuoTab.LEADERBOARD -> MainTab.LEADERBOARD
                                DuoTab.EXPLORE -> MainTab.EXPLORE
                            }
                            decksViewModel.onEvent(DecksUiEvent.SelectTab(mainTab))
                        },
                    )
                },
            ) { padding ->
                Box(Modifier.fillMaxSize().padding(padding)) {
                    when (decks.mainTab) {
                        MainTab.MY_DECKS -> DecksScreen(
                            state = decks,
                            onEvent = decksViewModel::onEvent,
                            onStart = { decksViewModel.onEvent(DecksUiEvent.OpenDeck(it)); decksViewModel.onEvent(DecksUiEvent.StartReview) },
                            onAddCard = { decksViewModel.onEvent(DecksUiEvent.OpenDeck(it)); decksViewModel.onEvent(DecksUiEvent.OpenEditor) },
                            onLeaderboard = { decksViewModel.onEvent(DecksUiEvent.OpenDeck(it)); decksViewModel.onEvent(DecksUiEvent.OpenLeaderboard) },
                            onImport = { decksViewModel.onEvent(DecksUiEvent.OpenDeck(it)); decksViewModel.onEvent(DecksUiEvent.OpenApkgImport) },
                        )
                        MainTab.LEADERBOARD -> LeaderboardScreen(
                            state = leaderboard,
                            decks = decks.decks,
                            currentUserId = decks.session?.userId,
                            onEvent = leaderboardViewModel::onEvent,
                            onBack = { decksViewModel.onEvent(DecksUiEvent.SelectTab(MainTab.MY_DECKS)) },
                        )
                        MainTab.EXPLORE -> ExploreDecksScreen(explore, exploreViewModel::onEvent)
                    }
                }
            }
        } else when {
            decks.session == null -> AuthScreen(decks, decksViewModel::onEvent)
            decks.route == AppRoute.REVIEW -> ReviewScreen(review, reviewViewModel::onEvent) {
                decksViewModel.refresh()
                decksViewModel.onEvent(DecksUiEvent.BackToDecks)
            }
            decks.route == AppRoute.EDITOR -> CardEditorScreen(
                state = editor,
                onEvent = editorViewModel::onEvent,
                onSaved = { decksViewModel.refresh(); decksViewModel.onEvent(DecksUiEvent.BackToDecks) },
                onBack = { decksViewModel.onEvent(DecksUiEvent.BackToDecks) },
            )
            decks.route == AppRoute.LEADERBOARD -> LeaderboardScreen(
                state = leaderboard,
                decks = decks.decks,
                currentUserId = decks.session?.userId,
                showBackButton = true,
                onEvent = leaderboardViewModel::onEvent,
                onBack = { decksViewModel.onEvent(DecksUiEvent.BackToDecks) },
            )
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
