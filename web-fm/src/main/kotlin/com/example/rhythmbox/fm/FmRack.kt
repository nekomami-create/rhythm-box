package com.example.rhythmbox.fm

import com.example.rhythmbox.core.CHANNELS
import com.example.rhythmbox.core.FmKnob
import com.example.rhythmbox.core.FmShape
import com.example.rhythmbox.core.FmSound
import com.example.rhythmbox.core.FmVoice
import com.example.rhythmbox.core.Instrument
import com.example.rhythmbox.core.ToneSynth
import kotlin.math.exp
import kotlin.math.roundToInt

fun main() {
    js("globalThis").createFmRack = { sampleRate: Double -> FmRack(sampleRate.toInt()).asPort() }
}

/**
 * FM 音源の音をまとめて鳴らす。画面から届いた指示（[receive]）を、書いてある時刻に
 * 1 サンプルの狂いもなく鳴らし、楽器（出口）ごとに分けて出す。
 *
 * つまみの位置は音色ごとに 1 組だけ持ち、少しずつ近づける。鳴っている音にもすぐ効く。
 */
class FmRack(private val sampleRate: Int) {
    private class Sounding {
        val voice = FmVoice()
        var part = 0
        var sound = 0

        /** 指で押している鍵盤の音の高さ。打ち込みの音なら -1。 */
        var held = -1
    }

    private val voices = List(VOICES) { Sounding() }

    /** 時刻の順に並んだ、これから鳴らすもの。同じ時刻なら、届いた順。 */
    private val waiting = ArrayList<dynamic>()

    private val targets = List(FmSound.entries.size) { knobsOf(FmSound.entries[it]) }
    private val knobs = List(FmSound.entries.size) { targets[it].copyOf() }
    private val shapes = List(FmSound.entries.size) { FmShape() }
    private var moving = true
    private var scratch = FloatArray(0)

    fun asPort(): dynamic {
        val port: dynamic = js("({})")
        port.receive = { message: dynamic -> receive(message) }
        port.render = { outputs: dynamic, frame: Double -> render(outputs, frame) }
        return port
    }

    private fun receive(message: dynamic) {
        when (message.type as String) {
            "knobs" -> {
                val values = message.values
                for (i in targets.indices) for (k in targets[i].indices) targets[i][k] = values[i][k] as Float
                moving = true
            }
            // いま鳴っている音も、これから鳴らすはずだった音も、すぐに消す。
            "stop" -> {
                waiting.clear()
                for (item in voices) if (item.voice.sounding) item.voice.release(message.fade as Double)
            }
            "up" -> for (item in voices) {
                if (item.part == message.part && item.held == message.midi) lift(item)
            }
            else -> {
                message.frame = (message.time as Double) * sampleRate
                var at = waiting.size
                while (at > 0 && waiting[at - 1].frame > message.frame) at--
                waiting.add(at, message)
            }
        }
    }

    private fun lift(item: Sounding) {
        item.held = -1
        item.voice.release()
    }

    private fun render(outputs: dynamic, frame: Double) {
        val frames = outputs[0][0].length as Int
        turnKnobs(frames)
        if (scratch.size < frames * CHANNELS * PARTS) scratch = FloatArray(frames * CHANNELS * PARTS)
        scratch.fill(0f)
        var done = 0
        while (waiting.size > 0 && waiting[0].frame < frame + frames) {
            val next = waiting.removeAt(0)
            // 遅れて届いたものは、すぐに鳴らす。
            val at = ((next.frame as Double) - frame).roundToInt().coerceIn(done, frames - 1)
            sing(frames, done, at)
            done = at
            begin(next)
        }
        sing(frames, done, frames)
        for (part in 0 until PARTS) for (channel in 0 until CHANNELS) {
            val out = outputs[part][channel] ?: continue
            var read = part * frames * CHANNELS + channel
            for (i in 0 until frames) {
                out[i] = scratch[read]
                read += CHANNELS
            }
        }
    }

    private fun sing(frames: Int, from: Int, until: Int) {
        if (until <= from) return
        for (item in voices) {
            if (item.voice.sounding) item.voice.render(scratch, item.part * frames + from, until - from, shapes[item.sound], 1f, 1f)
        }
    }

    private fun begin(message: dynamic) {
        if (message.type == "cut") {
            for (item in voices) if (item.voice.sounding) item.voice.release(message.fade as Double)
            return
        }
        val part = message.part as Int
        // 同じ楽器の前の音は、離してから鳴らす（本家と同じ）。押している鍵盤はそのまま。
        if (message.choke == true) for (item in voices) if (item.part == part && item.held < 0) item.voice.release()
        val item = voices.firstOrNull { !it.voice.sounding } ?: voices.minBy { it.voice.level }
        item.part = part
        item.sound = message.sound as Int
        item.held = if (message.held == true) message.midi as Int else -1
        val gate = if (message.held == true) Int.MAX_VALUE else ((message.gate as Double) * sampleRate).toInt()
        item.voice.start(
            FmSound.entries[item.sound],
            message.midi as Int,
            message.velocity as Float,
            gate,
            sampleRate,
            clock = message.time as Double,
            stretch = message.stretch as Double,
            modulation = vibrato(message.vibrato as Double),
            arpeggio = message.arpeggio as? IntArray,
            arpeggioTicks = message.ticks as Int,
        )
    }

    private fun vibrato(depth: Double): ToneSynth.Modulation =
        if (depth <= 0.0) STILL else ToneSynth.Modulation(VIBRATO.vibratoHz, depth, VIBRATO.vibratoDelay)

    /** つまみを、段差の雑音が出ない速さで行き先へ近づける。 */
    private fun turnKnobs(frames: Int) {
        if (!moving) return
        val near = (1 - exp(-frames / (KNOB_SECONDS * sampleRate))).toFloat()
        moving = false
        for (i in knobs.indices) {
            val now = knobs[i]
            for (k in now.indices) {
                val left = targets[i][k] - now[k]
                if (left > CLOSE || left < -CLOSE) {
                    now[k] += left * near
                    moving = true
                } else {
                    now[k] = targets[i][k]
                }
            }
            shapes[i].set(now[0], now[1], now[2], now[3], now[4], now[5])
        }
    }

    private companion object {
        /** 出口の数（コード・ベース・リード）。 */
        const val PARTS = 3

        /** 同時に鳴らせる音の数。足りなければ、いちばん小さい音から譲る。 */
        const val VOICES = 32
        const val KNOB_SECONDS = 0.018
        const val CLOSE = 0.0005f

        val STILL = ToneSynth.Modulation()
        val VIBRATO = with(ToneSynth) { timbre(Instrument.LEAD).withVibrato(1f).modulation }

        fun knobsOf(sound: FmSound) = FloatArray(FmKnob.entries.size) { sound.knobs[FmKnob.entries[it]] }
    }
}
