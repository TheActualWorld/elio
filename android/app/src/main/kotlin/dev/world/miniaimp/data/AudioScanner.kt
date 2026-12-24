package dev.world.miniaimp.data

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import dev.world.miniaimp.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Scans local audio tracks via MediaStore and decodes embedded artwork on demand. */
object AudioScanner {
    private val artCache = LruCache<Long, Bitmap>(12)

    suspend fun scanTracks(context: Context, minDurationSec: Int): List<Track> = withContext(Dispatchers.IO) {
        val tracks = mutableListOf<Track>()
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI

        val projection = mutableListOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.DATE_ADDED,
            MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.DATA,
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            projection += MediaStore.Audio.Media.RELATIVE_PATH
        }

        val minMs = (minDurationSec * 1000L).coerceAtLeast(1000L)
        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 OR ${MediaStore.Audio.Media.DURATION} >= ?"
        val selectionArgs = arrayOf(minMs.toString())
        val sortOrder = "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC"

        context.contentResolver.query(
            collection,
            projection.toTypedArray(),
            selection,
            selectionArgs,
            sortOrder,
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
            val durCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
            val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
            val nameCol = cursor.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME)
            val dataCol = cursor.getColumnIndex(MediaStore.Audio.Media.DATA)
            val relCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                cursor.getColumnIndex(MediaStore.Audio.Media.RELATIVE_PATH)
            } else -1

            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                val durationMs = cursor.getLong(durCol)
                if (durationMs < minMs) continue

                val filePath = if (dataCol >= 0) cursor.getString(dataCol).orEmpty() else ""
                val displayName = if (nameCol >= 0) cursor.getString(nameCol).orEmpty() else ""
                val relPath = if (relCol >= 0) cursor.getString(relCol).orEmpty() else ""

                val rawTitle = cursor.getString(titleCol).orEmpty().trim()
                val rawArtist = cursor.getString(artistCol).orEmpty().trim()
                val rawAlbum = cursor.getString(albumCol).orEmpty().trim()

                val stem = displayName.substringBeforeLast('.', File(filePath).nameWithoutExtension)
                val (resolvedArtist, resolvedTitle) = resolveTrackMeta(rawArtist, rawTitle, stem)
                val folderName = resolveFolderName(relPath, filePath)
                val contentUri = ContentUris.withAppendedId(collection, id).toString()

                tracks += Track(
                    id = id,
                    contentUri = contentUri,
                    title = resolvedTitle.ifBlank { stem.ifBlank { "Track $id" } },
                    artist = resolvedArtist.ifBlank { "Local Audio" },
                    album = cleanUnknown(rawAlbum),
                    durationSec = durationMs / 1000.0,
                    filePath = filePath,
                    folderName = folderName,
                    dateAdded = cursor.getLong(dateCol),
                    sizeBytes = cursor.getLong(sizeCol),
                )
            }
        }
        tracks
    }

    suspend fun loadAlbumArt(context: Context, track: Track): Bitmap? = withContext(Dispatchers.IO) {
        artCache.get(track.id)?.let { return@withContext it }

        val bitmap = runCatching {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, Uri.parse(track.contentUri))
                val embedded = retriever.embeddedPicture
                if (embedded != null) {
                    decodeSampledArt(embedded, maxSizePx = 256)
                } else {
                    null
                }
            } finally {
                retriever.release()
            }
        }.getOrNull()

        if (bitmap != null) {
            artCache.put(track.id, bitmap)
        }
        bitmap
    }

    private fun cleanUnknown(value: String): String {
        val trimmed = value.trim()
        return if (trimmed.equals("<unknown>", ignoreCase = true)) "" else trimmed
    }

    private fun resolveTrackMeta(rawArtist: String, rawTitle: String, stem: String): Pair<String, String> {
        val artist = cleanUnknown(rawArtist)
        val title = cleanUnknown(rawTitle)

        if (artist.isNotBlank() && title.isNotBlank()) {
            return artist to title
        }
        val source = title.ifBlank { stem }
        if (" - " in source) {
            val parts = source.split(" - ", limit = 2)
            val parsedArtist = parts[0].trim()
            val parsedTitle = parts[1].trim()
            return (artist.ifBlank { parsedArtist }) to (parsedTitle.ifBlank { source })
        }
        return artist to source
    }

    private fun decodeSampledArt(bytes: ByteArray, maxSizePx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
        while (maxDim / sample > maxSizePx * 2) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    private fun resolveFolderName(relPath: String, filePath: String): String {
        val cleaned = relPath.trim('/').split('/').firstOrNull { it.isNotBlank() }
        if (!cleaned.isNullOrBlank()) return cleaned
        if (filePath.isNotBlank()) {
            return File(filePath).parentFile?.name?.takeIf { it.isNotBlank() } ?: "Storage"
        }
        return "Storage"
    }
}
