package com.example.ankigamified.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ankigamified.data.remote.CatalogDeckDto
import com.example.ankigamified.ui.components.DuoButton
import com.example.ankigamified.ui.components.DuoCard
import com.example.ankigamified.ui.components.DuoStatPill
import com.example.ankigamified.ui.viewmodel.ExploreUiEvent
import com.example.ankigamified.ui.viewmodel.ExploreUiState
import com.example.ankigamified.ui.theme.DuoBlue

@Composable
fun ExploreDecksScreen(state: ExploreUiState, onEvent: (ExploreUiEvent) -> Unit) {
    Scaffold { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 18.dp)) {
            Text("🌍 Explorer", Modifier.padding(top = 18.dp), style = MaterialTheme.typography.headlineMedium)
            Text("Des paquets partagés par la communauté", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(14.dp))
            OutlinedTextField(
                value = state.search,
                onValueChange = { onEvent(ExploreUiEvent.SearchChanged(it)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = CircleShape,
                label = { Text("🔍 Rechercher un paquet…") },
                trailingIcon = {
                    if (state.search.isNotEmpty()) IconButton(onClick = { onEvent(ExploreUiEvent.SearchChanged("")) }) { Text("✕") }
                },
            )
            Spacer(Modifier.height(10.dp))
            if (!state.online) DuoStatPill("📴 Hors ligne", color = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer)
            state.error?.let { message ->
                DuoCard(Modifier.fillMaxWidth(), accent = MaterialTheme.colorScheme.error) {
                    Text(if (state.online) "Le catalogue est indisponible." else "Le catalogue nécessite une connexion.", fontWeight = FontWeight.Bold)
                    Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = { onEvent(ExploreUiEvent.Retry) }) { Text("Réessayer") }
                }
            }
            if (state.loading && state.decks.isEmpty()) {
                Column(Modifier.fillMaxWidth().padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator()
                    Text("Chargement du catalogue…", Modifier.padding(top = 12.dp))
                }
            } else if (state.decks.isEmpty() && state.error == null) {
                Text("Aucun paquet trouvé. Essayez un autre nom.", Modifier.padding(vertical = 24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(state.decks, key = { it.id }) { deck ->
                        CatalogDeckCard(deck, state.joiningDeckId == deck.id, state.online) { onEvent(ExploreUiEvent.Join(deck.id)) }
                    }
                }
            }
            state.notice?.let { DuoStatPill("✓ $it", modifier = Modifier.padding(vertical = 8.dp), color = Color(0xFFE5FFD2), contentColor = Color(0xFF244410)) }
        }
    }
}

@Composable
private fun CatalogDeckCard(deck: CatalogDeckDto, joining: Boolean, online: Boolean, onJoin: () -> Unit) {
    val accents = listOf(DuoBlue, Color(0xFF58CC02), Color(0xFFCE82FF), Color(0xFFFF9600), Color(0xFFFFC800))
    val accent = accents[(deck.id.hashCode().toUInt().toInt() and Int.MAX_VALUE) % accents.size]
    DuoCard(Modifier.fillMaxWidth(), accent = accent) {
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(listOf("📘", "🧠", "🗺️", "🧪", "🎨")[deck.id.hashCode().toUInt().toInt().ushr(1) % 5], fontSize = 26.sp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(deck.title, style = MaterialTheme.typography.titleLarge)
                Text("par ${deck.ownerUsername}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (deck.description.isNotBlank()) Text(deck.description, maxLines = 3, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    DuoStatPill("👥 ${deck.memberCount}", color = Color(0xFFD9F2FF), contentColor = Color(0xFF003B58))
                    DuoStatPill("🃏 ${deck.cardCount}", color = Color(0xFFE5FFD2), contentColor = Color(0xFF244410))
                }
                if (deck.isMember) DuoStatPill("✓ Rejoint", color = Color(0xFFE5FFD2), contentColor = Color(0xFF244410))
                else DuoButton(
                    text = if (joining) "Connexion…" else "Rejoindre",
                    onClick = onJoin,
                    enabled = online && !joining,
                    color = DuoBlue,
                    edgeColor = Color(0xFF1899D6),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
