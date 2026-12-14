package com.kuromify.kuromix.lyrics

/**
 * Online lyric sources, in the order they are preferred. The same set BitChord offers (minus the
 * ones that need an account or only answer their own app).
 */
enum class LyricProvider(val label: String, val summary: String, val host: String, val defaultOn: Boolean) {
    LRC_RED("LRC.RED", "Word sync with song parts and translations", "lrc.red", true),
    LRCLIB("LRCLIB", "Line and word sync, community catalogue", "lrclib.net", true),
    BETTER_LYRICS("BetterLyrics (Apple Music)", "Word sync with translations", "lyrics-api.boidu.dev", true),
    LYRICS_PLUS("Lyrics+", "Word sync from Apple Music, Musixmatch, QQ, Deezer", "lyricsplus.binimum.org", true),
    QQ_MUSIC("QQ Music", "Word sync, strong for C-pop, K-pop, J-pop", "lyrics-api.boidu.dev", true),
    NETEASE("NetEase Cloud Music", "Word sync, large Asian catalogue", "music.163.com", true),
    KUGOU("Kugou", "Line sync, large Asian catalogue", "lyrics.kugou.com", false),
    ;

    companion object {
        val defaults: Set<String> = entries.filter { it.defaultOn }.map { it.name }.toSet()
        val defaultOrder: String = entries.joinToString(",") { it.name }

        /** All providers in the user's order (unknown names dropped, new providers appended). */
        fun ordered(order: String): List<LyricProvider> {
            val listed = order.split(',').mapNotNull { n -> entries.firstOrNull { it.name == n.trim() } }.distinct()
            return listed + entries.filterNot { it in listed }
        }
    }
}
