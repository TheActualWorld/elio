package dev.world.miniaimp.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.world.miniaimp.model.PlaylistIds
import dev.world.miniaimp.model.UserPlaylist
import dev.world.miniaimp.playback.MiniAimpUiState
import dev.world.miniaimp.ui.components.ObsidianPillButton
import dev.world.miniaimp.ui.components.ObsidianTextChip
import dev.world.miniaimp.ui.theme.JetBrainsMono
import dev.world.miniaimp.ui.theme.Obsidian

@Composable
fun ListsTab(
    state: MiniAimpUiState,
    onSelectPlaylist: (String) -> Unit,
    onOpenNewPlaylistDialog: () -> Unit,
    onOpenRenameDialog: (UserPlaylist) -> Unit,
    onDeletePlaylist: (String) -> Unit,
    onImportM3u: () -> Unit,
    onToggleMinDuration: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Top Actions Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ObsidianPillButton(onClick = onOpenNewPlaylistDialog, active = true) {
                Icon(Icons.Rounded.Add, null, tint = Obsidian.TextBright, modifier = Modifier.size(15.dp))
                Text("New List", fontFamily = JetBrainsMono, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Obsidian.TextBright)
            }

            ObsidianPillButton(onClick = onImportM3u) {
                Icon(Icons.Rounded.FileOpen, null, tint = Obsidian.TextSecondary, modifier = Modifier.size(14.dp))
                Text("Import .m3u", fontFamily = JetBrainsMono, fontSize = 11.sp, color = Obsidian.TextSecondary)
            }

            Spacer(Modifier.weight(1f))

            val skippingShort = state.settings.minDurationSec >= 10
            ObsidianTextChip(
                label = if (skippingShort) "Skip <10s" else "All Audio",
                active = skippingShort,
                onClick = onToggleMinDuration,
            )
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item {
                SectionLabel("SMART LISTS")
            }

            item {
                PlaylistRowCard(
                    icon = Icons.Rounded.LibraryMusic,
                    title = "All Tracks",
                    subtitle = "${state.allTracks.size} tracks on device",
                    active = state.browsePlaylistId == PlaylistIds.ALL,
                    onClick = { onSelectPlaylist(PlaylistIds.ALL) },
                )
            }
            item {
                PlaylistRowCard(
                    icon = Icons.Rounded.Favorite,
                    title = "Favorites",
                    subtitle = "${state.library.favoriteIds.size} tracks",
                    active = state.browsePlaylistId == PlaylistIds.FAVORITES,
                    onClick = { onSelectPlaylist(PlaylistIds.FAVORITES) },
                )
            }
            item {
                PlaylistRowCard(
                    icon = Icons.Rounded.History,
                    title = "Recently Played",
                    subtitle = "${state.library.recentIds.size} tracks",
                    active = state.browsePlaylistId == PlaylistIds.RECENT,
                    onClick = { onSelectPlaylist(PlaylistIds.RECENT) },
                )
            }

            item {
                Spacer(Modifier.height(6.dp))
                SectionLabel("CUSTOM PLAYLISTS (${state.library.playlists.size})")
            }

            if (state.library.playlists.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .background(Obsidian.BgCard)
                            .border(1.dp, Obsidian.BorderDim, RoundedCornerShape(6.dp))
                            .padding(14.dp),
                    ) {
                        Text(
                            text = "No custom playlists yet. Tap '+ New List' or long-press any tracks to build one.",
                            fontFamily = JetBrainsMono,
                            fontSize = 11.sp,
                            color = Obsidian.TextMuted,
                        )
                    }
                }
            } else {
                items(state.library.playlists, key = { it.id }) { pl ->
                    PlaylistRowCard(
                        icon = Icons.Rounded.QueueMusic,
                        title = pl.name,
                        subtitle = "${pl.trackIds.size} tracks",
                        active = state.browsePlaylistId == pl.id,
                        onClick = { onSelectPlaylist(pl.id) },
                        trailing = {
                            IconButton(onClick = { onOpenRenameDialog(pl) }, modifier = Modifier.size(30.dp)) {
                                Icon(Icons.Rounded.Edit, "Rename", tint = Obsidian.TextMuted, modifier = Modifier.size(16.dp))
                            }
                            IconButton(onClick = { onDeletePlaylist(pl.id) }, modifier = Modifier.size(30.dp)) {
                                Icon(Icons.Rounded.DeleteOutline, "Delete", tint = Obsidian.TextMuted, modifier = Modifier.size(16.dp))
                            }
                        },
                    )
                }
            }

            if (state.availableFolders.isNotEmpty()) {
                item {
                    Spacer(Modifier.height(6.dp))
                    SectionLabel("FOLDERS")
                }

                items(state.availableFolders, key = { it.first }) { (folder, count) ->
                    val folderId = "${PlaylistIds.FOLDER_PREFIX}$folder"
                    PlaylistRowCard(
                        icon = Icons.Rounded.Folder,
                        title = folder,
                        subtitle = "$count audio files",
                        active = state.browsePlaylistId == folderId,
                        onClick = { onSelectPlaylist(folderId) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        fontFamily = JetBrainsMono,
        fontWeight = FontWeight.Bold,
        fontSize = 10.sp,
        color = Obsidian.TextMuted,
        letterSpacing = 1.sp,
        modifier = Modifier.padding(top = 4.dp, bottom = 2.dp),
    )
}

@Composable
private fun PlaylistRowCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    active: Boolean,
    onClick: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(if (active) Obsidian.ItemActiveBg else Obsidian.BgCard)
            .border(1.dp, if (active) Obsidian.BorderBright else Obsidian.BorderDim, RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (active) Obsidian.TextBright else Obsidian.TextSecondary,
            modifier = Modifier.size(18.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontFamily = JetBrainsMono,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                fontSize = 13.sp,
                color = if (active) Obsidian.TextBright else Obsidian.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                fontFamily = JetBrainsMono,
                fontSize = 10.sp,
                color = Obsidian.TextMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        trailing?.invoke()
    }
}
