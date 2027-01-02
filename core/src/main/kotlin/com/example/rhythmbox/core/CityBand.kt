package com.example.rhythmbox.core

import kotlin.random.Random

/**
 * 「シティポップ」の編曲。[PatternGenerator] が作ったリズムを、場面ごとの弾き方に置き換える。
 *
 * Aメロはリムと軽いカッティング、跳ねるベースで夜らしく抑え、Bメロで 16 分のギターとドラムが動き出し、
 * サビは 16 分のカッティングギターとスラップ風のベース、きらっとしたエレピ、後ろで薄く伸びるシンセがそろう。
 *
 * コードは、強く弾くとエレピが重なり、変わり目では後ろで薄いシンセが伸びる（[Accompaniment]）。
 * 弱く弾くと、弦を押さえた「チャッ」という短い音になる（[SoundSet.pressed]）。
 * ベースは、強く弾くと 1 オクターブ上へ跳ね、弱く弾くと親指で軽く叩いた音になる（[Bassline.hit]）。
 */
object CityBand {
    /** サビのカッティングギター。ふつうに鳴らすところ、エレピを重ねるところ、押さえて切るところ。 */
    private class Cut(val open: Int, val strong: Int, val pressed: Int)

    /** ベースのパターン。親指の低い音、1 オクターブ上へ跳ねる音、軽く叩く音。 */
    private class Slap(val thumb: Int, val pop: Int, val ghost: Int)

    /** 1・3 小節目と、2・4 小節目。 */
    private val CUTS = listOf(
        listOf(
            Cut(mask(3, 14), mask(0, 10), mask(2, 4, 5, 6, 8, 12, 13, 15)),
            Cut(mask(3, 11), mask(0, 6), mask(2, 4, 5, 8, 9, 12, 14, 15)),
        ),
        listOf(
            Cut(mask(7, 14), mask(0, 3), mask(2, 4, 6, 8, 9, 10, 12, 13)),
            Cut(mask(3, 14), mask(0, 8), mask(2, 4, 5, 6, 10, 11, 12, 15)),
        ),
        listOf(
            Cut(mask(6, 11), mask(0, 14), mask(2, 4, 5, 8, 9, 12, 13, 15)),
            Cut(mask(3, 10), mask(0, 14), mask(2, 4, 5, 6, 8, 11, 12, 13)),
        ),
    )

    private val SLAPS = listOf(
        listOf(
            Slap(mask(0, 3, 8, 10), mask(6, 14), mask(5, 7, 13)),
            Slap(mask(0, 3, 8, 12), mask(6, 10, 14), mask(5, 13)),
        ),
        listOf(
            Slap(mask(0, 4, 8, 11), mask(2, 6, 14), mask(5, 9, 13)),
            Slap(mask(0, 3, 8, 10), mask(6, 14), mask(4, 7, 13)),
        ),
        listOf(
            Slap(mask(0, 3, 7, 8, 11), mask(6, 14), mask(5, 12, 13)),
            Slap(mask(0, 3, 8, 12), mask(6, 11, 14), mask(5, 9, 15)),
        ),
    )

    fun arrange(pattern: Pattern, section: SongBuilder.Section, random: Random): Pattern {
        val cuts = CUTS.random(random)
        val slaps = SLAPS.random(random)
        return pattern.eachBar { now, at, last ->
            val changes = now.changeSteps
            val clean = now.cleared()
            val crash = if (at == 0) 1 else 0
            when (section) {
                SongBuilder.Section.A_MELODY -> clean
                    .mix(ROW_CHORD, strong = changes, weak = if (at % 2 == 0) mask(6, 12, 14) else mask(4, 6, 12, 14))
                    .mix(
                        ROW_BASS,
                        normal = (mask(0, 3, 8, 10) or changes) and (if (at % 2 == 1) mask(6, 14) else mask(14)).inv(),
                        strong = (if (at % 2 == 1) mask(6, 14) else mask(14)) and changes.inv(),
                        weak = mask(5, 13) and changes.inv(),
                    )
                    .put(Voice.KICK.ordinal, if (at % 2 == 0) mask(0, 7, 10) else mask(0, 6, 10))
                    .put(Voice.RIM.ordinal, BACKBEATS)
                    .mix(Voice.SNARE.ordinal, weak = if (at % 2 == 1) mask(7, 9) else mask(15))
                    .mix(Voice.OPEN_HAT.ordinal, normal = if (at % 2 == 1) mask(14) else 0)
                    .mix(
                        Voice.CLOSED_HAT.ordinal,
                        normal = EIGHTHS and (if (at % 2 == 1) mask(14) else 0).inv(),
                        weak = EIGHTHS.inv() and ALL_STEPS,
                    )
                SongBuilder.Section.B_MELODY -> {
                    val openMask = if (!last) mask(14) else 0
                    clean
                        .mix(ROW_CHORD, normal = mask(3, 14) and changes.inv(), strong = changes or mask(8), weak = mask(2, 4, 6, 10, 12, 13))
                        .mix(
                            ROW_BASS,
                            normal = (mask(0, 3, 8, 11) or changes) and mask(6, 14).inv(),
                            strong = mask(6, 14) and changes.inv(),
                            weak = mask(5, 13) and changes.inv(),
                        )
                        .put(Voice.KICK.ordinal, if (at % 2 == 0) mask(0, 6, 8, 10) else mask(0, 6, 10, 14))
                        .mix(Voice.SNARE.ordinal, normal = BACKBEATS or if (last) mask(14, 15) else 0, weak = mask(7, 9))
                        .put(Voice.CLAP.ordinal, if (at >= 2) BACKBEATS else 0)
                        .put(Voice.TOM.ordinal, if (last) mask(13) else 0)
                        .mix(Voice.OPEN_HAT.ordinal, normal = openMask, strong = crash)
                        .mix(
                            Voice.CLOSED_HAT.ordinal,
                            normal = EIGHTHS and crash.inv() and openMask.inv(),
                            weak = EIGHTHS.inv() and ALL_STEPS,
                        )
                }
                SongBuilder.Section.CHORUS, SongBuilder.Section.OUTRO -> {
                    val cut = cuts[at % 2]
                    val slap = slaps[at % 2]
                    val openMask = mask(6, 14)
                    clean
                        .mix(ROW_CHORD, normal = cut.open and changes.inv(), strong = cut.strong or changes, weak = cut.pressed)
                        .mix(
                            ROW_BASS,
                            normal = (slap.thumb or changes) and slap.pop.inv(),
                            strong = slap.pop and changes.inv(),
                            weak = slap.ghost and changes.inv(),
                        )
                        .put(Voice.KICK.ordinal, if (at % 2 == 0) mask(0, 4, 8, 10, 12) else mask(0, 4, 8, 12))
                        .mix(
                            Voice.SNARE.ordinal,
                            normal = BACKBEATS or if (last) mask(14, 15) else 0,
                            weak = if (at % 2 == 0) mask(7, 9) else mask(9, 15),
                        )
                        .put(Voice.CLAP.ordinal, BACKBEATS)
                        .put(Voice.TOM.ordinal, if (last) mask(13) else 0)
                        .mix(Voice.OPEN_HAT.ordinal, normal = openMask, strong = crash)
                        .mix(
                            Voice.CLOSED_HAT.ordinal,
                            normal = EIGHTHS and crash.inv() and openMask.inv(),
                            weak = EIGHTHS.inv() and ALL_STEPS,
                        )
                }
                // サビのあとの一息。リムと薄めのカッティングに戻して、エレピとシンセを聴かせる。
                SongBuilder.Section.C_MELODY -> clean
                    .mix(ROW_CHORD, strong = changes or mask(10), weak = mask(4, 12, 14))
                    .mix(
                        ROW_BASS,
                        normal = (mask(0, 8, 10) or changes) and mask(6, 14).inv(),
                        strong = mask(6, 14) and changes.inv(),
                        weak = mask(5) and changes.inv(),
                    )
                    .put(Voice.KICK.ordinal, mask(0, 10))
                    .put(Voice.RIM.ordinal, BACKBEATS)
                    .put(Voice.SNARE.ordinal, if (last) mask(12, 14, 15) else 0)
                    .mix(Voice.OPEN_HAT.ordinal, strong = crash)
                    .mix(Voice.CLOSED_HAT.ordinal, normal = EIGHTHS and crash.inv(), weak = mask(3, 7, 11, 15))
            }
        }
    }

    /** メロディは全部強く弾いて、伴奏の前に出す。 */
    fun sing(pattern: Pattern): Pattern = pattern.copy(
        leadAccents = pattern.leadBars.map { bar -> mask(bar.indices.filter { Pattern.isNote(bar[it]) }) },
        leadGhosts = emptyList(),
    )

    /** 曲を終わらせる 2 小節。コードの変わり目を、エレピとシンセも重ねて鳴らす。 */
    fun finish(going: Pattern, held: Pattern): Pair<Pattern, Pattern> {
        val (first, last) = RockBand.finish(going, held)
        return first.put(ROW_CHORD, going.changeSteps, Pattern.Level.ACCENT) to last.put(ROW_CHORD, 1, Pattern.Level.ACCENT)
    }
}
