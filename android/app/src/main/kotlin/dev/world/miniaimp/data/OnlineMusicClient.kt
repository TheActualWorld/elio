package dev.world.miniaimp.data

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import dev.world.miniaimp.model.OnlineTrack
import dev.world.miniaimp.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/**
 * Direct online music search, stream resolver, and offline downloader.
 * Uses direct HTTPS requests only (no external proxy servers).
 */
object OnlineMusicClient {
    private const val YTM_SEARCH_URL = "https://music.youtube.com/youtubei/v1/search?prettyPrint=false"
    private const val YT_PLAYER_URL = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false"
    private const val YTM_SONGS_PARAMS = "EgWKAQIIAWoMEAMQBBAJEAoQBRAV"
    private const val YTM_VIDEOS_PARAMS = "EgWKAQIQAWoMEAMQBBAJEAoQBRAV"

    private const val STREAM_TTL_MS = 20 * 60 * 1000L
    private val streamCache = ConcurrentHashMap<String, Pair<Long, String>>()

    private fun httpPostJson(urlStr: String, body: JSONObject, userAgent: String, timeoutMs: Int = 12_000): JSONObject {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("User-Agent", userAgent)
        }
        return try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) error("HTTP $code")
            JSONObject(raw)
        } finally {
            conn.disconnect()
        }
    }

    private fun httpGetJson(urlStr: String, timeoutMs: Int = 10_000): JSONObject {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            setRequestProperty("User-Agent", "ElioMusicPlayer/1.0")
        }
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) error("HTTP $code")
            JSONObject(raw)
        } finally {
            conn.disconnect()
        }
    }

    private fun parseDurationStr(txt: String): Double {
        val parts = txt.trim().split(":").map { it.trim() }
        if (parts.isEmpty() || parts.any { it.isEmpty() || !it.all(Char::isDigit) }) return 0.0
        var sec = 0L
        for (p in parts) {
            sec = sec * 60L + (p.toLongOrNull() ?: 0L)
        }
        return sec.toDouble()
    }

    private fun runsText(obj: JSONObject?): String {
        val runs = obj?.optJSONArray("runs") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until runs.length()) {
            sb.append(runs.optJSONObject(i)?.optString("text", "").orEmpty())
        }
        return sb.toString()
    }

    private fun searchYtm(query: String, params: String?, limit: Int, sourceTag: String): List<OnlineTrack> {
        val ctx = JSONObject().put(
            "client",
            JSONObject()
                .put("clientName", "WEB_REMIX")
                .put("clientVersion", "1.20250101.01.00")
                .put("hl", "en")
                .put("gl", "US")
        )
        val body = JSONObject().put("context", ctx).put("query", query)
        if (params != null) body.put("params", params)

        val data = httpPostJson(
            YTM_SEARCH_URL,
            body,
            "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/124.0.0.0 Mobile Safari/537.36",
        )

        val tabs = data.optJSONObject("contents")
            ?.optJSONObject("tabbedSearchResultsRenderer")
            ?.optJSONArray("tabs") ?: return emptyList()
        if (tabs.length() == 0) return emptyList()

        val sections = tabs.optJSONObject(0)
            ?.optJSONObject("tabRenderer")
            ?.optJSONObject("content")
            ?.optJSONObject("sectionListRenderer")
            ?.optJSONArray("contents") ?: return emptyList()

        val out = ArrayList<OnlineTrack>()
        val seenIds = HashSet<String>()

        for (sIdx in 0 until sections.length()) {
            val shelf = sections.optJSONObject(sIdx)?.optJSONObject("musicShelfRenderer") ?: continue
            val items = shelf.optJSONArray("contents") ?: continue
            for (iIdx in 0 until items.length()) {
                val rend = items.optJSONObject(iIdx)?.optJSONObject("musicResponsiveListItemRenderer") ?: continue
                var vid = rend.optJSONObject("playlistItemData")?.optString("videoId", "").orEmpty()
                if (vid.isEmpty()) {
                    vid = rend.optJSONObject("overlay")
                        ?.optJSONObject("musicItemThumbnailOverlayRenderer")
                        ?.optJSONObject("content")
                        ?.optJSONObject("musicPlayButtonRenderer")
                        ?.optJSONObject("playNavigationEndpoint")
                        ?.optJSONObject("watchEndpoint")
                        ?.optString("videoId", "").orEmpty()
                }
                if (vid.isEmpty() || !seenIds.add(vid)) continue

                val cols = rend.optJSONArray("flexColumns") ?: JSONArray()
                val colTexts = ArrayList<String>(cols.length())
                for (c in 0 until cols.length()) {
                    val txtObj = cols.optJSONObject(c)
                        ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                        ?.optJSONObject("text")
                    colTexts += runsText(txtObj)
                }
                val title = colTexts.firstOrNull()?.trim().orEmpty()
                if (title.isEmpty()) continue

                var artist = ""
                var album = ""
                var dur = 0.0
                val metaLine = colTexts.getOrNull(1).orEmpty()
                if (metaLine.isNotEmpty()) {
                    var parts = metaLine.split("•").map { it.trim() }.filter { it.isNotEmpty() }
                    if (parts.isNotEmpty() && parts[0].lowercase() in setOf("song", "video", "single", "ep", "album")) {
                        parts = parts.drop(1)
                    }
                    for (part in parts) {
                        if (Regex("^\\d{1,2}:\\d{2}(?::\\d{2})?$").matches(part)) {
                            dur = parseDurationStr(part)
                        } else if (artist.isEmpty()) {
                            artist = part
                        } else if (album.isEmpty() && !Regex("\\b(views?|plays?)\\b", RegexOption.IGNORE_CASE).containsMatchIn(part)) {
                            album = part
                        }
                    }
                }

                val thumbs = rend.optJSONObject("thumbnail")
                    ?.optJSONObject("musicThumbnailRenderer")
                    ?.optJSONObject("thumbnail")
                    ?.optJSONArray("thumbnails")
                var artUrl = if (thumbs != null && thumbs.length() > 0) {
                    thumbs.optJSONObject(thumbs.length() - 1)?.optString("url", "").orEmpty()
                } else ""
                if (artUrl.contains("=w")) {
                    artUrl = artUrl.replace(Regex("=w\\d+-h\\d+[^&]*"), "=w544-h544-l90-rj")
                }

                out += OnlineTrack(
                    uri = "online://yt/$vid",
                    title = title,
                    artist = artist.ifBlank { "Unknown Artist" },
                    album = album,
                    durationSec = dur,
                    source = sourceTag,
                    sourceUrl = "https://www.youtube.com/watch?v=$vid",
                    artworkUrl = artUrl,
                )
                if (out.size >= limit) return out
            }
        }
        return out
    }

    private fun searchDeezer(query: String, limit: Int = 22, chart: Boolean = false): List<OnlineTrack> {
        val url = if (chart) {
            "https://api.deezer.com/chart/0/tracks?limit=$limit"
        } else {
            val enc = URLEncoder.encode(query, "UTF-8")
            "https://api.deezer.com/search?q=$enc&limit=$limit"
        }
        val data = httpGetJson(url)
        val arr = data.optJSONArray("data") ?: return emptyList()
        val out = ArrayList<OnlineTrack>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val id = item.optLong("id", 0L)
            val title = item.optString("title", "").trim()
            if (id == 0L || title.isEmpty()) continue
            val artist = item.optJSONObject("artist")?.optString("name", "Unknown Artist").orEmpty()
            val albumObj = item.optJSONObject("album")
            val album = albumObj?.optString("title", "").orEmpty()
            val art = albumObj?.optString("cover_big", "")?.ifBlank {
                albumObj.optString("cover_medium", "")
            }.orEmpty()
            val dur = item.optDouble("duration", 0.0)
            out += OnlineTrack(
                uri = "online://dz/$id",
                title = title,
                artist = artist.ifBlank { "Unknown Artist" },
                album = album,
                durationSec = dur,
                source = "DEEZER",
                sourceUrl = "search://$artist - $title",
                artworkUrl = art,
            )
        }
        return out
    }

    suspend fun searchMusic(query: String, mode: String = "all", limit: Int = 22): List<OnlineTrack> =
        withContext(Dispatchers.IO) {
            val q = query.trim()
            if (q.isEmpty()) return@withContext emptyList()
            when (mode.lowercase()) {
                "ytm" -> runCatching { searchYtm(q, YTM_SONGS_PARAMS, limit, "YTM") }.getOrDefault(emptyList())
                "yt" -> runCatching { searchYtm(q, YTM_VIDEOS_PARAMS, limit, "YT") }.getOrDefault(emptyList())
                "deezer" -> runCatching { searchDeezer(q, limit, chart = false) }.getOrDefault(emptyList())
                else -> coroutineScope {
                    val songsDeferred = async { runCatching { searchYtm(q, YTM_SONGS_PARAMS, limit, "YTM") }.getOrDefault(emptyList()) }
                    val videosDeferred = async { runCatching { searchYtm(q, YTM_VIDEOS_PARAMS, 10, "YT") }.getOrDefault(emptyList()) }
                    val songs = songsDeferred.await()
                    val videos = videosDeferred.await()
                    val merged = ArrayList<OnlineTrack>()
                    val seenUris = HashSet<String>()
                    for (t in songs + videos) {
                        if (seenUris.add(t.uri)) merged += t
                    }
                    if (merged.isEmpty()) {
                        runCatching { searchDeezer(q, limit, chart = false) }.getOrDefault(emptyList())
                    } else {
                        merged.take(limit)
                    }
                }
            }
        }

    suspend fun browseGenre(tag: String, mode: String = "all", limit: Int = 22): List<OnlineTrack> =
        withContext(Dispatchers.IO) {
            if (tag.equals("Trending", ignoreCase = true) || tag.equals("Charts", ignoreCase = true)) {
                val chart = runCatching { searchDeezer("", limit, chart = true) }.getOrDefault(emptyList())
                if (chart.isNotEmpty()) return@withContext chart
                return@withContext searchMusic("top hits music", mode, limit)
            }
            searchMusic("$tag music", mode, limit)
        }

    private fun extractVideoId(track: Track): String? {
        val uri = track.contentUri
        if (uri.startsWith("online://yt/")) return uri.removePrefix("online://yt/").trim()
        val url = track.sourceUrl.ifBlank { track.filePath }
        val m = Regex("[?&]v=([A-Za-z0-9_-]{6,})").find(url)
        if (m != null) return m.groupValues[1]
        return null
    }

    private fun resolveVideoIdAudioUrl(videoId: String): String? {
        val clients = listOf(
            Triple(
                "ANDROID_VR",
                "1.60.19",
                "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
            ),
            Triple(
                "IOS",
                "20.10.4",
                "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
            ),
        )
        for ((name, ver, ua) in clients) {
            val res = runCatching {
                val payload = JSONObject()
                    .put("context", JSONObject().put("client", JSONObject().put("clientName", name).put("clientVersion", ver)))
                    .put("videoId", videoId)
                val data = httpPostJson(YT_PLAYER_URL, payload, ua, timeoutMs = 12_000)
                val fmts = data.optJSONObject("streamingData")?.optJSONArray("adaptiveFormats") ?: return@runCatching null
                var bestMp4Url: String? = null
                var bestMp4Bitrate = -1
                var bestAnyUrl: String? = null
                var bestAnyBitrate = -1
                for (i in 0 until fmts.length()) {
                    val f = fmts.optJSONObject(i) ?: continue
                    val mime = f.optString("mimeType", "")
                    val u = f.optString("url", "")
                    if (!mime.startsWith("audio/") || u.isEmpty()) continue
                    val br = f.optInt("bitrate", 0)
                    if (mime.contains("audio/mp4", ignoreCase = true) && br > bestMp4Bitrate) {
                        bestMp4Bitrate = br
                        bestMp4Url = u
                    }
                    if (br > bestAnyBitrate) {
                        bestAnyBitrate = br
                        bestAnyUrl = u
                    }
                }
                bestMp4Url ?: bestAnyUrl
            }.getOrNull()
            if (!res.isNullOrBlank()) return res
        }
        return null
    }

    suspend fun resolveStreamUrl(track: Track, force: Boolean = false): String? = withContext(Dispatchers.IO) {
        resolveOnlineUriBlocking(track.contentUri, track.title, track.artist, track.sourceUrl, force)
    }

    /** Blocking stream resolver for ExoPlayer ResolvingDataSource on background loader threads. */
    fun resolveOnlineUriBlocking(
        uriString: String,
        title: String = "",
        artist: String = "",
        sourceUrl: String = "",
        force: Boolean = false,
    ): String? {
        val now = System.currentTimeMillis()
        if (!force) {
            val cached = streamCache[uriString]
            if (cached != null && (now - cached.first) < STREAM_TTL_MS) {
                return cached.second
            }
        }
        var vid: String? = when {
            uriString.startsWith("online://yt/") -> uriString.removePrefix("online://yt/").trim()
            else -> Regex("[?&]v=([A-Za-z0-9_-]{6,})").find(sourceUrl)?.groupValues?.getOrNull(1)
        }
        if (vid.isNullOrBlank() && uriString.startsWith("online://dz/")) {
            val q = "$artist - $title".trim(' ', '-')
            if (q.isNotBlank()) {
                val hits = runCatching { searchYtm(q, YTM_SONGS_PARAMS, 1, "YTM") }.getOrDefault(emptyList())
                vid = hits.firstOrNull()?.uri?.removePrefix("online://yt/")
            }
        }
        if (vid.isNullOrBlank()) return null
        val url = resolveVideoIdAudioUrl(vid) ?: return null
        streamCache[uriString] = now to url
        return url
    }

    suspend fun downloadTrack(context: Context, track: Track): String? = withContext(Dispatchers.IO) {
        val streamUrl = resolveStreamUrl(track) ?: return@withContext null
        val safeName = "${track.artist} - ${track.title}"
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .trim()
            .take(96)
            .ifBlank { "elio_track_${System.currentTimeMillis()}" }
        val fileName = "$safeName.m4a"

        val conn = (URL(streamUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("User-Agent", "Mozilla/5.0")
        }
        try {
            if (conn.responseCode !in 200..299) return@withContext null
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
                    put(MediaStore.Audio.Media.TITLE, track.title)
                    put(MediaStore.Audio.Media.ARTIST, track.artist)
                    put(MediaStore.Audio.Media.ALBUM, track.album.ifBlank { "Elio" })
                    put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/Elio")
                    put(MediaStore.Audio.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val itemUri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values) ?: return@withContext null
                resolver.openOutputStream(itemUri)?.use { out ->
                    conn.inputStream.use { inp -> inp.copyTo(out) }
                } ?: return@withContext null
                values.clear()
                values.put(MediaStore.Audio.Media.IS_PENDING, 0)
                resolver.update(itemUri, values, null, null)
                return@withContext fileName
            } else {
                @Suppress("DEPRECATION")
                val musicDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)
                val elioDir = File(musicDir, "Elio").apply { mkdirs() }
                val dest = File(elioDir, fileName)
                FileOutputStream(dest).use { out ->
                    conn.inputStream.use { inp -> inp.copyTo(out) }
                }
                MediaScannerConnection.scanFile(context, arrayOf(dest.absolutePath), arrayOf("audio/mp4"), null)
                return@withContext dest.absolutePath
            }
        } finally {
            conn.disconnect()
        }
    }
}
