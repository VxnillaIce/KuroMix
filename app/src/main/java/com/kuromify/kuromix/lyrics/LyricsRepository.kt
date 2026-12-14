package com.kuromify.kuromix.lyrics

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import com.kuromify.kuromix.core.Settings
import com.kuromify.kuromix.media.Track
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
    private const val LOOKUP_VERSION = 3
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
            // Providers in order; a synced result wins, unsynced text is kept as a fallback.
            val providers = buildList<Pair<String, (Track) -> String?>> {
                add("LRCLIB" to ::fromLrclib)
                if (Settings.neteaseLyrics.value) add("NetEase" to ::fromNetease)
            }
            var plain: Pair<String, String>? = null
            var allAnswered = true
            for ((name, provider) in providers) {
                val result = runCatching { provider(track) }.onFailure { Log.w(TAG, "$name: ${it.message}") }
                if (result.isFailure) allAnswered = false
                val text = result.getOrNull() ?: continue
                val parsed = LyricsParser.parse(text) ?: continue
                if (parsed.synced) {
                    writeCache(cacheFile, name, text)
                    return@withContext LyricsResult(parsed, name)
                }
                if (plain == null) plain = name to text
            }
            plain?.let { (name, text) ->
                writeCache(cacheFile, name, text)
                return@withContext LyricsParser.parse(text)?.let { LyricsResult(it, name) }
            }
            // only remember a real "not found", not a network error
            if (allAnswered) writeCache(cacheFile, "online", null)
            null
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

    private fun norm(s: String) = s.lowercase().replace(Regex("[\\\\/:*?\"<>|]"), "").replace(Regex("\\s+"), " ").trim()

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
}
