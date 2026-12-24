package dev.world.miniaimp.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.world.miniaimp.model.PlaylistIds
import dev.world.miniaimp.model.Track
import dev.world.miniaimp.playback.MiniAimpUiState
import dev.world.miniaimp.ui.components.ObsidianPillButton
import dev.world.miniaimp.ui.components.ObsidianTextChip
import dev.world.miniaimp.ui.components.formatTime
import dev.world.miniaimp.ui.theme.JetBrainsMono
import dev.world.miniaimp.ui.theme.Obsidian
import kotlinx.coroutines.launch

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TracksTab(
    state: MiniAimpUiState,
    onSearchChange: (String) -> Unit,
    onPlayTrack: (Track) -> Unit,
    onPlayNext: (Track) -> Unit,
    onToggleFavorite: (Long) -> Unit,
    onToggleSelect: (Long) -> Unit,
    onSelectAll: (List<Track>) -> Unit,
    onClearSelection: () -> Unit,
    onAddTracksToPlaylist: (List<Long>) -> Unit,
    onRemoveFromPlaylist: (Set<Long>) -> Unit,
    onMoveTrack: (Int, Int) -> Unit,
    onFolderFilter: (String) -> Unit,
    onRescan: () -> Unit,
) {
    val activeTracks = state.activeTracks
    val q = state.searchQuery.trim().lowercase()
    val filteredTracks = remember(activeTracks, q) {
        if (q.isBlank()) activeTracks
        else activeTracks.filterIndexed { index, t ->
            t.title.lowercase().contains(q) ||
                t.artist.lowercase().contains(q) ||
                t.album.lowercase().contains(q) ||
                "${index + 1}" == q
        }
    }

    val isCustomPlaylist = state.library.playlists.any { it.id == state.browsePlaylistId }
    val inSelectMode = state.selectedTrackIds.isNotEmpty()
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    fun jumpToPlaying() {
        val curId = state.currentTrack?.id ?: return
        val idx = filteredTracks.indexOfFirst { it.id == curId }
        if (idx >= 0) {
            scope.launch {
                listState.animateScrollToItem((idx - 3).coerceAtLeast(0))
            }
        }
    }

    // Jump to active track automatically once when tracks finish initial load
    var initialJumpDone by remember { mutableStateOf(false) }
    LaunchedEffect(filteredTracks.size, state.currentTrack?.id) {
        if (!initialJumpDone && filteredTracks.isNotEmpty() && state.currentTrack != null) {
            val idx = filteredTracks.indexOfFirst { it.id == state.currentTrack.id }
            if (idx >= 0) {
                listState.scrollToItem((idx - 3).coerceAtLeast(0))
                initialJumpDone = true
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Subheader
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = state.resolvePlaylistName(state.browsePlaylistId),
                fontFamily = JetBrainsMono,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = Obsidian.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = if (q.isNotBlank()) "(${filteredTracks.size}/${activeTracks.size})" else "(${activeTracks.size})",
                fontFamily = JetBrainsMono,
                fontSize = 11.sp,
                color = Obsidian.TextMuted,
                modifier = Modifier.weight(1f),
            )
            if (state.currentTrack != null && filteredTracks.any { it.id == state.currentTrack.id }) {
                ObsidianPillButton(onClick = ::jumpToPlaying) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = Obsidian.TextBright,
                        modifier = Modifier.size(13.dp),
                    )
                    Text(
                        text = "Playing",
                        fontFamily = JetBrainsMono,
                        fontSize = 11.sp,
                        color = Obsidian.TextSecondary,
                    )
                }
            }
            ObsidianPillButton(
                onClick = {
                    if (inSelectMode) onClearSelection() else filteredTracks.firstOrNull()?.let { onToggleSelect(it.id) }
                },
                active = inSelectMode,
            ) {
                Text(
                    text = if (inSelectMode) "Cancel" else "Select",
                    fontFamily = JetBrainsMono,
                    fontSize = 11.sp,
                    color = if (inSelectMode) Obsidian.TextBright else Obsidian.TextSecondary,
                )
            }
            ObsidianPillButton(onClick = onRescan, contentPadding = PaddingValues(7.dp)) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = "Rescan",
                    tint = Obsidian.TextSecondary,
                    modifier = Modifier.size(15.dp),
                )
            }
        }

        // Batch Selection Toolbar
        if (inSelectMode) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .background(Obsidian.BgElevated)
                    .border(1.dp, Obsidian.BorderBright, RoundedCornerShape(6.dp))
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "${state.selectedTrackIds.size} selected",
                    fontFamily = JetBrainsMono,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    color = Obsidian.TextBright,
                    modifier = Modifier.weight(1f),
                )
                ObsidianTextChip(
                    label = "All",
                    onClick = { onSelectAll(filteredTracks) },
                )
                ObsidianPillButton(
                    onClick = { onAddTracksToPlaylist(state.selectedTrackIds.toList()) },
                    active = true,
                ) {
                    Icon(Icons.Rounded.PlaylistAdd, null, tint = Obsidian.TextBright, modifier = Modifier.size(14.dp))
                    Text("Add", fontFamily = JetBrainsMono, fontSize = 11.sp, color = Obsidian.TextBright)
                }
                if (isCustomPlaylist) {
                    ObsidianPillButton(
                        onClick = { onRemoveFromPlaylist(state.selectedTrackIds) },
                    ) {
                        Icon(Icons.Rounded.DeleteOutline, null, tint = Obsidian.TextSecondary, modifier = Modifier.size(14.dp))
                        Text("Del", fontFamily = JetBrainsMono, fontSize = 11.sp, color = Obsidian.TextSecondary)
                    }
                }
            }
        }

        // Search Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(38.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Obsidian.BgInput)
                .border(1.dp, Obsidian.BorderBase, RoundedCornerShape(6.dp))
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Rounded.Search, null, tint = Obsidian.TextMuted, modifier = Modifier.size(16.dp))
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (state.searchQuery.isEmpty()) {
                    Text(
                        text = "Search title, artist, #...",
                        fontFamily = JetBrainsMono,
                        fontSize = 12.sp,
                        color = Obsidian.TextDisabled,
                    )
                }
                BasicTextField(
                    value = state.searchQuery,
                    onValueChange = onSearchChange,
                    singleLine = true,
                    textStyle = TextStyle(
                        fontFamily = JetBrainsMono,
                        fontSize = 12.sp,
                        color = Obsidian.TextBright,
                    ),
                    cursorBrush = SolidColor(Obsidian.TextBright),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (state.searchQuery.isNotEmpty()) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "Clear",
                    tint = Obsidian.TextMuted,
                    modifier = Modifier
                        .size(16.dp)
                        .clickable { onSearchChange("") },
                )
            }
        }

        // Folder Filter Strip on All Tracks
        if (state.browsePlaylistId == PlaylistIds.ALL && state.availableFolders.size > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ObsidianTextChip(
                    label = "All (${state.allTracks.size})",
                    active = state.settings.activeFolderFilter.isBlank(),
                    onClick = { if (state.settings.activeFolderFilter.isNotBlank()) onFolderFilter(state.settings.activeFolderFilter) },
                )
                state.availableFolders.forEach { (folder, count) ->
                    ObsidianTextChip(
                        label = "$folder ($count)",
                        active = state.settings.activeFolderFilter == folder,
                        onClick = { onFolderFilter(folder) },
                    )
                }
            }
        }

        // Track List Container
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(6.dp))
                .background(Obsidian.BgCard)
                .border(1.dp, Obsidian.BorderDim, RoundedCornerShape(6.dp)),
        ) {
            if (filteredTracks.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = if (state.isScanning) "Scanning audio..." else "No tracks here",
                        fontFamily = JetBrainsMono,
                        fontSize = 12.sp,
                        color = Obsidian.TextMuted,
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(6.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    itemsIndexed(filteredTracks, key = { _, t -> t.id }) { index, track ->
                        val isCurrent = track.id == state.currentTrack?.id
                        val isSelected = track.id in state.selectedTrackIds
                        val isFav = track.id in state.library.favoriteIds
                        var menuExpanded by remember { mutableStateOf(false) }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(5.dp))
                                .background(
                                    when {
                                        isSelected -> Obsidian.ItemHoverBg
                                        isCurrent -> Obsidian.ItemActiveBg
                                        else -> Obsidian.BgCard
                                    }
                                )
                                .border(
                                    width = 1.dp,
                                    color = if (isCurrent || isSelected) Obsidian.BorderBright else Obsidian.BgCard,
                                    shape = RoundedCornerShape(5.dp),
                                )
                                .combinedClickable(
                                    onClick = {
                                        if (inSelectMode) onToggleSelect(track.id) else onPlayTrack(track)
                                    },
                                    onLongClick = {
                                        onToggleSelect(track.id)
                                    },
                                )
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (isCurrent && !inSelectMode) {
                                Box(
                                    modifier = Modifier
                                        .width(3.dp)
                                        .height(26.dp)
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(Obsidian.TextBright),
                                )
                            }

                            if (inSelectMode) {
                                Icon(
                                    imageVector = if (isSelected) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank,
                                    contentDescription = null,
                                    tint = if (isSelected) Obsidian.TextBright else Obsidian.TextMuted,
                                    modifier = Modifier.size(18.dp),
                                )
                            } else {
                                Box(
                                    modifier = Modifier.width(34.dp),
                                    contentAlignment = Alignment.CenterStart,
                                ) {
                                    if (isCurrent) {
                                        Icon(
                                            imageVector = if (state.isPlaying) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                                            contentDescription = null,
                                            tint = Obsidian.TextBright,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    } else {
                                        Text(
                                            text = "#${index + 1}",
                                            fontFamily = JetBrainsMono,
                                            fontSize = 10.sp,
                                            color = Obsidian.TextMuted,
                                        )
                                    }
                                }
                            }

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = track.title,
                                    fontFamily = JetBrainsMono,
                                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                                    fontSize = 12.sp,
                                    color = if (isCurrent) Obsidian.TextBright else Obsidian.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = track.artist,
                                    fontFamily = JetBrainsMono,
                                    fontSize = 10.sp,
                                    color = if (isCurrent) Obsidian.TextSecondary else Obsidian.TextMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            Text(
                                text = formatTime(track.durationSec),
                                fontFamily = JetBrainsMono,
                                fontSize = 10.sp,
                                color = if (isCurrent) Obsidian.TextPrimary else Obsidian.TextMuted,
                            )

                            if (isCustomPlaylist && q.isBlank() && !inSelectMode) {
                                if (index > 0) {
                                    Icon(
                                        imageVector = Icons.Rounded.ArrowUpward,
                                        contentDescription = "Move up",
                                        tint = Obsidian.TextMuted,
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clickable { onMoveTrack(index, index - 1) },
                                    )
                                }
                                if (index < activeTracks.lastIndex) {
                                    Icon(
                                        imageVector = Icons.Rounded.ArrowDownward,
                                        contentDescription = "Move down",
                                        tint = Obsidian.TextMuted,
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clickable { onMoveTrack(index, index + 1) },
                                    )
                                }
                            }

                            if (!inSelectMode) {
                                Box {
                                    Icon(
                                        imageVector = Icons.Rounded.MoreVert,
                                        contentDescription = "Track actions",
                                        tint = Obsidian.TextMuted,
                                        modifier = Modifier
                                            .size(18.dp)
                                            .clickable { menuExpanded = true },
                                    )
                                    DropdownMenu(
                                        expanded = menuExpanded,
                                        onDismissRequest = { menuExpanded = false },
                                        containerColor = Obsidian.BgElevated,
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text("Play Next", fontFamily = JetBrainsMono, fontSize = 12.sp, color = Obsidian.TextPrimary) },
                                            leadingIcon = { Icon(Icons.Rounded.QueueMusic, null, tint = Obsidian.TextSecondary) },
                                            onClick = {
                                                menuExpanded = false
                                                onPlayNext(track)
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Add to Playlist", fontFamily = JetBrainsMono, fontSize = 12.sp, color = Obsidian.TextPrimary) },
                                            leadingIcon = { Icon(Icons.Rounded.PlaylistAdd, null, tint = Obsidian.TextSecondary) },
                                            onClick = {
                                                menuExpanded = false
                                                onAddTracksToPlaylist(listOf(track.id))
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text(if (isFav) "Unfavorite" else "Favorite", fontFamily = JetBrainsMono, fontSize = 12.sp, color = Obsidian.TextPrimary) },
                                            leadingIcon = {
                                                Icon(
                                                    if (isFav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                                    null,
                                                    tint = Obsidian.TextSecondary,
                                                )
                                            },
                                            onClick = {
                                                menuExpanded = false
                                                onToggleFavorite(track.id)
                                            },
                                        )
                                        if (isCustomPlaylist) {
                                            DropdownMenuItem(
                                                text = { Text("Remove from List", fontFamily = JetBrainsMono, fontSize = 12.sp, color = Obsidian.TextPrimary) },
                                                leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null, tint = Obsidian.TextSecondary) },
                                                onClick = {
                                                    menuExpanded = false
                                                    onRemoveFromPlaylist(setOf(track.id))
                                                },
                                            )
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
}
