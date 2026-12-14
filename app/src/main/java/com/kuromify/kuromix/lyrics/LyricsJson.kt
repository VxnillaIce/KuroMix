package com.kuromify.kuromix.lyrics

import org.json.JSONArray
import org.json.JSONObject

/** Compact JSON for sending parsed lyrics to the rear-screen hook in another process. */
object LyricsJson {
    fun encode(l: Lyrics): String {
        val lines = JSONArray()
        for (line in l.lines) {
            val words = JSONArray()
            for (w in line.words) words.put(JSONArray().put(w.startMs).put(w.endMs).put(w.text))
            lines.put(
                JSONObject()
                    .put("s", line.startMs).put("e", line.endMs).put("t", line.text)
                    .put("tr", line.translation ?: "").put("ro", line.romanization ?: "")
                    .put("bg", line.background).put("alt", line.alternateSinger).put("est", line.wordsEstimated)
                    .put("w", words),
            )
        }
        return JSONObject().put("f", l.format.name).put("l", lines).toString()
    }

    fun decode(s: String?): Lyrics? = try {
        if (s.isNullOrEmpty()) null else {
            val o = JSONObject(s)
            val arr = o.getJSONArray("l")
            val lines = (0 until arr.length()).map { i ->
                val j = arr.getJSONObject(i)
                val wa = j.getJSONArray("w")
                LyricLine(
                    startMs = j.getLong("s"), endMs = j.getLong("e"), text = j.getString("t"),
                    words = (0 until wa.length()).map { k ->
                        val w = wa.getJSONArray(k)
                        LyricWord(w.getLong(0), w.getLong(1), w.getString(2))
                    },
                    translation = j.optString("tr").ifEmpty { null },
                    romanization = j.optString("ro").ifEmpty { null },
                    background = j.optBoolean("bg"), alternateSinger = j.optBoolean("alt"),
                    wordsEstimated = j.optBoolean("est"),
                )
            }
            Lyrics(lines, runCatching { LyricFormat.valueOf(o.getString("f")) }.getOrDefault(LyricFormat.LRC))
        }
    } catch (_: Exception) {
        null
    }
}
