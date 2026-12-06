package com.example.ankigamified.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.content.pm.PackageManager
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.graphics.Typeface
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Badge
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.ElevatedButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.text.HtmlCompat
import androidx.core.content.ContextCompat
import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.window.Dialog
import com.example.ankigamified.data.DeckSummary
import com.example.ankigamified.data.local.CardEntity
import com.example.ankigamified.data.remote.LeaderboardEntry
import com.example.ankigamified.domain.fsrs.ReviewRating
import com.example.ankigamified.ui.viewmodel.AppRoute
import com.example.ankigamified.ui.viewmodel.CardEditorUiEvent
import com.example.ankigamified.ui.viewmodel.CardEditorUiState
import com.example.ankigamified.ui.viewmodel.DeckDialog
import com.example.ankigamified.ui.viewmodel.DecksUiEvent
import com.example.ankigamified.ui.viewmodel.DecksUiState
import com.example.ankigamified.ui.viewmodel.ReviewCardUi
import com.example.ankigamified.ui.viewmodel.ReviewUiEvent
import com.example.ankigamified.ui.viewmodel.ReviewUiState
import com.example.ankigamified.ui.viewmodel.LeaderboardMetric
import com.example.ankigamified.ui.viewmodel.LeaderboardUiEvent
import com.example.ankigamified.ui.viewmodel.LeaderboardUiState
import com.example.ankigamified.ui.viewmodel.ApkgImportUiEvent
import com.example.ankigamified.ui.viewmodel.ApkgImportUiState
import com.example.ankigamified.ui.viewmodel.ExploreUiState
import com.example.ankigamified.ui.viewmodel.ExploreUiEvent
import com.example.ankigamified.ui.components.DuoButton
import com.example.ankigamified.ui.components.DuoCard
import com.example.ankigamified.ui.components.DuoProgressBar
import com.example.ankigamified.ui.components.DuoStatPill
import com.example.ankigamified.ui.theme.DuoBlue
import com.example.ankigamified.ui.theme.DuoBlueEdge
import com.example.ankigamified.ui.theme.DuoGreen
import com.example.ankigamified.ui.theme.DuoGold
import com.example.ankigamified.ui.theme.DuoGreenEdge
import com.example.ankigamified.ui.theme.DuoOrange
import com.example.ankigamified.ui.theme.DuoPurple
import com.example.ankigamified.ui.theme.DuoRed
import com.example.ankigamified.data.ApkgImportStage
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import java.io.File

@Composable
fun AuthScreen(state: DecksUiState, onEvent: (DecksUiEvent) -> Unit) {
    val uriHandler = LocalUriHandler.current
    LaunchedEffect(state.notice) {
        val authUrl = state.notice?.takeIf { it.startsWith("http") }
        if (authUrl != null) {
            runCatching { uriHandler.openUri(authUrl) }
            onEvent(DecksUiEvent.ClearMessage)
        }
    }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLow).padding(24.dp), contentAlignment = Alignment.Center) {
        DuoCard(Modifier.fillMaxWidth(), accent = DuoGreen) {
                Text("🦉", fontSize = 52.sp, modifier = Modifier.align(Alignment.CenterHorizontally))
                Text("Anki Gamifié", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.align(Alignment.CenterHorizontally))
                Text("Apprends un peu chaque jour. Tes révisions restent disponibles hors ligne.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(state.email, { onEvent(DecksUiEvent.EmailChanged(it)) }, label = { Text("Email") }, singleLine = true, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
                OutlinedTextField(state.password, { onEvent(DecksUiEvent.PasswordChanged(it)) }, label = { Text("Mot de passe") }, singleLine = true, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), visualTransformation = PasswordVisualTransformation())
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                DuoButton(if (state.loading) "Connexion…" else "Se connecter", { onEvent(DecksUiEvent.SignIn) }, enabled = !state.loading, modifier = Modifier.fillMaxWidth())
                DuoButton("Créer un compte email", { onEvent(DecksUiEvent.SignUp) }, enabled = !state.loading, color = DuoBlue, edgeColor = DuoBlueEdge, modifier = Modifier.fillMaxWidth())
                DuoButton("Continuer avec Google", { onEvent(DecksUiEvent.GoogleSignIn) }, enabled = !state.loading, color = DuoBlue, edgeColor = DuoBlueEdge, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
fun DecksScreen(
    state: DecksUiState,
    onEvent: (DecksUiEvent) -> Unit,
    onStart: (String) -> Unit,
    onAddCard: (String) -> Unit,
    onLeaderboard: (String) -> Unit,
    onImport: (String) -> Unit,
) {
    val deckId = state.selectedDeckId
    Scaffold { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 20.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        if (deckId == null) "Mes paquets" else state.decks.firstOrNull { it.deck.id == deckId }?.deck?.title ?: "Paquet",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(state.session?.email ?: "Session connectée", color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                TextButton(onClick = { if (deckId != null) onEvent(DecksUiEvent.BackToDecks) else onEvent(DecksUiEvent.SignOut) }) { Text(if (deckId != null) "‹ Retour" else "Déconnexion") }
            }
            if (deckId == null) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    DuoButton("+ Créer", { onEvent(DecksUiEvent.ShowDialog(DeckDialog.CREATE)) }, modifier = Modifier.weight(1f))
                    DuoButton("🔑 Code", { onEvent(DecksUiEvent.ShowDialog(DeckDialog.JOIN)) }, color = DuoBlue, edgeColor = DuoBlueEdge, modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val status = when { !state.online -> "Hors ligne"; state.syncingDeckId != null -> "Synchronisation…"; else -> "En ligne" }
                    DuoStatPill(if (state.online) "🌐 $status" else "📴 $status", color = if (state.online) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.errorContainer, contentColor = if (state.online) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onErrorContainer)
                    state.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
                if (state.loading && state.decks.isEmpty()) Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                else if (state.decks.isEmpty()) Text("Aucun paquet pour le moment. Créez-en un ou rejoignez un groupe.", Modifier.padding(vertical = 24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                else LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.weight(1f).padding(top = 14.dp)) {
                    items(state.decks, key = { it.deck.id }) { summary -> DeckTile(summary, state, onEvent) { onEvent(DecksUiEvent.OpenDeck(summary.deck.id)) } }
                }
                state.notice?.let { Text(it, modifier = Modifier.padding(12.dp), color = MaterialTheme.colorScheme.primary) }
            } else {
                val summary = state.decks.firstOrNull { it.deck.id == deckId }
                if (summary != null) {
                    DeckDetail(summary, state, onEvent, { onStart(deckId) }, { onAddCard(deckId) }, { onLeaderboard(deckId) }, { onImport(deckId) })
                } else Text("Chargement du paquet…")
            }
        }
    }
    if (state.dialog != null) DeckEntryDialog(state.dialog, onDismiss = { onEvent(DecksUiEvent.ShowDialog(null)) }, onCreate = { title, description -> onEvent(DecksUiEvent.CreateDeck(title, description)) }, onJoin = { code -> onEvent(DecksUiEvent.JoinDeck(code)) }, error = state.error)
}

@Composable
private fun DeckTile(summary: DeckSummary, state: DecksUiState, onEvent: (DecksUiEvent) -> Unit, open: () -> Unit) {
    val tier = masteryTier(summary.masteryProgress)
    val accents = listOf(DuoGreen, DuoBlue, DuoPurple, DuoOrange, Color(0xFFFFC800))
    val accent = accents[(summary.deck.id.hashCode() and Int.MAX_VALUE) % accents.size]
    DuoCard(Modifier.fillMaxWidth().clickable(onClick = open), accent = accent) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text("${listOf("📘", "🧠", "🗺️", "🧪", "🎨")[(summary.deck.id.hashCode() and Int.MAX_VALUE) % 5]} ${summary.deck.title}", style = MaterialTheme.typography.titleLarge)
                    Text(summary.deck.description.ifBlank { "Paquet collaboratif" }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                }
                Text(tier, color = tierColor(summary.masteryProgress), fontWeight = FontWeight.Bold)
            }
            DuoProgressBar(summary.masteryProgress, color = accent)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                DuoStatPill("${summary.dueCount} dues", color = Color(0xFFFFE6E6), contentColor = DuoRed)
                DuoStatPill("🔥 ${summary.streak}", color = Color(0xFFFFF1BC))
                TextButton(onClick = { onEvent(DecksUiEvent.SyncDeck(summary.deck.id)) }, enabled = state.syncingDeckId != summary.deck.id) {
                    Text(if (state.syncingDeckId == summary.deck.id) "Sync…" else if (summary.pendingCount > 0) "Sync · ${summary.pendingCount}" else "Sync")
                }
            }
    }
}

@Composable
private fun DeckDetail(summary: DeckSummary, state: DecksUiState, onEvent: (DecksUiEvent) -> Unit, start: () -> Unit, add: () -> Unit, leaderboard: () -> Unit, import: () -> Unit) {
    val context = LocalContext.current
    var copied by remember(summary.deck.id) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(2000)
            copied = false
        }
    }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 12.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        DuoCard(Modifier.fillMaxWidth(), accent = DuoGreen) {
                Text("Maîtrise ${masteryTier(summary.masteryProgress)}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                DuoProgressBar(summary.masteryProgress)
                Text("${summary.masteredCount} maîtrisées sur ${summary.totalCards} cartes · 🔥 ${summary.streak} jours de série")
                Text("${summary.pendingCount} changements en attente", color = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Code d'invitation", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    SelectionContainer {
                        Text(
                            summary.deck.inviteCode.ifBlank { "Indisponible" },
                            style = MaterialTheme.typography.titleMedium,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Text("Partagez ce code pour inviter des membres", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (summary.deck.inviteCode.isNotBlank()) {
                    FilledTonalButton(onClick = {
                        val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Code d'invitation", summary.deck.inviteCode))
                        copied = true
                    }) {
                        Text(if (copied) "Copié ✓" else "Copier")
                    }
                }
            }
        }
        DuoButton("Réviser · ${summary.dueCount} cartes", start, modifier = Modifier.fillMaxWidth())
        DuoButton("+ Ajouter une carte", add, color = DuoBlue, edgeColor = DuoBlueEdge, modifier = Modifier.fillMaxWidth())
        DuoButton("🏆 Classement du paquet", leaderboard, color = Color(0xFFFFC800), edgeColor = Color(0xFFE5A400), modifier = Modifier.fillMaxWidth())
        DuoButton("Importer un fichier .apkg", import, color = DuoBlue, edgeColor = DuoBlueEdge, modifier = Modifier.fillMaxWidth())
        OutlinedButton(onClick = { onEvent(DecksUiEvent.SyncDeck(summary.deck.id)) }, enabled = state.syncingDeckId != summary.deck.id, modifier = Modifier.fillMaxWidth()) { Text(if (state.syncingDeckId == summary.deck.id) "Synchronisation…" else "Synchroniser maintenant") }
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        state.notice?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
    }
}

@Composable
private fun DeckEntryDialog(dialog: DeckDialog, onDismiss: () -> Unit, onCreate: (String, String) -> Unit, onJoin: (String) -> Unit, error: String?) {
    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (dialog == DeckDialog.CREATE) "Nouveau paquet" else "Rejoindre un paquet") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (dialog == DeckDialog.CREATE) {
                    OutlinedTextField(title, { title = it }, label = { Text("Nom du paquet") }, singleLine = true)
                    OutlinedTextField(description, { description = it }, label = { Text("Description") }, minLines = 2)
                } else OutlinedTextField(code, { code = it }, label = { Text("Code d'invitation") }, singleLine = true)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { Button(onClick = { if (dialog == DeckDialog.CREATE) onCreate(title, description) else onJoin(code) }, enabled = if (dialog == DeckDialog.CREATE) title.isNotBlank() else code.isNotBlank()) { Text(if (dialog == DeckDialog.CREATE) "Créer" else "Rejoindre") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } },
    )
}

@Composable
fun ReviewScreen(state: ReviewUiState, onEvent: (ReviewUiEvent) -> Unit, onBack: () -> Unit = {}) {
    val haptics = LocalHapticFeedback.current
    val card = state.current
    var reportReason by remember { mutableStateOf("") }
    LaunchedEffect(state.floatingXp) {
        if (state.floatingXp != null) { delay(950); onEvent(ReviewUiEvent.ClearFloatingXp) }
    }
    Scaffold { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 20.dp, vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = onBack) { Text("‹") }
                        Text("SESSION", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    }
                    Text("${state.totalCards - state.cards.size} / ${state.totalCards} cartes", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ComboBadge(state.combo)
                    Text("⚡ ${state.xp} XP", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.tertiary)
                }
            }
            Spacer(Modifier.height(12.dp))
            DuoProgressBar(state.progress, color = DuoBlue)
            Spacer(Modifier.height(18.dp))
            when {
                state.loading && card == null -> CircularProgressIndicator(Modifier.padding(40.dp))
                state.finished -> Column(Modifier.fillMaxWidth().weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    when {
                        state.availableCards == 0 -> {
                            Text("📚", fontSize = 52.sp)
                            Text("Ce paquet est vide", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                            Text("Ajoutez une carte ou importez un paquet Anki pour commencer.", color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                        }
                        state.earlyReviewMode -> {
                            Text("🎉 🎊 🥳", fontSize = 40.sp)
                            Text("Session terminée", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                            DuoStatPill("⚡ ${state.xp} XP gagnés · 🔥 x${"%.1f".format(comboMultiplier(state.combo))}")
                        }
                        else -> {
                            Text("🎉 🎊 🥳", fontSize = 40.sp)
                            Text(
                                if (state.totalCards == 0) "Aucune carte n'est due aujourd'hui" else "Toutes les cartes du jour sont révisées",
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center,
                            )
                            DuoStatPill("⚡ ${state.xp} XP gagnés · 🔥 x${"%.1f".format(comboMultiplier(state.combo))}")
                            Spacer(Modifier.height(12.dp))
                            DuoButton("Réviser en avance", { onEvent(ReviewUiEvent.ReviewEarly) }, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
                card != null -> {
                    key(card.id) {
                        CardFace(card, state.showingAnswer, Modifier.fillMaxWidth().weight(1f))
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("${card.memory.state.name.lowercase().replaceFirstChar(Char::uppercase)} · D_global ${"%.1f".format(card.globalDifficulty)}/10", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(onClick = { onEvent(ReviewUiEvent.OpenFlag) }) { Text("Signaler / corriger") }
                    }
                    if (!state.showingAnswer) {
                        DuoButton("Afficher la réponse", { onEvent(ReviewUiEvent.Flip) }, modifier = Modifier.fillMaxWidth())
                    } else {
                        Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DuoButton("À revoir\n${state.intervalLabels[ReviewRating.AGAIN].orEmpty()}", { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); onEvent(ReviewUiEvent.Rate(ReviewRating.AGAIN)) }, color = DuoRed, edgeColor = Color(0xFFD93636), modifier = Modifier.weight(1f).height(66.dp))
                            DuoButton("Difficile\n${state.intervalLabels[ReviewRating.HARD].orEmpty()}", { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); onEvent(ReviewUiEvent.Rate(ReviewRating.HARD)) }, color = DuoOrange, edgeColor = Color(0xFFD97F00), modifier = Modifier.weight(1f).height(66.dp))
                            DuoButton("Bien\n${state.intervalLabels[ReviewRating.GOOD].orEmpty()}", { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); onEvent(ReviewUiEvent.Rate(ReviewRating.GOOD)) }, modifier = Modifier.weight(1f).height(66.dp))
                            DuoButton("Facile\n${state.intervalLabels[ReviewRating.EASY].orEmpty()}", { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); onEvent(ReviewUiEvent.Rate(ReviewRating.EASY)) }, color = DuoBlue, edgeColor = DuoBlueEdge, modifier = Modifier.weight(1f).height(66.dp))
                        }
                    }
                    state.floatingXp?.let { FloatingXp(it) }
                }
            }
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(8.dp)) }
            if (state.reportSent) Text("Merci, le signalement a été envoyé.", color = MaterialTheme.colorScheme.primary)
        }
    }
    if (state.showFlagDialog) FlagDialog(reportReason, { reportReason = it }, { onEvent(ReviewUiEvent.CloseFlag) }, { onEvent(ReviewUiEvent.SubmitFlag(reportReason)) }, state.reporting)
}

@Composable
private fun CardFace(card: ReviewCardUi, showingAnswer: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var typedAnswer by remember(card.id) { mutableStateOf("") }
    var zoomedImage by remember(card.id) { mutableStateOf<Bitmap?>(null) }
    val rotation by animateFloatAsState(if (showingAnswer) 180f else 0f, tween(430, easing = FastOutSlowInEasing), label = "cardFlip")
    val back = rotation > 90f
    val html = if (back) revealCloze(card.backHtml) else hideCloze(card.frontHtml)
    val plainFallback = if (back) card.backText else card.frontText
    val activeCss = if (back) (card.backCss ?: card.frontCss) else card.frontCss
    val embeddedMedia = remember(html) { CardHtmlDocumentBuilder.embeddedMediaReferences(html) }
    val extraMedia = remember(card.media, embeddedMedia) { card.media.filterNot { it in embeddedMedia } }

    Card(
        modifier = modifier.padding(bottom = 4.dp).graphicsLayer { rotationY = rotation; cameraDistance = 16 * density },
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(containerColor = if (back) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
    ) {
        Column(Modifier.fillMaxSize().padding(22.dp).graphicsLayer { if (back) rotationY = 180f }.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text(if (back) "RÉPONSE" else "CARTE", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(14.dp))
            if (card.cardType == "multiple") {
                if (!back) {
                    Text(card.frontText, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                    card.multipleFields.forEach { (id, label) ->
                        var answer by remember(card.id, id) { mutableStateOf("") }
                        OutlinedTextField(answer, { answer = it }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp), label = { Text(label) }, singleLine = true)
                    }
                } else card.multipleAnswers.forEach { (label, answer) ->
                    Text("$label : $answer", modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                }
            } else if (card.cardType == "audio") {
                Text(card.frontText, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                if (!back) AudioAnswerControl()
                else Text(card.backText.ifBlank { "Comparez votre réponse vocale." }, modifier = Modifier.padding(top = 12.dp), textAlign = TextAlign.Center)
                if (back && card.media.isNotEmpty()) MediaRow(card.media)
            } else if (card.cardType == "drawing") {
                Text(card.frontText, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                if (!back) DrawingAnswerCanvas()
                else Text(card.backText.ifBlank { "Comparez votre dessin." }, modifier = Modifier.padding(top = 12.dp), textAlign = TextAlign.Center)
                if (back && card.media.isNotEmpty()) MediaRow(card.media)
            } else {
            if (isRobolectricEnvironment()) {
                RichCardText(html, Modifier.fillMaxWidth())
            } else {
                SandboxedCardWebView(
                    rawHtml = html,
                    plainTextFallback = plainFallback,
                    customCss = activeCss,
                    isBack = back,
                    typeAnswerExpected = card.typeAnswer,
                    typedAnswer = typedAnswer,
                    onPlayAudio = { ref -> playLocalAudio(context, ref) },
                    onZoomImage = { ref ->
                        CardHtmlDocumentBuilder.resolveLocalMediaFile(context, ref)?.let { file ->
                            zoomedImage = BitmapFactory.decodeFile(file.path)
                        }
                    },
                    modifier = Modifier.fillMaxWidth().weight(1f),
                )
            }
            if (card.typeAnswer != null) {
                Spacer(Modifier.height(14.dp))
                if (!back) {
                    OutlinedTextField(
                        value = typedAnswer,
                        onValueChange = { typedAnswer = it },
                        label = { Text("Votre réponse en texte plein") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    val matches = normalizeTypedAnswer(typedAnswer).equals(normalizeTypedAnswer(card.typeAnswer), ignoreCase = true)
                    Text(
                        if (typedAnswer.isBlank()) "Réponse révélée" else if (matches) "Réponse exacte" else "Comparez avec la réponse",
                        color = if (typedAnswer.isNotBlank() && matches) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
            if (extraMedia.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                MediaRow(extraMedia)
            }
            }
        }
    }
    zoomedImage?.let { image ->
        Dialog(onDismissRequest = { zoomedImage = null }) {
            Image(
                image.asImageBitmap(),
                contentDescription = "Image agrandie",
                modifier = Modifier.fillMaxWidth().clickable { zoomedImage = null },
            )
        }
    }
}

@Composable
private fun AudioAnswerControl() {
    val context = LocalContext.current
    val recorder = remember { mutableStateOf<MediaRecorder?>(null) }
    val player = remember { mutableStateOf<MediaPlayer?>(null) }
    var file by remember { mutableStateOf<File?>(null) }
    var recording by remember { mutableStateOf(false) }
    var permissionDenied by remember { mutableStateOf(false) }
    fun start() {
        runCatching {
            file?.delete()
            val temp = File(context.cacheDir, "review-${java.util.UUID.randomUUID()}.m4a")
            val active = if (android.os.Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder()
            active.setAudioSource(MediaRecorder.AudioSource.MIC)
            active.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            active.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            active.setOutputFile(temp.absolutePath); active.prepare(); active.start()
            recorder.value = active; file = temp; recording = true
        }.onFailure { permissionDenied = true }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permissionDenied = !granted
        if (granted) start()
    }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            runCatching { recorder.value?.stop() }; recorder.value?.release(); recorder.value = null
            player.value?.release(); player.value = null
            file?.delete()
        }
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(12.dp)) {
        Text("Enregistrez votre réponse vocale. Elle reste temporaire sur cet appareil.", textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                if (recording) {
                    runCatching { recorder.value?.stop() }; recorder.value?.release(); recorder.value = null; recording = false
                } else if (ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) start()
                else permission.launch(android.Manifest.permission.RECORD_AUDIO)
            }) { Text(if (recording) "Arrêter" else if (file == null) "Enregistrer" else "Réenregistrer") }
            if (!recording && file != null) OutlinedButton(onClick = {
                player.value?.release()
                player.value = MediaPlayer().apply {
                    setDataSource(file!!.absolutePath)
                    setOnCompletionListener { it.release(); player.value = null }
                    prepare(); start()
                }
            }) { Text("Réécouter") }
        }
        if (permissionDenied) Text("Autorisez le microphone pour enregistrer.", color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun DrawingAnswerCanvas() {
    var strokes by remember { mutableStateOf<List<List<Offset>>>(emptyList()) }
    var currentStroke by remember { mutableStateOf<List<Offset>>(emptyList()) }
    Column(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalAlignment = Alignment.End) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { strokes = strokes.dropLast(1); currentStroke = emptyList() }, enabled = strokes.isNotEmpty()) { Text("Annuler") }
            TextButton(onClick = { strokes = emptyList(); currentStroke = emptyList() }, enabled = strokes.isNotEmpty() || currentStroke.isNotEmpty()) { Text("Effacer") }
        }
        Canvas(
            Modifier.fillMaxWidth().height(230.dp).background(Color.White, RoundedCornerShape(14.dp))
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { currentStroke = listOf(it) },
                        onDrag = { change, _ -> currentStroke = currentStroke + change.position },
                        onDragEnd = { if (currentStroke.isNotEmpty()) strokes = strokes + listOf(currentStroke); currentStroke = emptyList() },
                    )
                }
                .pointerInput(Unit) { detectTapGestures(onTap = { strokes = strokes + listOf(listOf(it, it + Offset(.5f, .5f))) }) },
        ) {
            (strokes + listOf(currentStroke).filter { it.isNotEmpty() }).forEach { points ->
                if (points.size == 1) drawCircle(Color.Black, radius = 3.dp.toPx(), center = points.first())
                else {
                    val path = Path().apply { moveTo(points.first().x, points.first().y); points.drop(1).forEach { lineTo(it.x, it.y) } }
                    drawPath(path, Color.Black, style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round))
                }
            }
        }
    }
}

private fun normalizeTypedAnswer(value: String): String =
    java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFKC).trim().replace(Regex("\\s+"), " ")

@Composable
private fun RichCardText(html: String, modifier: Modifier = Modifier) {
    val spanned = remember(html) { HtmlCompat.fromHtml(html, HtmlCompat.FROM_HTML_MODE_COMPACT) }
    val annotated = remember(spanned) { spanned.toAnnotated() }
    Text(annotated, modifier = modifier, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
}

private fun Spanned.toAnnotated(): AnnotatedString {
    val spanned = this
    val raw = spanned.toString()
    val trimmedLength = raw.trimEnd('\n', '\r').length
    return buildAnnotatedString {
        append(raw.substring(0, trimmedLength))
        spanned.getSpans(0, trimmedLength, Any::class.java).forEach { span ->
            val start = spanned.getSpanStart(span).coerceIn(0, trimmedLength)
            val end = spanned.getSpanEnd(span).coerceIn(start, trimmedLength)
            if (start == end) return@forEach
            val style = when (span) {
                is StyleSpan -> SpanStyle(fontWeight = if (span.style and Typeface.BOLD != 0) FontWeight.Bold else FontWeight.Normal, fontStyle = if (span.style and Typeface.ITALIC != 0) androidx.compose.ui.text.font.FontStyle.Italic else androidx.compose.ui.text.font.FontStyle.Normal)
                is UnderlineSpan -> SpanStyle(textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline)
                is ForegroundColorSpan -> SpanStyle(color = Color(span.foregroundColor))
                else -> null
            }
            if (style != null) addStyle(style, start, end)
        }
    }
}

@Composable
private fun MediaRow(media: List<String>) {
    val context = LocalContext.current
    var zoomed by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        media.forEach { name ->
            val file = remember(name) { File(context.filesDir, "card-media/$name").takeIf(File::exists) ?: File(context.cacheDir, "card-media/$name") }
            val bitmap = remember(file.absolutePath) { if (file.exists() && file.extension.lowercase() in setOf("png", "jpg", "jpeg", "webp", "gif")) BitmapFactory.decodeFile(file.path) else null }
            if (bitmap != null) {
                Image(bitmap.asImageBitmap(), contentDescription = "Image de la carte", modifier = Modifier.size(100.dp).clip(RoundedCornerShape(12.dp)).clickable { zoomed = bitmap })
            } else if (name.substringAfterLast('.', "").lowercase() in setOf("mp3", "mpeg", "mp4", "wav", "ogg", "oga", "m4a", "aac", "webm", "3gp", "opus")) {
                AssistChip(onClick = {
                    if (file.exists()) runCatching {
                        MediaPlayer().apply { setDataSource(file.path); setOnPreparedListener { it.start() }; prepareAsync() }
                    }
                }, label = { Text("▶ Écouter") })
            }
        }
    }
    zoomed?.let { image -> Dialog(onDismissRequest = { zoomed = null }) { Image(image.asImageBitmap(), contentDescription = "Image agrandie", modifier = Modifier.fillMaxWidth().clickable { zoomed = null }) } }
}

@Composable
private fun ComboBadge(combo: Int) {
    val transition = rememberInfiniteTransition(label = "comboPulse")
    val pulse by transition.animateFloat(1f, 1.08f, infiniteRepeatable(tween(600), repeatMode = androidx.compose.animation.core.RepeatMode.Reverse), label = "pulse")
    val multiplier = comboMultiplier(combo)
    val tint = when { multiplier >= 3 -> Color(0xFFFFB74D); multiplier >= 2 -> Color(0xFFCE93D8); multiplier >= 1.5 -> Color(0xFF80CBC4); else -> MaterialTheme.colorScheme.tertiaryContainer }
    DuoStatPill("🔥 x${"%.1f".format(multiplier)}", color = tint.copy(alpha = 0.75f), modifier = Modifier.graphicsLayer { if (combo > 0) scaleX = pulse; if (combo > 0) scaleY = pulse })
}

private fun comboMultiplier(combo: Int) = (1.0 + combo * 0.1).coerceAtMost(3.0)

@Composable
private fun RatingButton(label: String, interval: String, color: Color, modifier: Modifier, onClick: () -> Unit) {
    DuoButton("$label\n$interval", onClick, color = color, modifier = modifier.height(62.dp))
}

@Composable
private fun FloatingXp(xp: Int) {
    val offset by animateFloatAsState(0f, tween(850), label = "xpFloat")
    Text("+$xp XP", Modifier.graphicsLayer { translationY = offset - 30f }.background(MaterialTheme.colorScheme.tertiaryContainer, CircleShape).padding(horizontal = 16.dp, vertical = 9.dp), color = MaterialTheme.colorScheme.onTertiaryContainer, fontWeight = FontWeight.Bold)
}

@Composable
fun FlagDialog(reason: String, onReason: (String) -> Unit, onDismiss: () -> Unit, onSubmit: () -> Unit, loading: Boolean = false) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Signaler ou proposer une correction") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Indiquez une erreur, un doublon ou la correction à apporter. Le signalement sera transmis au groupe.", style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(reason, onReason, modifier = Modifier.fillMaxWidth(), label = { Text("Votre remarque") }, minLines = 3)
            }
        },
        confirmButton = { Button(onSubmit, enabled = reason.isNotBlank() && !loading) { Text(if (loading) "Envoi…" else "Envoyer") } },
        dismissButton = { TextButton(onDismiss) { Text("Annuler") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CardEditorScreen(state: CardEditorUiState, onEvent: (CardEditorUiEvent) -> Unit, onSaved: () -> Unit, onBack: () -> Unit = {}) {
    val context = LocalContext.current
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let { onEvent(CardEditorUiEvent.MediaAdded(it)) } }
    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri -> uri?.let { onEvent(CardEditorUiEvent.MediaAdded(it)) } }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
        if (bitmap != null) {
            val file = File(context.cacheDir, "camera-${System.currentTimeMillis()}.jpg")
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            onEvent(CardEditorUiEvent.MediaAdded(UriCompat.fromFile(file)))
        }
    }
    LaunchedEffect(state.saved) { if (state.saved) onSaved() }
    Scaffold(bottomBar = {
        DuoButton(
            text = if (state.saving) "Enregistrement…" else "Enregistrer la carte",
            onClick = { onEvent(CardEditorUiEvent.Save) },
            enabled = !state.saving,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
        )
    }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp)) {
                    TextButton(onClick = onBack) { Text("‹ Retour") }
                    Text("Ajouter une carte", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                }
                Text("Elle est enregistrée immédiatement sur cet appareil, puis synchronisée avec le groupe.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Modèle de carte", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("basic" to "Basic · recto/verso", "cloze" to "Cloze", "multiple" to "Réponses multiples", "audio" to "Réponse audio", "drawing" to "Dessin").forEach { (value, label) ->
                        if (state.type == value) Button(onClick = { onEvent(CardEditorUiEvent.TypeChanged(value)) }) { Text(label) }
                        else OutlinedButton(onClick = { onEvent(CardEditorUiEvent.TypeChanged(value)) }) { Text(label) }
                    }
                    }
                }
            }
            item { OutlinedTextField(state.front, { onEvent(CardEditorUiEvent.FrontChanged(it)) }, modifier = Modifier.fillMaxWidth(), label = { Text(when(state.type) { "cloze" -> "Texte avec {{c1::réponse}}"; "multiple" -> "Consigne"; "audio", "drawing" -> "Consigne"; else -> "Recto" }) }, minLines = 3) }
            if (state.type == "multiple") {
                itemsIndexed(state.answerFields, key = { _, field -> field.id }) { index, field ->
                    DuoCard(Modifier.fillMaxWidth(), accent = DuoBlue) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Champ ${index + 1}", Modifier.weight(1f), fontWeight = FontWeight.Bold)
                            TextButton(onClick = { onEvent(CardEditorUiEvent.MoveField(field.id, -1)) }, enabled = index > 0) { Text("↑") }
                            TextButton(onClick = { onEvent(CardEditorUiEvent.MoveField(field.id, 1)) }, enabled = index < state.answerFields.lastIndex) { Text("↓") }
                            TextButton(onClick = { onEvent(CardEditorUiEvent.RemoveField(field.id)) }, enabled = state.answerFields.size > 2) { Text("Supprimer") }
                        }
                        OutlinedTextField(field.label, { onEvent(CardEditorUiEvent.FieldLabelChanged(field.id, it)) }, modifier = Modifier.fillMaxWidth(), label = { Text("Libellé du champ") }, singleLine = true)
                        OutlinedTextField(field.answer, { onEvent(CardEditorUiEvent.FieldAnswerChanged(field.id, it)) }, modifier = Modifier.fillMaxWidth(), label = { Text("Réponse attendue (verso)") }, singleLine = true)
                    }
                }
                item { OutlinedButton(onClick = { onEvent(CardEditorUiEvent.AddField) }) { Text("+ Ajouter un champ") } }
            } else {
                item { OutlinedTextField(state.back, { onEvent(CardEditorUiEvent.BackChanged(it)) }, modifier = Modifier.fillMaxWidth(), label = { Text("Verso / explication${if (state.type in listOf("audio", "drawing")) " (facultatif)" else ""}") }, minLines = 2) }
            }
            item { OutlinedTextField(state.tags, { onEvent(CardEditorUiEvent.TagsChanged(it)) }, modifier = Modifier.fillMaxWidth(), label = { Text("Tags (séparés par des virgules)") }, singleLine = true) }
            if (state.type != "multiple") item {
                Text("Médias", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (state.type == "audio") Text("Référence audio facultative. Vous pourrez enregistrer votre propre réponse pendant la révision.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (state.type == "drawing") Text("Image de référence facultative.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.type in listOf("basic", "cloze", "drawing")) OutlinedButton(onClick = { imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { Text(if (state.type == "drawing") "Ajouter une image de référence" else "Galerie") }
                    if (state.type in listOf("basic", "cloze")) OutlinedButton(onClick = { camera.launch(null) }) { Text("Caméra") }
                    if (state.type in listOf("basic", "cloze", "audio")) OutlinedButton(onClick = { audioPicker.launch("audio/*") }) { Text(if (state.type == "audio") "Ajouter une référence audio" else "Ajouter un son") }
                }
                state.media.forEach { uri -> Text("• ${uri.lastPathSegment?.takeLast(28) ?: "média sélectionné"}", Modifier.clickable { onEvent(CardEditorUiEvent.MediaRemoved(uri)) }, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            item {
                Text("Aperçu", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                DuoCard(Modifier.fillMaxWidth(), accent = DuoBlue) {
                    Text("RECTO", style = MaterialTheme.typography.labelLarge, color = DuoBlue)
                    Text(state.front.ifBlank { "Votre consigne apparaîtra ici." })
                    if (state.type == "multiple") state.answerFields.forEachIndexed { index, field -> Text("${index + 1}. ${field.label.ifBlank { "Libellé" }}  ·  [saisie]") }
                    Text("VERSO", style = MaterialTheme.typography.labelLarge, color = DuoGreen)
                    if (state.type == "multiple") state.answerFields.forEach { field -> Text("${field.label.ifBlank { "Champ" }} : ${field.answer.ifBlank { "réponse attendue" }}") }
                    else Text(state.back.ifBlank { if (state.type in listOf("audio", "drawing")) "Réponse libre" else "Votre réponse apparaîtra ici." })
                    if (state.media.isNotEmpty()) Text("${state.media.size} média(s) associé(s)", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item { state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) } }
        }
    }
}

private object UriCompat { fun fromFile(file: File) = android.net.Uri.fromFile(file) }

private fun masteryTier(progress: Float): String = when {
    progress >= .95f -> "Diamant"
    progress >= .80f -> "Platine"
    progress >= .60f -> "Or"
    progress >= .35f -> "Argent"
    progress >= .10f -> "Bronze"
    else -> "Débutant"
}

private fun tierColor(progress: Float) = when {
    progress >= .95f -> Color(0xFF42A5F5)
    progress >= .80f -> Color(0xFF90A4AE)
    progress >= .60f -> Color(0xFFFFB300)
    progress >= .35f -> Color(0xFF90A4AE)
    progress >= .10f -> Color(0xFFBF7A35)
    else -> Color.Gray
}

@Composable
fun LeaderboardScreen(
    state: LeaderboardUiState,
    onEvent: (LeaderboardUiEvent) -> Unit,
    onBack: () -> Unit,
    decks: List<DeckSummary> = emptyList(),
    currentUserId: String? = null,
    showBackButton: Boolean = false,
) {
    val ranked = state.rankedEntries
    Scaffold { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (showBackButton) TextButton(onClick = onBack) { Text("‹ Retour") }
                    Text(if (state.globalMode) "🏆 Classement global" else "🏆 Classement du paquet", style = MaterialTheme.typography.headlineSmall)
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LeaderboardSelector("🌐 Global", selected = state.globalMode) { onEvent(LeaderboardUiEvent.SelectDeck(null)) }
                    decks.forEach { deck ->
                        LeaderboardSelector(deck.deck.title, selected = !state.globalMode && state.deckId == deck.deck.id) {
                            onEvent(LeaderboardUiEvent.SelectDeck(deck.deck.id))
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    LeaderboardMetric.entries.filter { state.globalMode || it != LeaderboardMetric.TOTAL_XP }.forEach { metric ->
                        LeaderboardSelector(metric.title, selected = state.metric == metric) {
                            onEvent(LeaderboardUiEvent.SelectMetric(metric))
                        }
                    }
                }
                Text(metricDescription(state.metric), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
            if (state.loading) item { Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
            state.error?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.error) } }
            if (!state.loading && ranked.isEmpty() && state.error == null) item { Text(if (state.globalMode) "Aucune statistique globale pour le moment." else "Pas encore de statistiques pour ce paquet.") }
            if (ranked.isNotEmpty()) item {
                Text("Podium", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val podium = listOf(1 to ranked.getOrNull(1), 0 to ranked.getOrNull(0), 2 to ranked.getOrNull(2))
                    podium.forEach { (rank, member) ->
                        if (member == null) Spacer(Modifier.weight(1f)) else Card(
                            modifier = Modifier.weight(1f).height((if (rank == 0) 150 else 126).dp),
                            colors = CardDefaults.cardColors(containerColor = when (rank) {
                                0 -> Color(0xFFFFF1BC)
                                1 -> Color(0xFFE7EEF1)
                                else -> Color(0xFFFFE6D0)
                            }),
                        ) {
                            Column(Modifier.fillMaxSize().padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                Text(listOf("🥇", "🥈", "🥉")[rank], fontSize = 25.sp)
                                Text(member.username + if (member.userId == currentUserId) " · toi" else "", maxLines = 1, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                Text(metricValue(member, state.metric), style = MaterialTheme.typography.bodySmall)
                                if (state.metric == LeaderboardMetric.MATURE_RETENTION) {
                                    DuoProgressBar((member.matureRetentionRate ?: 0.0).toFloat(), Modifier.padding(top = 5.dp), color = DuoGreen)
                                }
                            }
                        }
                    }
                }
            }
            if (ranked.size > 3) item { Text("Membres", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) }
            itemsIndexed(ranked.drop(3), key = { _, member -> member.userId }) { index, member ->
                val rank = index + 4
                DuoCard(Modifier.fillMaxWidth(), accent = if (member.userId == currentUserId) DuoGreen else null) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("$rank. ${member.username}${if (member.userId == currentUserId) " · toi" else ""}", fontWeight = FontWeight.SemiBold)
                            Text(metricValue(member, state.metric), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                        }
                        if (state.metric == LeaderboardMetric.MATURE_RETENTION) {
                            DuoProgressBar((member.matureRetentionRate ?: 0.0).toFloat())
                            Text("${((member.matureRetentionRate ?: 0.0) * 100).roundToInt()} % · ${member.masteredCardsCount} cartes maîtrisées", style = MaterialTheme.typography.bodySmall)
                        }
                }
            }
            if (!state.globalMode) item {
                Text("Cartes les plus difficiles du groupe", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
                if (state.difficultCards.isEmpty()) Text("Aucune difficulté mesurée pour le moment.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (!state.globalMode) itemsIndexed(state.difficultCards.take(5), key = { _, card -> card.id }) { index, card -> DifficultCardRow(index + 1, card) }
        }
    }
}

@Composable
private fun LeaderboardSelector(label: String, selected: Boolean, onClick: () -> Unit) {
    Surface(onClick = onClick, color = if (selected) DuoGold else MaterialTheme.colorScheme.surfaceVariant, shape = CircleShape) {
        Text(label, Modifier.padding(horizontal = 13.dp, vertical = 9.dp), fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun DifficultCardRow(rank: Int, card: CardEntity) {
    val question = remember(card.frontJson) {
        runCatching { kotlinx.serialization.json.Json.parseToJsonElement(card.frontJson).jsonObject["text"]?.jsonPrimitive?.content }.getOrNull()
            ?: card.frontJson
    }
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("$rank. ${question.take(100)}", maxLines = 2, fontWeight = FontWeight.Medium)
                Text("${card.totalReviews} révisions · difficulté collective", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("D ${"%.1f".format(card.globalDifficulty)}", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
        }
    }
}

private fun metricDescription(metric: LeaderboardMetric) = when (metric) {
    LeaderboardMetric.TOTAL_XP -> "XP cumulés depuis toutes vos révisions, puis maîtrise pondérée en départage."
    LeaderboardMetric.WEIGHTED_MASTERY -> "Points de maîtrise pondérés par la rétention mature et la difficulté des cartes."
    LeaderboardMetric.MATURE_RETENTION -> "Réussite des cartes matures, étudiées depuis plus de 21 jours."
    LeaderboardMetric.VELOCITY -> "Temps médian de réponse par carte; le plus rapide apparaît en premier."
    LeaderboardMetric.REGULARITY -> "Série actuelle, puis meilleur streak personnel sur ce paquet."
    LeaderboardMetric.CONTRIBUTIONS -> "Cartes du paquet commun adoptées par les autres membres."
}

private fun metricValue(member: LeaderboardEntry, metric: LeaderboardMetric) = when (metric) {
    LeaderboardMetric.TOTAL_XP -> "⚡ ${member.totalDeckXp} XP"
    LeaderboardMetric.WEIGHTED_MASTERY -> "${"%.1f".format(member.weightedMasteryScore)} pts"
    LeaderboardMetric.MATURE_RETENTION -> "${((member.matureRetentionRate ?: 0.0) * 100).roundToInt()} %"
    LeaderboardMetric.VELOCITY -> "${"%.1f".format(member.medianResponseMs / 1000.0)} s"
    LeaderboardMetric.REGULARITY -> "🔥 ${member.currentStreak} · record ${member.longestStreak} j"
    LeaderboardMetric.CONTRIBUTIONS -> "${member.contributionScore} cartes"
}

@Composable
fun ApkgImportScreen(
    state: ApkgImportUiState,
    decks: List<DeckSummary>,
    onEvent: (ApkgImportUiEvent) -> Unit,
    onBack: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { onEvent(ApkgImportUiEvent.SelectFile(it)) } }
    Scaffold { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack, enabled = !state.running) { Text("‹ Retour") }
                Text("Importer un fichier .apkg", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            }
            Text("Le paquet est extrait sur l'appareil, les médias sont dédupliqués par SHA-256 et les cartes restent disponibles hors ligne.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Nouveau paquet partagé")
                androidx.compose.material3.Switch(state.createSharedDeck, onCheckedChange = { onEvent(ApkgImportUiEvent.CreateSharedDeck(it)) }, enabled = !state.running)
            }
            if (state.createSharedDeck) {
                OutlinedTextField(state.newDeckTitle, { onEvent(ApkgImportUiEvent.NewDeckTitleChanged(it)) }, label = { Text("Nom du nouveau paquet") }, singleLine = true, modifier = Modifier.fillMaxWidth(), enabled = !state.running)
            } else {
                Box {
                    val selected = decks.firstOrNull { it.deck.id == state.selectedDeckId }
                    OutlinedButton(onClick = { menuOpen = true }, enabled = !state.running, modifier = Modifier.fillMaxWidth()) { Text(selected?.deck?.title ?: "Choisir le paquet de destination") }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        decks.forEach { deck -> DropdownMenuItem(text = { Text(deck.deck.title) }, onClick = { onEvent(ApkgImportUiEvent.SelectDeck(deck.deck.id)); menuOpen = false }) }
                    }
                }
            }
            state.selectedFileName?.let { Text("Fichier : $it", style = MaterialTheme.typography.bodyMedium) }
            state.progress?.let { progress ->
                Text(importStageLabel(progress.stage), fontWeight = FontWeight.SemiBold)
                if (progress.total > 0) {
                    DuoProgressBar(progress.current.toFloat() / progress.total)
                    Text("${progress.current} / ${progress.total}", style = MaterialTheme.typography.bodySmall)
                } else CircularProgressIndicator()
            }
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            state.result?.let { result ->
                Text("${result.importedCards} cartes importées · ${result.skippedDuplicates} doublons ignorés", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                Text(if (result.synced) "Synchronisation terminée." else "Import enregistré localement; synchronisation mise en attente du réseau.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            DuoButton(
                text = if (state.running) "Import en cours…" else if (state.result != null) "Importer un autre fichier" else "Choisir un fichier .apkg",
                onClick = { picker.launch(arrayOf("*/*")) },
                enabled = !state.running && (state.createSharedDeck && state.newDeckTitle.isNotBlank() || !state.createSharedDeck && state.selectedDeckId != null),
                color = DuoBlue,
                edgeColor = DuoBlueEdge,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

private fun importStageLabel(stage: ApkgImportStage) = when (stage) {
    ApkgImportStage.EXTRACTING -> "1/4 · Extraction des cartes et médias"
    ApkgImportStage.DEDUPLICATING_MEDIA -> "2/4 · Déduplication des médias SHA-256"
    ApkgImportStage.INSERTING_ROOM -> "3/4 · Enregistrement dans la base locale"
    ApkgImportStage.SYNCING -> "4/4 · Synchronisation avec Supabase"
    ApkgImportStage.COMPLETED -> "Import terminé"
}

private val clozeRegex = Regex("\\{\\{c\\d+::(.*?)(?:::(.*?))?\\}\\}", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private fun hideCloze(value: String) = clozeRegex.replace(value) { "[…]" }
private fun revealCloze(value: String) = clozeRegex.replace(value) { it.groupValues[1] }
