package com.kuromify.kuromix.lyrics

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource

/**
 * Parses every lyric format KuroMix supports. Detects the format from the content:
 * LRC, enhanced LRC (`<mm:ss.xx>` or inline `[mm:ss.xx]` word stamps), Apple TTML,
 * NetEase YRC, QQ QRC (decrypted text or its XML wrapper), and plain text.
 */
object LyricsParser {

    fun parse(raw: String): Lyrics? {
        val text = raw.removePrefix("﻿").replace("\r\n", "\n").replace('\r', '\n').trim()
        if (text.isEmpty()) return null
        val result = when (detect(text)) {
            LyricFormat.TTML -> parseTtml(text)
            LyricFormat.YRC -> parseYrc(text)
            LyricFormat.QRC -> parseQrc(text)
            LyricFormat.LYRICSFILE -> parseLyricsfile(text)
            LyricFormat.LRC, LyricFormat.ENHANCED_LRC -> parseLrc(text)
            LyricFormat.PLAIN -> parsePlain(text)
        }
        return result?.takeIf { it.lines.isNotEmpty() }
    }

    private val lrcStamp = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?\]""")
    private val yrcLine = Regex("""^\[(\d+),(\d+)\]""", RegexOption.MULTILINE)
    private val yrcWord = Regex("""\((\d+),(\d+),\d+\)""")
    private val qrcWord = Regex("""\((\d+),(\d+)\)""")

    fun detect(text: String): LyricFormat {
        val head = text.take(2000)
        if (Regex("""(?m)^lines:\s*$""").containsMatchIn(text) && Regex("""(?m)^\s*-?\s*start_ms:""").containsMatchIn(text)) {
            return LyricFormat.LYRICSFILE
        }
        // a Lyricsfile with only song details (LRCLIB sends these for instrumentals): no lyrics,
        // never show the YAML itself
        if (Regex("""^version:\s*'?[\d.]+'?\s*$""", RegexOption.MULTILINE).containsMatchIn(head.lineSequence().first()) &&
            Regex("""(?m)^metadata:\s*$""").containsMatchIn(head)
        ) return LyricFormat.LYRICSFILE
        if (head.startsWith("<?xml") && head.contains("<tt") || head.startsWith("<tt")) return LyricFormat.TTML
        if (text.contains("LyricContent=")) return LyricFormat.QRC
        if (yrcLine.containsMatchIn(text)) {
            return if (yrcWord.containsMatchIn(text)) LyricFormat.YRC else LyricFormat.QRC
        }
        if (lrcStamp.containsMatchIn(text)) {
            val enhanced = text.contains(Regex("""<\d{1,3}:\d{1,2}(?:[.:]\d{1,3})?>""")) ||
                text.lineSequence().any { l ->
                    val rest = l.replace(Regex("""^(\[[^\]]*\])+"""), "")
                    rest.isNotBlank() && lrcStamp.containsMatchIn(rest)
                }
            return if (enhanced) LyricFormat.ENHANCED_LRC else LyricFormat.LRC
        }
        return LyricFormat.PLAIN
    }

    // ---------------------------------------------------------------- LRC / enhanced LRC

    private fun stampMs(m: MatchResult): Long {
        val min = m.groupValues[1].toLong()
        val sec = m.groupValues[2].toLong()
        val frac = m.groupValues[3]
        val ms = if (frac.isEmpty()) 0 else frac.padEnd(3, '0').take(3).toLong()
        return min * 60_000 + sec * 1000 + ms
    }

    private val wordStamp = Regex("""[<\[](\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?[>\]]""")
    private val offsetTag = Regex("""^\[offset:\s*([+-]?\d+)\s*\]""", RegexOption.IGNORE_CASE)

    private class RawLine(val start: Long, val text: String, val words: List<LyricWord>, val order: Int)

    fun parseLrc(text: String): Lyrics {
        var offset = 0L
        val raws = mutableListOf<RawLine>()
        var enhanced = false
        var order = 0
        for (line in text.lineSequence()) {
            val l = line.trim()
            offsetTag.find(l)?.let { offset = it.groupValues[1].toLong(); continue }
            // leading timestamps (several = repeated line)
            val starts = mutableListOf<Long>()
            var pos = 0
            while (true) {
                val m = lrcStamp.matchAt(l, pos) ?: break
                starts += stampMs(m)
                pos = m.range.last + 1
            }
            if (starts.isEmpty()) continue
            val rest = l.substring(pos)
            val stamps = wordStamp.findAll(rest).toList()
            for (s in starts) {
                if (stamps.isEmpty()) {
                    raws += RawLine(s, rest.trim(), emptyList(), order++)
                } else {
                    enhanced = true
                    val words = mutableListOf<LyricWord>()
                    val before = rest.substring(0, stamps[0].range.first)
                    if (before.isNotBlank()) words += LyricWord(s, stampMs(stamps[0]), before)
                    for (i in stamps.indices) {
                        val ws = stampMs(stamps[i])
                        val textEnd = if (i + 1 < stamps.size) stamps[i + 1].range.first else rest.length
                        val wText = rest.substring(stamps[i].range.last + 1, textEnd)
                        if (wText.isEmpty()) continue // a closing stamp
                        val we = if (i + 1 < stamps.size) stampMs(stamps[i + 1]) else -1L
                        words += LyricWord(ws, we, wText)
                    }
                    // trim outer whitespace of the line
                    if (words.isNotEmpty()) {
                        words[0] = words[0].copy(text = words[0].text.trimStart())
                        words[words.lastIndex] = words.last().copy(text = words.last().text.trimEnd())
                    }
                    val clean = words.filter { it.text.isNotEmpty() }
                    raws += RawLine(s, clean.joinToString("") { it.text }, clean, order++)
                }
            }
        }
        // Lines with the same start: the first (or the word-timed one) is the lyric, the rest translation.
        val grouped = raws.map { RawLine(it.start - offset, it.text, it.words.map { w -> w.copy(startMs = w.startMs - offset, endMs = if (w.endMs < 0) -1 else w.endMs - offset) }, it.order) }
            .groupBy { it.start }
            .toSortedMap()
        val out = mutableListOf<LyricLine>()
        for ((start, group) in grouped) {
            val sorted = group.sortedBy { it.order }
            val main = sorted.firstOrNull { it.words.isNotEmpty() } ?: sorted.first()
            val others = sorted.filter { it !== main && it.text.isNotBlank() }
            out += LyricLine(
                startMs = start,
                endMs = -1,
                text = main.text,
                words = main.words,
                translation = others.joinToString(" / ") { it.text }.ifBlank { null },
            )
        }
        return Lyrics(finish(out), if (enhanced) LyricFormat.ENHANCED_LRC else LyricFormat.LRC)
    }

    private fun Regex.matchAt(s: String, index: Int): MatchResult? =
        find(s, index)?.takeIf { it.range.first == index }

    // ---------------------------------------------------------------- YRC (NetEase)
    // [lineStart,lineDur](wordStart,wordDur,0)word(wordStart,wordDur,0)word

    fun parseYrc(text: String): Lyrics {
        val out = mutableListOf<LyricLine>()
        for (l in text.lineSequence()) {
            val head = yrcLine.find(l.trim())?.takeIf { it.range.first == 0 } ?: continue
            val start = head.groupValues[1].toLong()
            val dur = head.groupValues[2].toLong()
            val body = l.trim().substring(head.range.last + 1)
            val ms = yrcWord.findAll(body).toList()
            val words = ms.mapIndexed { i, m ->
                val end = if (i + 1 < ms.size) ms[i + 1].range.first else body.length
                val ws = m.groupValues[1].toLong()
                LyricWord(ws, ws + m.groupValues[2].toLong(), body.substring(m.range.last + 1, end))
            }.filter { it.text.isNotEmpty() }
            out += LyricLine(start, start + dur, words.joinToString("") { it.text }, words)
        }
        return Lyrics(finish(out), LyricFormat.YRC)
    }

    // ---------------------------------------------------------------- QRC (decrypted)
    // [lineStart,lineDur]word(wordStart,wordDur)word(wordStart,wordDur)

    fun parseQrc(raw: String): Lyrics {
        val text = Regex("""LyricContent="([\s\S]*?)"\s*/>""").find(raw)?.groupValues?.get(1)
            ?.replace("&quot;", "\"")?.replace("&apos;", "'")?.replace("&lt;", "<")
            ?.replace("&gt;", ">")?.replace("&amp;", "&")
            ?: raw
        val out = mutableListOf<LyricLine>()
        for (l in text.lineSequence()) {
            val head = yrcLine.find(l.trim())?.takeIf { it.range.first == 0 } ?: continue
            val start = head.groupValues[1].toLong()
            val dur = head.groupValues[2].toLong()
            val body = l.trim().substring(head.range.last + 1)
            val ms = qrcWord.findAll(body).toList()
            var prevEnd = 0
            val words = ms.map { m ->
                val ws = m.groupValues[1].toLong()
                val w = LyricWord(ws, ws + m.groupValues[2].toLong(), body.substring(prevEnd, m.range.first))
                prevEnd = m.range.last + 1
                w
            }.filter { it.text.isNotEmpty() }
            if (words.isEmpty() && body.isBlank()) continue
            out += if (words.isEmpty()) LyricLine(start, start + dur, body, emptyList())
            else LyricLine(start, start + dur, words.joinToString("") { it.text }, words)
        }
        return Lyrics(finish(out), LyricFormat.QRC)
    }

    // ---------------------------------------------------------------- TTML (Apple Music)

    private const val NS_TTM = "http://www.w3.org/ns/ttml#metadata"

    fun parseTtml(text: String): Lyrics? {
        val doc = try {
            val f = DocumentBuilderFactory.newInstance()
            f.isNamespaceAware = true
            runCatching { f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            f.newDocumentBuilder().parse(InputSource(StringReader(text)))
        } catch (_: Exception) {
            return null
        }

        // Apple puts translations / transliterations in <head> keyed by itunes:key.
        val translations = mutableMapOf<String, String>()
        val romanizations = mutableMapOf<String, String>()
        val texts = doc.getElementsByTagNameNS("*", "text")
        for (i in 0 until texts.length) {
            val e = texts.item(i) as Element
            val key = e.getAttribute("for").ifEmpty { continue }
            when ((e.parentNode as? Element)?.localName) {
                "translation" -> translations[key] = e.textContent.trim()
                "transliteration" -> romanizations[key] = e.textContent.trim()
            }
        }

        val out = mutableListOf<LyricLine>()
        val ps = doc.getElementsByTagNameNS("*", "p")
        for (i in 0 until ps.length) {
            val p = ps.item(i) as Element
            val pStart = ttmlTime(p.getAttribute("begin")) ?: continue
            val pEnd = ttmlTime(p.getAttribute("end"))
                ?: ttmlTime(p.getAttribute("dur"))?.let { pStart + it } ?: -1L
            val agent = attr(p, "agent")
            val key = attr(p, "key")

            val words = mutableListOf<LyricWord>()
            val bgWords = mutableListOf<LyricWord>()
            var translation: String? = key?.let { translations[it] }
            var roman: String? = key?.let { romanizations[it] }
            val plain = StringBuilder()

            fun collect(node: Node, into: MutableList<LyricWord>, bg: Boolean) {
                val children = node.childNodes
                for (c in 0 until children.length) {
                    val n = children.item(c)
                    when (n.nodeType) {
                        Node.TEXT_NODE, Node.CDATA_SECTION_NODE -> {
                            val t = n.nodeValue ?: ""
                            if (into.isEmpty()) {
                                if (!bg) plain.append(t)
                            } else if (t.isNotEmpty()) {
                                // whitespace between spans = word spacing
                                val last = into.last()
                                into[into.lastIndex] = last.copy(text = last.text + if (t.isBlank()) " " else t)
                            }
                        }
                        Node.ELEMENT_NODE -> {
                            val e = n as Element
                            when (attr(e, "role")) {
                                "x-translation" -> translation = e.textContent.trim()
                                "x-roman" -> roman = e.textContent.trim()
                                "x-bg" -> collect(e, bgWords, true)
                                else -> {
                                    val b = ttmlTime(e.getAttribute("begin"))
                                    val en = ttmlTime(e.getAttribute("end"))
                                    val hasSpanChildren = (0 until e.childNodes.length).any { e.childNodes.item(it).nodeType == Node.ELEMENT_NODE }
                                    if (b != null && !hasSpanChildren) {
                                        into += LyricWord(b, en ?: -1, e.textContent)
                                    } else collect(e, into, bg)
                                }
                            }
                        }
                    }
                }
            }
            collect(p, words, false)

            fun clean(ws: List<LyricWord>) = ws.mapIndexed { idx, w ->
                var t = w.text.replace(Regex("\\s+"), " ")
                if (idx == 0) t = t.trimStart()
                if (idx == ws.lastIndex) t = t.trimEnd()
                w.copy(text = t)
            }.filter { it.text.isNotEmpty() }

            val main = clean(words)
            val alternate = agent != null && agent != "v1" && !agent.endsWith("1")
            out += if (main.isNotEmpty()) {
                LyricLine(pStart, pEnd, main.joinToString("") { it.text }, main, translation, roman, alternateSinger = alternate)
            } else {
                LyricLine(pStart, pEnd, plain.toString().trim().replace(Regex("\\s+"), " "), emptyList(), translation, roman, alternateSinger = alternate)
            }
            val bg = clean(bgWords)
            if (bg.isNotEmpty()) {
                val text2 = bg.joinToString("") { it.text }.removePrefix("(").removeSuffix(")")
                val bgFixed = bg.mapIndexed { idx, w ->
                    var t = w.text
                    if (idx == 0) t = t.removePrefix("(")
                    if (idx == bg.lastIndex) t = t.removeSuffix(")")
                    w.copy(text = t)
                }.filter { it.text.isNotEmpty() }
                out += LyricLine(bg.first().startMs, bg.last().endMs, text2, bgFixed, background = true, alternateSinger = alternate)
            }
        }
        return Lyrics(finish(out), LyricFormat.TTML)
    }

    private fun attr(e: Element, local: String): String? {
        e.getAttributeNS(NS_TTM, local).takeIf { it.isNotEmpty() }?.let { return it }
        val attrs = e.attributes
        for (i in 0 until attrs.length) {
            val a = attrs.item(i)
            if ((a.localName ?: a.nodeName.substringAfter(':')) == local) return a.nodeValue
        }
        return null
    }

    /** "1:02.345", "00:01:02.345", "62.3", "62.3s", "1234ms". */
    fun ttmlTime(s: String?): Long? {
        val t = s?.trim().orEmpty()
        if (t.isEmpty()) return null
        return try {
            when {
                t.endsWith("ms") -> t.dropLast(2).toDouble().toLong()
                t.endsWith("s") -> (t.dropLast(1).toDouble() * 1000).toLong()
                t.endsWith("m") -> (t.dropLast(1).toDouble() * 60_000).toLong()
                t.endsWith("h") -> (t.dropLast(1).toDouble() * 3_600_000).toLong()
                else -> {
                    val parts = t.split(':')
                    var total = 0.0
                    for (p in parts) total = total * 60 + p.toDouble()
                    (total * 1000).toLong()
                }
            }
        } catch (_: NumberFormatException) {
            null
        }
    }

    // ---------------------------------------------------------------- Lyricsfile (LRCLIB YAML)
    // lines:
    // - text: Oh, oh, yeah
    //   start_ms: 2590
    //   end_ms: 9600
    //   words:
    //   - text: 'Oh, '
    //     start_ms: 2590

    fun parseLyricsfile(text: String): Lyrics {
        class Item(val indent: Int) { val map = mutableMapOf<String, String>(); val words = mutableListOf<Item>() }
        val lines = mutableListOf<Item>()
        var inLines = false
        var line: Item? = null
        var word: Item? = null
        var lastTarget: MutableMap<String, String>? = null
        var lastKey: String? = null
        val keyRe = Regex("""^(\s*)(- )?([A-Za-z_]+):\s?(.*)$""")
        for (raw in text.lineSequence()) {
            if (raw.isBlank() || raw.trimStart().startsWith("#")) continue
            if (!raw.startsWith(" ") && !raw.startsWith("-")) {
                inLines = raw.trim() == "lines:"
                continue
            }
            if (!inLines) continue
            val m = keyRe.find(raw)
            if (m == null) {
                // continuation of a wrapped scalar
                val t = lastTarget; val k = lastKey
                if (t != null && k != null) t[k] = (t[k].orEmpty() + " " + raw.trim()).trim()
                continue
            }
            val indent = m.groupValues[1].length
            val dash = m.groupValues[2].isNotEmpty()
            val key = m.groupValues[3]
            val value = m.groupValues[4]
            // A "- " starts a line item (at the list's own indent) or a word item (deeper).
            // A plain key belongs to the word if it is indented past the word's dash, else to the line.
            val target: MutableMap<String, String>? = if (dash) {
                val cur = line
                if (cur == null || indent <= cur.indent) {
                    line = Item(indent).also { lines += it }; word = null
                    line!!.map
                } else {
                    word = Item(indent).also { cur.words += it }
                    word!!.map
                }
            } else {
                val w = word
                if (w != null && indent > w.indent) w.map else { word = null; line?.map }
            }
            if (target == null) continue
            if (key == "words") { lastTarget = null; continue }
            target[key] = value
            lastTarget = target; lastKey = key
        }
        fun scalar(s: String?): String? {
            if (s == null) return null
            val t = s.trim()
            return when {
                t.length >= 2 && t.startsWith("'") && t.endsWith("'") -> t.substring(1, t.length - 1).replace("''", "'")
                t.length >= 2 && t.startsWith("\"") && t.endsWith("\"") ->
                    runCatching { org.json.JSONArray("[$t]").getString(0) }.getOrDefault(t.substring(1, t.length - 1))
                t == "null" || t == "~" -> null
                else -> t
            }
        }
        val out = lines.mapNotNull { li ->
            val start = scalar(li.map["start_ms"])?.toLongOrNull() ?: return@mapNotNull null
            val end = scalar(li.map["end_ms"])?.toLongOrNull() ?: -1L
            val ws = li.words.mapNotNull { w ->
                val ws = scalar(w.map["start_ms"])?.toLongOrNull() ?: return@mapNotNull null
                LyricWord(ws, scalar(w.map["end_ms"])?.toLongOrNull() ?: -1L, scalar(w.map["text"]) ?: "")
            }.filter { it.text.isNotEmpty() }
            val fixed = ws.mapIndexed { i, w -> if (w.endMs >= 0) w else w.copy(endMs = ws.getOrNull(i + 1)?.startMs ?: (if (end > 0) end else -1L)) }
            val text = if (fixed.isNotEmpty()) fixed.joinToString("") { it.text } else scalar(li.map["text"]) ?: ""
            LyricLine(start, end, text.trimEnd(), fixed.mapIndexed { i, w -> if (i == fixed.lastIndex) w.copy(text = w.text.trimEnd()) else w }.filter { it.text.isNotEmpty() },
                translation = scalar(li.map["translation"]))
        }
        return Lyrics(finish(out), LyricFormat.LYRICSFILE)
    }

    // ---------------------------------------------------------------- plain

    fun parsePlain(text: String): Lyrics = Lyrics(
        text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }
            .map { LyricLine(-1, -1, it, emptyList()) }.toList(),
        LyricFormat.PLAIN,
    )

    // ---------------------------------------------------------------- shared clean-up

    /**
     * Sorts, drops empty lines (using them as end markers), fills missing end times, and spreads
     * words across lines that have no word timing so every style can highlight word by word.
     */
    internal fun finish(lines: List<LyricLine>): List<LyricLine> {
        val sorted = lines.sortedBy { it.startMs }
        val out = mutableListOf<LyricLine>()
        for ((i, l) in sorted.withIndex()) {
            if (l.text.isBlank()) {
                // an empty line ends the previous one
                out.lastOrNull()?.let { if (it.endMs < 0 || it.endMs > l.startMs) out[out.lastIndex] = it.copy(endMs = l.startMs) }
                continue
            }
            val nextStart = sorted.drop(i + 1).firstOrNull { !it.background }?.startMs
            var end = l.endMs
            val lastWordEnd = l.words.lastOrNull()?.endMs ?: -1
            if (end < 0) end = if (lastWordEnd > 0) lastWordEnd else nextStart ?: (l.startMs + 5000)
            if (end <= l.startMs) end = l.startMs + 3000
            // the last word of enhanced LRC often has no end stamp
            val words = l.words.mapIndexed { wi, w ->
                if (w.endMs >= 0) w else {
                    val e = l.words.getOrNull(wi + 1)?.startMs ?: minOf(end, w.startMs + 1500).coerceAtLeast(w.startMs + 200)
                    w.copy(endMs = e)
                }
            }
            out += if (words.isEmpty()) l.copy(endMs = end, words = estimateWords(l.text, l.startMs, end), wordsEstimated = true)
            else l.copy(endMs = maxOf(end, words.last().endMs), words = words)
        }
        return out
    }

    /** Splits text into words (CJK = per character) and spreads them across most of the line. */
    fun estimateWords(text: String, start: Long, end: Long): List<LyricWord> {
        val tokens = Regex("""[぀-ヿ㐀-鿿가-힯豈-﫿]|[^\s぀-ヿ㐀-鿿가-힯豈-﫿]+\s*|\s+""")
            .findAll(text).map { it.value }.toList()
        if (tokens.isEmpty()) return emptyList()
        // sing over at most 85% of the line, capped so long gaps don't stretch words
        val span = minOf((end - start) * 0.85, tokens.size * 600.0).coerceAtLeast(200.0)
        val weights = tokens.map { it.trim().length.coerceAtLeast(1).toDouble() }
        val total = weights.sum()
        var t = start.toDouble()
        return tokens.mapIndexed { i, tok ->
            val d = span * weights[i] / total
            val w = LyricWord(t.toLong(), (t + d).toLong(), tok)
            t += d
            w
        }
    }
}
