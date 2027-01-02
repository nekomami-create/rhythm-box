package com.example.rhythmbox.core

import kotlin.random.Random

/**
 * 「打ち込み」の編曲。[PatternGenerator] が作ったリズムを、場面ごとの弾き方に置き換える。
 *
 * 光る音の細かい分散和音（[Accompaniment]）が左右に飛び回り、その下を 16 分のベースがうねる。
 * Bメロだけは光る音を止めて、刻みとせり上がる音で溜め、サビで全部そろえて戻す。
 *
 * コードは、弱く弾くと薄く伸び、強く弾くと歯切れよく鳴る。どちらでも、光る音が上で回る。
 * ふつうに弾くと、光る音は付かない。ベースは、強く弾くと 1 オクターブ上になる（[Bassline.hit]）。
 */
object DigitalBand {
    /** サビの、コードが弾くリズム（1・3 小節目と、2・4 小節目）。 */
    private val HOOKS = listOf(
        listOf(mask(0, 6, 12), mask(0, 6, 10)),
        listOf(mask(0, 3, 6, 12), mask(0, 6, 12, 14)),
        listOf(mask(0, 6, 8, 14), mask(0, 6, 8, 11)),
    )

    /** サビのベース。鳴らすところと、そのうち 1 オクターブ上げるところ。 */
    private val RUNS = listOf(
        ALL_STEPS to OFFBEATS,
        ALL_STEPS to (OFFBEATS or mask(7, 15)),
        mask(0, 2, 3, 4, 6, 7, 8, 10, 11, 12, 14, 15) to OFFBEATS,
    )

    /** Bメロの最後の、何も鳴らさないところの頭。 */
    private const val GAP = 14

    fun arrange(pattern: Pattern, section: SongBuilder.Section, random: Random): Pattern {
        val hooks = HOOKS.random(random)
        val (run, high) = RUNS.random(random)
        return pattern.eachBar { now, at, last ->
            val changes = now.changeSteps
            val clean = now.cleared()
            val crash = if (at == 0) 1 else 0
            when (section) {
                SongBuilder.Section.A_MELODY -> clean
                    .put(ROW_CHORD, changes, Pattern.Level.GHOST)
                    .mix(ROW_BASS, normal = mask(0, 3, 8, 11) or changes, strong = mask(6, 14))
                    .put(Voice.KICK.ordinal, if (at % 2 == 0) mask(0, 8) else mask(0, 8, 10))
                    .put(Voice.CLAP.ordinal, BACKBEATS, Pattern.Level.GHOST)
                    .mix(Voice.CLOSED_HAT.ordinal, normal = OFFBEATS, weak = BEATS)
                    .put(Voice.TOM.ordinal, if (last) mask(8) else 0, Pattern.Level.GHOST)
                SongBuilder.Section.B_MELODY -> {
                    val until = if (last) (1 shl GAP) - 1 else ALL_STEPS
                    val roll = if (at < 2) 0 else if (last) ALL_STEPS else EIGHTHS
                    clean
                        .put(ROW_CHORD, (changes or if (at < 2) mask(0, 6) else OFFBEATS or 1) and until)
                        .mix(ROW_BASS, normal = (EIGHTHS or changes) and until)
                        .put(Voice.KICK.ordinal, BEATS and until)
                        .put(Voice.CLAP.ordinal, if (at < 2) BACKBEATS else 0)
                        .put(Voice.SNARE.ordinal, roll and until, Pattern.Level.GHOST)
                        .put(Voice.CLOSED_HAT.ordinal, OFFBEATS and until)
                        .put(Voice.TOM.ordinal, mask(0, 8), Pattern.Level.ACCENT)
                }
                SongBuilder.Section.CHORUS, SongBuilder.Section.OUTRO -> clean
                    .put(ROW_CHORD, hooks[at % 2] or changes, Pattern.Level.ACCENT)
                    .mix(ROW_BASS, normal = run and high.inv(), strong = high)
                    .put(Voice.KICK.ordinal, BEATS)
                    .put(Voice.SNARE.ordinal, BACKBEATS or if (last) mask(13, 14, 15) else 0)
                    .put(Voice.CLAP.ordinal, BACKBEATS)
                    .mix(Voice.OPEN_HAT.ordinal, normal = OFFBEATS, strong = crash)
                    .mix(Voice.CLOSED_HAT.ordinal, normal = BEATS and crash.inv(), weak = EIGHTHS.inv() and ALL_STEPS)
                // サビのあとの一息。太鼓を減らし、光る音とベースだけを前に出す。
                SongBuilder.Section.C_MELODY -> clean
                    .put(ROW_CHORD, changes, Pattern.Level.GHOST)
                    .mix(ROW_BASS, normal = run and high.inv(), strong = high)
                    .put(Voice.KICK.ordinal, BEATS)
                    .put(Voice.CLAP.ordinal, if (at >= 2) BACKBEATS else 0)
                    .mix(Voice.CLOSED_HAT.ordinal, normal = OFFBEATS, weak = if (at >= 2) EIGHTHS.inv() and ALL_STEPS else 0)
                    .mix(Voice.OPEN_HAT.ordinal, strong = crash)
                    .put(Voice.TOM.ordinal, if (last) mask(8) else 0, Pattern.Level.GHOST)
            }
        }
    }
}
