package com.example.rhythmbox.web

import com.example.rhythmbox.core.GuitarKnob
import com.example.rhythmbox.core.GuitarKnobs
import com.example.rhythmbox.core.GuitarSound
import com.example.rhythmbox.core.Instrument
import com.example.rhythmbox.core.STEPS_PER_BAR
import com.example.rhythmbox.core.Song
import com.example.rhythmbox.core.SoundSet
import com.example.rhythmbox.core.ToneSynth
import com.example.rhythmbox.core.of
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh

/** ロックの楽器。つまみの位置は [Song.guitars] に入る。 */
internal object GuitarBank : Bank(
    "ロック",
    SoundSet.GUITAR,
    listOf(
        patchOf("ギター", GuitarSound.POWER, Instrument.CHORD, 40, riff(126, listOf(45, 41, 48, 43), listOf(0, 6), listOf(4, 8, 10, 12, 14))),
        patchOf("ヘヴィ", GuitarSound.HEAVY, Instrument.CHORD, 40, riff(132, listOf(40, 43, 41, 40), listOf(0, 8), listOf(3, 4, 6, 7, 11, 12, 14, 15))),
        patchOf(
            "リード", GuitarSound.LEAD, Instrument.LEAD, 60,
            Phrase(
                108,
                Hit(0, 6, .95f, 69), Hit(6, 2, .85f, 72), Hit(8, 4, .95f, 76), Hit(12, 4, .9f, 74),
                Hit(16, 3, .9f, 72), Hit(19, 3, .85f, 74), Hit(22, 10, .95f, 69),
                Hit(32, 4, .9f, 67), Hit(36, 2, .85f, 69), Hit(38, 2, .85f, 72), Hit(40, 6, .95f, 74), Hit(46, 2, .85f, 76),
                Hit(48, 12, .95f, 81),
            ),
        ),
        patchOf(
            "ベース", GuitarSound.BASS, Instrument.BASS, 28,
            Phrase(
                126,
                *listOf(33, 29, 36, 31).flatMapIndexed { bar, root ->
                    List(8) { Hit(bar * STEPS_PER_BAR + it * 2, 2, if (it % 4 == 0) 1f else .85f, if (it == 7) root + 7 else root) }
                }.toTypedArray(),
            ),
        ),
    ),
    GuitarKnob.entries.map { Knob(it.name.lowercase(), it.label, rangeOf(it)) },
) {
    override fun read(song: Song, patch: Int): List<Float> = positions(song.guitars.of(GuitarSound.entries[patch]))

    override fun write(song: Song, patch: Int, values: List<Float>): Song {
        val knobs = GuitarKnob.entries.fold(GuitarKnobs()) { acc, knob -> acc.with(knob, values[knob.ordinal]) }
        return song.copy(guitars = song.guitars + (GuitarSound.entries[patch] to knobs))
    }

    /** ヘヴィだけは、別の音源になる。リードとベースは、どちらのギターとも一緒に鳴る。 */
    override fun setFor(patch: Int, now: SoundSet?): SoundSet = when (GuitarSound.entries[patch]) {
        GuitarSound.POWER -> SoundSet.GUITAR
        GuitarSound.HEAVY -> SoundSet.HEAVY
        else -> now?.takeIf { it.guitar } ?: SoundSet.GUITAR
    }

    override fun patchFor(set: SoundSet): Int = if (set == SoundSet.HEAVY) GuitarSound.HEAVY.ordinal else 0

    /** 歪ませるほど、山の頭がつぶれて四角くなる。 */
    override fun stillWave(song: Song, patch: Int, count: Int): FloatArray {
        val knobs = song.guitars.of(GuitarSound.entries[patch])
        val push = 0.6 * 30.0.pow(knobs.drive.toDouble())
        return FloatArray(count) {
            val turn = it * 6 * PI / (count - 1)
            val sharp = 0.5 * knobs.high * sin(3 * turn + 0.6) + 0.25 * knobs.high * sin(5 * turn)
            (tanh(push * (sin(turn) * (0.6 + 0.8 * knobs.low) + sharp)) * 0.9).toFloat()
        }
    }
}

/** [opens] は鳴らしきる和音、[mutes] は弦を押さえた刻み。 */
private fun riff(bpm: Int, roots: List<Int>, opens: List<Int>, mutes: List<Int>): Phrase = Phrase(
    bpm,
    *roots.flatMapIndexed { bar, root ->
        val at = bar * STEPS_PER_BAR
        if (bar == roots.lastIndex) {
            listOf(Hit(at, 15, 1f, root, root + 7, root + 12))
        } else {
            opens.map { Hit(at + it, 3, 1f, root, root + 7, root + 12) } + mutes.map { Hit(at + it, 1, .5f, root, root + 7, root + 12) }
        }
    }.sortedBy { it.step }.toTypedArray(),
)

private fun positions(knobs: GuitarKnobs): List<Float> = GuitarKnob.entries.map { knobs[it] }

private fun patchOf(label: String, sound: GuitarSound, part: Instrument, lowest: Int, phrase: Phrase) =
    Patch(label, ToneSynth.Waveform.Guitar(sound), part, lowest, positions(sound.knobs), phrase)

private fun rangeOf(knob: GuitarKnob): String = when (knob) {
    GuitarKnob.DRIVE -> "素直 ⇔ 激しい"
    GuitarKnob.LOW -> "軽い ⇔ 太い"
    GuitarKnob.HIGH -> "こもる ⇔ 鋭い"
    GuitarKnob.SWAY -> "なし ⇔ 深い"
    GuitarKnob.ECHO -> "なし ⇔ 何度も"
    GuitarKnob.ROOM -> "なし ⇔ 広い"
}
