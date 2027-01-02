package com.example.rhythmbox.core

import kotlin.random.Random

/**
 * 「バラード」の編曲。[PatternGenerator] が作ったリズムを、場面ごとの弾き方に置き換える。
 *
 * Aメロはピアノだけ、Bメロでベースが入り、サビで生ドラムとストリングスが加わって広がる。
 *
 * コードは、強く弾くとストリングスが重なって広がる（[Accompaniment]）。
 */
object BalladBand {
    fun arrange(pattern: Pattern, section: SongBuilder.Section, @Suppress("UNUSED_PARAMETER") random: Random): Pattern =
        pattern.eachBar { now, at, last ->
            val changes = now.changeSteps
            val clean = now.cleared()
            val crash = if (at == 0 || (section == SongBuilder.Section.CHORUS || section == SongBuilder.Section.OUTRO) && at == 2) 1 else 0
            when (section) {
                // ピアノだけ。ベースもドラムも鳴らさない。
                SongBuilder.Section.A_MELODY -> clean
                    .mix(ROW_CHORD, normal = changes, weak = if (at % 2 == 0) mask(6, 10, 14) else mask(8, 14))
                // ベースが入る。ドラムはまだ鳴らさない。
                SongBuilder.Section.B_MELODY -> clean
                    .mix(ROW_CHORD, normal = changes or mask(8), weak = mask(4, 12))
                    .mix(ROW_BASS, normal = changes or mask(8), weak = if (at % 2 == 1) mask(14) else 0)
                // 生ドラムとストリングスが加わる。
                SongBuilder.Section.CHORUS, SongBuilder.Section.OUTRO -> {
                    val openMask = if (!last && at % 2 == 1) mask(14) else 0
                    clean
                        .mix(ROW_CHORD, strong = changes, weak = mask(4, 8, 12) and changes.inv())
                        .mix(ROW_BASS, normal = changes or if (at % 2 == 0) mask(6, 8, 14) else mask(8, 10, 14))
                        .put(Voice.KICK.ordinal, if (at % 2 == 0) mask(0, 6, 10) else mask(0, 6, 8, 14))
                        .mix(Voice.SNARE.ordinal, normal = BACKBEATS or if (last) mask(14) else 0, weak = if (at % 2 == 1) mask(7, 15) else 0)
                        .put(Voice.TOM.ordinal, if (last) mask(13, 15) else 0)
                        .mix(Voice.OPEN_HAT.ordinal, normal = openMask, strong = crash)
                        .mix(
                            Voice.CLOSED_HAT.ordinal,
                            normal = EIGHTHS and crash.inv() and openMask.inv(),
                            weak = mask(3, 7, 11, 15),
                        )
                }
                // サビのあとの静かな橋渡し。リムと薄いストリングスで余韻を残す。
                SongBuilder.Section.C_MELODY -> clean
                    .mix(ROW_CHORD, strong = changes, weak = mask(8) and changes.inv())
                    .mix(ROW_BASS, normal = changes or mask(8))
                    .put(Voice.KICK.ordinal, mask(0, 10))
                    .put(Voice.RIM.ordinal, BACKBEATS)
                    .put(Voice.SNARE.ordinal, if (last) mask(12, 14, 15) else 0)
                    .mix(Voice.CLOSED_HAT.ordinal, normal = EIGHTHS and crash.inv())
                    .mix(Voice.OPEN_HAT.ordinal, strong = crash)
            }
        }

    /** メロディは全部強く弾いて、ピアノやストリングスの前に出す。 */
    fun sing(pattern: Pattern, @Suppress("UNUSED_PARAMETER") section: SongBuilder.Section): Pattern = pattern.copy(
        leadAccents = pattern.leadBars.map { bar -> mask(bar.indices.filter { Pattern.isNote(bar[it]) }) },
        leadGhosts = emptyList(),
    )

    /** 曲を終わらせる 2 小節。ピアノ・ベース・ストリングス・シンバルで締める。 */
    fun finish(going: Pattern, held: Pattern): Pair<Pattern, Pattern> {
        val (first, last) = RockBand.finish(going, held)
        return first.put(ROW_CHORD, going.changeSteps, Pattern.Level.ACCENT) to last.put(ROW_CHORD, 1, Pattern.Level.ACCENT)
    }
}
