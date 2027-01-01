package com.example.rhythmbox.core

import kotlin.random.Random

/**
 * ロックの編曲。[PatternGenerator] が作ったリズムに、ギター・ベース・シンバルの弾き方を付ける。
 *
 * ギターは 8 分で刻み続ける。弱く（[Pattern.Level.GHOST]）弾くと、弦を押さえた「ズクズク」になり、
 * ふつうに弾くと「ジャーン」と鳴る（[GuitarVoice]）。Aメロは押さえて刻み、Bメロは伸ばし、サビは鳴らしきる。
 */
object RockBand {
    private val EIGHTHS = mask(0, 2, 4, 6, 8, 10, 12, 14)

    /** 刻みの中で、押さえずに鳴らすところ（1〜4 小節目）。 */
    private val RIFFS = listOf(
        listOf(mask(0), mask(0, 6), mask(0), mask(0, 6, 12, 14)),
        listOf(mask(0, 6), mask(0, 6), mask(0, 6), mask(0, 6, 12)),
        listOf(mask(0), mask(0, 12, 14), mask(0), mask(0, 12, 14)),
    )

    /** ハードロックの刻み。8 分のところどころを、16 分 2 つに割る。 */
    private val GALLOPS = listOf(
        EIGHTHS or mask(3, 7, 11),
        EIGHTHS or mask(7, 15),
        EIGHTHS or mask(3, 11),
        EIGHTHS,
    )

    private fun mask(vararg steps: Int): Int = steps.fold(0) { bits, step -> bits or (1 shl step) }

    /** [pattern] の全小節を、[section] の弾き方にする。コードの変わり目は、必ず鳴らす。 */
    fun arrange(pattern: Pattern, section: SongBuilder.Section, hard: Boolean, random: Random): Pattern {
        val riff = RIFFS.random(random)
        val gallop = if (hard) GALLOPS.random(random) else EIGHTHS
        val chorus = section == SongBuilder.Section.CHORUS || section == SongBuilder.Section.OUTRO
        val long = section == SongBuilder.Section.B_MELODY
        return (0 until pattern.barCount).fold(pattern) { whole, bar ->
            val now = whole.at(bar)
            val at = bar % SongBuilder.BLOCK
            val changes = now.chords.fold(1) { bits, placed -> bits or (1 shl placed.step) }
            val open = changes or if (chorus) EIGHTHS else if (long) mask(0, 8) else riff[at]
            val hits = if (chorus) EIGHTHS or changes else if (long) open else gallop or open
            // 小節の最後が叩き込みなら、刻みは空けておく。
            val fill = at == SongBuilder.BLOCK - 1 && pattern.barCount > 1
            val beats = if (fill) EIGHTHS and 0xFFF else EIGHTHS
            val crash = if (at == 0 || chorus && at == 2) 1 else 0
            val offbeats = mask(2, 6, 10, 14)
            val hat = Voice.CLOSED_HAT.ordinal
            val openHat = Voice.OPEN_HAT.ordinal
            var next = now
                .withRow(ROW_CHORD, hits).withLevels(ROW_CHORD, 0, hits and open.inv())
                .withRow(ROW_BASS, EIGHTHS or changes).withLevels(ROW_BASS, 0, 0)
                .withRow(Voice.CLAP.ordinal, 0)
            next = if (chorus) {
                next.withRow(hat, 0).withRow(openHat, beats).withLevels(openHat, crash, offbeats)
            } else {
                val lift = if (at == 1 && !fill) 1 shl 14 else 0
                next.withRow(hat, beats and lift.inv() and crash.inv()).withLevels(hat, 0, offbeats)
                    .withRow(openHat, lift or crash).withLevels(openHat, crash, 0)
            }
            whole.withGrid(bar, next.gridAt(0))
        }
    }

    /** 曲を終わらせる 2 小節。コードの変わり目だけを鳴らし、頭にシンバルを入れる。 */
    fun finish(going: Pattern, held: Pattern): Pair<Pattern, Pattern> {
        val changes = going.chords.fold(1) { bits, placed -> bits or (1 shl placed.step) }
        val openHat = Voice.OPEN_HAT.ordinal
        return going.withRow(ROW_CHORD, changes).withLevels(ROW_CHORD, 0, 0)
            .withRow(ROW_BASS, changes).withLevels(ROW_BASS, 0, 0)
            .withRow(openHat, 1).withLevels(openHat, 1, 0)
            .withRow(Voice.CLOSED_HAT.ordinal, going.rowAt(Voice.CLOSED_HAT.ordinal) and 1.inv()) to
            held.withRow(openHat, 1).withLevels(openHat, 1, 0)
    }
}
