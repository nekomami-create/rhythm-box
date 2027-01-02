package com.example.rhythmbox.core

import kotlin.random.Random

/**
 * 「ボカロ」の編曲。[PatternGenerator] が作ったリズムを、場面ごとの弾き方に置き換える。
 *
 * Aメロは押さえて刻む歪んだギターと細かい生ドラムで走り、Bメロの最後で一瞬だけ全員が止まり、
 * サビは鳴らしきる歪んだギターの上で高速のピアノが 16 分で駆け抜け、ベースも動き回る。
 *
 * コードは、弱く弾くと弦を押さえた短い音、強く弾くと 16 分の高速ピアノが重なる（[Accompaniment]）。
 * ベースは、強く弾くと 1 オクターブ上へ跳ねる（[Bassline.hit]）。
 */
object VocaloidBand {
    /** サビのベース。鳴らすところと、そのうち 1 オクターブ上げるところ。 */
    private val RUNS = listOf(
        listOf(mask(0, 2, 4, 6, 8, 10, 12, 14) to mask(6, 14), mask(0, 3, 6, 8, 11, 14) to mask(6, 14)),
        listOf(mask(0, 2, 3, 6, 8, 10, 12, 14) to mask(7, 15), mask(0, 2, 4, 6, 8, 10, 11, 14) to mask(6, 14)),
        listOf(mask(0, 3, 4, 7, 8, 10, 12, 14) to mask(6, 14), mask(0, 2, 4, 6, 8, 10, 13, 14) to mask(6, 14)),
    )

    /** Bメロの最後の、何も鳴らさないところの頭。 */
    private const val GAP = 14

    fun arrange(pattern: Pattern, section: SongBuilder.Section, random: Random): Pattern {
        val runs = RUNS.random(random)
        return pattern.eachBar { now, at, last ->
            val changes = now.changeSteps
            val clean = now.cleared()
            val crash = if (at == 0 || (section == SongBuilder.Section.CHORUS || section == SongBuilder.Section.OUTRO) && at == 2) 1 else 0
            when (section) {
                SongBuilder.Section.A_MELODY -> clean
                    .mix(ROW_CHORD, normal = changes, weak = EIGHTHS and changes.inv())
                    .mix(ROW_BASS, normal = (EIGHTHS or changes) and mask(6, 14).inv(), strong = mask(6, 14) and changes.inv())
                    .put(Voice.KICK.ordinal, if (at % 2 == 0) mask(0, 6, 8, 10) else mask(0, 6, 10, 14))
                    .mix(Voice.SNARE.ordinal, normal = BACKBEATS, weak = if (at % 2 == 1) mask(7, 15) else mask(9))
                    .mix(Voice.CLOSED_HAT.ordinal, normal = EIGHTHS and crash.inv(), weak = mask(3, 7, 11, 15))
                    .mix(Voice.OPEN_HAT.ordinal, strong = crash)
                SongBuilder.Section.B_MELODY -> {
                    val until = if (last) (1 shl GAP) - 1 else ALL_STEPS
                    val strong = if (at >= 2) (EIGHTHS or changes) and until else 0
                    val normal = if (at < 2) (changes or mask(8)) and until else 0
                    val weak = if (at < 2) (EIGHTHS and (changes or mask(8)).inv()) and until else 0
                    val snareNormal = (BACKBEATS or if (last) mask(8, 10, 12, 13) else if (at == 2) mask(14, 15) else 0) and until
                    clean
                        .mix(ROW_CHORD, normal = normal, strong = strong, weak = weak)
                        .mix(ROW_BASS, normal = (EIGHTHS or changes) and until)
                        .put(Voice.KICK.ordinal, BEATS and until)
                        .mix(Voice.SNARE.ordinal, normal = snareNormal, weak = if (at == 1) mask(7, 9) else 0)
                        .put(Voice.TOM.ordinal, if (last) mask(11, 13) and until else 0)
                        .mix(Voice.CLOSED_HAT.ordinal, normal = EIGHTHS and until and crash.inv())
                        .mix(Voice.OPEN_HAT.ordinal, strong = crash)
                }
                SongBuilder.Section.CHORUS, SongBuilder.Section.OUTRO -> {
                    val (low, high) = runs[at % 2]
                    clean
                        .mix(ROW_CHORD, strong = EIGHTHS or changes)
                        .mix(ROW_BASS, normal = (low or changes) and high.inv(), strong = high and changes.inv())
                        .put(Voice.KICK.ordinal, if (at % 2 == 0) mask(0, 3, 6, 8, 10, 14) else mask(0, 4, 6, 8, 11, 14))
                        .mix(Voice.SNARE.ordinal, normal = BACKBEATS or if (last) mask(13, 14, 15) else 0, weak = mask(7, 9))
                        .put(Voice.TOM.ordinal, if (last) mask(11, 12) else 0)
                        .mix(Voice.OPEN_HAT.ordinal, normal = BEATS and crash.inv(), strong = crash, weak = OFFBEATS)
                }
                // サビのあとの一息。拍を半分に感じさせ、高速ピアノとパワーコードを聴かせる。
                SongBuilder.Section.C_MELODY -> clean
                    .mix(ROW_CHORD, strong = changes)
                    .mix(ROW_BASS, normal = mask(0, 8) or changes, strong = mask(14) and changes.inv())
                    .put(Voice.KICK.ordinal, mask(0, 10))
                    .put(Voice.SNARE.ordinal, mask(8) or if (last) mask(12, 13, 14, 15) else 0)
                    .mix(Voice.CLOSED_HAT.ordinal, normal = EIGHTHS and crash.inv())
                    .mix(Voice.OPEN_HAT.ordinal, strong = crash)
            }
        }
    }

    /** メロディは全部強く弾いて、歪んだギターと高速ピアノの前に出す。 */
    fun sing(pattern: Pattern): Pattern = pattern.copy(
        leadAccents = pattern.leadBars.map { bar -> mask(bar.indices.filter { Pattern.isNote(bar[it]) }) },
        leadGhosts = emptyList(),
    )

    /** 曲を終わらせる 2 小節。パワーコードとシンバルで締める。 */
    fun finish(going: Pattern, held: Pattern): Pair<Pattern, Pattern> = RockBand.finish(going, held)
}
