package dev.world.miniaimp.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.world.miniaimp.model.AppTab
import dev.world.miniaimp.model.OnlineTrack
import dev.world.miniaimp.model.UserPlaylist
import dev.world.miniaimp.playback.MiniAimpViewModel
import dev.world.miniaimp.ui.components.ObsidianPillButton
import dev.world.miniaimp.ui.components.ObsidianTextChip
import dev.world.miniaimp.ui.screens.DiscoverTab
import dev.world.miniaimp.ui.screens.EqAndFxDialog
import dev.world.miniaimp.ui.screens.ListsTab
import dev.world.miniaimp.ui.screens.QueueDialog
import dev.world.miniaimp.ui.screens.ThemePickerDialog
import dev.world.miniaimp.ui.screens.LyricsTab
import dev.world.miniaimp.ui.screens.PlayerTab
import dev.world.miniaimp.ui.screens.StageModeDialog
import dev.world.miniaimp.ui.screens.TracksTab
import dev.world.miniaimp.ui.theme.JetBrainsMono
import dev.world.miniaimp.ui.theme.Obsidian
import kotlinx.coroutines.delay

@Composable
fun MiniAimpApp(vm: MiniAimpViewModel = viewModel()) {
    val context = LocalContext.current
    val state by vm.state.collectAsState()
    val fftBands by vm.fftBands.collectAsState()

    val audioPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_AUDIO
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }

    fun checkAudioGranted(): Boolean =
        ContextCompat.checkSelfPermission(context, audioPermission) == PackageManager.PERMISSION_GRANTED

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        vm.onPermissionChanged(checkAudioGranted())
    }

    LaunchedEffect(Unit) {
        val granted = checkAudioGranted()
        vm.onPermissionChanged(granted)
        if (!granted) {
            val req = mutableListOf(audioPermission)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                req += Manifest.permission.POST_NOTIFICATIONS
            }
            permissionLauncher.launch(req.toTypedArray())
        }
    }

    val m3uPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) vm.importM3uPlaylist(uri)
    }

    val lrcPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) vm.importLrcForCurrentTrack(uri)
    }

    var showNewPlaylistDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<UserPlaylist?>(null) }
    var addTrackIdsPending by remember { mutableStateOf<List<Long>?>(null) }
    var showPasteLyricsDialog by remember { mutableStateOf(false) }
    var showEqDialog by remember { mutableStateOf(false) }
    var showThemeDialog by remember { mutableStateOf(false) }
    var showQueueDialog by remember { mutableStateOf(false) }
    var addOnlinePending by remember { mutableStateOf<OnlineTrack?>(null) }

    LaunchedEffect(state.statusBanner) {
        if (state.statusBanner != null) {
            delay(2500L)
            vm.clearBanner()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Obsidian.BgSurface)
            .safeDrawingPadding(),
    ) {
        // Top Header Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Obsidian.BarBg)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "ELIO",
                fontFamily = JetBrainsMono,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                letterSpacing = 1.5.sp,
                color = Obsidian.TextBright,
            )
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (state.isPlaying) Obsidian.TextBright else Obsidian.TextMuted),
            )
            Text(
                text = if (state.isPlaying) "PLAYING" else if (state.currentTrack != null) "PAUSED" else "IDLE",
                fontFamily = JetBrainsMono,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                color = Obsidian.TextMuted,
            )
            Spacer(Modifier.weight(1f))
            ObsidianTextChip(
                label = if (state.settings.eqEnabled) "EQ:ON" else "EQ",
                active = state.settings.eqEnabled,
                onClick = { showEqDialog = true },
            )
            ObsidianTextChip(
                label = "Theme",
                onClick = { showThemeDialog = true },
            )
            Text(
                text = "%.2fx".format(state.settings.speed),
                fontFamily = JetBrainsMono,
                fontSize = 11.sp,
                color = if (kotlin.math.abs(state.settings.speed - 1.0f) > 0.01f) Obsidian.TextBright else Obsidian.TextMuted,
            )
            ObsidianTextChip(
                label = "${state.displayVolumePercent}%",
                onClick = vm::toggleMuteVolume,
            )
        }

        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(Obsidian.BorderDim))

        // Toast Banner
        if (state.statusBanner != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Obsidian.BgElevated)
                    .padding(horizontal = 14.dp, vertical = 6.dp),
            ) {
                Text(
                    text = state.statusBanner.orEmpty(),
                    fontFamily = JetBrainsMono,
                    fontSize = 11.sp,
                    color = Obsidian.TextBright,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // Main Body
        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
            if (!state.hasAudioPermission) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(Icons.Rounded.FolderOpen, null, tint = Obsidian.TextPrimary, modifier = Modifier.size(36.dp))
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "Audio storage permission is needed to scan your tracks",
                        fontFamily = JetBrainsMono,
                        fontSize = 12.sp,
                        color = Obsidian.TextSecondary,
                    )
                    Spacer(Modifier.height(14.dp))
                    ObsidianPillButton(
                        onClick = {
                            val req = mutableListOf(audioPermission)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                req += Manifest.permission.POST_NOTIFICATIONS
                            }
                            permissionLauncher.launch(req.toTypedArray())
                        },
                        active = true,
                    ) {
                        Text("Grant Permission", fontFamily = JetBrainsMono, fontSize = 12.sp, color = Obsidian.TextBright)
                    }
                }
            } else {
                when (state.activeTab) {
                    AppTab.PLAYER -> PlayerTab(
                        state = state,
                        onTogglePlayPause = vm::togglePlayPause,
                        onPrevious = vm::previous,
                        onNext = vm::next,
                        onToggleShuffle = vm::toggleShuffle,
                        onCycleRepeat = vm::cycleRepeatMode,
                        onScrubStart = vm::beginScrub,
                        onScrubChange = vm::updateScrubProgress,
                        onScrubEnd = vm::endScrub,
                        onSpeedChange = vm::setSpeed,
                        onResetSpeed = vm::resetSpeed,
                        onTogglePitchLock = vm::togglePitchLock,
                        onVolumeChange = vm::setVolumePercent,
                        onToggleMute = vm::toggleMuteVolume,
                        onToggleVolumeMode = vm::toggleVolumeMode,
                        onToggleFavorite = vm::toggleFavorite,
                        onOpenLyrics = { vm.setTab(AppTab.LYRICS) },
                        onStop = vm::stopPlayback,
                        onToggleAbLoop = vm::toggleAbLoop,
                        onToggleStageMode = vm::toggleStageMode,
                        onOpenEq = { showEqDialog = true },
                        onOpenQueue = { vm.refreshQueueTracks(); showQueueDialog = true },
                        fftBands = fftBands,
                    )
                    AppTab.TRACKS -> TracksTab(
                        state = state,
                        onSearchChange = vm::setSearchQuery,
                        onPlayTrack = { track -> vm.playTrack(track, state.browsePlaylistId) },
                        onPlayNext = vm::playNext,
                        onToggleFavorite = vm::toggleFavorite,
                        onToggleSelect = vm::toggleSelection,
                        onSelectAll = vm::selectAllVisible,
                        onClearSelection = vm::clearSelection,
                        onAddTracksToPlaylist = { ids -> addTrackIdsPending = ids },
                        onRemoveFromPlaylist = vm::removeTracksFromCurrentPlaylist,
                        onMoveTrack = vm::moveTrackInCurrentPlaylist,
                        onFolderFilter = vm::setFolderFilter,
                        onRescan = vm::rescanLibrary,
                    )
                    AppTab.DISCOVER -> DiscoverTab(
                        state = state,
                        onQueryChange = vm::setOnlineQuery,
                        onModeChange = vm::setOnlineMode,
                        onSearch = { vm.searchOnline() },
                        onBrowseGenre = vm::browseOnlineGenre,
                        onPlayOnline = vm::playOnlineTrack,
                        onAddOnlineToPlaylist = { addOnlinePending = it },
                        onDownloadOnline = vm::downloadOnlineTrack,
                    )
                    AppTab.LYRICS -> LyricsTab(
                        state = state,
                        offsetMs = vm.currentTrackOffsetMs(),
                        onSeekToSec = vm::seekToSec,
                        onRefreshLyrics = { vm.fetchLyrics(forceRefresh = true) },
                        onAdjustOffset = vm::adjustLyricOffset,
                        onResetOffset = vm::resetLyricOffset,
                        onOpenPasteDialog = { showPasteLyricsDialog = true },
                        onPickLrcFile = { lrcPickerLauncher.launch(arrayOf("*/*")) },
                    )
                    AppTab.LISTS -> ListsTab(
                        state = state,
                        onSelectPlaylist = { id -> vm.selectPlaylist(id, openTracksTab = true) },
                        onOpenNewPlaylistDialog = { showNewPlaylistDialog = true },
                        onOpenRenameDialog = { pl -> renameTarget = pl },
                        onDeletePlaylist = vm::deletePlaylist,
                        onImportM3u = { m3uPickerLauncher.launch(arrayOf("*/*")) },
                        onToggleMinDuration = {
                            val next = if (state.settings.minDurationSec >= 10) 0 else 10
                            vm.setMinDurationFilter(next)
                        },
                    )
                }
            }
        }

        // Persistent Mini-Player Strip outside Player tab
        if (state.hasAudioPermission && state.activeTab != AppTab.PLAYER && state.currentTrack != null) {
            val cur = state.currentTrack!!
            val frac = if (state.durationSec > 0.0) (state.positionSec / state.durationSec).toFloat().coerceIn(0f, 1f) else 0f
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Obsidian.BgElevated)
                    .clickable { vm.setTab(AppTab.PLAYER) },
            ) {
                Box(modifier = Modifier.fillMaxWidth().height(2.dp).background(Obsidian.BgVoid)) {
                    Box(modifier = Modifier.fillMaxWidth(frac).height(2.dp).background(Obsidian.TextBright))
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = cur.title,
                            fontFamily = JetBrainsMono,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = Obsidian.TextBright,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = state.currentLyricText.ifBlank { cur.artist },
                            fontFamily = JetBrainsMono,
                            fontSize = 10.sp,
                            color = if (state.currentLyricText.isNotBlank()) Obsidian.TextPrimary else Obsidian.TextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = vm::previous, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Rounded.SkipPrevious, null, tint = Obsidian.TextPrimary, modifier = Modifier.size(20.dp))
                    }
                    Surface(
                        onClick = vm::togglePlayPause,
                        shape = CircleShape,
                        color = Obsidian.Accent,
                        modifier = Modifier.size(32.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                null,
                                tint = Obsidian.TextOnAccent,
                                modifier = Modifier.size(19.dp),
                            )
                        }
                    }
                    IconButton(onClick = vm::next, modifier = Modifier.size(34.dp)) {
                        Icon(Icons.Rounded.SkipNext, null, tint = Obsidian.TextPrimary, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }

        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(Obsidian.BorderDim))

        // Bottom Tab Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Obsidian.BarBg)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            BottomNavChip(
                icon = Icons.Rounded.GraphicEq,
                label = "Player",
                active = state.activeTab == AppTab.PLAYER,
                onClick = { vm.setTab(AppTab.PLAYER) },
                modifier = Modifier.weight(1f),
            )
            BottomNavChip(
                icon = Icons.Rounded.QueueMusic,
                label = "Tracks",
                active = state.activeTab == AppTab.TRACKS,
                onClick = { vm.setTab(AppTab.TRACKS) },
                modifier = Modifier.weight(1f),
            )
            BottomNavChip(
                icon = Icons.Rounded.Explore,
                label = "Online",
                active = state.activeTab == AppTab.DISCOVER,
                onClick = { vm.setTab(AppTab.DISCOVER) },
                modifier = Modifier.weight(1f),
            )
            BottomNavChip(
                icon = Icons.Rounded.Lyrics,
                label = "Lyrics",
                active = state.activeTab == AppTab.LYRICS,
                onClick = { vm.setTab(AppTab.LYRICS) },
                modifier = Modifier.weight(1f),
            )
            BottomNavChip(
                icon = Icons.Rounded.LibraryMusic,
                label = "Lists",
                active = state.activeTab == AppTab.LISTS,
                onClick = { vm.setTab(AppTab.LISTS) },
                modifier = Modifier.weight(1f),
            )
        }
    }

    if (showEqDialog) {
        EqAndFxDialog(
            state = state,
            onDismiss = { showEqDialog = false },
            onToggleEq = vm::setEqEnabled,
            onPreampChange = vm::setEqPreamp,
            onBandChange = vm::setEqBand,
            onSelectPreset = vm::selectEqPreset,
            onSavePreset = vm::saveCustomEqPreset,
            onDeleteCustomPreset = vm::deleteCustomEqPreset,
            onResetFlat = vm::resetEqToFlat,
            onBassBoostChange = vm::setBassBoost,
            onVirtualizerChange = vm::setVirtualizer,
            onReverbChange = vm::setReverbPreset,
            onSpeedChange = vm::setSpeed,
            onTogglePitchLock = vm::togglePitchLock,
            onSleepTimer = vm::setSleepTimerMinutes,
            onStereoEnhancerChange = vm::setStereoEnhancer,
            onBalanceChange = vm::setBalance,
            onToggleVoiceRemover = vm::setVoiceRemover,
            onToggleSoftLimiter = vm::setSoftLimiter,
            onToggleAutoNormalize = vm::setAutoNormalize,
            onApplyQuickCombo = vm::applyQuickDspPreset,
            onResetAllDsp = vm::resetAllDspToDefaults,
        )
    }

    if (state.stageMode) {
        StageModeDialog(
            state = state,
            fftBands = fftBands,
            offsetMs = vm.currentTrackOffsetMs(),
            onDismiss = vm::toggleStageMode,
            onTogglePlayPause = vm::togglePlayPause,
            onPrevious = vm::previous,
            onNext = vm::next,
            onSeekToSec = vm::seekToSec,
            onScrubStart = vm::beginScrub,
            onScrubChange = vm::updateScrubProgress,
            onScrubEnd = vm::endScrub,
            onAdjustOffset = vm::adjustLyricOffset,
            onResetOffset = vm::resetLyricOffset,
            onRefreshLyrics = { vm.fetchLyrics(forceRefresh = true) },
        )
    }

    if (showThemeDialog) {
        ThemePickerDialog(
            currentThemeId = state.settings.themeId,
            onSelectTheme = vm::setTheme,
            onDismiss = { showThemeDialog = false },
        )
    }

    if (showQueueDialog) {
        QueueDialog(
            state = state,
            onJump = vm::jumpToQueueIndex,
            onRemove = vm::removeQueueIndex,
            onClear = vm::clearQueue,
            onDismiss = { showQueueDialog = false },
        )
    }

    addOnlinePending?.let { onlineItem ->
        AlertDialog(
            onDismissRequest = { addOnlinePending = null },
            containerColor = Obsidian.BgOverlay,
            title = { Text("Add to Playlist", fontFamily = JetBrainsMono, fontSize = 14.sp, color = Obsidian.TextBright) },
            text = {
                if (state.library.playlists.isEmpty()) {
                    Text("Create a playlist in Lists tab first", fontFamily = JetBrainsMono, fontSize = 12.sp, color = Obsidian.TextMuted)
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(state.library.playlists, key = { it.id }) { pl ->
                            Surface(
                                onClick = {
                                    vm.addOnlineTrackToPlaylist(onlineItem, pl.id)
                                    addOnlinePending = null
                                },
                                shape = RoundedCornerShape(6.dp),
                                color = Obsidian.BgCard,
                                border = BorderStroke(1.dp, Obsidian.BorderDim),
                            ) {
                                Text(
                                    text = pl.name,
                                    fontFamily = JetBrainsMono,
                                    fontSize = 12.sp,
                                    color = Obsidian.TextBright,
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { addOnlinePending = null }) {
                    Text("Cancel", fontFamily = JetBrainsMono, color = Obsidian.TextMuted)
                }
            },
        )
    }

    // Dialog: Create Playlist
    if (showNewPlaylistDialog) {
        TextInputDialog(
            title = "New Playlist",
            initialValue = "",
            placeholder = "Playlist name",
            confirmLabel = "Create",
            onDismiss = { showNewPlaylistDialog = false },
            onConfirm = { name ->
                vm.createPlaylist(name)
                showNewPlaylistDialog = false
            },
        )
    }

    // Dialog: Rename Playlist
    renameTarget?.let { target ->
        TextInputDialog(
            title = "Rename Playlist",
            initialValue = target.name,
            placeholder = "Playlist name",
            confirmLabel = "Save",
            onDismiss = { renameTarget = null },
            onConfirm = { newName ->
                vm.renamePlaylist(target.id, newName)
                renameTarget = null
            },
        )
    }

    // Dialog: Add Tracks to Playlist
    addTrackIdsPending?.let { pendingIds ->
        var inlineNewName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { addTrackIdsPending = null },
            containerColor = Obsidian.BgElevated,
            title = {
                Text(
                    "Add ${pendingIds.size} track(s) to...",
                    fontFamily = JetBrainsMono,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = Obsidian.TextBright,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OutlinedTextField(
                            value = inlineNewName,
                            onValueChange = { inlineNewName = it },
                            singleLine = true,
                            placeholder = { Text("New playlist...", fontFamily = JetBrainsMono, fontSize = 12.sp) },
                            textStyle = TextStyle(fontFamily = JetBrainsMono, fontSize = 12.sp, color = Obsidian.TextBright),
                            colors = obsidianFieldColors(),
                            modifier = Modifier.weight(1f),
                        )
                        ObsidianPillButton(
                            onClick = {
                                if (inlineNewName.isNotBlank()) {
                                    vm.createPlaylist(inlineNewName, pendingIds)
                                    addTrackIdsPending = null
                                }
                            },
                            active = inlineNewName.isNotBlank(),
                            contentPadding = PaddingValues(10.dp),
                        ) {
                            Icon(Icons.Rounded.Add, null, tint = Obsidian.TextBright, modifier = Modifier.size(16.dp))
                        }
                    }

                    if (state.library.playlists.isNotEmpty()) {
                        LazyColumn(
                            modifier = Modifier.height(180.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            items(state.library.playlists, key = { it.id }) { pl ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(Obsidian.BgCard)
                                        .border(1.dp, Obsidian.BorderDim, RoundedCornerShape(6.dp))
                                        .clickable {
                                            vm.addTracksToPlaylist(pl.id, pendingIds)
                                            addTrackIdsPending = null
                                        }
                                        .padding(horizontal = 10.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = pl.name,
                                        fontFamily = JetBrainsMono,
                                        fontSize = 12.sp,
                                        color = Obsidian.TextPrimary,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = "${pl.trackIds.size}",
                                        fontFamily = JetBrainsMono,
                                        fontSize = 10.sp,
                                        color = Obsidian.TextMuted,
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { addTrackIdsPending = null }) {
                    Text("Close", fontFamily = JetBrainsMono, color = Obsidian.TextSecondary)
                }
            },
        )
    }

    // Dialog: Paste / Edit Lyrics (.lrc or plain)
    if (showPasteLyricsDialog) {
        val currentRaw = remember(state.lyricsResult) {
            if (state.lyricsResult.synced) {
                state.lyricsResult.lines.joinToString("\n") { line ->
                    val tot = line.timeSec.toInt()
                    val ms = ((line.timeSec - tot) * 100).toInt().coerceIn(0, 99)
                    "[%02d:%02d.%02d]%s".format(tot / 60, tot % 60, ms, if (line.text == "•••") "" else line.text)
                }
            } else {
                state.lyricsResult.plainLines.joinToString("\n")
            }
        }
        var draft by remember(showPasteLyricsDialog) { mutableStateOf(currentRaw) }

        AlertDialog(
            onDismissRequest = { showPasteLyricsDialog = false },
            containerColor = Obsidian.BgElevated,
            title = {
                Text("Edit / Paste Lyrics (.lrc)", fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = Obsidian.TextBright)
            },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = { Text("[00:12.34] line...", fontFamily = JetBrainsMono, fontSize = 11.sp) },
                    textStyle = TextStyle(fontFamily = JetBrainsMono, fontSize = 11.sp, color = Obsidian.TextBright),
                    colors = obsidianFieldColors(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.saveManualLyrics(draft)
                    showPasteLyricsDialog = false
                }) {
                    Text("Save", fontFamily = JetBrainsMono, color = Obsidian.TextBright)
                }
            },
            dismissButton = {
                TextButton(onClick = { showPasteLyricsDialog = false }) {
                    Text("Cancel", fontFamily = JetBrainsMono, color = Obsidian.TextMuted)
                }
            },
        )
    }
}

@Composable
private fun BottomNavChip(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(6.dp),
        color = if (active) Obsidian.ItemActiveBg else Obsidian.BgCard,
        border = BorderStroke(1.dp, if (active) Obsidian.BorderBright else Obsidian.BorderDim),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(vertical = 7.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (active) Obsidian.TextBright else Obsidian.TextMuted,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = label,
                fontFamily = JetBrainsMono,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                fontSize = 10.sp,
                color = if (active) Obsidian.TextBright else Obsidian.TextMuted,
            )
        }
    }
}

@Composable
private fun TextInputDialog(
    title: String,
    initialValue: String,
    placeholder: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by remember { mutableStateOf(initialValue) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Obsidian.BgElevated,
        title = {
            Text(title, fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = Obsidian.TextBright)
        },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                singleLine = true,
                placeholder = { Text(placeholder, fontFamily = JetBrainsMono, fontSize = 12.sp) },
                textStyle = TextStyle(fontFamily = JetBrainsMono, fontSize = 12.sp, color = Obsidian.TextBright),
                colors = obsidianFieldColors(),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = { if (value.isNotBlank()) onConfirm(value) }) {
                Text(confirmLabel, fontFamily = JetBrainsMono, color = Obsidian.TextBright)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", fontFamily = JetBrainsMono, color = Obsidian.TextMuted)
            }
        },
    )
}

@Composable
private fun obsidianFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = Obsidian.BorderBright,
    unfocusedBorderColor = Obsidian.BorderBase,
    focusedTextColor = Obsidian.TextBright,
    unfocusedTextColor = Obsidian.TextPrimary,
    cursorColor = Obsidian.TextBright,
)
