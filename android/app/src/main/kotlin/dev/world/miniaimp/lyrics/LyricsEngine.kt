package dev.world.miniaimp.lyrics

import android.content.Context
import android.net.Uri
import dev.world.miniaimp.model.LyricLine
import dev.world.miniaimp.model.LyricsResult
import dev.world.miniaimp.model.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.roundToInt

/** Port of mini-aimp Python lyrics pipeline: local .lrc sidecars, LRCLIB /get + scored /search, and disk cache. */
class LyricsEngine(private val context: Context) {
    private val cacheDir = File(context.filesDir, "lyrics_cache").apply { mkdirs() }
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    companion object {
        private const val LRCLIB_BASE = "https://lrclib.net/api"
        private const val USER_AGENT = "mini-aimp-android/1.0 (https://github.com/TheActualWorld)"
        private const val MISS_TTL_SECONDS = 24L * 3600L

        private val NOISE_BRACKET_RE = Regex(
            """[\(\[\{]\s*(?:official\s*(?:hd|4k|uhd|music|lyric|audio|video|visualizer)?(?:\s*video|\s*audio)?|lyric(?:s)?\s*video|audio\s*only|music\s*video|visualizer|hd|4k|hq|320|128|explicit|clean|remaster(?:ed)?(?:\s*\d{4})?|\d{4}\s*remaster(?:ed)?|live(?:\s+at\s+[^\)\]]+)?|slowed(?:\s*\+\s*reverb)?|super\s*slowed|sped\s*up|feat\.?[^\)\]]*|ft\.?[^\)\]]*|[^\)\]]*\.(?:ir|com|net|org)|sevilmusic|melodya|upmusics|musicdel)\s*[\)\]\}]""",
            RegexOption.IGNORE_CASE,
        )
        private val LEADING_TRACK_NUM_RE = Regex("""^\d{1,3}\s*[-._)]?\s+(?=\S)""")
        private val SITE_DASH_TAIL_RE = Regex("""\s*-\s*\[[^\]]+]\s*$""")
        private val FEAT_TAIL_RE = Regex("""\s+(?:feat\.?|ft\.?)\s+.*$""", RegexOption.IGNORE_CASE)
        private val VEVO_RE = Regex("""(?:vevo|official|topic)$""", RegexOption.IGNORE_CASE)
        private val ARTIST_TOPIC_RE = Regex("""\s*-\s*topic$""", RegexOption.IGNORE_CASE)
        private val LRC_TAG_RE = Regex("""\[(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?]""")
        private val MULTI_SPACE_RE = Regex("""\s+""")
        private val TOKEN_RE = Regex("""[a-z0-9]+""")
        private val NOISY_HINTS = setOf("vevo", "official", "hd", "video", "audio", "m4a", "mp3", "flac", "320", "128", "ir", "com")
    }

    suspend fun getLyrics(track: Track, forceRefresh: Boolean = false): LyricsResult = withContext(Dispatchers.IO) {
        if (!forceRefresh) {
            loadLocalSidecar(track)?.let { return@withContext it }
        }

        val cFile = cacheFile(track)
        if (!forceRefresh && cFile.isFile) {
            val cached = runCatching { json.decodeFromString<LyricsResult>(cFile.readText()) }.getOrNull()
            if (cached != null) {
                if (cached.found) return@withContext cached
                val age = (System.currentTimeMillis() / 1000L) - cached.cachedAtEpochSec
                if (age in 0 until MISS_TTL_SECONDS) return@withContext cached
            }
        }

        val fetched = fetchFromLrclib(track).copy(cachedAtEpochSec = System.currentTimeMillis() / 1000L)
        runCatching { cFile.writeText(json.encodeToString(fetched)) }
        fetched
    }

    suspend fun saveManualLyrics(track: Track, rawText: String, sourceLabel: String = "manual"): LyricsResult =
        withContext(Dispatchers.IO) {
            val result = parseRawLyrics(rawText, track.title, track.artist, sourceLabel)
                .copy(cachedAtEpochSec = System.currentTimeMillis() / 1000L)
            runCatching { cacheFile(track).writeText(json.encodeToString(result)) }
            result
        }

    suspend fun importLrcFile(track: Track, uri: Uri): LyricsResult? = withContext(Dispatchers.IO) {
        val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: return@withContext null
        if (text.isBlank()) return@withContext null
        saveManualLyrics(track, text, "local")
    }

    fun parseLrc(rawText: String): List<LyricLine> {
        val parsed = mutableListOf<LyricLine>()
        for (rawLine in rawText.lineSequence()) {
            val matches = LRC_TAG_RE.findAll(rawLine).toList()
            if (matches.isEmpty()) continue
            val lyric = LRC_TAG_RE.replace(rawLine, "").trim()
            for (m in matches) {
                val mins = m.groupValues[1].toIntOrNull() ?: continue
                val secs = m.groupValues[2].toIntOrNull() ?: continue
                val frac = m.groupValues[3]
                val ms = when (frac.length) {
                    0 -> 0
                    1 -> (frac.toIntOrNull() ?: 0) * 100
                    2 -> (frac.toIntOrNull() ?: 0) * 10
                    else -> frac.take(3).toIntOrNull() ?: 0
                }
                val tSec = mins * 60.0 + secs + ms / 1000.0
                parsed += LyricLine(tSec, lyric)
            }
        }
        parsed.sortBy { it.timeSec }

        val cleaned = mutableListOf<LyricLine>()
        for (item in parsed) {
            if (item.text.isEmpty()) {
                if (cleaned.isEmpty() || cleaned.last().text == "•••") continue
                cleaned += LyricLine(item.timeSec, "•••")
            } else {
                cleaned += item
            }
        }
        return cleaned
    }

    private fun parseRawLyrics(rawText: String, title: String, artist: String, source: String): LyricsResult {
        val synced = parseLrc(rawText)
        if (synced.isNotEmpty()) {
            return LyricsResult(
                found = true,
                synced = true,
                source = source,
                matchedTitle = title,
                matchedArtist = artist,
                lines = synced,
                plainLines = synced.mapNotNull { if (it.text == "•••") null else it.text },
            )
        }
        val plain = rawText.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (plain.isNotEmpty()) {
            return LyricsResult(
                found = true,
                synced = false,
                source = source,
                matchedTitle = title,
                matchedArtist = artist,
                lines = plain.map { LyricLine(-1.0, it) },
                plainLines = plain,
            )
        }
        return LyricsResult()
    }

    private fun loadLocalSidecar(track: Track): LyricsResult? {
        if (track.filePath.isBlank()) return null
        val audioFile = File(track.filePath)
        val lrcFile = File(audioFile.parentFile ?: return null, "${audioFile.nameWithoutExtension}.lrc")
        if (!lrcFile.isFile || !lrcFile.canRead()) return null
        val raw = runCatching { lrcFile.readText() }.getOrNull() ?: return null
        val parsed = parseRawLyrics(raw, audioFile.nameWithoutExtension, track.artist, "local")
        return if (parsed.found) parsed else null
    }

    private fun fetchFromLrclib(track: Track): LyricsResult {
        val (pairs, queries) = buildCandidates(track)

        for ((a, t) in pairs) {
            if (a.isBlank()) continue
            val params = buildString {
                append("artist_name=").append(enc(a))
                append("&track_name=").append(enc(t))
                if (track.album.isNotBlank()) {
                    append("&album_name=").append(enc(cleanText(track.album)))
                }
                if (track.durationSec > 0.0) {
                    append("&duration=").append(track.durationSec.roundToInt())
                }
            }
            val obj = httpGetJson("$LRCLIB_BASE/get?$params") as? JsonObject ?: continue
            val formatted = formatLrclibRecord(obj)
            if (formatted != null && formatted.synced) return formatted
        }

        val hintStr = "${cleanArtist(track.artist)} ${cleanText(track.title)}".lowercase()
        val hintTokens = TOKEN_RE.findAll(hintStr).map { it.value }.toSet() - NOISY_HINTS

        var bestItem: JsonObject? = null
        var bestScore = -999.0

        for (q in queries.take(3)) {
            val arr = httpGetJson("$LRCLIB_BASE/search?q=${enc(q)}") as? JsonArray ?: continue
            for (el in arr.take(15)) {
                val obj = el as? JsonObject ?: continue
                val sc = scoreCandidate(obj, track.durationSec, hintTokens)
                if (sc > bestScore) {
                    bestScore = sc
                    bestItem = obj
                }
            }
            val bestHasSynced = bestItem?.get("syncedLyrics")?.jsonPrimitive?.contentOrNull?.isNotBlank() == true
            if (bestItem != null && bestScore >= 140.0 && bestHasSynced) break
        }

        if (bestItem != null) {
            formatLrclibRecord(bestItem)?.let { return it }
        }

        // Stage 2 fallback: NetEase Cloud Music (synced LRC) -> lyrics.ovh (plain)
        fetchFromNetEase(queries, track.title, track.artist)?.let { return it }
        fetchFromLyricsOvh(pairs)?.let { return it }
        return LyricsResult()
    }

    private fun fetchFromNetEase(queries: List<String>, rawTitle: String, rawArtist: String): LyricsResult? {
        for (q in queries.take(2)) {
            val searchObj = httpGetJson("https://music.163.com/api/search/get?s=${enc(q)}&type=1&limit=5") as? JsonObject
                ?: continue
            val songs = searchObj["result"]?.jsonObject?.get("songs") as? JsonArray ?: continue
            val firstId = songs.firstOrNull()?.jsonObject?.get("id")?.jsonPrimitive?.longOrNull ?: continue
            val lyricObj = httpGetJson("https://music.163.com/api/song/lyric?id=$firstId&lv=-1&tv=-1") as? JsonObject
                ?: continue
            val lrc = lyricObj["lrc"]?.jsonObject?.get("lyric")?.jsonPrimitive?.contentOrNull.orEmpty()
            if (lrc.isBlank()) continue
            val parsed = parseRawLyrics(lrc, rawTitle, rawArtist, "netease")
            if (parsed.found) return parsed
        }
        return null
    }

    private fun fetchFromLyricsOvh(pairs: List<Pair<String, String>>): LyricsResult? {
        for ((a, t) in pairs.take(2)) {
            if (a.isBlank() || t.isBlank()) continue
            val obj = httpGetJson("https://api.lyrics.ovh/v1/${enc(a)}/${enc(t)}") as? JsonObject ?: continue
            val raw = obj["lyrics"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (raw.isBlank()) continue
            val parsed = parseRawLyrics(raw, t, a, "lyrics.ovh")
            if (parsed.found) return parsed
        }
        return null
    }

    fun formatAsLrc(res: LyricsResult): String = buildString {
        if (res.matchedTitle.isNotBlank()) appendLine("[ti:${res.matchedTitle}]")
        if (res.matchedArtist.isNotBlank()) appendLine("[ar:${res.matchedArtist}]")
        for (line in res.lines) {
            if (line.timeSec >= 0.0) {
                val totalMs = (line.timeSec * 1000.0).roundToInt().coerceAtLeast(0)
                val mm = totalMs / 60_000
                val ss = (totalMs % 60_000) / 1000
                val cs = (totalMs % 1000) / 10
                appendLine("[%02d:%02d.%02d]%s".format(mm, ss, cs, line.text))
            } else {
                appendLine(line.text)
            }
        }
    }

    private fun buildCandidates(track: Track): Pair<List<Pair<String, String>>, List<String>> {
        val pairs = mutableListOf<Pair<String, String>>()
        val queries = mutableListOf<String>()

        val rawTitle = track.title.trim()
        val rawArtist = track.artist.trim()

        if (" - " in rawTitle) {
            val (left, right) = rawTitle.split(" - ", limit = 2)
            val pArtist = cleanArtist(left)
            val pTitle = cleanText(right)
            if (pArtist.isNotBlank() && pTitle.isNotBlank()) {
                pairs += pArtist to pTitle
                queries += "$pArtist $pTitle"
            }
            val pArtist2 = cleanArtist(right)
            val pTitle2 = cleanText(left)
            if (pArtist2.isNotBlank() && pTitle2.isNotBlank()) {
                pairs += pArtist2 to pTitle2
            }
        }

        val cArtist = cleanArtist(rawArtist).let { if (it.equals("Local Audio", ignoreCase = true)) "" else it }
        val cTitle = cleanText(rawTitle)
        if (cTitle.isNotBlank()) {
            pairs += cArtist to cTitle
            queries += "$cArtist $cTitle".trim()
        }

        if (track.filePath.isNotBlank()) {
            val rawStem = File(track.filePath).nameWithoutExtension
            val stem = cleanText(rawStem)
            if (stem.isNotBlank()) {
                if (" - " in stem) {
                    val (l, r) = stem.split(" - ", limit = 2)
                    val a = cleanArtist(l)
                    val t = cleanText(r)
                    if (a.isNotBlank() && t.isNotBlank()) {
                        pairs += a to t
                        queries += "$a $t"
                    }
                } else if ("   " in rawStem) {
                    val parts = rawStem.split("   ").map { cleanText(it) }.filter { it.isNotBlank() }
                    if (parts.size >= 2) {
                        val t = parts[0]
                        val a = cleanArtist(parts[1])
                        pairs += a to t
                        queries += "$a $t"
                    }
                }
                queries += stem
            }
        }

        val uniqPairs = LinkedHashMap<String, Pair<String, String>>()
        for ((a, t) in pairs) {
            if (t.isBlank()) continue
            val key = "${a.lowercase()}|${t.lowercase()}"
            if (!uniqPairs.containsKey(key)) uniqPairs[key] = a to t
        }
        val uniqQueries = LinkedHashMap<String, String>()
        for (q in queries) {
            if (q.isBlank()) continue
            val key = q.lowercase()
            if (!uniqQueries.containsKey(key)) uniqQueries[key] = q
        }
        return uniqPairs.values.toList() to uniqQueries.values.toList()
    }

    private fun scoreCandidate(item: JsonObject, targetDur: Double, hintTokens: Set<String>): Double {
        val synced = item["syncedLyrics"]?.jsonPrimitive?.contentOrNull?.isNotBlank() == true
        val plain = item["plainLyrics"]?.jsonPrimitive?.contentOrNull?.isNotBlank() == true
        if (!synced && !plain) return -999.0

        var score = if (synced) 100.0 else 20.0
        if (item["instrumental"]?.jsonPrimitive?.booleanOrNull == true) {
            score -= 80.0
        }
        val dur = item["duration"]?.jsonPrimitive?.doubleOrNull ?: 0.0
        if (targetDur > 0.0 && dur > 0.0) {
            val diff = abs(dur - targetDur)
            score += when {
                diff <= 3.0 -> 60.0
                diff <= 8.0 -> 35.0
                diff <= 20.0 -> 10.0
                else -> -minOf(50.0, diff * 0.5)
            }
        }
        val trackName = item["trackName"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val artistName = item["artistName"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val candTokens = TOKEN_RE.findAll("$trackName $artistName".lowercase()).map { it.value }.toSet()
        if (hintTokens.isNotEmpty() && candTokens.isNotEmpty()) {
            score += (hintTokens intersect candTokens).size * 12.0
        }
        return score
    }

    private fun formatLrclibRecord(item: JsonObject): LyricsResult? {
        val syncedRaw = item["syncedLyrics"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val plainRaw = item["plainLyrics"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val matchedTitle = item["trackName"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val matchedArtist = item["artistName"]?.jsonPrimitive?.contentOrNull.orEmpty()

        if (syncedRaw.isNotBlank()) {
            val lines = parseLrc(syncedRaw)
            if (lines.isNotEmpty()) {
                return LyricsResult(
                    found = true,
                    synced = true,
                    source = "lrclib",
                    matchedTitle = matchedTitle,
                    matchedArtist = matchedArtist,
                    lines = lines,
                    plainLines = lines.mapNotNull { if (it.text == "•••") null else it.text },
                )
            }
        }
        if (plainRaw.isNotBlank()) {
            val plain = plainRaw.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
            if (plain.isNotEmpty()) {
                return LyricsResult(
                    found = true,
                    synced = false,
                    source = "lrclib",
                    matchedTitle = matchedTitle,
                    matchedArtist = matchedArtist,
                    lines = plain.map { LyricLine(-1.0, it) },
                    plainLines = plain,
                )
            }
        }
        return null
    }

    private fun cleanText(value: String): String {
        if (value.isBlank()) return ""
        var s = SITE_DASH_TAIL_RE.replace(value, "")
        s = NOISE_BRACKET_RE.replace(s, "")
        s = FEAT_TAIL_RE.replace(s, "")
        s = LEADING_TRACK_NUM_RE.replace(s.trim(), "")
        s = MULTI_SPACE_RE.replace(s, " ").trim { it == ' ' || it == '-' || it == '_' || it == '\t' || it == '\r' || it == '\n' }
        return s
    }

    private fun cleanArtist(value: String): String {
        if (value.isBlank()) return ""
        var s = ARTIST_TOPIC_RE.replace(value.trim(), "")
        s = cleanText(s)
        if (s.lowercase().endsWith("vevo") && s.length > 4) {
            s = VEVO_RE.replace(s, "").trim()
        }
        return s
    }

    private fun httpGetJson(url: String) = runCatching {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 5000
            readTimeout = 6500
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Accept", "application/json")
        }
        try {
            if (conn.responseCode != 200) return@runCatching null
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            json.parseToJsonElement(body)
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun cacheFile(track: Track): File {
        val raw = "${track.artist.trim().lowercase()}|${track.title.trim().lowercase()}|${track.durationSec.roundToInt()}|${track.filePath.trim().lowercase()}"
        val hex = MessageDigest.getInstance("SHA-256")
            .digest(raw.toByteArray())
            .joinToString("") { "%02x".format(it) }
            .take(24)
        return File(cacheDir, "$hex.json")
    }
}
