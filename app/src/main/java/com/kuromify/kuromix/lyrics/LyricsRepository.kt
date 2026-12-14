package com.kuromify.kuromix.lyrics

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import com.kuromify.kuromix.core.Settings
import com.kuromify.kuromix.media.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.async
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import kotlin.math.abs

data class LyricsResult(val lyrics: Lyrics, val source: String)

/**
 * Finds lyrics for a track. Order: cache, then your lyrics folder (.ttml/.yrc/.qrc/.lrc/.txt), then
 * LRCLIB online. Results, including "not found", are cached on the device.
 */
object LyricsRepository {
    private const val TAG = "RomiLyrics"
    private const val MISS_TTL_MS = 24L * 3600 * 1000
    /** Bump when the online lookup gets better, so earlier "not found" results are retried. */
    private const val LOOKUP_VERSION = 5
    private val extensions = listOf("ttml", "yml", "yaml", "yrc", "qrc", "lrc", "txt")

    suspend fun find(context: Context, track: Track, skipCache: Boolean = false): LyricsResult? =
        withContext(Dispatchers.IO) {
            val cacheFile = cacheFile(context, track)
            if (!skipCache) readCache(cacheFile)?.let { (src, raw) ->
                if (raw == null) return@withContext null
                LyricsParser.parse(raw)?.let { return@withContext LyricsResult(it, "$src (cached)") }
            }
            val local = runCatching { fromFolder(context, track) }.getOrNull()
            if (local != null) {
                return@withContext LyricsParser.parse(local.second)?.let { LyricsResult(it, "Folder: ${local.first}") }
            }
            if (!Settings.onlineLyrics.value || track.title.isBlank()) return@withContext null
            // All ticked providers are asked at once. Word sync beats line sync beats plain text;
            // within a kind, the order of LyricProvider decides.
            val chosen = LyricProvider.ordered(Settings.lyricProviderOrder.value)
                .filter { it.name in Settings.lyricProviders.value }
            val bestSyncFirst = Settings.bestSyncFirst.value
            if (chosen.isEmpty()) return@withContext null
            data class Hit(val provider: LyricProvider, val text: String, val lyrics: Lyrics)
            var allAnswered = true
            val best = coroutineScope {
                val jobs = chosen.map { p ->
                    p to async(Dispatchers.IO) {
                        runCatching { fetch(p, track) }.onFailure { Log.w(TAG, "${p.label}: ${it.message}") }
                    }
                }
                var line: Hit? = null
                var plain: Hit? = null
                for ((p, job) in jobs) {
                    val r = job.await()
                    if (r.isFailure) allAnswered = false
                    val text = r.getOrNull() ?: continue
                    val parsed = runCatching { LyricsParser.parse(text) }.getOrNull() ?: continue
                    if (parsed.lines.isEmpty()) continue
                    val hit = Hit(p, text, parsed)
                    // word sync always wins outright; with "best sync first" off, so does line sync
                    if (parsed.wordSynced || (!bestSyncFirst && parsed.synced)) {
                        jobs.forEach { it.second.cancel() }
                        return@coroutineScope hit
                    }
                    if (parsed.synced) { if (line == null) line = hit } else if (plain == null) plain = hit
                }
                line ?: plain
            }
            if (best != null) {
                writeCache(cacheFile, best.provider.label, best.text)
                return@withContext LyricsResult(best.lyrics, best.provider.label)
            }
            // only remember a real "not found", not a network error
            if (allAnswered) writeCache(cacheFile, "online", null)
            null
        }

    private fun fetch(p: LyricProvider, t: Track): String? = when (p) {
        LyricProvider.LRCLIB -> fromLrclib(t)
        LyricProvider.BETTER_LYRICS -> fromBetterLyrics(t)
        LyricProvider.LRC_RED -> fromLrcRed(t)
        LyricProvider.LYRICS_PLUS -> fromLyricsPlus(t)
        LyricProvider.QQ_MUSIC -> fromQq(t)
        LyricProvider.NETEASE -> fromNetease(t)
        LyricProvider.KUGOU -> fromKugou(t)
    }

    fun clearCache(context: Context) {
        File(context.cacheDir, "lyrics").deleteRecursively()
    }

    // ------------------------------------------------------------ cache

    private fun cacheFile(context: Context, t: Track): File {
        val md = MessageDigest.getInstance("SHA-1").digest(t.id.toByteArray())
        val name = md.joinToString("") { "%02x".format(it) }
        return File(File(context.cacheDir, "lyrics").apply { mkdirs() }, "$name.json")
    }

    private fun readCache(f: File): Pair<String, String?>? {
        if (!f.exists()) return null
        return try {
            val o = JSONObject(f.readText())
            if (o.optBoolean("miss")) {
                // misses from an older lookup (before title cleaning) are retried
                if (o.optInt("v") < LOOKUP_VERSION || System.currentTimeMillis() - o.optLong("at") > MISS_TTL_MS) null
                else o.optString("source") to null
            } else o.getString("source") to o.getString("text")
        } catch (_: Exception) {
            null
        }
    }

    private fun writeCache(f: File, source: String, text: String?) {
        val o = JSONObject().put("source", source).put("at", System.currentTimeMillis())
        if (text == null) o.put("miss", true).put("v", LOOKUP_VERSION) else o.put("text", text)
        runCatching { f.writeText(o.toString()) }
    }

    // ------------------------------------------------------------ local folder (SAF tree)

    private fun norm(s: String) = s.lowercase().replace(Regex("""[^\p{L}\p{N}]+"""), "")

    private fun fromFolder(context: Context, t: Track): Pair<String, String>? {
        val treeStr = Settings.lyricsFolder.value.ifEmpty { return null }
        val tree = Uri.parse(treeStr)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val files = mutableMapOf<String, String>() // lowercase display name -> doc id
        context.contentResolver.query(
            children,
            arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_DOCUMENT_ID),
            null, null, null,
        )?.use { c ->
            while (c.moveToNext()) files[c.getString(0).lowercase()] = c.getString(1)
        }
        val title = norm(t.title)
        val artist = norm(t.artist.split(Regex("[,&/;、]| feat\\.? | ft\\.? ")).first())
        val bases = listOf("$artist - $title", "$title - $artist", norm(t.artist) + " - " + title, title).distinct()
        for (base in bases) for (ext in extensions) {
            val name = "$base.$ext"
            val id = files.entries.firstOrNull { norm(it.key) == name }?.value ?: continue
            val uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
            val text = context.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() } ?: continue
            return name to text
        }
        return null
    }

    // ------------------------------------------------------------ LRCLIB

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun httpGet(url: String): String? {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 10000
        c.setRequestProperty("User-Agent", "KuroMix/1.0 (Android lyrics viewer)")
        return try {
            if (c.responseCode == 200) c.inputStream.use { it.readBytes().decodeToString() } else null
        } finally {
            c.disconnect()
        }
    }

    private val videoWords =
        """(?i)\b(official|music\s*video|m/?v|lyrics?|lyric\s*video|audio|video|visuali[sz]er|performance|color\s*coded|teaser|4k|hd|hq)\b"""
            .toRegex()

    /**
     * Cleans titles that come from video players (BitChord and other YouTube front-ends), e.g.
     * "NEWLY HUMAN FEELING (Music Video) | Moe Shop feat. Jamie Paige" -> "NEWLY HUMAN FEELING".
     */
    internal fun simplifyTitle(t: String, artist: String = ""): String {
        var s = t.split(" | ", "｜", " || ").first()
        // "(Official Music Video)", "[MV]", "【Lyric Video】" ...
        s = Regex("""\s*[(\[【「]([^)\]】」]*)[)\]】」]""").replace(s) { m ->
            if (videoWords.containsMatchIn(m.groupValues[1]) ||
                m.groupValues[1].trim().lowercase().matches(Regex("""(feat|ft|with)\.?\s.*"""))
            ) "" else m.value
        }
        s = s.replace(Regex("""\s+(feat|ft)\.?\s.*$""", RegexOption.IGNORE_CASE), "")
        s = s.replace(Regex("""\s+-\s+.*(remaster|version|edit|live|mix).*$""", RegexOption.IGNORE_CASE), "")
        // "Artist - Title"
        if (artist.isNotBlank()) {
            val prefix = Regex("""^\s*${Regex.escape(artist)}\s*[-–—:]\s*""", RegexOption.IGNORE_CASE)
            s = s.replace(prefix, "")
        }
        return s.trim().ifEmpty { t.trim() }
    }

    private fun pick(o: JSONObject): String? {
        if (o.optBoolean("instrumental")) return null
        // "lyricsfile" (YAML) carries word timing; syncedLyrics only line timing
        return o.optString("lyricsfile").takeIf { it.isNotBlank() && it != "null" && it.contains("lines:") }
            ?: o.optString("syncedLyrics").takeIf { it.isNotBlank() && it != "null" }
            ?: o.optString("plainLyrics").takeIf { it.isNotBlank() && it != "null" }
    }

    private fun fromLrclib(t: Track): String? {
        if (t.title.isBlank()) return null
        val base = "https://lrclib.net/api"
        val durSec = t.durationMs / 1000
        val exact = buildString {
            append("$base/get?track_name=${enc(t.title)}&artist_name=${enc(t.artist)}")
            if (t.album.isNotBlank()) append("&album_name=${enc(t.album)}")
            if (durSec > 0) append("&duration=$durSec")
        }
        httpGet(exact)?.let { pick(JSONObject(it)) }?.let { return it }

        val clean = simplifyTitle(t.title, t.artist)
        val q = "$base/search?track_name=${enc(clean)}" +
            if (t.artist.isNotBlank()) "&artist_name=${enc(t.artist)}" else ""
        val arr = httpGet(q)?.let { JSONArray(it) } ?: return null
        val all = (0 until arr.length()).map { arr.getJSONObject(it) }
        fun has(o: JSONObject, k: String) = o.optString(k).let { it.isNotBlank() && it != "null" }
        fun off(o: JSONObject) = abs(o.optDouble("duration", 0.0) - durSec)
        // Same length first; music videos often run longer than the song, so then allow up to 30 s.
        val candidates = if (durSec <= 0) all
        else all.filter { off(it) <= 4 }.ifEmpty { all.filter { off(it) <= 30 }.sortedBy(::off) }
        return (candidates.firstOrNull { has(it, "lyricsfile") }
            ?: candidates.firstOrNull { has(it, "syncedLyrics") }
            ?: candidates.firstOrNull())?.let { pick(it) }
    }

    // ------------------------------------------------------------ NetEase Cloud Music

    private fun neteaseGet(url: String): String? {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 10000
        c.setRequestProperty("User-Agent", "Mozilla/5.0")
        c.setRequestProperty("Referer", "https://music.163.com")
        return try {
            if (c.responseCode == 200) c.inputStream.use { it.readBytes().decodeToString() } else null
        } finally {
            c.disconnect()
        }
    }

    private fun normName(s: String) = s.lowercase().replace(Regex("""[\s\p{Punct}（）【】「」・]"""), "")

    /**
     * Second provider, used when LRCLIB has nothing synced. Large catalogue (also K-pop / J-pop),
     * often with word timing (YRC). Only a result whose title, artist and length match is used, so
     * covers by other artists are skipped.
     */
    private fun fromNetease(t: Track): String? {
        val title = simplifyTitle(t.title, t.artist)
        val artist = t.artist.split(Regex("""[,&/;、]| feat\.? | ft\.? | x """)).first().trim()
        val q = enc(listOf(title, artist).filter { it.isNotBlank() }.joinToString(" "))
        val res = neteaseGet("https://music.163.com/api/cloudsearch/pc?s=$q&type=1&limit=10") ?: return null
        val songs = JSONObject(res).optJSONObject("result")?.optJSONArray("songs") ?: return null
        val durSec = t.durationMs / 1000.0
        val wantTitle = normName(title)
        val wantArtist = normName(artist)
        val match = (0 until songs.length()).map { songs.getJSONObject(it) }.filter { s ->
            val name = normName(simplifyTitle(s.optString("name")))
            val artists = s.optJSONArray("ar")?.let { a -> (0 until a.length()).map { normName(a.getJSONObject(it).optString("name")) } }.orEmpty()
            val len = s.optLong("dt") / 1000.0
            name == wantTitle &&
                (wantArtist.isEmpty() || artists.any { it.isNotEmpty() && (it.contains(wantArtist) || wantArtist.contains(it)) }) &&
                (durSec <= 0 || abs(len - durSec) <= 30)
        }.minByOrNull { abs(it.optLong("dt") / 1000.0 - durSec) } ?: return null
        val ly = neteaseGet("https://music.163.com/api/song/lyric/v1?id=${match.optLong("id")}&lv=1&yv=1") ?: return null
        val o = JSONObject(ly)
        fun field(k: String) = o.optJSONObject(k)?.optString("lyric")
            // drop the JSON credit lines ({"t":0,"c":[...]}) NetEase puts at the top
            ?.lines()?.filterNot { it.trimStart().startsWith("{") }?.joinToString("\n")
            ?.takeIf { it.isNotBlank() }
        return field("yrc") ?: field("lrc")
    }

    // ------------------------------------------------------------ BitChord's other providers

    private fun mainArtist(t: Track) = t.artist.split(Regex("""[,&/;、]| feat\.? | ft\.? | x """)).first().trim()

    private fun webGet(url: String, userAgent: String = "Mozilla/5.0"): String? {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 15000
        c.setRequestProperty("User-Agent", userAgent)
        return try {
            if (c.responseCode == 200) c.inputStream.use { it.readBytes().decodeToString() } else null
        } finally {
            c.disconnect()
        }
    }

    private fun songQuery(t: Track, title: String = "s", artist: String = "a", duration: String = "d"): String {
        val q = "$title=${enc(simplifyTitle(t.title, t.artist))}&$artist=${enc(mainArtist(t))}"
        return if (t.durationMs > 0) "$q&$duration=${t.durationMs / 1000}" else q
    }

    /** Apple Music TTML (word sync, translations) through BetterLyrics' API. */
    private fun fromBetterLyrics(t: Track): String? {
        val body = webGet("https://lyrics-api.boidu.dev/getLyrics?${songQuery(t)}") ?: return null
        return JSONObject(body).optString("ttml").takeIf { it.contains("<tt") }
    }

    /** lrc.red: search by title and artist, pick the closest match, then its TTML (word sync). */
    private fun fromLrcRed(t: Track): String? {
        val ua = "KuroMix (https://github.com/VxnillaIce/KuroMix)"
        val title = simplifyTitle(t.title, t.artist)
        val artist = mainArtist(t)
        val body = webGet("https://lrc.red/search.json?q=${enc("$title $artist")}", ua) ?: return null
        val hits = JSONObject(body).optJSONArray("hits") ?: return null
        val wantTitle = norm(title)
        val wantArtist = norm(artist)
        val isrc = (0 until hits.length()).map { hits.getJSONObject(it) }
            .filter { h ->
                val ht = norm(h.optString("title"))
                val ha = norm(h.optString("artist"))
                ht.isNotEmpty() && (ht == wantTitle || ht.startsWith(wantTitle) || wantTitle.startsWith(ht)) &&
                    ha.isNotEmpty() && (ha.contains(wantArtist) || wantArtist.contains(ha))
            }
            .filter { h -> t.durationMs <= 0 || kotlin.math.abs(h.optDouble("duration", 0.0) * 1000 - t.durationMs) < 4000 }
            .minByOrNull { h -> if (t.durationMs > 0) kotlin.math.abs(h.optDouble("duration", 0.0) * 1000 - t.durationMs) else 0.0 }
            ?.optString("isrc")?.takeIf { it.isNotBlank() } ?: return null
        return webGet("https://lrc.red/s/${enc(isrc)}.ttml", ua)?.takeIf { it.contains("<tt") }
    }

    /** QQ Music QRC (word sync) through the same API. */
    private fun fromQq(t: Track): String? {
        val body = webGet("https://lyrics-api.boidu.dev/qq/getLyrics?${songQuery(t)}") ?: return null
        return JSONObject(body).optString("lyrics").takeIf { it.isNotBlank() && it != "null" }
    }

    /** Lyrics+ (KPoe): JSON with per-syllable timing, turned into enhanced LRC. */
    private fun fromLyricsPlus(t: Track): String? {
        val body = webGet("https://lyricsplus.binimum.org/v2/lyrics/get?${songQuery(t, "title", "artist", "duration")}")
            ?: return null
        val o = JSONObject(body)
        val lines = o.optJSONArray("lyrics") ?: return null
        return lyricsPlusToLrc(lines, o.optString("type"))
    }

    internal fun lyricsPlusToLrc(lines: JSONArray, type: String): String? {
        fun stamp(ms: Long): String {
            val m = ms / 60000
            val s = ms % 60000 / 1000.0
            return "%02d:%05.2f".format(java.util.Locale.ROOT, m, s)
        }
        val out = StringBuilder()
        for (i in 0 until lines.length()) {
            val l = lines.getJSONObject(i)
            val start = l.optLong("time", -1)
            if (start < 0) continue
            val syl = l.optJSONArray("syllabus")
            val words = (0 until (syl?.length() ?: 0)).map { syl!!.getJSONObject(it) }
                .filterNot { it.optBoolean("isBackground") }
            if (type.equals("Word", true) && words.isNotEmpty()) {
                out.append('[').append(stamp(start)).append(']')
                var end = start
                for (w in words) {
                    val ws = w.optLong("time")
                    out.append('<').append(stamp(ws)).append('>').append(w.optString("text"))
                    end = maxOf(end, ws + w.optLong("duration"))
                }
                out.append('<').append(stamp(end)).append(">\n")
            } else {
                out.append('[').append(stamp(start)).append(']').append(l.optString("text")).append('\n')
            }
        }
        return out.toString().takeIf { it.isNotBlank() }
    }

    /** Kugou: line-synced LRC, picked by length so live versions are skipped. */
    private fun fromKugou(t: Track): String? {
        val keyword = enc("${mainArtist(t)} - ${simplifyTitle(t.title, t.artist)}")
        val dur = if (t.durationMs > 0) "&duration=${t.durationMs}" else ""
        val body = webGet("https://lyrics.kugou.com/search?ver=1&man=yes&client=pc&keyword=$keyword$dur") ?: return null
        val cands = JSONObject(body).optJSONArray("candidates") ?: return null
        val all = (0 until cands.length()).map { cands.getJSONObject(it) }
        val pick = (if (t.durationMs > 0) all.filter { abs(it.optLong("duration") - t.durationMs) <= 3000 } else all)
            .firstOrNull() ?: return null
        val dl = webGet(
            "https://lyrics.kugou.com/download?ver=1&client=pc&id=${pick.optString("id")}" +
                "&accesskey=${pick.optString("accesskey")}&fmt=lrc&charset=utf8",
        ) ?: return null
        val content = JSONObject(dl).optString("content").takeIf { it.isNotBlank() } ?: return null
        return String(android.util.Base64.decode(content, android.util.Base64.DEFAULT), Charsets.UTF_8)
    }
}
