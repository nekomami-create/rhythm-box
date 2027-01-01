package com.example.rhythmbox.web

import com.example.rhythmbox.core.Instrument
import com.example.rhythmbox.core.STEPS_PER_BAR
import com.example.rhythmbox.core.Song
import com.example.rhythmbox.core.StringKnob
import com.example.rhythmbox.core.StringKnobs
import com.example.rhythmbox.core.StringSound
import com.example.rhythmbox.core.ToneSynth
import com.example.rhythmbox.core.of
import kotlin.math.pow

/** 「弦」画面。つまみの位置は [Song.strings] に入る。 */
internal object StringScreen : KnobScreen(
    "strings",
    listOf(
        patchOf(StringSound.GUITAR, Instrument.CHORD, 52, guitarPhrase()),
        patchOf(
            StringSound.BASS, Instrument.BASS, 28,
            Phrase(
                104,
                *listOf(33, 29, 36, 31).flatMapIndexed { bar, root ->
                    val at = bar * STEPS_PER_BAR
                    listOf(
                        Hit(at, 3, .95f, root), Hit(at + 4, 1, .6f, root), Hit(at + 6, 2, .8f, root + 12),
                        Hit(at + 8, 3, .9f, root + 7), Hit(at + 12, 2, .8f, root + 12), Hit(at + 14, 2, .7f, root + 7),
                    )
                }.toTypedArray(),
            ),
        ),
        patchOf(
            StringSound.KOTO, Instrument.LEAD, 60,
            Phrase(
                92,
                Hit(0, 8, .9f, 69), Hit(4, 6, .7f, 70), Hit(8, 8, .85f, 74), Hit(12, 4, .7f, 77), Hit(14, 2, .6f, 74),
                Hit(16, 6, .85f, 70), Hit(20, 4, .7f, 69), Hit(24, 8, .8f, 65), Hit(30, 2, .6f, 65), Hit(32, 3, .8f, 62),
                Hit(34, 3, .65f, 65), Hit(36, 3, .7f, 69), Hit(38, 3, .75f, 70), Hit(40, 8, .9f, 74),
                Hit(48, 14, .9f, 50, 57, 62, 69, 74),
            ),
        ),
        patchOf(
            StringSound.HARP, Instrument.LEAD, 60,
            Phrase(
                100,
                *listOf(
                    listOf(48, 55, 60, 64, 67, 71, 74, 79), listOf(45, 52, 60, 64, 67, 72, 76, 79),
                    listOf(41, 53, 57, 60, 64, 69, 72, 76), listOf(43, 50, 59, 62, 65, 67, 71, 74),
                ).flatMapIndexed { bar, notes ->
                    notes.mapIndexed { i, midi -> Hit(bar * STEPS_PER_BAR + i, 12, if (i == 0) .9f else .6f + i * .03f, midi) } +
                        Hit(bar * STEPS_PER_BAR + 10, 6, .6f, notes[6]) + Hit(bar * STEPS_PER_BAR + 12, 4, .55f, notes[5])
                }.toTypedArray(),
            ),
        ),
    ),
    StringKnob.entries.map { Knob(it.name.lowercase(), it.label, rangeOf(it)) },
) {
    override fun read(song: Song, patch: Int): List<Float> = positions(song.strings.of(StringSound.entries[patch]))

    override fun write(song: Song, patch: Int, values: List<Float>): Song {
        val knobs = StringKnob.entries.fold(StringKnobs()) { acc, knob -> acc.with(knob, values[knob.ordinal]) }
        return song.copy(strings = song.strings + (StringSound.entries[patch] to knobs))
    }

    /** 弦を使っていない曲でも、先に音を試して作れる。 */
    override val live: Boolean get() = !FmPlayer.failed

    override val note: String
        get() = if (song.usesStrings) "つまみの位置は、開いている曲に保存されます。鑑賞モードの弦の音も、同じ音になります。"
        else "開いている曲は、弦の音を使っていません。「弦」を押すと、コードがギター、ベースが弦のベースに変わります。"

    /** 弾く瞬間の弦の形。硬い物で弾くほど、角がとがる。 */
    override fun stillWave(count: Int): FloatArray {
        val knobs = song.strings.of(StringSound.entries[chosen])
        val place = 0.02 * 25.0.pow(knobs.place.toDouble())
        val round = 0.10 * (1 - knobs.pick)
        fun height(x: Double) = (if (x < place) x / place else (1 - x) / (1 - place)).coerceAtLeast(0.0)
        return FloatArray(count) {
            val x = it / (count - 1.0)
            // 両端は留まっているので、端に近いほど丸める幅を狭める。
            val width = minOf(round, x, 1 - x)
            val y = (0..ROUND_STEPS).sumOf { k -> height(x + width * (2.0 * k / ROUND_STEPS - 1)) } / (ROUND_STEPS + 1)
            (y * 1.9 - 0.95).toFloat()
        }
    }

    private const val ROUND_STEPS = 12
}

/** 1 音ずつ弾く 2 小節と、かき鳴らす 2 小節。 */
private fun guitarPhrase(): Phrase {
    val am = intArrayOf(45, 52, 57, 60, 64)
    val f = intArrayOf(41, 53, 57, 60, 65)
    val c = intArrayOf(48, 52, 55, 60, 64)
    val g = intArrayOf(43, 50, 55, 59, 67)
    val picked = listOf(am, f).flatMapIndexed { bar, chord ->
        listOf(0, 2, 3, 4, 3, 2, 4, 3).mapIndexed { i, string ->
            Hit(bar * STEPS_PER_BAR + i * 2, if (i == 0) 15 else 6, if (i == 0) .9f else .65f, chord[string])
        }
    }
    val strummed = listOf(c, g).flatMapIndexed { bar, chord ->
        val at = (bar + 2) * STEPS_PER_BAR
        listOf(
            Hit(at, 4, .85f, *chord), Hit(at + 4, 2, .6f, *chord), Hit(at + 6, 4, .7f, *chord.reversedArray()),
            Hit(at + 10, 2, .6f, *chord.reversedArray()), Hit(at + 12, 2, .8f, *chord), Hit(at + 14, 2, .6f, *chord.reversedArray()),
        )
    }
    return Phrase(96, *(picked + strummed).toTypedArray())
}

private fun positions(knobs: StringKnobs): List<Float> = StringKnob.entries.map { knobs[it] }

private fun patchOf(sound: StringSound, part: Instrument, lowest: Int, phrase: Phrase) =
    Patch(sound.label, ToneSynth.Waveform.Strings(sound), part, lowest, positions(sound.knobs), phrase)

private fun rangeOf(knob: StringKnob): String = when (knob) {
    StringKnob.PLACE -> "端 ⇔ 真ん中"
    StringKnob.PICK -> "指 ⇔ つめ"
    StringKnob.RING -> "ボッ ⇔ 長い"
    StringKnob.FRESH -> "古い ⇔ 新しい"
    StringKnob.STIFF -> "しなる ⇔ 針金"
    StringKnob.BODY -> "小さい ⇔ 大きい"
}
