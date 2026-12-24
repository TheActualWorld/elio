package dev.world.miniaimp.model

import kotlinx.serialization.Serializable

/** Local or online audio track. Online tracks use negative IDs and contentUri = online://... */
@Serializable
data class Track(
    val id: Long,
    val contentUri: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationSec: Double,
    val filePath: String,
    val folderName: String,
    val dateAdded: Long,
    val sizeBytes: Long,
    val isOnline: Boolean = false,
    val source: String = "",
    val sourceUrl: String = "",
    val artworkUrl: String = "",
)

/** Search result returned by direct online music search (no external proxies). */
@Serializable
data class OnlineTrack(
    val uri: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val durationSec: Double = 0.0,
    val source: String = "YTM",
    val sourceUrl: String = "",
    val artworkUrl: String = "",
) {
    fun toTrack(): Track {
        val h = uri.hashCode().toLong() and 0x7FFFFFFFL
        return Track(
            id = -(h + 10_000L),
            contentUri = uri,
            title = title,
            artist = artist.ifBlank { "Unknown Artist" },
            album = album,
            durationSec = durationSec,
            filePath = sourceUrl,
            folderName = "Online ($source)",
            dateAdded = System.currentTimeMillis() / 1000L,
            sizeBytes = 0L,
            isOnline = true,
            source = source,
            sourceUrl = sourceUrl,
            artworkUrl = artworkUrl,
        )
    }
}

/** User-created custom playlist preserving explicit track ordering. */
@Serializable
data class UserPlaylist(
    val id: String,
    val name: String,
    val trackIds: List<Long> = emptyList(),
    val createdAt: Long = System.currentTimeMillis(),
    val isOnline: Boolean = false,
    val isLocked: Boolean = false,
)

/** Special virtual playlist targets alongside custom playlists. */
object PlaylistIds {
    const val ALL = "__all__"
    const val SAVED_ONLINE = "__saved_online__"
    const val FAVORITES = "__favorites__"
    const val RECENT = "__recent__"
    const val RECENTLY_ADDED = "__recently_added__"
    const val MOST_PLAYED = "__most_played__"
    const val FOLDER_PREFIX = "__folder__:"
    const val ARTIST_PREFIX = "__artist__:"
    const val ALBUM_PREFIX = "__album__:"
}

@Serializable
enum class TrackSortMode(val label: String) {
    DEFAULT("Default"),
    TITLE_ASC("Title A-Z"),
    ARTIST_ASC("Artist"),
    ALBUM_ASC("Album"),
    DURATION_DESC("Duration"),
    DATE_ADDED_DESC("Recently Added"),
    RANDOM("Randomize"),
    REVERSE("Reverse Order"),
}

@Serializable
enum class RepeatMode {
    OFF,
    ALL,
    ONE,
}

@Serializable
data class LyricLine(
    val timeSec: Double,
    val text: String,
)

@Serializable
data class LyricsResult(
    val found: Boolean = false,
    val synced: Boolean = false,
    val source: String = "none",
    val matchedTitle: String = "",
    val matchedArtist: String = "",
    val lines: List<LyricLine> = emptyList(),
    val plainLines: List<String> = emptyList(),
    val cachedAtEpochSec: Long = 0L,
)

@Serializable
data class CustomEqPreset(
    val name: String,
    val preampDb: Float = 0f,
    val bands: List<Float> = List(20) { 0f },
)

@Serializable
data class PersistedLibrary(
    val playlists: List<UserPlaylist> = emptyList(),
    val favoriteIds: List<Long> = emptyList(),
    val recentIds: List<Long> = emptyList(),
    val savedOnlineTracks: List<Track> = emptyList(),
)

@Serializable
data class AppSettings(
    val activePlaylistId: String = PlaylistIds.ALL,
    val lastTrackId: Long = -1L,
    val lastPositionMs: Long = 0L,
    val speed: Float = 1.0f,
    val pitchLocked: Boolean = true,
    val appGainPercent: Int = 100,
    val useAppGain: Boolean = false,
    val shuffle: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.ALL,
    val minDurationSec: Int = 10,
    val activeFolderFilter: String = "",
    val lyricOffsetsMs: Map<Long, Long> = emptyMap(),
    val themeId: String = "obsidian",
    val eqEnabled: Boolean = false,
    val eqPresetName: String = "Flat",
    val eqPreampDb: Float = 0f,
    val eqBands: List<Float> = List(20) { 0f },
    val customEqPresets: List<CustomEqPreset> = emptyList(),
    val bassBoost: Int = 0,
    val virtualizer: Int = 0,
    val reverbPreset: Int = 0,
    val stereoEnhancer: Int = 0,
    val voiceRemover: Boolean = false,
    val balance: Float = 0f,
    val autoNormalize: Boolean = false,
    val softLimiter: Boolean = true,
    val liveFft: Boolean = true,
    val ambientGlow: Boolean = true,
    val sortMode: TrackSortMode = TrackSortMode.DEFAULT,
    val lyricsAutoScroll: Boolean = true,
    val playCounts: Map<Long, Int> = emptyMap(),
)

enum class AppTab {
    PLAYER,
    TRACKS,
    DISCOVER,
    LYRICS,
    LISTS,
}
