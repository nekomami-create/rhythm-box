package com.example.rhythmbox.web

import com.example.rhythmbox.core.Instrument
import com.example.rhythmbox.core.PlaybackEngine
import com.example.rhythmbox.core.ToneSynth
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * 鳴らすだけになった 1 音。[wave] は音量が一定の波形で、包絡は鳴らすときに掛ける。
 * [rates] は高速アルペジオの 1 周ぶんの読み出し速さ（無ければ高さは動かない）。
 */
internal class ToneNote(
    val wave: dynamic,
    val rates: dynamic,
    val timbre: ToneSynth.Timbre,
    val gateSeconds: Double,
    val velocity: Float,
)

/**
 * パターン画面のコード・ベースを鳴らす。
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
    private val sounding = ArrayDeque<Sounding>()

    fun note(instrument: Instrument, midi: Int, timbre: ToneSynth.Timbre, gateFrames: Long, velocity: Float): ToneNote =
        ToneNote(waveOf(instrument, midi, timbre), null, timbre, gateFrames.toDouble() / sampleRate, velocity)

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
        return ToneNote(wave, rates, timbre, gateFrames.toDouble() / sampleRate, velocity)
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

    /** 音量が一定（頭から最大、減衰も離鍵もしない）で、繰り返せる長さの波形。 */
    private fun waveOf(instrument: Instrument, midi: Int, timbre: ToneSynth.Timbre): dynamic =
        waves.getOrPut("$instrument/$midi/${timbre.wave}") {
            val frames = loopFrames(ToneSynth.frequency(midi))
            val flat = timbre.copy(attack = 0.0, sustain = 1f)
            // 離鍵が最後の 1 サンプルに掛からないよう、鍵は 1 つ余分に押しておく。
            val samples = PlaybackEngine.renderSingleTone(instrument, midi, frames + 1L, 0, sampleRate, flat)
            toAudioBuffer(ctx, samples.copyOf(frames * 2), sampleRate, channels = 2)
        }

    /**
     * 繋ぎ目が出ない繰り返しの長さ。周期はふつう整数サンプルにならないので、
     * 何周期ぶんかで、整数にいちばん近くなるところを選ぶ。
     */
    private fun loopFrames(frequency: Double): Int {
        val period = sampleRate / frequency
        val cycles = (MIN_LOOP_SECONDS * frequency).roundToInt()..(MAX_LOOP_SECONDS * frequency).roundToInt()
        val best = cycles.minByOrNull { abs(it * period - (it * period).roundToInt()) } ?: 1
        return (best * period).roundToInt()
    }

    private companion object {
        const val MIN_LOOP_SECONDS = 0.1
        const val MAX_LOOP_SECONDS = 0.25

        /** 離鍵の時定数の何倍まで鳴らすか（5 倍で約 -43 dB）。 */
        const val TAIL = 5.0
        const val FADE_SECONDS = 0.03

        /** [PlaybackEngine] の maxTonePolyphony と同じ。 */
        const val MAX_VOICES = 48
    }
}
