package com.example.ankigamified

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.example.ankigamified.ui.AnkiGamifiedApp
import com.example.ankigamified.ui.viewmodel.CardEditorViewModel
import com.example.ankigamified.ui.viewmodel.DecksViewModel
import com.example.ankigamified.ui.viewmodel.ReviewViewModel
import com.example.ankigamified.ui.viewmodel.LeaderboardViewModel
import com.example.ankigamified.ui.viewmodel.ApkgImportViewModel
import com.example.ankigamified.ui.viewmodel.ExploreViewModel
import com.example.ankigamified.ui.viewmodel.ManageCardsViewModel

class MainActivity : ComponentActivity() {
    private val repository get() = (application as AnkiGamifiedApplication).repository
    private val decksViewModel by viewModels<DecksViewModel> { DecksViewModel.Factory(application, repository) }
    private val reviewViewModel by viewModels<ReviewViewModel> { ReviewViewModel.Factory(repository) }
    private val editorViewModel by viewModels<CardEditorViewModel> { CardEditorViewModel.Factory(repository) }
    private val leaderboardViewModel by viewModels<LeaderboardViewModel> { LeaderboardViewModel.Factory(repository) }
    private val importViewModel by viewModels<ApkgImportViewModel> { ApkgImportViewModel.Factory(application, repository) }
    private val exploreViewModel by viewModels<ExploreViewModel> { ExploreViewModel.Factory(application, repository) }
    private val manageCardsViewModel by viewModels<ManageCardsViewModel> { ManageCardsViewModel.Factory(repository) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AnkiGamifiedApp(
                decksViewModel,
                reviewViewModel,
                editorViewModel,
                leaderboardViewModel,
                importViewModel,
                exploreViewModel,
                manageCardsViewModel,
            )
        }
    }

}
