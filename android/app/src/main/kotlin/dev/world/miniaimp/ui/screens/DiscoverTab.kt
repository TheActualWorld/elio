package dev.world.miniaimp.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.world.miniaimp.model.OnlineTrack
import dev.world.miniaimp.playback.MiniAimpUiState
import dev.world.miniaimp.ui.components.ObsidianTextChip
import dev.world.miniaimp.ui.components.formatTime
import dev.world.miniaimp.ui.theme.JetBrainsMono
import dev.world.miniaimp.ui.theme.Obsidian

private val GENRES = listOf(
    "Trending", "Metal", "Rock", "Hip-Hop", "Electronic",
    "Lo-Fi", "Phonk", "Synthwave", "Jazz", "Pop",
)

@Composable
fun DiscoverTab(
    state: MiniAimpUiState,
    onQueryChange: (String) -> Unit,
    onModeChange: (String) -> Unit,
    onSearch: () -> Unit,
    onBrowseGenre: (String) -> Unit,
    onPlayOnline: (OnlineTrack) -> Unit,
    onAddOnlineToPlaylist: (OnlineTrack) -> Unit,
    onDownloadOnline: (OnlineTrack) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Search Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(Obsidian.BgInput)
                .border(1.dp, Obsidian.BorderBase, RoundedCornerShape(8.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Rounded.Search, null, tint = Obsidian.TextMuted, modifier = Modifier.size(18.dp))
            Box(modifier = Modifier.weight(1f)) {
                if (state.onlineQuery.isEmpty()) {
                    Text(
                        text = "Search online (direct, no proxy)...",
                        fontFamily = JetBrainsMono,
                        fontSize = 12.sp,
                        color = Obsidian.TextMuted,
                    )
                }
                BasicTextField(
                    value = state.onlineQuery,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = TextStyle(
                        fontFamily = JetBrainsMono,
                        fontSize = 12.sp,
                        color = Obsidian.TextBright,
                    ),
                    cursorBrush = SolidColor(Obsidian.Accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            ObsidianTextChip(label = "Go", active = true, onClick = onSearch)
        }

        // Source Mode Row
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf("all" to "All", "ytm" to "YTM", "yt" to "YT", "deezer" to "Deezer").forEach { (m, lbl) ->
                ObsidianTextChip(
                    label = lbl,
                    active = state.onlineMode == m,
                    onClick = { onModeChange(m) },
                )
            }
        }

        // Genre Chips
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            GENRES.forEach { g ->
                ObsidianTextChip(label = g, onClick = { onBrowseGenre(g) })
            }
        }

        // Body
        when {
            state.onlineLoading -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Obsidian.Accent, modifier = Modifier.size(28.dp), strokeWidth = 2.dp)
                }
            }
            state.onlineError != null && state.onlineResults.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(state.onlineError, fontFamily = JetBrainsMono, fontSize = 12.sp, color = Obsidian.TextMuted)
                }
            }
            state.onlineResults.isEmpty() -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Rounded.MusicNote, null, tint = Obsidian.TextMuted, modifier = Modifier.size(28.dp))
                        Text(
                            text = "Search any track or tap a genre above",
                            fontFamily = JetBrainsMono,
                            fontSize = 12.sp,
                            color = Obsidian.TextMuted,
                        )
                    }
                }
            }
            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = PaddingValues(bottom = 8.dp),
                ) {
                    items(state.onlineResults, key = { it.uri }) { item ->
                        val isDownloading = state.downloadingUri == item.uri
                        Surface(
                            shape = RoundedCornerShape(7.dp),
                            color = Obsidian.BgCard,
                            border = BorderStroke(1.dp, Obsidian.BorderDim),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onPlayOnline(item) }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.title,
                                        fontFamily = JetBrainsMono,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp,
                                        color = Obsidian.TextBright,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(
                                            text = item.artist,
                                            fontFamily = JetBrainsMono,
                                            fontSize = 10.sp,
                                            color = Obsidian.TextSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false),
                                        )
                                        if (item.durationSec > 0) {
                                            Text(
                                                text = formatTime(item.durationSec),
                                                fontFamily = JetBrainsMono,
                                                fontSize = 10.sp,
                                                color = Obsidian.TextMuted,
                                            )
                                        }
                                        Text(
                                            text = item.source,
                                            fontFamily = JetBrainsMono,
                                            fontSize = 9.sp,
                                            color = Obsidian.Accent,
                                        )
                                    }
                                }
                                IconButton(onClick = { onPlayOnline(item) }, modifier = Modifier.size(30.dp)) {
                                    Icon(Icons.Rounded.PlayArrow, null, tint = Obsidian.TextBright, modifier = Modifier.size(18.dp))
                                }
                                IconButton(onClick = { onAddOnlineToPlaylist(item) }, modifier = Modifier.size(30.dp)) {
                                    Icon(Icons.Rounded.Add, null, tint = Obsidian.TextSecondary, modifier = Modifier.size(17.dp))
                                }
                                if (isDownloading) {
                                    CircularProgressIndicator(color = Obsidian.Accent, modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                } else {
                                    IconButton(onClick = { onDownloadOnline(item) }, modifier = Modifier.size(30.dp)) {
                                        Icon(Icons.Rounded.Download, null, tint = Obsidian.TextSecondary, modifier = Modifier.size(17.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
