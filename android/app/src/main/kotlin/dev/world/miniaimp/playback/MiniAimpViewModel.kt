package dev.world.miniaimp.playback

import android.app.Application
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import dev.world.miniaimp.audio.ElioAudioEffects
import dev.world.miniaimp.data.AudioScanner
import dev.world.miniaimp.data.LibraryStore
import dev.world.miniaimp.data.OnlineMusicClient
import dev.world.miniaimp.lyrics.LyricsEngine
import dev.world.miniaimp.model.AppSettings
import dev.world.miniaimp.model.AppTab
import dev.world.miniaimp.model.CustomEqPreset
import dev.world.miniaimp.model.LyricsResult
import dev.world.miniaimp.model.OnlineTrack
import dev.world.miniaimp.model.PersistedLibrary
import dev.world.miniaimp.model.PlaylistIds
import dev.world.miniaimp.model.RepeatMode
import dev.world.miniaimp.model.Track
import dev.world.miniaimp.ui.theme.ElioThemes
import dev.world.miniaimp.ui.theme.Obsidian
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URL
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import androidx.media3.common.PlaybackException
import dev.world.miniaimp.audio.ElioDspProcessor
import dev.world.miniaimp.model.TrackSortMode

data class MiniAimpUiState(
    val activeTab: AppTab = AppTab.PLAYER,
    val hasAudioPermission: Boolean = false,
    val isScanning: Boolean = false,
    val allTracks: List<Track> = emptyList(),
    val library: PersistedLibrary = PersistedLibrary(),
    val settings: AppSettings = AppSettings(),
    val browsePlaylistId: String = PlaylistIds.ALL,
    val playingPlaylistId: String = PlaylistIds.ALL,
    val searchQuery: String = "",
    val selectedTrackIds: Set<Long> = emptySet(),
    val currentTrack: Track? = null,
    val currentTrackArt: Bitmap? = null,
    val currentQueueIndex: Int = -1,
    val isPlaying: Boolean = false,
    val positionSec: Double = 0.0,
    val durationSec: Double = 0.0,
    val systemVolumePercent: Int = 80,
    val lyricsLoading: Boolean = false,
    val lyricsResult: LyricsResult = LyricsResult(),
    val currentLyricIndex: Int = -1,
    val currentLyricText: String = "",
    val statusBanner: String? = null,
    val activeTracks: List<Track> = emptyList(),
    val availableFolders: List<Pair<String, Int>> = emptyList(),
    val onlineQuery: String = "",
    val onlineMode: String = "all",
    val onlineResults: List<OnlineTrack> = emptyList(),
    val onlineLoading: Boolean = false,
    val onlineError: String? = null,
    val downloadingUri: String? = null,
    val abLoopA: Double? = null,
    val abLoopB: Double? = null,
    val sleepTimerRemainingSec: Int = 0,
    val stageMode: Boolean = false,
    val queueTracks: List<Track> = emptyList(),
) {
    val displayVolumePercent: Int
        get() = if (settings.useAppGain) settings.appGainPercent else systemVolumePercent

    fun computeAvailableFolders(): List<Pair<String, Int>> =
        allTracks.groupingBy { it.folderName }
            .eachCount()
            .entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key.lowercase() })
            .map { it.key to it.value }

    fun computeAvailableArtists(): List<Pair<String, Int>> =
        allTracks.groupingBy { it.artist.ifBlank { "Unknown Artist" } }
            .eachCount()
            .entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key.lowercase() })
            .map { it.key to it.value }

    fun computeAvailableAlbums(): List<Pair<String, Int>> =
        allTracks.filter { it.album.isNotBlank() }
            .groupingBy { it.album }
            .eachCount()
            .entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key.lowercase() })
            .map { it.key to it.value }

    fun resolvePlaylistName(playlistId: String): String = when {
        playlistId == PlaylistIds.ALL -> if (settings.activeFolderFilter.isBlank()) "All Local Tracks" else settings.activeFolderFilter
        playlistId == PlaylistIds.SAVED_ONLINE -> "Saved Online Tracks"
        playlistId == PlaylistIds.FAVORITES -> "Favorites"
        playlistId == PlaylistIds.RECENT -> "Recently Played"
        playlistId == PlaylistIds.RECENTLY_ADDED -> "Recently Added"
        playlistId == PlaylistIds.MOST_PLAYED -> "Most Played"
        playlistId.startsWith(PlaylistIds.FOLDER_PREFIX) -> playlistId.removePrefix(PlaylistIds.FOLDER_PREFIX)
        playlistId.startsWith(PlaylistIds.ARTIST_PREFIX) -> playlistId.removePrefix(PlaylistIds.ARTIST_PREFIX)
        playlistId.startsWith(PlaylistIds.ALBUM_PREFIX) -> playlistId.removePrefix(PlaylistIds.ALBUM_PREFIX)
        else -> library.playlists.firstOrNull { it.id == playlistId }?.name ?: "Playlist"
    }

    fun resolveTracksFor(playlistId: String): List<Track> {
        val byId = (library.savedOnlineTracks + allTracks).associateBy { it.id }
        val base = when {
            playlistId == PlaylistIds.ALL -> {
                if (settings.activeFolderFilter.isBlank()) allTracks
                else allTracks.filter { it.folderName == settings.activeFolderFilter }
            }
            playlistId == PlaylistIds.SAVED_ONLINE -> library.savedOnlineTracks
            playlistId == PlaylistIds.FAVORITES -> library.favoriteIds.mapNotNull { byId[it] }
            playlistId == PlaylistIds.RECENT -> library.recentIds.mapNotNull { byId[it] }
            playlistId == PlaylistIds.RECENTLY_ADDED -> allTracks.sortedByDescending { it.dateAdded }.take(120)
            playlistId == PlaylistIds.MOST_PLAYED -> (library.savedOnlineTracks + allTracks)
                .filter { (settings.playCounts[it.id] ?: 0) > 0 }
                .sortedByDescending { settings.playCounts[it.id] ?: 0 }
                .take(120)
            playlistId.startsWith(PlaylistIds.FOLDER_PREFIX) -> {
                val folder = playlistId.removePrefix(PlaylistIds.FOLDER_PREFIX)
                allTracks.filter { it.folderName == folder }
            }
            playlistId.startsWith(PlaylistIds.ARTIST_PREFIX) -> {
                val artist = playlistId.removePrefix(PlaylistIds.ARTIST_PREFIX)
                allTracks.filter { it.artist.ifBlank { "Unknown Artist" } == artist }
            }
            playlistId.startsWith(PlaylistIds.ALBUM_PREFIX) -> {
                val album = playlistId.removePrefix(PlaylistIds.ALBUM_PREFIX)
                allTracks.filter { it.album == album }
            }
            else -> {
                val pl = library.playlists.firstOrNull { it.id == playlistId }
                pl?.trackIds?.mapNotNull { byId[it] } ?: emptyList()
            }
        }
        return when (settings.sortMode) {
            TrackSortMode.DEFAULT -> base
            TrackSortMode.TITLE_ASC -> base.sortedBy { it.title.lowercase() }
            TrackSortMode.ARTIST_ASC -> base.sortedBy { it.artist.lowercase() }
            TrackSortMode.ALBUM_ASC -> base.sortedBy { it.album.lowercase() }
            TrackSortMode.DURATION_DESC -> base.sortedByDescending { it.durationSec }
            TrackSortMode.DATE_ADDED_DESC -> base.sortedByDescending { it.dateAdded }
            TrackSortMode.RANDOM -> base.shuffled()
            TrackSortMode.REVERSE -> base.reversed()
        }
    }
}

class MiniAimpViewModel(application: Application) : AndroidViewModel(application) {
    private val store = LibraryStore(application)
    private val lyricsEngine = LyricsEngine(application)
    private val audioManager = application.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private val _state = MutableStateFlow(
        MiniAimpUiState(
            library = store.loadLibrary(),
            settings = store.loadSettings(),
            systemVolumePercent = readSystemVolumePercent(),
        ).let { init ->
            init.copy(
                browsePlaylistId = init.settings.activePlaylistId,
                playingPlaylistId = init.settings.activePlaylistId,
            )
        }
    )
    val state: StateFlow<MiniAimpUiState> = _state.asStateFlow()

    private var controller: MediaController? = null
    private var lyricsJob: Job? = null
    private var artJob: Job? = null
    private var tickerJob: Job? = null
    private var lastSavedVolBeforeMute: Int = 80
    private var isScrubbing = false
    private var lastLoadedTrackId = -1L

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == "android.media.VOLUME_CHANGED_ACTION") {
                updateUiState { it.copy(systemVolumePercent = readSystemVolumePercent()) }
            }
        }
    }

    init {
        val filter = IntentFilter("android.media.VOLUME_CHANGED_ACTION")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            application.registerReceiver(volumeReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            application.registerReceiver(volumeReceiver, filter)
        }
        Obsidian.current = ElioThemes.byId(_state.value.settings.themeId)
        applyDspFromSettings(_state.value.settings)
        connectMediaController()
        startPositionTicker()
    }

    override fun onCleared() {
        runCatching { getApplication<Application>().unregisterReceiver(volumeReceiver) }
        tickerJob?.cancel()
        controller?.release()
        controller = null
        super.onCleared()
    }

    fun onPermissionChanged(granted: Boolean) {
        val prev = _state.value.hasAudioPermission
        updateUiState { it.copy(hasAudioPermission = granted) }
        if (granted && (!prev || _state.value.allTracks.isEmpty())) {
            rescanLibrary()
        }
    }

    fun setTab(tab: AppTab) {
        updateUiState { it.copy(activeTab = tab) }
    }

    fun setSearchQuery(query: String) {
        updateUiState { it.copy(searchQuery = query) }
    }

    fun clearBanner() {
        updateUiState { it.copy(statusBanner = null) }
    }

    fun rescanLibrary() {
        viewModelScope.launch {
            updateUiState { it.copy(isScanning = true) }
            val minDur = _state.value.settings.minDurationSec
            val scanned = AudioScanner.scanTracks(getApplication(), minDur)
            updateUiState { st ->
                val validIds = scanned.map { it.id }.toSet()
                val restoredTrack = st.currentTrack ?: scanned.firstOrNull { it.id == st.settings.lastTrackId }
                st.copy(
                    isScanning = false,
                    allTracks = scanned,
                    selectedTrackIds = st.selectedTrackIds intersect validIds,
                    currentTrack = restoredTrack,
                )
            }
            syncControllerQueueIfEmpty()
        }
    }

    fun selectPlaylist(playlistId: String, openTracksTab: Boolean = true) {
        updateSettings { it.copy(activePlaylistId = playlistId) }
        updateUiState { st ->
            st.copy(
                browsePlaylistId = playlistId,
                selectedTrackIds = emptySet(),
                activeTab = if (openTracksTab) AppTab.TRACKS else st.activeTab,
            )
        }
    }

    fun setFolderFilter(folder: String) {
        val next = if (_state.value.settings.activeFolderFilter == folder) "" else folder
        updateSettings { it.copy(activeFolderFilter = next) }
    }

    fun setMinDurationFilter(seconds: Int) {
        updateSettings { it.copy(minDurationSec = seconds) }
        rescanLibrary()
    }

    val fftBands = ElioDspProcessor.fftBands

    fun playTrack(track: Track, playlistId: String = _state.value.browsePlaylistId) {
        val ctrl = controller ?: return
        val queueTracks = _state.value.resolveTracksFor(playlistId).ifEmpty { listOf(track) }
        val targetIndex = queueTracks.indexOfFirst { it.id == track.id }.coerceAtLeast(0)

        val currentMediaIds = (0 until ctrl.mediaItemCount).mapNotNull { ctrl.getMediaItemAt(it).mediaId.toLongOrNull() }
        val targetIds = queueTracks.map { it.id }

        if (_state.value.playingPlaylistId == playlistId && currentMediaIds == targetIds && targetIndex < ctrl.mediaItemCount) {
            ctrl.seekToDefaultPosition(targetIndex)
        } else {
            ctrl.setMediaItems(queueTracks.map(::toMediaItem), targetIndex, 0L)
            ctrl.prepare()
        }
        applyPlaybackSettingsToController(ctrl)
        ctrl.play()

        updateSettings { s ->
            val counts = s.playCounts.toMutableMap()
            counts[track.id] = (counts[track.id] ?: 0) + 1
            s.copy(activePlaylistId = playlistId, lastTrackId = track.id, playCounts = counts)
        }
        updateUiState { st ->
            val nextLib = store.pushRecent(st.library, track.id)
            store.saveLibrary(nextLib)
            st.copy(
                library = nextLib,
                playingPlaylistId = playlistId,
                currentTrack = track,
                currentQueueIndex = targetIndex,
            )
        }
        onTrackActivated(track)
    }

    fun playNext(track: Track) {
        val ctrl = controller
        if (ctrl == null || ctrl.mediaItemCount == 0) {
            playTrack(track)
            return
        }
        val insertIdx = (ctrl.currentMediaItemIndex + 1).coerceIn(0, ctrl.mediaItemCount)
        ctrl.addMediaItem(insertIdx, toMediaItem(track))
        updateUiState { it.copy(statusBanner = "Queued next: ${track.title}") }
    }

    fun togglePlayPause() {
        val ctrl = controller ?: return
        if (ctrl.mediaItemCount == 0) {
            val active = _state.value.activeTracks
            val fallback = _state.value.currentTrack ?: active.firstOrNull() ?: return
            playTrack(fallback)
            return
        }
        if (ctrl.isPlaying) {
            ctrl.pause()
        } else {
            if (ctrl.playbackState == Player.STATE_IDLE) ctrl.prepare()
            ctrl.play()
        }
    }

    fun next() {
        val ctrl = controller ?: return
        if (ctrl.hasNextMediaItem()) {
            ctrl.seekToNextMediaItem()
            ctrl.play()
        } else if (ctrl.mediaItemCount > 0) {
            ctrl.seekToDefaultPosition(0)
            ctrl.play()
        }
    }

    fun previous() {
        val ctrl = controller ?: return
        if (ctrl.currentPosition > 3000L) {
            ctrl.seekTo(0L)
        } else if (ctrl.hasPreviousMediaItem()) {
            ctrl.seekToPreviousMediaItem()
            ctrl.play()
        } else {
            ctrl.seekTo(0L)
        }
    }

    fun stopPlayback() {
        val ctrl = controller ?: return
        ctrl.pause()
        ctrl.seekTo(0L)
        updateUiState { it.copy(isPlaying = false, positionSec = 0.0, abLoopA = null, abLoopB = null) }
    }

    fun toggleAbLoop() {
        val st = _state.value
        val pos = st.positionSec
        when {
            st.abLoopA == null -> updateUiState { it.copy(abLoopA = pos, abLoopB = null, statusBanner = "A-B loop A set") }
            st.abLoopB == null -> {
                if (pos > st.abLoopA + 0.5) {
                    updateUiState { it.copy(abLoopB = pos, statusBanner = "A-B loop active") }
                } else {
                    updateUiState { it.copy(abLoopA = null, abLoopB = null, statusBanner = "A-B loop cleared") }
                }
            }
            else -> updateUiState { it.copy(abLoopA = null, abLoopB = null, statusBanner = "A-B loop cleared") }
        }
    }

    fun toggleStageMode() {
        updateUiState { it.copy(stageMode = !it.stageMode) }
    }

    fun setSleepTimerMinutes(minutes: Int) {
        val sec = (minutes * 60).coerceAtLeast(0)
        updateUiState {
            it.copy(
                sleepTimerRemainingSec = sec,
                statusBanner = if (sec > 0) "Sleep timer: ${minutes}m" else "Sleep timer off",
            )
        }
    }

    fun setTheme(themeId: String) {
        val pal = ElioThemes.byId(themeId)
        Obsidian.current = pal
        updateSettings { it.copy(themeId = pal.id) }
        updateUiState { it.copy(statusBanner = "Theme: ${pal.name}") }
    }

    fun setEqEnabled(enabled: Boolean) {
        updateSettings { it.copy(eqEnabled = enabled) }
        applyDspFromSettings(_state.value.settings)
    }

    fun setEqPreamp(preampDb: Float) {
        val clamped = preampDb.coerceIn(-15f, 15f)
        updateSettings { it.copy(eqPreampDb = clamped, eqPresetName = "Custom") }
        applyDspFromSettings(_state.value.settings)
    }

    fun setEqBand(index: Int, db: Float) {
        if (index !in 0..19) return
        val clamped = db.coerceIn(-15f, 15f)
        updateSettings { st ->
            val next = (st.eqBands + List(20) { 0f }).take(20).toMutableList()
            next[index] = clamped
            st.copy(eqBands = next, eqPresetName = "Custom")
        }
        applyDspFromSettings(_state.value.settings)
    }

    fun selectEqPreset(name: String) {
        val custom = _state.value.settings.customEqPresets.firstOrNull { it.name == name }
        val builtIn = ElioAudioEffects.DEFAULT_EQ_PRESETS[name]
        val (preamp, bands) = when {
            custom != null -> custom.preampDb to custom.bands
            builtIn != null -> builtIn
            else -> return
        }
        updateSettings {
            it.copy(
                eqPresetName = name,
                eqPreampDb = preamp,
                eqBands = (bands + List(20) { 0f }).take(20),
                eqEnabled = true,
            )
        }
        applyDspFromSettings(_state.value.settings)
    }

    fun resetEqToFlat() {
        selectEqPreset("Flat")
    }

    fun saveCustomEqPreset(name: String) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        updateSettings { st ->
            val nextList = st.customEqPresets.filterNot { it.name == clean } + CustomEqPreset(
                name = clean,
                preampDb = st.eqPreampDb,
                bands = (st.eqBands + List(20) { 0f }).take(20),
            )
            st.copy(customEqPresets = nextList, eqPresetName = clean)
        }
        updateUiState { it.copy(statusBanner = "Saved preset: $clean") }
    }

    fun deleteCustomEqPreset(name: String) {
        updateSettings { st ->
            st.copy(customEqPresets = st.customEqPresets.filterNot { it.name == name })
        }
    }

    fun setBassBoost(strength: Int) {
        updateSettings { it.copy(bassBoost = strength.coerceIn(0, 1000)) }
        applyDspFromSettings(_state.value.settings)
    }

    fun setVirtualizer(strength: Int) {
        updateSettings { it.copy(virtualizer = strength.coerceIn(0, 1000)) }
        applyDspFromSettings(_state.value.settings)
    }

    fun setReverbPreset(preset: Int) {
        updateSettings { it.copy(reverbPreset = preset) }
        applyDspFromSettings(_state.value.settings)
    }

    fun setStereoEnhancer(percent: Int) {
        updateSettings { it.copy(stereoEnhancer = percent.coerceIn(0, 100)) }
        applyDspFromSettings(_state.value.settings)
    }

    fun setVoiceRemover(enabled: Boolean) {
        updateSettings { it.copy(voiceRemover = enabled) }
        applyDspFromSettings(_state.value.settings)
    }

    fun setBalance(bal: Float) {
        updateSettings { it.copy(balance = bal.coerceIn(-100f, 100f)) }
        applyDspFromSettings(_state.value.settings)
    }

    fun setAutoNormalize(enabled: Boolean) {
        updateSettings { it.copy(autoNormalize = enabled) }
        applyDspFromSettings(_state.value.settings)
    }

    fun setSoftLimiter(enabled: Boolean) {
        updateSettings { it.copy(softLimiter = enabled) }
        applyDspFromSettings(_state.value.settings)
    }

    fun setLiveFft(enabled: Boolean) {
        ElioDspProcessor.liveFftEnabled = enabled
        updateSettings { it.copy(liveFft = enabled) }
    }

    fun setAmbientGlow(enabled: Boolean) {
        updateSettings { it.copy(ambientGlow = enabled) }
    }

    fun setSortMode(mode: TrackSortMode) {
        updateSettings { it.copy(sortMode = mode) }
    }

    fun toggleLyricsAutoScroll() {
        updateSettings { it.copy(lyricsAutoScroll = !it.lyricsAutoScroll) }
    }

    fun applyQuickDspPreset(speed: Float, pitchLocked: Boolean, reverbPreset: Int, bassBoost: Int) {
        updateSettings {
            it.copy(
                speed = speed.coerceIn(0.25f, 3.0f),
                pitchLocked = pitchLocked,
                reverbPreset = reverbPreset,
                bassBoost = bassBoost,
            )
        }
        controller?.let { applyPlaybackSettingsToController(it) }
        applyDspFromSettings(_state.value.settings)
    }

    fun resetAllDspToDefaults() {
        updateSettings {
            it.copy(
                eqEnabled = false,
                eqPresetName = "Flat",
                eqPreampDb = 0f,
                eqBands = List(20) { 0f },
                speed = 1.0f,
                pitchLocked = true,
                bassBoost = 0,
                virtualizer = 0,
                reverbPreset = 0,
                stereoEnhancer = 0,
                voiceRemover = false,
                balance = 0f,
                autoNormalize = false,
                softLimiter = true,
            )
        }
        controller?.let { applyPlaybackSettingsToController(it) }
        applyDspFromSettings(_state.value.settings)
    }

    fun duplicatePlaylist(playlistId: String) {
        val pl = _state.value.library.playlists.firstOrNull { it.id == playlistId } ?: return
        val newId = createPlaylist("${pl.name} (Copy)", pl.trackIds)
        updateUiState { st ->
            val nextPls = st.library.playlists.map {
                if (it.id == newId) it.copy(isOnline = pl.isOnline) else it
            }
            val nextLib = st.library.copy(playlists = nextPls)
            store.saveLibrary(nextLib)
            st.copy(library = nextLib)
        }
    }

    fun toggleLockPlaylist(playlistId: String) {
        updateUiState { st ->
            val nextPls = st.library.playlists.map {
                if (it.id == playlistId) it.copy(isLocked = !it.isLocked) else it
            }
            val nextLib = st.library.copy(playlists = nextPls)
            store.saveLibrary(nextLib)
            st.copy(library = nextLib)
        }
    }

    fun exportPlaylistM3u8(playlistId: String, uri: Uri) {
        val name = _state.value.resolvePlaylistName(playlistId)
        val tracks = _state.value.resolveTracksFor(playlistId)
        val text = store.exportM3u8(name, tracks)
        viewModelScope.launch {
            runCatching {
                getApplication<Application>().contentResolver.openOutputStream(uri)?.use { os ->
                    os.write(text.toByteArray(Charsets.UTF_8))
                }
            }.onSuccess {
                updateUiState { it.copy(statusBanner = "Exported $name.m3u8") }
            }.onFailure {
                updateUiState { it.copy(statusBanner = "Export failed") }
            }
        }
    }

    fun exportCurrentLyricsLrc(uri: Uri) {
        val res = _state.value.lyricsResult
        if (!res.found) return
        val text = lyricsEngine.formatAsLrc(res)
        viewModelScope.launch {
            runCatching {
                getApplication<Application>().contentResolver.openOutputStream(uri)?.use { os ->
                    os.write(text.toByteArray(Charsets.UTF_8))
                }
            }.onSuccess {
                updateUiState { it.copy(statusBanner = "Exported .lrc") }
            }
        }
    }

    private fun applyDspFromSettings(s: AppSettings) {
        ElioDspProcessor.liveFftEnabled = s.liveFft
        ElioAudioEffects.apply(
            eqEnabled = s.eqEnabled,
            preampDb = s.eqPreampDb,
            bands = s.eqBands,
            bassBoost = s.bassBoost,
            virtualizer = s.virtualizer,
            reverbPreset = s.reverbPreset,
            stereoEnhancer = s.stereoEnhancer,
            voiceRemover = s.voiceRemover,
            balance = s.balance,
            autoNormalize = s.autoNormalize,
            softLimiter = s.softLimiter,
        )
    }

    fun setOnlineQuery(q: String) {
        updateUiState { it.copy(onlineQuery = q) }
    }

    fun setOnlineMode(mode: String) {
        updateUiState { it.copy(onlineMode = mode) }
    }

    fun searchOnline(query: String = _state.value.onlineQuery) {
        val q = query.trim()
        if (q.isEmpty()) return
        viewModelScope.launch {
            updateUiState { it.copy(onlineQuery = q, onlineLoading = true, onlineError = null) }
            val mode = _state.value.onlineMode
            val res = runCatching { OnlineMusicClient.searchMusic(q, mode = mode) }.getOrElse { emptyList() }
            updateUiState {
                it.copy(
                    onlineLoading = false,
                    onlineResults = res,
                    onlineError = if (res.isEmpty()) "No results (check connection/VPN)" else null,
                )
            }
        }
    }

    fun browseOnlineGenre(tag: String) {
        viewModelScope.launch {
            updateUiState { it.copy(onlineLoading = true, onlineError = null) }
            val mode = _state.value.onlineMode
            val res = runCatching { OnlineMusicClient.browseGenre(tag, mode = mode) }.getOrElse { emptyList() }
            updateUiState {
                it.copy(
                    onlineLoading = false,
                    onlineResults = res,
                    onlineError = if (res.isEmpty()) "No results for $tag" else null,
                )
            }
        }
    }

    private fun rememberOnlineTrack(track: Track) {
        updateUiState { st ->
            val nextSaved = (listOf(track) + st.library.savedOnlineTracks.filterNot { it.id == track.id }).take(250)
            val nextLib = st.library.copy(savedOnlineTracks = nextSaved)
            store.saveLibrary(nextLib)
            st.copy(library = nextLib)
        }
    }

    fun playOnlineTrack(online: OnlineTrack) {
        val track = online.toTrack()
        rememberOnlineTrack(track)
        playTrack(track, PlaylistIds.SAVED_ONLINE)
    }

    private fun playResolvedOnlineTrack(track: Track, playlistId: String) {
        viewModelScope.launch {
            updateUiState { it.copy(statusBanner = "Resolving: ${track.title}") }
            val streamUrl = OnlineMusicClient.resolveStreamUrl(track)
            val ctrl = controller
            if (streamUrl.isNullOrBlank() || ctrl == null) {
                updateUiState { it.copy(statusBanner = "Failed to resolve stream") }
                return@launch
            }
            ctrl.setMediaItem(toMediaItem(track, streamUrl))
            ctrl.prepare()
            applyPlaybackSettingsToController(ctrl)
            ctrl.play()

            updateSettings { it.copy(activePlaylistId = playlistId, lastTrackId = track.id) }
            updateUiState { st ->
                val nextLib = store.pushRecent(st.library, track.id)
                store.saveLibrary(nextLib)
                st.copy(
                    library = nextLib,
                    playingPlaylistId = playlistId,
                    currentTrack = track,
                    currentQueueIndex = 0,
                    statusBanner = null,
                )
            }
            onTrackActivated(track)
        }
    }

    fun addOnlineTrackToPlaylist(online: OnlineTrack, playlistId: String) {
        val track = online.toTrack()
        rememberOnlineTrack(track)
        addTracksToPlaylist(playlistId, listOf(track.id))
    }

    fun downloadOnlineTrack(online: OnlineTrack) {
        val track = online.toTrack()
        viewModelScope.launch {
            updateUiState { it.copy(downloadingUri = online.uri, statusBanner = "Downloading ${online.title}...") }
            val saved = OnlineMusicClient.downloadTrack(getApplication(), track)
            updateUiState {
                it.copy(
                    downloadingUri = null,
                    statusBanner = if (saved != null) "Saved to Music/Elio" else "Download failed",
                )
            }
            if (saved != null) {
                rescanLibrary()
            }
        }
    }

    fun refreshQueueTracks() {
        val ctrl = controller ?: return
        val byId = (_state.value.library.savedOnlineTracks + _state.value.allTracks).associateBy { it.id }
        val list = (0 until ctrl.mediaItemCount).mapNotNull { idx ->
            ctrl.getMediaItemAt(idx).mediaId.toLongOrNull()?.let { byId[it] }
        }
        updateUiState { it.copy(queueTracks = list, currentQueueIndex = ctrl.currentMediaItemIndex) }
    }

    fun jumpToQueueIndex(index: Int) {
        val ctrl = controller ?: return
        if (index in 0 until ctrl.mediaItemCount) {
            ctrl.seekToDefaultPosition(index)
            ctrl.play()
            refreshQueueTracks()
        }
    }

    fun removeQueueIndex(index: Int) {
        val ctrl = controller ?: return
        if (index in 0 until ctrl.mediaItemCount) {
            ctrl.removeMediaItem(index)
            refreshQueueTracks()
        }
    }

    fun clearQueue() {
        val ctrl = controller ?: return
        ctrl.clearMediaItems()
        updateUiState { it.copy(queueTracks = emptyList(), isPlaying = false, currentQueueIndex = -1) }
    }

    fun beginScrub() {
        isScrubbing = true
    }

    fun updateScrubProgress(fraction: Float) {
        val dur = _state.value.durationSec
        if (dur <= 0.0) return
        val clamped = fraction.coerceIn(0f, 1f)
        val pos = dur * clamped
        val idx = computeActiveLyricIndex(_state.value.lyricsResult, pos, currentTrackOffsetSec())
        updateUiState {
            it.copy(
                positionSec = pos,
                currentLyricIndex = idx,
                currentLyricText = lyricLineAt(_state.value.lyricsResult, idx),
            )
        }
    }

    fun endScrub(fraction: Float) {
        isScrubbing = false
        val dur = _state.value.durationSec
        if (dur > 0.0) {
            seekToSec(dur * fraction.coerceIn(0f, 1f))
        }
    }

    fun seekToSec(seconds: Double) {
        val ctrl = controller ?: return
        val clampedMs = (seconds * 1000.0).toLong().coerceAtLeast(0L)
        ctrl.seekTo(clampedMs)
        val idx = computeActiveLyricIndex(_state.value.lyricsResult, seconds, currentTrackOffsetSec())
        updateUiState {
            it.copy(
                positionSec = seconds,
                currentLyricIndex = idx,
                currentLyricText = lyricLineAt(_state.value.lyricsResult, idx),
            )
        }
    }

    private fun toPlaybackParameters(speed: Float, pitchLocked: Boolean): PlaybackParameters {
        return if (kotlin.math.abs(speed - 1.0f) < 0.01f && pitchLocked) {
            PlaybackParameters.DEFAULT
        } else {
            PlaybackParameters(speed, if (pitchLocked) 1.0f else speed)
        }
    }

    fun setSpeed(speed: Float) {
        val clamped = (speed.coerceIn(0.50f, 2.00f) * 100f).roundToInt() / 100f
        updateSettings { it.copy(speed = clamped) }
        controller?.let { ctrl ->
            ctrl.playbackParameters = toPlaybackParameters(clamped, _state.value.settings.pitchLocked)
        }
    }

    fun resetSpeed() = setSpeed(1.0f)

    fun togglePitchLock() {
        val nextLocked = !_state.value.settings.pitchLocked
        updateSettings { it.copy(pitchLocked = nextLocked) }
        controller?.let { ctrl ->
            val spd = _state.value.settings.speed
            ctrl.playbackParameters = toPlaybackParameters(spd, nextLocked)
        }
    }

    fun setVolumePercent(percent: Int) {
        val clamped = percent.coerceIn(0, 100)
        if (_state.value.settings.useAppGain) {
            updateSettings { it.copy(appGainPercent = clamped) }
            controller?.volume = if (clamped <= 0) 0f else (clamped / 100f).pow(1.44f)
        } else {
            val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val targetIndex = ((clamped / 100f) * maxVol).roundToInt().coerceIn(0, maxVol)
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetIndex, 0)
            updateUiState { it.copy(systemVolumePercent = ((targetIndex * 100f) / maxVol).roundToInt()) }
            controller?.volume = 1.0f
        }
    }

    fun toggleMuteVolume() {
        val cur = _state.value.displayVolumePercent
        if (cur > 0) {
            lastSavedVolBeforeMute = cur
            setVolumePercent(0)
        } else {
            setVolumePercent(lastSavedVolBeforeMute.coerceAtLeast(50))
        }
    }

    fun toggleVolumeMode() {
        val nextAppGain = !_state.value.settings.useAppGain
        updateSettings { it.copy(useAppGain = nextAppGain) }
        controller?.volume = if (nextAppGain) _state.value.settings.appGainPercent / 100f else 1.0f
    }

    fun toggleShuffle() {
        val next = !_state.value.settings.shuffle
        updateSettings { it.copy(shuffle = next) }
        controller?.shuffleModeEnabled = next
    }

    fun cycleRepeatMode() {
        val next = when (_state.value.settings.repeatMode) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        updateSettings { it.copy(repeatMode = next) }
        controller?.repeatMode = toMedia3Repeat(next)
    }

    fun toggleFavorite(trackId: Long) {
        updateUiState { st ->
            val nextLib = store.toggleFavorite(st.library, trackId)
            store.saveLibrary(nextLib)
            st.copy(library = nextLib)
        }
    }

    fun toggleSelection(trackId: Long) {
        updateUiState { st ->
            val next = if (trackId in st.selectedTrackIds) st.selectedTrackIds - trackId else st.selectedTrackIds + trackId
            st.copy(selectedTrackIds = next)
        }
    }

    fun clearSelection() {
        updateUiState { it.copy(selectedTrackIds = emptySet()) }
    }

    fun selectAllVisible(visibleTracks: List<Track>) {
        updateUiState { st ->
            val ids = visibleTracks.map { it.id }.toSet()
            val allSelected = ids.isNotEmpty() && ids.all { it in st.selectedTrackIds }
            st.copy(selectedTrackIds = if (allSelected) emptySet() else ids)
        }
    }

    fun createPlaylist(name: String, initialTrackIds: List<Long> = emptyList()): String {
        val (nextLib, created) = store.createPlaylist(_state.value.library, name, initialTrackIds)
        store.saveLibrary(nextLib)
        updateUiState { it.copy(library = nextLib, selectedTrackIds = emptySet(), statusBanner = "Created ${created.name}") }
        return created.id
    }

    fun renamePlaylist(playlistId: String, newName: String) {
        val nextLib = store.renamePlaylist(_state.value.library, playlistId, newName)
        store.saveLibrary(nextLib)
        updateUiState { it.copy(library = nextLib) }
    }

    fun deletePlaylist(playlistId: String) {
        val nextLib = store.deletePlaylist(_state.value.library, playlistId)
        store.saveLibrary(nextLib)
        val fallbackId = if (_state.value.browsePlaylistId == playlistId) PlaylistIds.ALL else _state.value.browsePlaylistId
        if (_state.value.settings.activePlaylistId == playlistId) {
            updateSettings { it.copy(activePlaylistId = PlaylistIds.ALL) }
        }
        updateUiState { it.copy(library = nextLib, browsePlaylistId = fallbackId, statusBanner = "Playlist deleted") }
    }

    fun addTracksToPlaylist(playlistId: String, trackIds: List<Long>) {
        val nextLib = store.addTracks(_state.value.library, playlistId, trackIds)
        store.saveLibrary(nextLib)
        val name = _state.value.resolvePlaylistName(playlistId)
        updateUiState {
            it.copy(
                library = nextLib,
                selectedTrackIds = emptySet(),
                statusBanner = "Added ${trackIds.size} track(s) to $name",
            )
        }
    }

    fun removeTracksFromCurrentPlaylist(trackIds: Set<Long>) {
        val plId = _state.value.browsePlaylistId
        val nextLib = store.removeTracks(_state.value.library, plId, trackIds)
        store.saveLibrary(nextLib)
        updateUiState { it.copy(library = nextLib, selectedTrackIds = emptySet()) }
    }

    fun moveTrackInCurrentPlaylist(fromIdx: Int, toIdx: Int) {
        val plId = _state.value.browsePlaylistId
        val nextLib = store.moveTrack(_state.value.library, plId, fromIdx, toIdx)
        store.saveLibrary(nextLib)
        updateUiState { it.copy(library = nextLib) }
    }

    fun importM3uPlaylist(uri: Uri) {
        viewModelScope.launch {
            val (name, matchedIds) = store.importM3u(uri, _state.value.allTracks)
            if (matchedIds.isEmpty()) {
                updateUiState { it.copy(statusBanner = "No matching tracks found in $name") }
                return@launch
            }
            val (nextLib, created) = store.createPlaylist(_state.value.library, name, matchedIds)
            store.saveLibrary(nextLib)
            updateUiState {
                it.copy(
                    library = nextLib,
                    browsePlaylistId = created.id,
                    activeTab = AppTab.TRACKS,
                    statusBanner = "Imported ${matchedIds.size} tracks into ${created.name}",
                )
            }
        }
    }

    fun fetchLyrics(forceRefresh: Boolean = false) {
        val track = _state.value.currentTrack ?: return
        lyricsJob?.cancel()
        lyricsJob = viewModelScope.launch {
            updateUiState {
                it.copy(
                    lyricsLoading = true,
                    lyricsResult = if (forceRefresh) LyricsResult() else it.lyricsResult,
                )
            }
            val res = lyricsEngine.getLyrics(track, forceRefresh)
            if (_state.value.currentTrack?.id != track.id) return@launch
            val idx = computeActiveLyricIndex(res, _state.value.positionSec, currentTrackOffsetSec())
            updateUiState {
                it.copy(
                    lyricsLoading = false,
                    lyricsResult = res,
                    currentLyricIndex = idx,
                    currentLyricText = lyricLineAt(res, idx),
                )
            }
        }
    }

    fun saveManualLyrics(rawText: String) {
        val track = _state.value.currentTrack ?: return
        viewModelScope.launch {
            val res = lyricsEngine.saveManualLyrics(track, rawText)
            val idx = computeActiveLyricIndex(res, _state.value.positionSec, currentTrackOffsetSec())
            updateUiState {
                it.copy(
                    lyricsResult = res,
                    currentLyricIndex = idx,
                    currentLyricText = lyricLineAt(res, idx),
                    statusBanner = if (res.synced) "Saved synced lyrics" else "Saved plain lyrics",
                )
            }
        }
    }

    fun importLrcForCurrentTrack(uri: Uri) {
        val track = _state.value.currentTrack ?: return
        viewModelScope.launch {
            val res = lyricsEngine.importLrcFile(track, uri)
            if (res != null) {
                val idx = computeActiveLyricIndex(res, _state.value.positionSec, currentTrackOffsetSec())
                updateUiState {
                    it.copy(
                        lyricsResult = res,
                        currentLyricIndex = idx,
                        currentLyricText = lyricLineAt(res, idx),
                        statusBanner = "Loaded .lrc file",
                    )
                }
            }
        }
    }

    fun adjustLyricOffset(deltaMs: Long) {
        val track = _state.value.currentTrack ?: return
        val cur = _state.value.settings.lyricOffsetsMs[track.id] ?: 0L
        val next = (cur + deltaMs).coerceIn(-15_000L, 15_000L)
        val nextMap = _state.value.settings.lyricOffsetsMs.toMutableMap().apply {
            if (next == 0L) remove(track.id) else put(track.id, next)
        }
        updateSettings { it.copy(lyricOffsetsMs = nextMap) }
    }

    fun resetLyricOffset() {
        val track = _state.value.currentTrack ?: return
        val nextMap = _state.value.settings.lyricOffsetsMs.toMutableMap().apply { remove(track.id) }
        updateSettings { it.copy(lyricOffsetsMs = nextMap) }
    }

    fun currentTrackOffsetMs(): Long {
        val trackId = _state.value.currentTrack?.id ?: return 0L
        return _state.value.settings.lyricOffsetsMs[trackId] ?: 0L
    }

    private fun currentTrackOffsetSec(): Double = currentTrackOffsetMs() / 1000.0

    private fun connectMediaController() {
        viewModelScope.launch {
            val app = getApplication<Application>()
            val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
            val ctrl = runCatching {
                MediaController.Builder(app, token).buildAsync().await()
            }.getOrNull() ?: return@launch
            controller = ctrl
            applyPlaybackSettingsToController(ctrl)

            ctrl.addListener(object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    updateUiState { it.copy(isPlaying = isPlaying) }
                }

                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    val mediaId = mediaItem?.mediaId?.toLongOrNull()
                    val matched = (_state.value.library.savedOnlineTracks + _state.value.allTracks).firstOrNull { it.id == mediaId }
                    if (matched != null) {
                        updateSettings { it.copy(lastTrackId = matched.id) }
                        updateUiState { st ->
                            val nextLib = store.pushRecent(st.library, matched.id)
                            store.saveLibrary(nextLib)
                            st.copy(
                                library = nextLib,
                                currentTrack = matched,
                                currentQueueIndex = ctrl.currentMediaItemIndex,
                                durationSec = matched.durationSec,
                            )
                        }
                        onTrackActivated(matched)
                    }
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    val durMs = ctrl.duration
                    if (durMs > 0) {
                        updateUiState { it.copy(durationSec = durMs / 1000.0) }
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    updateUiState {
                        it.copy(
                            isPlaying = false,
                            statusBanner = "Playback error: ${error.errorCodeName}",
                        )
                    }
                }
            })

            val activeId = ctrl.currentMediaItem?.mediaId?.toLongOrNull()
            if (activeId != null) {
                val track = _state.value.allTracks.firstOrNull { it.id == activeId }
                if (track != null) {
                    updateUiState {
                        it.copy(
                            currentTrack = track,
                            isPlaying = ctrl.isPlaying,
                            durationSec = (ctrl.duration.takeIf { d -> d > 0 }?.div(1000.0)) ?: track.durationSec,
                        )
                    }
                    onTrackActivated(track)
                }
            } else {
                syncControllerQueueIfEmpty()
            }
        }
    }

    private fun syncControllerQueueIfEmpty() {
        val ctrl = controller ?: return
        if (ctrl.mediaItemCount > 0) return
        val st = _state.value
        val tracks = st.resolveTracksFor(st.settings.activePlaylistId).ifEmpty { st.allTracks }
        if (tracks.isEmpty()) return

        val lastIdx = tracks.indexOfFirst { it.id == st.settings.lastTrackId }.coerceAtLeast(0)
        val restoredTrack = tracks[lastIdx]
        ctrl.setMediaItems(tracks.map(::toMediaItem), lastIdx, st.settings.lastPositionMs.coerceAtLeast(0L))
        ctrl.prepare()
        applyPlaybackSettingsToController(ctrl)

        updateUiState {
            it.copy(
                currentTrack = restoredTrack,
                currentQueueIndex = lastIdx,
                durationSec = restoredTrack.durationSec,
                positionSec = st.settings.lastPositionMs / 1000.0,
            )
        }
        onTrackActivated(restoredTrack)
    }

    private fun onTrackActivated(track: Track) {
        if (lastLoadedTrackId == track.id) return
        lastLoadedTrackId = track.id

        artJob?.cancel()
        artJob = viewModelScope.launch {
            val bmp = if (track.isOnline && track.artworkUrl.isNotBlank()) {
                withContext(Dispatchers.IO) {
                    runCatching {
                        URL(track.artworkUrl).openStream().use { BitmapFactory.decodeStream(it) }
                    }.getOrNull()
                }
            } else {
                AudioScanner.loadAlbumArt(getApplication(), track)
            }
            if (_state.value.currentTrack?.id == track.id) {
                updateUiState { it.copy(currentTrackArt = bmp) }
            }
        }
        fetchLyrics(forceRefresh = false)
    }

    private fun startPositionTicker() {
        tickerJob?.cancel()
        tickerJob = viewModelScope.launch {
            var saveTick = 0
            while (true) {
                val ctrl = controller
                if (ctrl != null && !isScrubbing && ctrl.mediaItemCount > 0) {
                    val isPlayingNow = ctrl.isPlaying
                    val st = _state.value
                    if (isPlayingNow || st.isPlaying != isPlayingNow) {
                        val posMs = ctrl.currentPosition.coerceAtLeast(0L)
                        val durMs = ctrl.duration.takeIf { it > 0L }
                        val posSec = posMs / 1000.0
                        val durSec = durMs?.div(1000.0) ?: st.currentTrack?.durationSec ?: st.durationSec
                        val lyricIdx = computeActiveLyricIndex(st.lyricsResult, posSec, currentTrackOffsetSec())

                        if (abs(st.positionSec - posSec) >= 0.20 || st.currentLyricIndex != lyricIdx || st.isPlaying != isPlayingNow) {
                            val lyricTxt = lyricLineAt(st.lyricsResult, lyricIdx)
                            updateUiState {
                                it.copy(
                                    isPlaying = isPlayingNow,
                                    positionSec = posSec,
                                    durationSec = durSec,
                                    currentLyricIndex = lyricIdx,
                                    currentLyricText = lyricTxt,
                                    currentQueueIndex = ctrl.currentMediaItemIndex,
                                )
                            }
                        }

                        val loopA = st.abLoopA
                        val loopB = st.abLoopB
                        if (isPlayingNow && loopA != null && loopB != null && posSec >= loopB) {
                            ctrl.seekTo((loopA * 1000.0).toLong().coerceAtLeast(0L))
                        }

                        saveTick++
                        if (saveTick % 4 == 0 && st.sleepTimerRemainingSec > 0) {
                            val nextSleep = st.sleepTimerRemainingSec - 1
                            if (nextSleep <= 0) {
                                ctrl.pause()
                                updateUiState { it.copy(sleepTimerRemainingSec = 0, isPlaying = false, statusBanner = "Sleep timer paused playback") }
                            } else {
                                updateUiState { it.copy(sleepTimerRemainingSec = nextSleep) }
                            }
                        }
                        if (isPlayingNow && saveTick % 40 == 0) {
                            updateSettings { it.copy(lastPositionMs = posMs) }
                        }
                    }
                }
                delay(250L)
            }
        }
    }

    private fun applyPlaybackSettingsToController(ctrl: MediaController) {
        val st = _state.value.settings
        ctrl.shuffleModeEnabled = st.shuffle
        ctrl.repeatMode = toMedia3Repeat(st.repeatMode)
        ctrl.playbackParameters = toPlaybackParameters(st.speed, st.pitchLocked)
        ctrl.volume = if (st.useAppGain) {
            if (st.appGainPercent <= 0) 0f else (st.appGainPercent / 100f).pow(1.44f)
        } else {
            1.0f
        }
    }

    private inline fun updateUiState(crossinline transform: (MiniAimpUiState) -> MiniAimpUiState) {
        _state.update { prev ->
            val next = transform(prev)
            val tracksChanged = prev.allTracks !== next.allTracks
            val activeInputsChanged = tracksChanged ||
                prev.library !== next.library ||
                prev.browsePlaylistId != next.browsePlaylistId ||
                prev.settings.activeFolderFilter != next.settings.activeFolderFilter ||
                prev.settings.sortMode != next.settings.sortMode
            if (!tracksChanged && !activeInputsChanged) {
                next
            } else {
                next.copy(
                    activeTracks = if (activeInputsChanged) next.resolveTracksFor(next.browsePlaylistId) else prev.activeTracks,
                    availableFolders = if (tracksChanged) next.computeAvailableFolders() else prev.availableFolders,
                )
            }
        }
    }

    private fun updateSettings(transform: (AppSettings) -> AppSettings) {
        updateUiState { st ->
            val next = transform(st.settings)
            store.saveSettings(next)
            st.copy(settings = next)
        }
    }

    private fun readSystemVolumePercent(): Int {
        val cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return ((cur * 100f) / max).roundToInt().coerceIn(0, 100)
    }

    private fun toMediaItem(track: Track, overrideUri: String? = null): MediaItem =
        MediaItem.Builder()
            .setMediaId(track.id.toString())
            .setUri(Uri.parse(overrideUri ?: track.contentUri))
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(track.title)
                    .setArtist(track.artist)
                    .setAlbumTitle(track.album.ifBlank { null })
                    .apply {
                        if (track.artworkUrl.isNotBlank()) {
                            setArtworkUri(Uri.parse(track.artworkUrl))
                        }
                    }
                    .build()
            )
            .build()

    private fun toMedia3Repeat(mode: RepeatMode): Int = when (mode) {
        RepeatMode.OFF -> Player.REPEAT_MODE_OFF
        RepeatMode.ALL -> Player.REPEAT_MODE_ALL
        RepeatMode.ONE -> Player.REPEAT_MODE_ONE
    }

    private fun computeActiveLyricIndex(res: LyricsResult, posSec: Double, offsetSec: Double): Int {
        if (!res.synced || res.lines.isEmpty()) return -1
        val eff = posSec + offsetSec + 0.08
        var active = -1
        for (i in res.lines.indices) {
            val t = res.lines[i].timeSec
            if (t >= 0.0 && t <= eff) active = i else if (t > eff) break
        }
        return active
    }

    private fun lyricLineAt(res: LyricsResult, idx: Int): String {
        if (idx !in res.lines.indices) return ""
        val txt = res.lines[idx].text
        return if (txt == "•••") "" else txt
    }
}
