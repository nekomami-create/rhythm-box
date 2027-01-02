package com.example.rhythmbox.core

import kotlin.random.Random

/**
 * 「ボカロ」の編曲。[PatternGenerator] が作ったリズムを、場面ごとの弾き方に置き換える。
 *
 * Aメロはタイトなシンコペーションのギターと跳ねるベースで抑え、Bメロの最後で一瞬だけ全員が止まり、
 * サビは 4 つ打ちのダンスロックの上で歪んだギターと高音ピアノが跳ね、シンセボイスが突き抜ける。
 *
 * コードは、弱く弾くと弦を押さえた短い音、強く弾くとシンコペーションで跳ねるピアノが重なる（[Accompaniment]）。
 * ベースは、強く弾くと 1 オクターブ上へ跳ねる（[Bassline.hit]）。
 */
object VocaloidBand {
    /** サビのベース。鳴らすところと、そのうち 1 オクターブ上げるところ。 */
    private val RUNS = listOf(
        listOf(mask(0, 3, 6, 8, 11, 14) to mask(6, 14), mask(0, 2, 6, 8, 10, 14) to mask(6, 14)),
        listOf(mask(0, 3, 4, 7, 8, 11, 14) to mask(7, 14), mask(0, 3, 6, 8, 12, 14) to mask(6, 14)),
        listOf(mask(0, 2, 6, 8, 11, 14) to mask(6, 14), mask(0, 3, 6, 8, 10, 13, 14) to mask(6, 14)),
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
                SongBuilder.Section.A_MELODY -> {
                    val punch = if (last) mask(12, 14) else 0
                    val muted = (if (last) mask(0, 3, 6, 8) else mask(0, 3, 6, 8, 11, 14)) and changes.inv() and punch.inv()
                    val bass = if (last) mask(0, 6, 12, 14) else if (at % 2 == 0) mask(0, 3, 8, 10) else mask(0, 6, 8, 11, 14)
                    clean
                        .mix(ROW_CHORD, normal = changes or punch, weak = muted)
                        .mix(ROW_BASS, normal = (bass or changes) and mask(6, 14).inv(), strong = (bass and mask(6, 14)) and changes.inv())
                        .put(Voice.KICK.ordinal, if (last) mask(0, 8, 12, 14) else if (at % 2 == 0) mask(0, 4, 8, 12) else mask(0, 4, 6, 8, 12))
                        .mix(Voice.SNARE.ordinal, normal = (if (last) mask(4, 12, 14, 15) else 0), weak = mask(9, 15))
                        .put(Voice.RIM.ordinal, if (last) 0 else BACKBEATS)
                        .mix(Voice.CLOSED_HAT.ordinal, normal = OFFBEATS and crash.inv(), weak = BEATS and crash.inv())
                        .mix(Voice.OPEN_HAT.ordinal, strong = crash)
                }
                SongBuilder.Section.B_MELODY -> {
                    val until = if (last) (1 shl GAP) - 1 else ALL_STEPS
                    val strong = if (at >= 2) (mask(0, 3, 6, 8, 11, 14) or changes) and until else 0
                    val normal = if (at < 2) (changes or mask(6, 12)) and until else 0
                    val weak = if (at < 2) (EIGHTHS and (changes or mask(6, 12)).inv()) and until else 0
                    val snareNormal = (BACKBEATS or if (last) mask(8, 10, 12, 13) else if (at == 2) mask(14, 15) else 0) and until
                    clean
                        .mix(ROW_CHORD, normal = normal, strong = strong, weak = weak)
                        .mix(ROW_BASS, normal = (mask(0, 3, 6, 8, 10, 12) or changes) and until)
                        .put(Voice.KICK.ordinal, BEATS and until)
                        .mix(Voice.SNARE.ordinal, normal = snareNormal, weak = if (at == 1) mask(7, 9) else 0)
                        .put(Voice.TOM.ordinal, if (last) mask(11, 13) and until else 0)
                        .mix(Voice.OPEN_HAT.ordinal, normal = OFFBEATS and until and crash.inv(), strong = crash)
                }
                SongBuilder.Section.CHORUS, SongBuilder.Section.OUTRO -> {
                    val (low, high) = runs[at % 2]
                    val hits = mask(0, 3, 6, 8, 11, 14) or changes
                    clean
                        .mix(ROW_CHORD, strong = hits)
                        .mix(ROW_BASS, normal = (low or changes) and high.inv(), strong = high and changes.inv())
                        .put(Voice.KICK.ordinal, if (at % 2 == 0) mask(0, 4, 6, 8, 12) else mask(0, 4, 8, 12, 14))
                        .mix(Voice.SNARE.ordinal, normal = BACKBEATS or if (last) mask(10, 12, 13, 14, 15) else 0, weak = mask(7, 9))
                        .put(Voice.TOM.ordinal, if (last) mask(11, 14) else 0)
                        .mix(Voice.OPEN_HAT.ordinal, normal = OFFBEATS and crash.inv(), strong = crash)
                        .mix(Voice.CLOSED_HAT.ordinal, normal = BEATS and crash.inv(), weak = mask(3, 7, 11, 15))
                }
                // 落ちサビ風。拍を半分に感じさせて、シンセボイスと跳ねるピアノを前に出す。
                SongBuilder.Section.C_MELODY -> clean
                    .mix(ROW_CHORD, strong = changes or mask(6))
                    .mix(ROW_BASS, normal = mask(0, 8) or changes, strong = mask(14) and changes.inv())
                    .put(Voice.KICK.ordinal, mask(0, 10))
                    .put(Voice.RIM.ordinal, if (last) 0 else mask(8))
                    .put(Voice.SNARE.ordinal, if (last) mask(8, 12, 13, 14, 15) else 0)
                    .mix(Voice.CLOSED_HAT.ordinal, normal = OFFBEATS and crash.inv())
                    .mix(Voice.OPEN_HAT.ordinal, strong = crash)
            }
        }
    }

    /** メロディは全部強く弾いて、歪んだギターと跳ねるピアノの前に出す。 */
    fun sing(pattern: Pattern): Pattern = pattern.copy(
        leadAccents = pattern.leadBars.map { bar -> mask(bar.indices.filter { Pattern.isNote(bar[it]) }) },
        leadGhosts = emptyList(),
    )

    /** 曲を終わらせる 2 小節。パワーコードとシンバルで締める。 */
    fun finish(going: Pattern, held: Pattern): Pair<Pattern, Pattern> = RockBand.finish(going, held)
}
