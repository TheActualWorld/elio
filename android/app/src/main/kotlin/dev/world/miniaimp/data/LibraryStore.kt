package dev.world.miniaimp.data

import android.content.Context
import android.net.Uri
import dev.world.miniaimp.model.AppSettings
import dev.world.miniaimp.model.PersistedLibrary
import dev.world.miniaimp.model.Track
import dev.world.miniaimp.model.UserPlaylist
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

/** Atomic JSON store for playlists, favorites, history, settings, and M3U imports. */
class LibraryStore(private val context: Context) {
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = false
        encodeDefaults = true
    }

    private val libraryFile = File(context.filesDir, "library.json")
    private val settingsFile = File(context.filesDir, "settings.json")

    fun loadLibrary(): PersistedLibrary {
        if (!libraryFile.isFile) return PersistedLibrary()
        return runCatching {
            json.decodeFromString<PersistedLibrary>(libraryFile.readText())
        }.getOrDefault(PersistedLibrary())
    }

    fun saveLibrary(lib: PersistedLibrary) {
        ioExecutor.execute {
            runCatching { writeAtomic(libraryFile, json.encodeToString(lib)) }
        }
    }

    fun loadSettings(): AppSettings {
        if (!settingsFile.isFile) return AppSettings()
        return runCatching {
            json.decodeFromString<AppSettings>(settingsFile.readText())
        }.getOrDefault(AppSettings())
    }

    fun saveSettings(settings: AppSettings) {
        ioExecutor.execute {
            runCatching { writeAtomic(settingsFile, json.encodeToString(settings)) }
        }
    }

    fun createPlaylist(lib: PersistedLibrary, name: String, initialTrackIds: List<Long> = emptyList()): Pair<PersistedLibrary, UserPlaylist> {
        val cleanName = name.trim().ifBlank { "Playlist ${lib.playlists.size + 1}" }
        val created = UserPlaylist(
            id = "pl_${UUID.randomUUID().toString().take(8)}",
            name = cleanName,
            trackIds = initialTrackIds.distinct(),
        )
        return lib.copy(playlists = lib.playlists + created) to created
    }

    fun renamePlaylist(lib: PersistedLibrary, playlistId: String, newName: String): PersistedLibrary {
        val clean = newName.trim()
        if (clean.isBlank()) return lib
        return lib.copy(
            playlists = lib.playlists.map { if (it.id == playlistId) it.copy(name = clean) else it }
        )
    }

    fun deletePlaylist(lib: PersistedLibrary, playlistId: String): PersistedLibrary {
        return lib.copy(playlists = lib.playlists.filterNot { it.id == playlistId })
    }

    fun addTracks(lib: PersistedLibrary, playlistId: String, trackIds: List<Long>): PersistedLibrary {
        if (trackIds.isEmpty()) return lib
        return lib.copy(
            playlists = lib.playlists.map { pl ->
                if (pl.id != playlistId) pl
                else {
                    val existing = pl.trackIds.toSet()
                    val appended = trackIds.filterNot { it in existing }
                    pl.copy(trackIds = pl.trackIds + appended)
                }
            }
        )
    }

    fun removeTracks(lib: PersistedLibrary, playlistId: String, trackIds: Set<Long>): PersistedLibrary {
        return lib.copy(
            playlists = lib.playlists.map { pl ->
                if (pl.id == playlistId) pl.copy(trackIds = pl.trackIds.filterNot { it in trackIds }) else pl
            }
        )
    }

    fun moveTrack(lib: PersistedLibrary, playlistId: String, fromIdx: Int, toIdx: Int): PersistedLibrary {
        return lib.copy(
            playlists = lib.playlists.map { pl ->
                if (pl.id != playlistId) pl
                else {
                    if (fromIdx !in pl.trackIds.indices || toIdx !in pl.trackIds.indices || fromIdx == toIdx) {
                        pl
                    } else {
                        val mutable = pl.trackIds.toMutableList()
                        val moved = mutable.removeAt(fromIdx)
                        mutable.add(toIdx, moved)
                        pl.copy(trackIds = mutable)
                    }
                }
            }
        )
    }

    fun toggleFavorite(lib: PersistedLibrary, trackId: Long): PersistedLibrary {
        val next = if (trackId in lib.favoriteIds) {
            lib.favoriteIds.filterNot { it == trackId }
        } else {
            listOf(trackId) + lib.favoriteIds
        }
        return lib.copy(favoriteIds = next)
    }

    fun pushRecent(lib: PersistedLibrary, trackId: Long): PersistedLibrary {
        val next = (listOf(trackId) + lib.recentIds.filterNot { it == trackId }).take(80)
        return lib.copy(recentIds = next)
    }

    /** Parses .m3u / .m3u8 files (including desktop AIMP Windows paths) and matches phone tracks. */
    fun importM3u(uri: Uri, allTracks: List<Track>): Pair<String, List<Long>> {
        val rawText = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
        val displayName = uri.lastPathSegment
            ?.substringAfterLast('/')
            ?.substringBeforeLast('.')
            ?.ifBlank { null }
            ?: "Imported M3U"

        if (rawText.isBlank()) return displayName to emptyList()

        val byFileName = allTracks.associateBy { File(it.filePath).name.lowercase() }
        val byStem = allTracks.associateBy { File(it.filePath).nameWithoutExtension.lowercase() }
        val byMeta = allTracks.associateBy { "${it.artist.lowercase()} - ${it.title.lowercase()}" }

        val matchedIds = mutableListOf<Long>()
        val seen = HashSet<Long>()
        var pendingExtInf = ""

        for (rawLine in rawText.lineSequence()) {
            val line = rawLine.trim()
            if (line.isBlank()) continue
            if (line.startsWith("#EXTINF:", ignoreCase = true)) {
                pendingExtInf = line.substringAfter(',', "").trim().lowercase()
                continue
            }
            if (line.startsWith("#")) continue

            val fileName = line.replace('\\', '/').substringAfterLast('/').lowercase()
            val stem = fileName.substringBeforeLast('.')
            val match = byFileName[fileName]
                ?: byStem[stem]
                ?: (if (pendingExtInf.isNotBlank()) byMeta[pendingExtInf] else null)

            pendingExtInf = ""
            if (match != null && seen.add(match.id)) {
                matchedIds += match.id
            }
        }
        return displayName to matchedIds
    }

    /** Export a playlist as standard UTF-8 M3U8 text. */
    fun exportM3u8(playlistName: String, tracks: List<Track>): String = buildString {
        appendLine("#EXTM3U")
        appendLine("#PLAYLIST:$playlistName")
        for (t in tracks) {
            val dur = t.durationSec.toInt().coerceAtLeast(-1)
            appendLine("#EXTINF:$dur,${t.artist} - ${t.title}")
            appendLine(t.filePath.ifBlank { t.contentUri })
        }
    }

    private fun writeAtomic(target: File, content: String) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(content)
        if (!tmp.renameTo(target)) {
            target.writeText(content)
            tmp.delete()
        }
    }
}
