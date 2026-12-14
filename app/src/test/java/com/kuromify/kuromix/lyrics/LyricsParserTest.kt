package com.kuromify.kuromix.lyrics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsParserTest {

    @Test
    fun lrcWithTranslationAndOffset() {
        val l = LyricsParser.parse(
            """
            [ti:Song]
            [offset:500]
            [00:10.00]Hello there
            [00:10.00]你好
            [00:12.50][00:20.00]Again
            [00:15.00]
            """.trimIndent(),
        )!!
        assertEquals(LyricFormat.LRC, l.format)
        assertEquals(3, l.lines.size)
        assertEquals(9500, l.lines[0].startMs)
        assertEquals("你好", l.lines[0].translation)
        // empty line ends "Again" at 15.00 - offset
        assertEquals(14500, l.lines[1].endMs)
        assertEquals(19500, l.lines[2].startMs)
        assertTrue(l.lines.all { it.wordsEstimated })
        assertFalse(l.wordSynced)
    }

    @Test
    fun enhancedLrcAngleStamps() {
        val l = LyricsParser.parse("[00:01.00]<00:01.00>Paper <00:01.60>lanterns<00:02.40>\n[00:03.00]next")!!
        assertEquals(LyricFormat.ENHANCED_LRC, l.format)
        val w = l.lines[0].words
        assertEquals(listOf("Paper ", "lanterns"), w.map { it.text })
        assertEquals(1600, w[0].endMs)
        assertEquals(2400, w[1].endMs)
        assertEquals("Paper lanterns", l.lines[0].text)
        assertTrue(l.wordSynced)
    }

    @Test
    fun enhancedLrcInlineBracketStamps() {
        val l = LyricsParser.parse("[00:01.00]One [00:01.50]two [00:02.00]three")!!
        assertEquals(LyricFormat.ENHANCED_LRC, l.format)
        assertEquals(listOf("One ", "two ", "three"), l.lines[0].words.map { it.text })
        assertEquals(1500, l.lines[0].words[1].startMs)
    }

    @Test
    fun yrc() {
        val l = LyricsParser.parse(
            """{"t":0,"c":[{"tx":"作词: "}]}
[1000,2000](1000,500,0)Hel(1500,500,0)lo (2000,1000,0)world""",
        )!!
        assertEquals(LyricFormat.YRC, l.format)
        assertEquals(1, l.lines.size)
        assertEquals("Hello world", l.lines[0].text)
        assertEquals(3000, l.lines[0].endMs)
        assertEquals(1500, l.lines[0].words[1].startMs)
    }

    @Test
    fun qrcInXml() {
        val l = LyricsParser.parse(
            """<?xml version="1.0"?><QrcInfos><LyricInfo><Lyric_1 LyricType="1" LyricContent="[ti:x]
[0,1500]Hey(0,500) you(500,1000)
"/></LyricInfo></QrcInfos>""",
        )!!
        assertEquals(LyricFormat.QRC, l.format)
        assertEquals("Hey you", l.lines[0].text)
        assertEquals(500, l.lines[0].words[1].startMs)
    }

    @Test
    fun ttmlWordsBackgroundTranslationAndDuet() {
        val ttml = """<?xml version="1.0" encoding="UTF-8"?>
<tt xmlns="http://www.w3.org/ns/ttml" xmlns:ttm="http://www.w3.org/ns/ttml#metadata" xmlns:itunes="http://music.apple.com/lyric-ttml-internal">
<head><metadata><iTunesMetadata xmlns="http://music.apple.com/lyric-ttml-internal"><translations><translation lang="es"><text for="L1">Hola mundo</text></translation></translations></iTunesMetadata></metadata></head>
<body><div>
<p begin="00:01.000" end="00:03.000" itunes:key="L1" ttm:agent="v1"><span begin="00:01.000" end="00:01.800">Hello</span> <span begin="00:01.800" end="00:03.000">world</span><span ttm:role="x-bg"><span begin="00:02.000" end="00:02.500">(oh</span> <span begin="00:02.500" end="00:03.000">yeah)</span></span></p>
<p begin="00:04.000" end="00:05.000" ttm:agent="v2"><span begin="00:04.000" end="00:05.000">Reply</span></p>
</div></body></tt>"""
        val l = LyricsParser.parse(ttml)
        assertNotNull(l)
        l!!
        assertEquals(LyricFormat.TTML, l.format)
        val main = l.lines.first { !it.background && it.startMs == 1000L }
        assertEquals("Hello world", main.text)
        assertEquals("Hola mundo", main.translation)
        val bg = l.lines.first { it.background }
        assertEquals("oh yeah", bg.text)
        assertTrue(l.lines.last().alternateSinger)
        // background vocals overlap the main line; the main line stays current
        assertEquals(0, l.indexAt(2200))
    }

    @Test
    fun plainAndSungChars() {
        val p = LyricsParser.parse("just\nwords")!!
        assertEquals(LyricFormat.PLAIN, p.format)
        assertEquals(-1, p.indexAt(10_000))

        val l = LyricsParser.parse("[00:01.00]<00:01.00>ab<00:02.00>cd<00:03.00>")!!
        val line = l.lines[0]
        assertEquals(0f, line.sungChars(500), 0.001f)
        assertEquals(1f, line.sungChars(1500), 0.001f)
        assertEquals(3f, line.sungChars(2500), 0.001f)
        assertEquals(4f, line.sungChars(5000), 0.001f)
    }

    @Test
    fun ttmlTimes() {
        assertEquals(62_345L, LyricsParser.ttmlTime("1:02.345"))
        assertEquals(3_723_500L, LyricsParser.ttmlTime("01:02:03.5"))
        assertEquals(1_500L, LyricsParser.ttmlTime("1.5s"))
        assertEquals(250L, LyricsParser.ttmlTime("250ms"))
    }

    @Test
    fun lrclibLyricsfile() {
        val yaml = """
version: '1.0'
metadata:
  title: Why
  artist: Kep1er
  duration_ms: 181000
lines:
- text: Oh, oh, yeah, yeah
  start_ms: 2590
  end_ms: 9600
  words:
  - text: 'Oh, '
    start_ms: 2590
  - text: 'oh, '
    start_ms: 4150
  - text: yeah
    start_ms: 8040
- text: 신기해, 넌 이해 안 되는 mystery
  start_ms: 9600
  end_ms: 13890
  words:
  - text: '신기해, '
    start_ms: 9600
  - text: 'It''s '
    start_ms: 10410
  - text: a very long word list that the emitter
      wrapped onto a second line
    start_ms: 12630
""".trimStart()
        assertEquals(LyricFormat.LYRICSFILE, LyricsParser.detect(yaml))
        val l = LyricsParser.parse(yaml)!!
        assertEquals(2, l.lines.size)
        assertTrue(l.wordSynced)
        val a = l.lines[0]
        assertEquals(listOf("Oh, ", "oh, ", "yeah"), a.words.map { it.text })
        assertEquals(4150, a.words[0].endMs)
        assertEquals(9600, a.words[2].endMs)
        assertEquals(9600, a.endMs)
        val b = l.lines[1]
        assertEquals("It's ", b.words[1].text)
        assertEquals("a very long word list that the emitter wrapped onto a second line", b.words[2].text)
        assertEquals(13890, b.words[2].endMs)
    }

    @Test
    fun videoTitlesAreCleaned() {
        assertEquals("NEWLY HUMAN FEELING", LyricsRepository.simplifyTitle("NEWLY HUMAN FEELING (Music Video) | Moe Shop feat. Jamie Paige", "Moe Shop"))
        assertEquals("Supernatural", LyricsRepository.simplifyTitle("NewJeans - Supernatural [Official MV]", "NewJeans"))
        assertEquals("Why", LyricsRepository.simplifyTitle("Why", "Kep1er"))
        assertEquals("Love Story (Taylor's Version)", LyricsRepository.simplifyTitle("Love Story (Taylor's Version)", "Taylor Swift"))
        assertEquals("Song", LyricsRepository.simplifyTitle("Song (feat. Someone)", "A"))
    }

    @Test
    fun lrcRedTtmlHasWordsAndTranslations() {
        val ttml = """<tt xmlns="http://www.w3.org/ns/ttml" xmlns:lrc="http://lrc.red/lyric-ttml-internal" """ +
            """xmlns:ttm="http://www.w3.org/ns/ttml#metadata" lrc:timing="Word" xml:lang="ja"><head><metadata>""" +
            """<sourceMetadata xmlns="http://lrc.red/lyric-ttml-internal"><translations>""" +
            """<translation type="subtitle" xml:lang="en-US"><text for="L1">Stormy night</text></translation>""" +
            """</translations></sourceMetadata></metadata></head><body dur="3:11.000">""" +
            """<div begin="26.303" end="32.730"><p begin="26.303" end="27.674" lrc:key="L1" ttm:agent="v1">""" +
            """<span begin="26.303" end="27.245">嵐の</span> <span begin="27.245" end="27.674">夜</span></p>""" +
            """</div></body></tt>"""
        val l = LyricsParser.parse(ttml)!!
        assertTrue(l.wordSynced)
        assertEquals(26303L, l.lines[0].startMs)
        assertEquals(2, l.lines[0].words.size)
        assertEquals("Stormy night", l.lines[0].translation)
    }

    @Test
    fun lyricsfileWithoutLinesIsNoLyrics() {
        val yaml = listOf("version: '1.0'", "metadata:", "  title: 7 weeks & 3 days", "  artist: emptiness").joinToString("\n")
        assertEquals(null, LyricsParser.parse(yaml))
    }
}
