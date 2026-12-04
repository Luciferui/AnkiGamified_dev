package com.example.ankigamified

import android.os.Bundle
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.example.ankigamified.ui.AnkiGamifiedApp
import com.example.ankigamified.ui.viewmodel.CardEditorViewModel
import com.example.ankigamified.ui.viewmodel.DecksUiEvent
import com.example.ankigamified.ui.viewmodel.DecksViewModel
import com.example.ankigamified.ui.viewmodel.ReviewViewModel
import com.example.ankigamified.ui.viewmodel.LeaderboardViewModel
import com.example.ankigamified.ui.viewmodel.ApkgImportViewModel
import com.example.ankigamified.ui.viewmodel.ExploreViewModel

class MainActivity : ComponentActivity() {
    private val repository get() = (application as AnkiGamifiedApplication).repository
    private val decksViewModel by viewModels<DecksViewModel> { DecksViewModel.Factory(application, repository) }
    private val reviewViewModel by viewModels<ReviewViewModel> { ReviewViewModel.Factory(repository) }
    private val editorViewModel by viewModels<CardEditorViewModel> { CardEditorViewModel.Factory(repository) }
    private val leaderboardViewModel by viewModels<LeaderboardViewModel> { LeaderboardViewModel.Factory(repository) }
    private val importViewModel by viewModels<ApkgImportViewModel> { ApkgImportViewModel.Factory(application, repository) }
    private val exploreViewModel by viewModels<ExploreViewModel> { ExploreViewModel.Factory(application, repository) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleAuthCallback(intent)
        setContent {
            AnkiGamifiedApp(decksViewModel, reviewViewModel, editorViewModel, leaderboardViewModel, importViewModel, exploreViewModel)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleAuthCallback(intent)
    }

    private fun handleAuthCallback(intent: Intent?) {
        val uri = intent?.data ?: return
        val fragment = uri.fragment.orEmpty()
        val accessToken = uri.getQueryParameter("access_token")
            ?: Uri.parse("https://callback.invalid/?$fragment").getQueryParameter("access_token")
        if (!accessToken.isNullOrBlank()) decksViewModel.onEvent(DecksUiEvent.GoogleCallback(accessToken))
    }
}
