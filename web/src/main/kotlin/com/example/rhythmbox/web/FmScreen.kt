package com.example.rhythmbox.web

import com.example.rhythmbox.core.FmKnob
import com.example.rhythmbox.core.FmKnobs
import com.example.rhythmbox.core.FmSound
import com.example.rhythmbox.core.Instrument
import com.example.rhythmbox.core.STEPS_PER_BAR
import com.example.rhythmbox.core.Song
import com.example.rhythmbox.core.ToneSynth
import com.example.rhythmbox.core.of
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

/** 「FM音源」画面。つまみの位置は [Song.fm] に入る。 */
internal object FmScreen : KnobScreen(
    "fm",
    listOf(
        patchOf(
            FmSound.EPIANO, Instrument.CHORD, 60,
            Phrase(
                84,
                Hit(0, 6, .8f, 50, 60, 65, 69, 76), Hit(7, 2, .55f, 60, 65, 69), Hit(10, 5, .7f, 65, 69, 72, 76),
                Hit(16, 6, .8f, 55, 59, 65, 69, 76), Hit(23, 2, .55f, 59, 65, 69), Hit(26, 5, .7f, 65, 69, 74),
                Hit(32, 6, .8f, 48, 59, 64, 67, 74), Hit(39, 2, .55f, 59, 64, 67), Hit(42, 5, .7f, 64, 67, 71, 74),
                Hit(48, 7, .8f, 45, 55, 60, 64, 71), Hit(56, 2, .6f, 72), Hit(58, 2, .65f, 76), Hit(60, 4, .7f, 79),
            ),
        ),
        patchOf(
            FmSound.BELL, Instrument.LEAD, 72,
            Phrase(
                96,
                Hit(0, 6, .8f, 72), Hit(3, 4, .6f, 76), Hit(6, 8, .75f, 79), Hit(12, 4, .65f, 83), Hit(16, 8, .8f, 81),
                Hit(22, 4, .55f, 76), Hit(26, 6, .7f, 72), Hit(32, 6, .8f, 69), Hit(35, 4, .6f, 72), Hit(38, 8, .75f, 76),
                Hit(44, 4, .65f, 79), Hit(48, 12, .8f, 77), Hit(54, 4, .55f, 74), Hit(58, 6, .7f, 71),
            ),
        ),
        patchOf(
            FmSound.BASS, Instrument.BASS, 36,
            Phrase(
                112,
                *listOf(33, 29, 36, 31).flatMapIndexed { bar, root ->
                    val at = bar * STEPS_PER_BAR
                    listOf(
                        Hit(at, 2, .95f, root), Hit(at + 3, 1, .6f, root), Hit(at + 4, 2, .8f, root + 12),
                        Hit(at + 7, 1, .6f, root), Hit(at + 8, 2, .9f, root), Hit(at + 10, 1, .65f, root + 7),
                        Hit(at + 11, 1, .65f, root + 10), Hit(at + 12, 2, .85f, root + 12), Hit(at + 14, 2, .7f, root + 7),
                    )
                }.toTypedArray(),
            ),
        ),
        patchOf(
            FmSound.BRASS, Instrument.LEAD, 60,
            Phrase(
                116,
                Hit(0, 3, .95f, 53, 60, 65, 69), Hit(4, 1, .7f, 53, 60, 65, 69), Hit(6, 8, .95f, 55, 62, 67, 71),
                Hit(16, 3, .95f, 57, 64, 69, 72), Hit(20, 1, .7f, 57, 64, 69, 72), Hit(22, 8, .95f, 55, 62, 67, 74),
                Hit(32, 3, .95f, 53, 60, 65, 69), Hit(36, 1, .7f, 53, 60, 65, 69), Hit(38, 8, .95f, 55, 62, 67, 71),
                Hit(48, 14, 1f, 48, 60, 64, 67, 76),
            ),
        ),
    ),
    FmKnob.entries.map { Knob(it.name.lowercase(), it.label, rangeOf(it)) },
) {
    override fun read(song: Song, patch: Int): List<Float> = positions(song.fm.of(FmSound.entries[patch]))

    override fun write(song: Song, patch: Int, values: List<Float>): Song {
        val knobs = FmKnob.entries.fold(FmKnobs()) { acc, knob -> acc.with(knob, values[knob.ordinal]) }
        return song.copy(fm = song.fm + (FmSound.entries[patch] to knobs))
    }

    /** FM 音源を使っていない曲では、聴き比べられるように標準の音で鳴らす。 */
    override val live: Boolean get() = song.usesFm && !FmPlayer.failed

    override val note: String
        get() = if (song.usesFm) "つまみの位置は、開いている曲に保存されます。鑑賞モードのFM音源も、同じ音になります。"
        else "開いている曲は、FM音源を使っていません。「FM音源」を押すと、曲の音が変わり、つまみも動かせます。"

    /** つまみの位置から描いた 2 周ぶんの形。 */
    override fun stillWave(count: Int): FloatArray {
        val knobs = song.fm.of(FmSound.entries[chosen])
        val bright = (knobs.bright * 2.0).pow(1.6) * 1.2
        val metal = knobs.metal.toDouble().pow(1.3) * 2
        return FloatArray(count) {
            val p = it.toDouble() / count * PI * 4
            sin(p + bright * sin(p + knobs.rough * 1.4 * sin(p)) + metal * sin(p * 3.46)).toFloat()
        }
    }
}

private fun positions(knobs: FmKnobs): List<Float> = FmKnob.entries.map { knobs[it] }

private fun patchOf(sound: FmSound, part: Instrument, lowest: Int, phrase: Phrase) =
    Patch(sound.label, ToneSynth.Waveform.Fm(sound), part, lowest, positions(sound.knobs), phrase)

private fun rangeOf(knob: FmKnob): String = when (knob) {
    FmKnob.BRIGHT -> "丸い ⇔ 派手"
    FmKnob.METAL -> "澄む ⇔ カーン"
    FmKnob.ATTACK -> "速い ⇔ ゆっくり"
    FmKnob.RING -> "短い ⇔ 長い"
    FmKnob.WOBBLE -> "なし ⇔ ゆらゆら"
    FmKnob.ROUGH -> "なし ⇔ ザラザラ"
}
