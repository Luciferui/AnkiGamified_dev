package com.example.ankigamified.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ankigamified.ui.theme.DuoBlue
import com.example.ankigamified.ui.theme.DuoBlueEdge
import com.example.ankigamified.ui.theme.DuoGold
import com.example.ankigamified.ui.theme.DuoGoldEdge
import com.example.ankigamified.ui.theme.DuoGreen
import com.example.ankigamified.ui.theme.DuoGreenEdge

@Composable
fun DuoButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color = DuoGreen,
    edgeColor: Color = DuoGreenEdge,
    compact: Boolean = false,
    singleLine: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) .985f else 1f, label = "duo-button-press")
    Surface(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interaction,
        shape = RoundedCornerShape(16.dp),
        color = if (enabled) edgeColor else MaterialTheme.colorScheme.outline,
        contentColor = Color.White,
        modifier = modifier.heightIn(min = if (compact) 40.dp else 52.dp).graphicsLayer { scaleX = scale; scaleY = scale },
    ) {
        Box(Modifier.fillMaxWidth().padding(bottom = 4.dp).clip(RoundedCornerShape(14.dp)).background(if (enabled) color else MaterialTheme.colorScheme.outlineVariant), contentAlignment = Alignment.Center) {
            Text(
                text = text,
                modifier = Modifier.padding(horizontal = if (singleLine) 4.dp else 12.dp, vertical = if (compact) 7.dp else 13.dp),
                fontWeight = FontWeight.ExtraBold,
                fontSize = if (singleLine) 10.sp else if (compact) 13.sp else 15.sp,
                maxLines = if (singleLine) 1 else Int.MAX_VALUE,
                softWrap = !singleLine,
                overflow = if (singleLine) TextOverflow.Ellipsis else TextOverflow.Clip,
            )
        }
    }
}

@Composable
fun DuoCard(
    modifier: Modifier = Modifier,
    accent: Color? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier
            .then(if (accent != null) Modifier.drawBehind { drawRect(color = accent, topLeft = Offset.Zero, size = Size(7.dp.toPx(), size.height)) } else Modifier)
            .border(2.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(20.dp)),
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(20.dp),
    ) {
        Column(Modifier.fillMaxWidth().padding(start = if (accent != null) 21.dp else 16.dp, end = 16.dp, top = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
fun DuoProgressBar(progress: Float, modifier: Modifier = Modifier, color: Color = DuoGreen) {
    val target = progress.coerceIn(0f, 1f)
    val animated by animateFloatAsState(target, label = "duo-progress")
    Box(modifier.fillMaxWidth().height(14.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant)) {
        Box(Modifier.fillMaxWidth(animated).height(14.dp).clip(CircleShape).background(color))
        Box(Modifier.fillMaxWidth(animated).height(4.dp).padding(horizontal = 3.dp, vertical = 1.dp).clip(CircleShape).background(Color.White.copy(alpha = .30f)))
    }
}

@Composable
fun DuoStatPill(text: String, modifier: Modifier = Modifier, color: Color = DuoGold, contentColor: Color = Color(0xFF382900)) {
    Surface(modifier = modifier, color = color, contentColor = contentColor, shape = CircleShape) {
        Text(text, Modifier.padding(horizontal = 12.dp, vertical = 7.dp), fontWeight = FontWeight.ExtraBold, fontSize = 12.sp)
    }
}

enum class DuoTab(val emoji: String, val label: String, val color: Color) {
    MY_DECKS("📚", "Mes paquets", DuoGreen),
    LEADERBOARD("🏆", "Classements", DuoGold),
    EXPLORE("🌍", "Explorer", DuoBlue),
}

@Composable
fun DuoBottomNavigation(selected: DuoTab, onSelect: (DuoTab) -> Unit, modifier: Modifier = Modifier) {
    Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 8.dp, modifier = modifier) {
        Row(
            Modifier.fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(horizontal = 7.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DuoTab.entries.forEach { tab ->
                val active = tab == selected
                Surface(
                    onClick = { onSelect(tab) },
                    color = if (active) tab.color.copy(alpha = .17f) else Color.Transparent,
                    shape = CircleShape,
                    modifier = Modifier.weight(1f).padding(horizontal = 3.dp),
                ) {
                    Row(Modifier.padding(horizontal = 3.dp, vertical = 10.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        Text(tab.emoji, fontSize = 18.sp)
                        Text(tab.label, Modifier.padding(start = 4.dp), color = MaterialTheme.colorScheme.onSurface, fontWeight = if (active) FontWeight.ExtraBold else FontWeight.SemiBold, fontSize = 10.sp, maxLines = 1)
                    }
                }
            }
        }
    }
}

fun duoEdgeFor(color: Color): Color = when (color) {
    DuoBlue -> DuoBlueEdge
    DuoGold -> DuoGoldEdge
    else -> DuoGreenEdge
}
