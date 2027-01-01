package com.example.rhythmbox.web

import com.example.rhythmbox.core.EdmKnob
import com.example.rhythmbox.core.EdmKnobs
import com.example.rhythmbox.core.EdmSound
import com.example.rhythmbox.core.Instrument
import com.example.rhythmbox.core.STEPS_PER_BAR
import com.example.rhythmbox.core.Song
import com.example.rhythmbox.core.SoundSet
import com.example.rhythmbox.core.ToneSynth
import com.example.rhythmbox.core.of
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

/** EDM の楽器。つまみの位置は [Song.edm] に入る。 */
internal object EdmBank : Bank(
    "EDM",
    SoundSet.EDM,
    listOf(
        patchOf("シンセ", EdmSound.CHORD, Instrument.CHORD, 48, hooks(listOf(listOf(57, 60, 64), listOf(53, 57, 60), listOf(60, 64, 67), listOf(55, 59, 62)))),
        patchOf("リード", EdmSound.LEAD, Instrument.LEAD, 65, hooks(listOf(listOf(76), listOf(77), listOf(79), listOf(74)))),
        patchOf(
            "プラック", EdmSound.PLUCK, Instrument.LEAD, 65,
            Phrase(
                126,
                *listOf(listOf(69, 72, 76, 81), listOf(65, 69, 72, 77), listOf(72, 76, 79, 84), listOf(67, 71, 74, 79)).flatMapIndexed { bar, notes ->
                    List(STEPS_PER_BAR) { Hit(bar * STEPS_PER_BAR + it, 1, .9f, notes[listOf(0, 1, 2, 3, 2, 1)[it % 6]]) }
                }.toTypedArray(),
            ),
        ),
        patchOf("ベース", EdmSound.BASS, Instrument.BASS, 28, hooks(listOf(listOf(33), listOf(29), listOf(36), listOf(31)))),
    ),
    EdmKnob.entries.map { Knob(it.name.lowercase(), it.label, rangeOf(it)) },
) {
    override fun read(song: Song, patch: Int): List<Float> = positions(song.edm.of(EdmSound.entries[patch]))

    override fun write(song: Song, patch: Int, values: List<Float>): Song {
        val knobs = EdmKnob.entries.fold(EdmKnobs()) { acc, knob -> acc.with(knob, values[knob.ordinal]) }
        return song.copy(edm = song.edm + (EdmSound.entries[patch] to knobs))
    }

    /** ノコギリ波。明るいほど角が立ち、厚いほど、ずれた波が重なる。 */
    override fun stillWave(song: Song, patch: Int, count: Int): FloatArray {
        val knobs = song.edm.of(EdmSound.entries[patch])
        val harmonics = (3 * 8.0.pow(knobs.bright.toDouble())).toInt()
        val apart = 0.05 * knobs.wide
        return FloatArray(count) {
            val turn = it * 6 * PI / (count - 1)
            var sum = 0.0
            for (k in 1..harmonics) for (side in -1..1) sum += sin(k * turn * (1 + side * apart)) / k / 3
            (sum * 0.6).toFloat()
        }
    }
}

/** 盛り上がりのリズムで、1 小節に 1 つずつ [bars] を弾く。 */
private fun hooks(bars: List<List<Int>>): Phrase = Phrase(
    126,
    *bars.flatMapIndexed { bar, notes ->
        val steps = if (bar % 2 == 0) listOf(0, 3, 6, 8, 11, 14, 16) else listOf(0, 3, 6, 10, 12, 14, 16)
        steps.zipWithNext { from, until -> Hit(bar * STEPS_PER_BAR + from, until - from, 1f, *notes.toIntArray()) }
    }.toTypedArray(),
)

private fun positions(knobs: EdmKnobs): List<Float> = EdmKnob.entries.map { knobs[it] }

private fun patchOf(label: String, sound: EdmSound, part: Instrument, lowest: Int, phrase: Phrase) =
    Patch(label, ToneSynth.Waveform.Edm(sound), part, lowest, positions(sound.knobs), phrase)

private fun rangeOf(knob: EdmKnob): String = when (knob) {
    EdmKnob.BRIGHT -> "こもる ⇔ 明るい"
    EdmKnob.WIDE -> "細い ⇔ 分厚い"
    EdmKnob.LENGTH -> "短い ⇔ 長い"
    EdmKnob.PUMP -> "なし ⇔ 激しい"
    EdmKnob.ECHO -> "なし ⇔ 何度も"
    EdmKnob.ROOM -> "なし ⇔ 広い"
}
