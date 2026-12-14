package com.kuromify.kuromix.lyrics

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * Adds translations and romanization to lyrics through Google Translate's free web endpoint
 * (the same one BitChord uses). Lines that already have a translation from the lyric file keep it.
 */
object LyricsTranslator {
    private const val TAG = "KuroMixTranslate"
    private const val CHUNK_CHARS = 3500

    private class Result(val translations: List<String?>, val romanizations: List<String?>, val source: String?)

    /**
     * @param translateTo language code for translations, or null for none.
     * @param romanize add romanization to lines in a non-Latin script.
     */
    fun enrich(context: Context, trackId: String, lyrics: Lyrics, translateTo: String?, romanize: Boolean): Lyrics {
        val needTranslate = translateTo != null && !lyrics.hasTranslation
        if (!needTranslate && !romanize) return lyrics
        val texts = lyrics.lines.map { it.text.replace('\n', ' ').trim() }
        if (texts.none { it.isNotEmpty() }) return lyrics
        val lang = translateTo ?: "en"
        val key = md5("$trackId|$lang|$romanize|${texts.hashCode()}|v2")
        val cache = File(context.cacheDir, "lyrics_tr/$key.json")
        val r = readCache(cache, texts.size) ?: runCatching { fetch(texts, lang, romanize) }
            .onFailure { Log.w(TAG, "translate: ${it.message}") }
            .getOrNull()?.also { writeCache(cache, it) }
            ?: return lyrics
        val sameLanguage = r.source != null && r.source.substringBefore('-') == lang.substringBefore('-')
        return lyrics.copy(
            lines = lyrics.lines.mapIndexed { i, l ->
                val tr = r.translations.getOrNull(i)
                    ?.takeIf { needTranslate && !sameLanguage && it.isNotBlank() && !it.equals(l.text.trim(), true) }
                val ro = r.romanizations.getOrNull(i)
                    ?.takeIf { romanize && it.isNotBlank() && needsRomanization(l.text) && !it.equals(l.text.trim(), true) }
                l.copy(
                    translation = l.translation ?: tr,
                    romanization = if (romanize) (l.romanization ?: ro) else l.romanization,
                )
            },
        )
    }

    /** Anything outside Latin script (Hangul, kana, CJK, Cyrillic, Thai, ...). */
    fun needsRomanization(s: String) = s.any { it.isLetter() && Character.UnicodeScript.of(it.code) != Character.UnicodeScript.LATIN }

    private fun fetch(texts: List<String>, lang: String, romanize: Boolean): Result {
        // Detect the language once: romanization only comes back line by line for a known source.
        val sample = texts.filter { needsRomanization(it) }.take(8).joinToString("\n").ifEmpty { texts.take(8).joinToString("\n") }
        val source = JSONArray(post("auto", lang, sample, romanize = false)).optString(2).takeIf { it.isNotBlank() && it != "null" }
        val tr = ArrayList<String?>()
        val ro = ArrayList<String?>()
        for (chunk in chunks(texts)) {
            val d = JSONArray(post(source ?: "auto", lang, chunk.joinToString("\n"), romanize = true))
            val segs = d.optJSONArray(0) ?: JSONArray()
            val translated = StringBuilder()
            var roman: String? = null
            for (i in 0 until segs.length()) {
                val seg = segs.optJSONArray(i) ?: continue
                if (!seg.isNull(0)) translated.append(seg.optString(0))
                else if (seg.length() > 3 && !seg.isNull(3)) roman = seg.optString(3)
            }
            val trLines = translated.toString().split('\n')
            // Line breaks survive romanization for some languages (Korean) but not others
            // (Japanese), so romanize separately with a separator that survives.
            val roLines = (if (!romanize) null else runCatching { romanizeJoined(source ?: "auto", lang, chunk) }.getOrNull())
                ?: roman?.split('\n')
            for (j in chunk.indices) {
                tr += if (trLines.size == chunk.size) trLines[j].trim() else null
                ro += if (roLines != null && roLines.size == chunk.size) roLines[j].trim() else null
            }
        }
        return Result(tr, ro, source)
    }

    private fun romanizeJoined(sl: String, tl: String, lines: List<String>): List<String>? {
        val joined = lines.joinToString(" | ") { it.replace('|', '/').ifBlank { "-" } }
        val d = JSONArray(post(sl, tl, joined, romanize = true, translate = false))
        val segs = d.optJSONArray(0) ?: return null
        val roman = (0 until segs.length()).mapNotNull { i ->
            segs.optJSONArray(i)?.takeIf { it.length() > 3 && !it.isNull(3) }?.optString(3)
        }.joinToString(" ")
        val parts = roman.split('|').map { it.trim() }
        return parts.takeIf { it.size == lines.size }?.mapIndexed { i, p -> if (lines[i].isBlank()) "" else p }
    }

    private fun chunks(texts: List<String>): List<List<String>> {
        val out = mutableListOf<List<String>>()
        var cur = mutableListOf<String>()
        var len = 0
        for (t in texts) {
            if (len + t.length + 1 > CHUNK_CHARS && cur.isNotEmpty()) { out += cur; cur = mutableListOf(); len = 0 }
            cur += t; len += t.length + 1
        }
        if (cur.isNotEmpty()) out += cur
        return out
    }

    private fun post(sl: String, tl: String, text: String, romanize: Boolean, translate: Boolean = true): String {
        val url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=$sl&tl=$tl" +
            (if (translate) "&dt=t" else "") + (if (romanize) "&dt=rm" else "")
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 15000
        c.requestMethod = "POST"
        c.doOutput = true
        c.setRequestProperty("User-Agent", "Mozilla/5.0")
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded;charset=UTF-8")
        try {
            c.outputStream.use { it.write(("q=" + URLEncoder.encode(text, "UTF-8")).toByteArray()) }
            if (c.responseCode != 200) error("HTTP ${c.responseCode}")
            return c.inputStream.use { it.readBytes().decodeToString() }
        } finally {
            c.disconnect()
        }
    }

    private fun readCache(f: File, size: Int): Result? = runCatching {
        if (!f.exists()) return null
        val o = JSONObject(f.readText())
        fun list(k: String): List<String?> = o.getJSONArray(k).let { a -> (0 until a.length()).map { if (a.isNull(it)) null else a.getString(it) } }
        Result(list("tr"), list("ro"), o.optString("src").ifEmpty { null }).takeIf { it.translations.size == size }
    }.getOrNull()

    private fun writeCache(f: File, r: Result) {
        runCatching {
            f.parentFile?.mkdirs()
            fun arr(l: List<String?>) = JSONArray().apply { l.forEach { put(it ?: JSONObject.NULL) } }
            f.writeText(JSONObject().put("tr", arr(r.translations)).put("ro", arr(r.romanizations)).put("src", r.source ?: "").toString())
        }
    }

    private fun md5(s: String) = MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
}
