package com.example.rhythmbox.core

import kotlin.random.Random

/**
 * 「J-POP」の編曲。[PatternGenerator] が作ったリズムを、場面ごとの弾き方に置き換える。
 *
 * Aメロは音を減らし、Bメロの最後で一瞬だけ全員が止まり、サビは 4 つ打ちの上で、
 * ギターが 16 分で細かく切り、ベースが動き回る。
 *
 * コードは、強く弾くとピアノが重なり（[Accompaniment]）、弱く弾くと、弦を押さえた「チャッ」という
 * 短い音になる（[SoundSet.pressed]）。ベースは、強く弾くと 1 オクターブ上になる（[Bassline.hit]）。
 */
object PopBand {
    /** サビのギター。ふつうに鳴らすところ、ピアノも重ねるところ、押さえて切るところ。 */
    private class Cut(val open: Int, val strong: Int, val pressed: Int)

    /** 1・3 小節目と、2・4 小節目。 */
    private val CUTS = listOf(
        listOf(Cut(mask(3, 10, 14), mask(0, 6), mask(2, 4, 8, 12, 13)), Cut(mask(3, 11, 14), mask(0, 8), mask(2, 5, 6, 12, 13))),
        listOf(Cut(mask(6, 11, 14), mask(0, 3), mask(2, 5, 8, 9, 12)), Cut(mask(3, 6, 14), mask(0, 10), mask(2, 4, 8, 12, 13))),
        listOf(Cut(mask(2, 7, 11), mask(0, 10), mask(4, 5, 8, 12, 14)), Cut(mask(2, 7, 14), mask(0, 11), mask(4, 5, 8, 9, 12))),
    )

    /** サビのベース。鳴らすところと、そのうち 1 オクターブ上げるところ。 */
    private val RUNS = listOf(
        listOf(mask(0, 3, 8, 10, 14) to mask(6, 11), mask(0, 3, 8, 12) to mask(6, 10, 14)),
        listOf(mask(0, 4, 7, 8, 12) to mask(2, 10, 14), mask(0, 3, 8, 11) to mask(6, 14)),
    )

    /** サビの手前で、全員が止まるところの頭。 */
    private const val GAP = 12

    fun arrange(pattern: Pattern, section: SongBuilder.Section, random: Random): Pattern {
        val cuts = CUTS.random(random)
        val runs = RUNS.random(random)
        return pattern.eachBar { now, at, last ->
            val changes = now.changeSteps
            val clean = now.cleared()
            val crash = if (at == 0) 1 else 0
            when (section) {
                SongBuilder.Section.A_MELODY -> clean
                    .mix(ROW_CHORD, strong = changes, weak = mask(6, 12, 14))
                    .mix(ROW_BASS, normal = mask(0, 7, 10) or changes)
                    .put(Voice.KICK.ordinal, if (at % 2 == 0) mask(0, 7, 10) else mask(0, 10, 11))
                    .put(Voice.RIM.ordinal, BACKBEATS)
                    .mix(Voice.CLOSED_HAT.ordinal, normal = BEATS, weak = OFFBEATS or if (at % 2 == 1) mask(7, 15) else 0)
                SongBuilder.Section.B_MELODY -> {
                    val until = if (last) (1 shl GAP) - 1 else ALL_STEPS
                    clean
                        .mix(ROW_CHORD, normal = EIGHTHS and changes.inv() and until, strong = (changes or mask(8)) and until)
                        .mix(ROW_BASS, normal = (EIGHTHS or changes) and until, strong = if (at >= 2) OFFBEATS and until else 0)
                        .put(Voice.KICK.ordinal, BEATS and until)
                        .put(Voice.CLAP.ordinal, BACKBEATS and until)
                        .mix(Voice.SNARE.ordinal, normal = if (last) mask(8, 9, 10, 11) else 0, weak = if (at == 2) mask(12, 14) else 0)
                        .put(Voice.CLOSED_HAT.ordinal, EIGHTHS and until and crash.inv())
                        .mix(Voice.OPEN_HAT.ordinal, strong = crash)
                }
                SongBuilder.Section.CHORUS, SongBuilder.Section.OUTRO -> {
                    val cut = cuts[at % 2]
                    val (low, high) = runs[at % 2]
                    clean
                        .mix(ROW_CHORD, normal = cut.open and changes.inv(), strong = cut.strong or changes, weak = cut.pressed)
                        .mix(ROW_BASS, normal = (low or changes) and high.inv(), strong = high and changes.inv())
                        .put(Voice.KICK.ordinal, BEATS)
                        .mix(Voice.SNARE.ordinal, normal = BACKBEATS or if (last) mask(13, 14, 15) else 0, weak = if (at == 1) mask(7, 9) else 0)
                        .put(Voice.CLAP.ordinal, BACKBEATS)
                        .mix(Voice.OPEN_HAT.ordinal, normal = OFFBEATS, strong = crash)
                        .mix(Voice.CLOSED_HAT.ordinal, normal = BEATS and crash.inv(), weak = EIGHTHS.inv() and ALL_STEPS)
                }
                // サビのあとの一息。拍を半分の速さに感じさせて、ピアノを聴かせる。
                SongBuilder.Section.C_MELODY -> clean
                    .mix(ROW_CHORD, strong = changes or mask(8))
                    .mix(ROW_BASS, normal = mask(0, 8) or changes, strong = mask(14))
                    .put(Voice.KICK.ordinal, mask(0, 10))
                    .put(Voice.SNARE.ordinal, mask(8) or if (last) mask(12, 13, 14, 15) else 0)
                    .mix(Voice.CLOSED_HAT.ordinal, normal = BEATS and crash.inv(), weak = OFFBEATS)
                    .mix(Voice.OPEN_HAT.ordinal, strong = crash)
            }
        }
    }

    /** メロディは全部強く弾いて、伴奏の前に出す。 */
    fun sing(pattern: Pattern): Pattern = pattern.copy(
        leadAccents = pattern.leadBars.map { bar -> mask(bar.indices.filter { Pattern.isNote(bar[it]) }) }, leadGhosts = emptyList(),
    )

    /** 曲を終わらせる 2 小節。コードの変わり目だけを、ピアノも重ねて鳴らす。 */
    fun finish(going: Pattern, held: Pattern): Pair<Pattern, Pattern> {
        val (first, last) = RockBand.finish(going, held)
        return first.put(ROW_CHORD, going.changeSteps, Pattern.Level.ACCENT) to last.put(ROW_CHORD, 1, Pattern.Level.ACCENT)
    }
}
