package com.example.ankigamified.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ankigamified.ui.components.DuoButton
import com.example.ankigamified.ui.theme.DuoBlue
import com.example.ankigamified.ui.theme.DuoBlueEdge
import com.example.ankigamified.ui.theme.DuoRed
import com.example.ankigamified.ui.viewmodel.DeckCardPreview
import com.example.ankigamified.ui.viewmodel.ManageCardsUiEvent
import com.example.ankigamified.ui.viewmodel.ManageCardsUiState

@Composable
fun ManageCardsScreen(
    state: ManageCardsUiState,
    deckTitle: String?,
    onEvent: (ManageCardsUiEvent) -> Unit,
    onAddCard: () -> Unit,
    onOpenCard: (String) -> Unit,
    onBack: () -> Unit,
) {
    var confirmDelete by remember { mutableStateOf(false) }
    val filtered = state.filteredCards
    val selectedCount = state.selectedIds.size

    Scaffold(
        bottomBar = {
            Surface(tonalElevation = 3.dp, shadowElevation = 6.dp) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    DuoButton(
                        text = "Ajouter une carte",
                        onClick = onAddCard,
                        enabled = !state.deleting,
                        color = DuoBlue,
                        edgeColor = DuoBlueEdge,
                        modifier = Modifier.weight(1f),
                        compact = true,
                    )
                    DuoButton(
                        text = if (selectedCount == 0) "Supprimer" else "Supprimer ($selectedCount)",
                        onClick = { confirmDelete = true },
                        enabled = selectedCount > 0 && !state.deleting,
                        color = DuoRed,
                        edgeColor = Color(0xFFD93636),
                        modifier = Modifier.weight(1f),
                        compact = true,
                    )
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = {
                            if (selectedCount > 0) onEvent(ManageCardsUiEvent.ClearSelection)
                            else onBack()
                        },
                        contentPadding = PaddingValues(horizontal = 6.dp),
                    ) {
                        Text(if (selectedCount > 0) "✕" else "‹ Retour")
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = if (selectedCount > 0) "$selectedCount sélectionnée(s)" else "Gérer les cartes",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val countLabel = if (state.searchQuery.isBlank()) {
                            "${state.cards.size} carte${if (state.cards.size > 1) "s" else ""}"
                        } else {
                            "${filtered.size} / ${state.cards.size} cartes"
                        }
                        Text(
                            text = listOfNotNull(deckTitle?.takeIf { it.isNotBlank() }, countLabel).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (selectedCount > 0) {
                    TextButton(onClick = { onEvent(ManageCardsUiEvent.ClearSelection) }) {
                        Text("Tout désélectionner")
                    }
                }
            }

            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = { onEvent(ManageCardsUiEvent.SearchChanged(it)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                shape = CircleShape,
                label = { Text("🔍 Rechercher une carte…") },
                trailingIcon = {
                    if (state.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { onEvent(ManageCardsUiEvent.SearchChanged("")) }) {
                            Text("✕")
                        }
                    }
                },
            )

            if (state.cards.isNotEmpty() && selectedCount == 0) {
                Text(
                    text = "Appuyez sur une carte pour la réviser ou l’éditer · Maintenez appuyé pour sélectionner",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp, bottom = 2.dp),
                )
            } else {
                Spacer(Modifier.height(6.dp))
            }

            state.error?.let { message ->
                Text(
                    text = message,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(vertical = 4.dp),
                )
            }

            when {
                state.loading && state.cards.isEmpty() -> {
                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
                state.cards.isEmpty() -> {
                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        Text(
                            text = "Aucune carte dans ce paquet.\nAjoutez une carte avec le bouton ci-dessous.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                filtered.isEmpty() -> {
                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        Text(
                            text = "Aucune carte ne correspond à « ${state.searchQuery.trim()} ».",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
                else -> {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(2),
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(top = 6.dp, bottom = 14.dp),
                    ) {
                        items(filtered, key = { it.id }) { card ->
                            val isSelected = card.id in state.selectedIds
                            CardPreviewTile(
                                card = card,
                                isSelected = isSelected,
                                selectionActive = selectedCount > 0,
                                onTap = {
                                    if (selectedCount > 0) {
                                        onEvent(ManageCardsUiEvent.ToggleSelection(card.id))
                                    } else {
                                        onOpenCard(card.id)
                                    }
                                },
                                onLongPress = {
                                    onEvent(ManageCardsUiEvent.ToggleSelection(card.id))
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    if (confirmDelete && selectedCount > 0) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Supprimer $selectedCount carte${if (selectedCount > 1) "s" else ""} ?") },
            text = { Text("Les cartes sélectionnées seront supprimées du paquet localement et synchronisées dès que possible.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        onEvent(ManageCardsUiEvent.DeleteSelected)
                    },
                ) {
                    Text("Supprimer", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) {
                    Text("Annuler")
                }
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CardPreviewTile(
    card: DeckCardPreview,
    isSelected: Boolean,
    selectionActive: Boolean,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val shape = RoundedCornerShape(18.dp)
    val borderColor = if (isSelected) DuoBlue else MaterialTheme.colorScheme.outline
    val containerColor = if (isSelected) DuoBlue.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surface

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .height(152.dp)
            .clip(shape)
            .border(width = if (isSelected) 2.5.dp else 1.5.dp, color = borderColor, shape = shape)
            .semantics { selected = isSelected }
            .combinedClickable(
                onClick = onTap,
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongPress()
                },
            ),
        color = containerColor,
        shape = shape,
        tonalElevation = if (isSelected) 2.dp else 0.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(12.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = cardTypeBadge(card.cardType),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.ExtraBold,
                        color = DuoBlue,
                    )
                    if (card.mediaCount > 0) {
                        Text(
                            text = "📎 ${card.mediaCount}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (isSelected) {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(DuoBlue),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("✓", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    }
                } else if (selectionActive) {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .border(1.5.dp, MaterialTheme.colorScheme.outline, CircleShape),
                    )
                }
            }

            Column(
                modifier = Modifier.fillMaxWidth().weight(1f).padding(top = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = card.frontPreview,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text(
                    text = card.backPreview,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun cardTypeBadge(cardType: String): String = when (cardType.lowercase()) {
    "cloze" -> "CLOZE"
    "multiple" -> "MULTIPLE"
    "audio" -> "AUDIO"
    "drawing" -> "DESSIN"
    else -> "BASIC"
}
