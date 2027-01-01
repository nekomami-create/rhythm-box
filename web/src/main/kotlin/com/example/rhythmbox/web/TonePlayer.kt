package com.example.rhythmbox.web

import com.example.rhythmbox.core.Instrument
import com.example.rhythmbox.core.PlaybackEngine
import com.example.rhythmbox.core.ToneSynth
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * 鳴らすだけになった 1 音。[wave] は音量が一定の波形で、包絡は鳴らすときに掛ける。
 * [rates] は読み出し速さの動き（高速アルペジオと揺れ。無ければ高さは動かない）。
 * [ratesLoopStart] 秒から先を繰り返す。
 */
internal class ToneNote(
    val wave: dynamic,
    val rates: dynamic,
    val timbre: ToneSynth.Timbre,
    val gateSeconds: Double,
    val velocity: Float,
    val ratesLoopStart: Double = 0.0,
    /** FM 音源か弦で鳴らす音。あれば、波形は使わない。 */
    val fm: FmNote? = null,
    /** 鳴らす音の高さ。[SoundMonitor] に出す。 */
    val midis: List<Int> = emptyList(),
)

/**
 * パターン画面のコード・ベース・リードを鳴らす。
 *
 * 波形は core が作り、音量の動き（ADSR）は GainNode に任せる。本家の減衰と
 * 離鍵はどちらも指数で近づく形なので、setTargetAtTime と式が一致する。
 * 音の伸び・テンポ・強弱を変えても波形は作り直さずに済み、長い余韻も
 * ただの繰り返し再生になる。
 */
internal class TonePlayer(private val ctx: dynamic, private val sampleRate: Int) {
    private class Sounding(val source: dynamic, val end: Double)

    private val waves = mutableMapOf<String, dynamic>()
    private val arpeggios = mutableMapOf<String, dynamic>()
    private val vibratos = mutableMapOf<Double, dynamic>()
    private val sounding = ArrayDeque<Sounding>()

    fun note(instrument: Instrument, midi: Int, timbre: ToneSynth.Timbre, gateFrames: Long, velocity: Float): ToneNote {
        val seconds = gateFrames.toDouble() / sampleRate
        val fm = timbre.fmNote(midi, seconds, velocity)
        if (fm != null) return ToneNote(null, null, timbre, seconds, velocity, fm = fm, midis = listOf(midi))
        return ToneNote(
            waveOf(instrument, midi, timbre),
            vibratoOf(timbre.modulation),
            timbre,
            seconds,
            velocity,
            ratesLoopStart = VIBRATO_INTRO_TICKS / ToneSynth.TICKS_PER_SECOND,
            midis = listOf(midi),
        )
    }

    /**
     * 揺れ（ビブラート）の読み出し速さ。揺れ始めから幅が開ききるまでを 1 回通し、
     * そのあとは揺れの 3 往復ぶん（ちょうど整数の刻みになる）を繰り返す。
     */
    private fun vibratoOf(modulation: ToneSynth.Modulation): dynamic {
        if (modulation.vibratoDepth <= 0.0) return null
        return vibratos.getOrPut(modulation.vibratoDepth) {
            val framesPerTick = (sampleRate / ToneSynth.TICKS_PER_SECOND).toInt()
            val rates = FloatArray((VIBRATO_INTRO_TICKS + VIBRATO_LOOP_TICKS) * framesPerTick) {
                2.0.pow(ToneSynth.semitoneOffset(modulation, it / framesPerTick) / 12.0).toFloat()
            }
            toAudioBuffer(ctx, rates, sampleRate, channels = 1)
        }
    }

    /**
     * 高速アルペジオ。いちばん高い音の波形を 1 本だけ鳴らし、読み出す速さを
     * 構成音のあいだで回す（本家の発振器と同じく、音を切らずに高さだけが動く）。
     * 高い音から下げるほうにしか動かさないので、折り返しの雑音は出ない。
     */
    fun arpeggio(
        voicing: List<Int>,
        ticks: Int,
        timbre: ToneSynth.Timbre,
        gateFrames: Long,
        velocity: Float,
    ): ToneNote {
        val live = timbre.wave as? ToneSynth.Waveform.Live
        if (live != null) {
            val seconds = gateFrames.toDouble() / sampleRate
            val offsets = IntArray(voicing.size) { voicing[it] - voicing[0] }
            val fm = FmNote(live.patch, voicing[0], seconds, velocity, live.stretch, arpeggio = offsets, ticks = ticks)
            return ToneNote(null, null, timbre, seconds, velocity, fm = fm, midis = voicing)
        }
        val top = voicing.max()
        val rates = arpeggios.getOrPut("${voicing.map { it - top }}/$ticks") {
            val framesPerTick = (sampleRate / ToneSynth.TICKS_PER_SECOND).toInt()
            val cycle = FloatArray(voicing.size * ticks * framesPerTick) {
                val index = ToneSynth.arpeggioIndex(it / framesPerTick, voicing.size, ticks)
                2.0.pow((voicing[index] - top) / 12.0).toFloat()
            }
            toAudioBuffer(ctx, cycle, sampleRate, channels = 1)
        }
        val wave = waveOf(Instrument.CHORD, top, timbre)
        return ToneNote(wave, rates, timbre, gateFrames.toDouble() / sampleRate, velocity, midis = voicing)
    }

    fun play(note: ToneNote, time: Double, destination: dynamic) {
        val timbre = note.timbre
        val released = time + note.gateSeconds
        val end = released + timbre.release * TAIL

        val source = ctx.createBufferSource()
        source.buffer = note.wave
        source.loop = true
        val envelope = ctx.createGain()
        val level = envelope.gain
        level.setValueAtTime(0.0, time)
        level.linearRampToValueAtTime(note.velocity, time + timbre.attack)
        level.setTargetAtTime(note.velocity * timbre.sustain, time + timbre.attack, timbre.decay)
        level.setTargetAtTime(0.0, released, timbre.release)
        // 聞こえないほど小さくなったところで切る。段差が残らないよう最後だけ急ぐ。
        level.setTargetAtTime(0.0, end - FADE_SECONDS, FADE_SECONDS / 6)
        source.connect(envelope)
        envelope.connect(destination)
        if (note.rates != null) {
            source.playbackRate.value = 0
            val sweep = ctx.createBufferSource()
            sweep.buffer = note.rates
            sweep.loop = true
            sweep.loopStart = note.ratesLoopStart
            sweep.loopEnd = note.rates.duration
            sweep.connect(source.playbackRate)
            sweep.start(time)
            sweep.stop(end)
        }
        source.start(time)
        source.stop(end)

        // 本家と同じ数までしか重ねない。伸びを最大にしても音が増え続けない。
        while (sounding.isNotEmpty() && sounding.first().end < time) sounding.removeFirst()
        sounding.addLast(Sounding(source, end))
        if (sounding.size > MAX_VOICES) sounding.removeFirst().source.stop(time)
    }

    /** その音の波形がもうあるか。無いと、[note] が 1 音ごとに計算することになる。 */
    fun hasWave(instrument: Instrument, midi: Int, timbre: ToneSynth.Timbre): Boolean =
        timbre.wave is ToneSynth.Waveform.Live || waveKey(instrument, midi, timbre) in waves

    private fun waveKey(instrument: Instrument, midi: Int, timbre: ToneSynth.Timbre): String =
        "$instrument/$midi/${timbre.wave}/${timbre.partials}/${timbre.modulation.dutyTable}"

    /** 集めている最中なら、まだ無い波形を作る手順（[missingIn]）。 */
    private var missing: MutableMap<String, () -> Unit>? = null

    /**
     * [use] の中で要る波形のうち、まだ無いものを 1 つずつ作る手順。
     * [use] で得た音は波形が抜けているので、鳴らしてはいけない。
     */
    fun missingIn(use: () -> Unit): List<() -> Unit> {
        val found = mutableMapOf<String, () -> Unit>()
        missing = found
        try {
            use()
        } finally {
            missing = null
        }
        return found.values.toList()
    }

    /** 音量が一定（頭から最大、減衰も離鍵もしない）で、繰り返せる長さの波形。 */
    fun waveOf(instrument: Instrument, midi: Int, timbre: ToneSynth.Timbre): dynamic {
        val key = waveKey(instrument, midi, timbre)
        val collecting = missing
        if (collecting != null && key !in waves) {
            collecting[key] = { waveOf(instrument, midi, timbre) }
            return null
        }
        return waves.getOrPut(key) {
            val frames = loopFrames(ToneSynth.frequency(midi), timbre)
            // 揺れは鳴らすときに掛ける。パルス幅のうねりは波形の一部なので残す。
            val flat = timbre.copy(
                attack = 0.0,
                sustain = 1f,
                modulation = timbre.modulation.copy(vibratoDepth = 0.0),
            )
            // 離鍵が最後の 1 サンプルに掛からないよう、鍵は 1 つ余分に押しておく。
            val samples = PlaybackEngine.renderSingleTone(instrument, midi, frames + 1L, 0, sampleRate, flat)
            toAudioBuffer(ctx, samples.copyOf(frames * 2), sampleRate, channels = 2)
        }
    }

    /**
     * 繋ぎ目が出ない繰り返しの長さ。周期はふつう整数サンプルにならないので、
     * 何周期ぶんかで、整数にいちばん近くなるところを選ぶ。
     *
     * 1 周期ごとに同じ形にならない音色は、模様がひと回りする長さに合わせる。
     */
    private fun loopFrames(frequency: Double, timbre: ToneSynth.Timbre): Int {
        val period = sampleRate / frequency
        if (timbre.wave is ToneSynth.Waveform.Noise) return (NOISE_CYCLES * period).roundToInt()
        val sweep = timbre.modulation.dutyTable.size * timbre.modulation.dutyTicks / ToneSynth.TICKS_PER_SECOND
        val shortest = if (sweep > 0) sweep * 0.98 else MIN_LOOP_SECONDS
        val longest = if (sweep > 0) sweep * 1.02 else MAX_LOOP_SECONDS
        val cycles = (shortest * frequency).roundToInt()..(longest * frequency).roundToInt()
        val best = cycles.minByOrNull { abs(it * period - (it * period).roundToInt()) } ?: 1
        return (best * period).roundToInt()
    }

    private companion object {
        const val MIN_LOOP_SECONDS = 0.1
        const val MAX_LOOP_SECONDS = 0.25

        /** 短周期のノイズがひと回りする周期の数（[ToneSynth.Waveform.Noise]）。 */
        const val NOISE_CYCLES = 93

        /** 揺れの幅が開ききったあと（[ToneSynth.semitoneOffset] では 0.3 秒＝18 刻み）。 */
        const val VIBRATO_INTRO_TICKS = 18

        /** 揺れ（4.5 Hz）の 3 往復ぶん。 */
        const val VIBRATO_LOOP_TICKS = 40

        /** 離鍵の時定数の何倍まで鳴らすか（5 倍で約 -43 dB）。 */
        const val TAIL = 5.0
        const val FADE_SECONDS = 0.03

        /** [PlaybackEngine] の maxTonePolyphony と同じ。 */
        const val MAX_VOICES = 48
    }
}
