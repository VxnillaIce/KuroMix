package com.kuromify.kuromix.lyrics

enum class LyricFormat(val label: String) {
    LRC("LRC"),
    ENHANCED_LRC("Enhanced LRC (word)"),
    TTML("TTML (Apple)"),
    YRC("YRC (NetEase word)"),
    QRC("QRC (QQ word)"),
    LYRICSFILE("Lyricsfile (LRCLIB word)"),
    PLAIN("Plain text"),
}

data class LyricWord(val startMs: Long, val endMs: Long, val text: String)

data class LyricLine(
    val startMs: Long,
    val endMs: Long,
    /** Always equals words.joinToString("") { it.text } when words is not empty. */
    val text: String,
    val words: List<LyricWord>,
    val translation: String? = null,
    val romanization: String? = null,
    /** Background vocals (TTML x-bg). */
    val background: Boolean = false,
    /** Second singer in a duet (TTML agent v2...): shown on the other side. */
    val alternateSinger: Boolean = false,
    /** True when the word timings were spread evenly by us, not read from the file. */
    val wordsEstimated: Boolean = false,
)

data class Lyrics(
    val lines: List<LyricLine>,
    val format: LyricFormat,
) {
    val synced: Boolean get() = format != LyricFormat.PLAIN
    val wordSynced: Boolean get() = lines.any { it.words.isNotEmpty() && !it.wordsEstimated }
    val hasTranslation: Boolean get() = lines.any { !it.translation.isNullOrBlank() }

    /** Index of the line being sung at [positionMs], or the last line already passed; -1 before the first. */
    fun indexAt(positionMs: Long): Int {
        if (!synced) return -1
        var lo = 0
        var hi = lines.lastIndex
        var ans = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lines[mid].startMs <= positionMs) {
                ans = mid; lo = mid + 1
            } else hi = mid - 1
        }
        // with background vocals two lines overlap; prefer the main one
        while (ans > 0 && lines[ans].background && lines[ans - 1].endMs > positionMs) ans--
        return ans
    }
}

/** How many characters of [line] are sung at [positionMs], with a fractional part. */
fun LyricLine.sungChars(positionMs: Long): Float {
    if (words.isEmpty()) return if (positionMs >= startMs) text.length.toFloat() else 0f
    var chars = 0f
    for (w in words) {
        when {
            positionMs >= w.endMs -> chars += w.text.length
            positionMs > w.startMs -> {
                val f = (positionMs - w.startMs).toFloat() / (w.endMs - w.startMs).coerceAtLeast(1)
                return chars + w.text.length * f
            }
            else -> return chars
        }
    }
    return chars
}
