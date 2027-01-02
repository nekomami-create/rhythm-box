package com.example.rhythmbox.fm

import com.example.rhythmbox.core.BowedVoice
import com.example.rhythmbox.core.CHANNELS
import com.example.rhythmbox.core.EdmChannel
import com.example.rhythmbox.core.EdmKnob
import com.example.rhythmbox.core.EdmPump
import com.example.rhythmbox.core.EdmShape
import com.example.rhythmbox.core.EdmSound
import com.example.rhythmbox.core.EdmVoice
import com.example.rhythmbox.core.FmKnob
import com.example.rhythmbox.core.FmShape
import com.example.rhythmbox.core.FmSound
import com.example.rhythmbox.core.FmVoice
import com.example.rhythmbox.core.GuitarKnob
import com.example.rhythmbox.core.GuitarPedals
import com.example.rhythmbox.core.GuitarShape
import com.example.rhythmbox.core.GuitarSound
import com.example.rhythmbox.core.GuitarVoice
import com.example.rhythmbox.core.Instrument
import com.example.rhythmbox.core.StringKnob
import com.example.rhythmbox.core.StringShape
import com.example.rhythmbox.core.StringSound
import com.example.rhythmbox.core.StringVoice
import com.example.rhythmbox.core.ToneSynth
import com.example.rhythmbox.core.VocalSound
import com.example.rhythmbox.core.VocalVoice
import kotlin.math.exp
import kotlin.math.roundToInt

fun main() {
    js("globalThis").createFmRack = { sampleRate: Double -> FmRack(sampleRate.toInt()).asPort() }
}

/**
 * FM 音源・弦・ギター・EDM の音をまとめて鳴らす。画面から届いた指示（[receive]）を、書いてある時刻に
 * 1 サンプルの狂いもなく鳴らし、楽器（出口）ごとに分けて出す。
 *
 * つまみの位置は音色ごとに 1 組だけ持ち、少しずつ近づける。鳴っている音にもすぐ効く。
 */
class FmRack(private val sampleRate: Int) {
    private class Sounding {
        private val fm = FmVoice()
        private val string = StringVoice()
        private val guitar = GuitarVoice()
        private val edm = EdmVoice()
        private val bowed = BowedVoice()
        private val vocal = VocalVoice()
        var part = 0

        /** ひとりでに付いた伴奏の音か。 */
        var added = false

        /** 音色の通し番号（FM 音源、弦、ギター、EDM、ストリングス、声の順。core の Waveform.Live と同じ）。 */
        var sound = 0
        private val plucked: Boolean get() = sound >= FM_SOUNDS
        private val driven: Boolean get() = sound in GUITARS until EDM
        private val stacked: Boolean get() = sound in EDM until BOWED
        val isBowed: Boolean get() = sound == BOWED
        val isVocal: Boolean get() = sound >= VOCAL

        /** 鳴っているロックの楽器（[GuitarSound] の番号）。ほかの音なら負。 */
        val guitarSound: Int get() = if (driven) sound - GUITARS else -1

        /** 鳴っている EDM の楽器（[EdmSound] の番号）。ほかの音なら負。 */
        val edmSound: Int get() = if (stacked) sound - EDM else -1

        val sounding: Boolean get() = if (isVocal) vocal.sounding else if (isBowed) bowed.sounding else if (stacked) edm.sounding else if (driven) guitar.sounding else if (plucked) string.sounding else fm.sounding
        val level: Float get() = if (isVocal) vocal.level else if (isBowed) bowed.level else if (stacked) edm.level else if (driven) guitar.level else if (plucked) string.level else fm.level

        fun release(hurry: Double = 0.0) =
            if (isVocal) vocal.release(hurry) else if (isBowed) bowed.release(hurry) else if (stacked) edm.release(hurry) else if (driven) guitar.release(hurry) else if (plucked) string.release(hurry) else fm.release(hurry)

        fun render(out: FloatArray, offset: Int, count: Int, shapes: Shapes) =
            if (isVocal) vocal.render(out, offset, count, 1f, 1f)
            else if (isBowed) bowed.render(out, offset, count, 1f, 1f)
            else if (stacked) edm.render(out, offset, count, 1f, 1f)
            else if (driven) guitar.render(out, offset, count, shapes.fm[FmSound.BASS.ordinal], 1f, 1f)
            else if (plucked) string.render(out, offset, count, shapes.strings[sound - FM_SOUNDS], 1f, 1f)
            else fm.render(out, offset, count, shapes.fm[sound], 1f, 1f)

        fun start(message: dynamic, gate: Int, sampleRate: Int, shapes: Shapes) {
            val midi = message.midi as Int
            val velocity = message.velocity as Float
            val clock = message.time as Double
            val stretch = message.stretch as Double
            val modulation = vibrato(message.vibrato as Double)
            val arpeggio = message.arpeggio as? IntArray
            val ticks = message.ticks as Int
            if (isVocal) {
                vocal.start(VocalSound.entries[sound - VOCAL], midi, velocity, gate, sampleRate, clock, stretch, modulation, arpeggio)
            } else if (isBowed) {
                bowed.start(midi, velocity, gate, sampleRate, clock, stretch, modulation, arpeggio)
            } else if (stacked) {
                edm.start(EdmSound.entries[edmSound], midi, velocity, gate, sampleRate, clock, stretch, modulation, arpeggio, shapes.edm[edmSound])
            } else if (driven) {
                guitar.start(
                    GuitarSound.entries[guitarSound], midi, velocity, gate, sampleRate, clock, stretch, modulation, arpeggio,
                    shapes.guitars[guitarSound],
                )
            } else if (plucked) {
                val order = message.order as Int
                string.start(StringSound.entries[sound - FM_SOUNDS], midi, velocity, gate, sampleRate, clock, stretch, modulation, arpeggio, ticks, order)
            } else {
                fm.start(FmSound.entries[sound], midi, velocity, gate, sampleRate, clock, stretch, modulation, arpeggio, ticks)
            }
        }

        /** 指で押している鍵盤の音の高さ。打ち込みの音なら -1。 */
        var held = -1
    }

    /** つまみの位置を反映した、音色ごとの音の形。 */
    private class Shapes(private val sampleRate: Int) {
        val fm = List(FM_SOUNDS) { FmShape() }
        val strings = List(StringSound.entries.size) { StringShape() }
        val guitars = List(GuitarSound.entries.size) { GuitarShape(GuitarSound.entries[it]) }
        val pedals = List(GuitarSound.entries.size) { GuitarPedals(sampleRate) }
        val edm = List(EdmSound.entries.size) { EdmShape() }
        val channels = List(EdmSound.entries.size) { EdmChannel(sampleRate) }
        val bowedHall = GuitarPedals(sampleRate).apply { set(0.22f, 0f, 0.62f) }
        val vocalHalls = List(PARTS) { GuitarPedals(sampleRate).apply { set(0.14f, 0f, 0.52f) } }

        fun set(sound: Int, k: FloatArray) {
            if (sound < FM_SOUNDS) fm[sound].set(k[0], k[1], k[2], k[3], k[4], k[5])
            else if (sound >= EDM) {
                edm[sound - EDM].set(k[0], k[1], k[2])
                channels[sound - EDM].set(k[3], k[4], k[5])
            } else if (sound >= GUITARS) {
                guitars[sound - GUITARS].set(k[0], k[1], k[2])
                pedals[sound - GUITARS].set(k[3], k[4], k[5])
            } else strings[sound - FM_SOUNDS].set(StringSound.entries[sound - FM_SOUNDS], k[0], k[1], k[2], k[3], k[4], k[5], sampleRate)
        }
    }

    private val voices = List(VOICES) { Sounding() }

    /** 時刻の順に並んだ、これから鳴らすもの。同じ時刻なら、届いた順。 */
    private val waiting = ArrayList<dynamic>()

    private val targets = FmSound.entries.map(::knobsOf) + StringSound.entries.map(::knobsOf) + GuitarSound.entries.map(::knobsOf) +
        EdmSound.entries.map(::knobsOf)
    private val knobs = targets.map { it.copyOf() }
    private val shapes = Shapes(sampleRate).also { for (i in knobs.indices) it.set(i, knobs[i]) }
    private var moving = true
    private var scratch = FloatArray(0)

    /** ロックの楽器 1 つの音だけを集めて、エフェクターを掛けるところ。 */
    private var apart = FloatArray(0)
    private val pump = EdmPump(sampleRate)

    /** EDM の楽器ごとの、最後に鳴らした出口。 */
    private val edmParts = IntArray(EdmSound.entries.size)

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
                for (pedal in shapes.pedals) pedal.hush()
                for (channel in shapes.channels) channel.hush()
                shapes.bowedHall.hush()
                for (hall in shapes.vocalHalls) hall.hush()
                for (item in voices) if (item.sounding) item.release(message.fade as Double)
            }
            "tempo" -> for (channel in shapes.channels) channel.follow(message.beat as Double)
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
        item.release()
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
        val count = until - from
        for (item in voices) {
            if (!item.sounding || item.isBowed || item.isVocal || item.edmSound >= 0 || item.guitarSound >= 0 && shapes.pedals[item.guitarSound].active) continue
            item.render(scratch, item.part * frames + from, count, shapes)
        }
        for ((sound, pedal) in shapes.pedals.withIndex()) {
            if (!pedal.active || !pedal.sounding && voices.none { it.sounding && it.guitarSound == sound }) continue
            if (apart.size < frames * CHANNELS) apart = FloatArray(frames * CHANNELS)
            apart.fill(0f, 0, count * CHANNELS)
            for (item in voices) if (item.sounding && item.guitarSound == sound) item.render(apart, 0, count, shapes)
            val part = when (GuitarSound.entries[sound]) {
                GuitarSound.LEAD -> Instrument.LEAD
                GuitarSound.BASS -> Instrument.BASS
                else -> Instrument.CHORD
            }
            pedal.process(apart, 0, scratch, part.ordinal * frames + from, count)
        }
        pump.advance(count)
        for ((sound, channel) in shapes.channels.withIndex()) {
            if (!channel.sounding && voices.none { it.sounding && it.edmSound == sound }) continue
            if (apart.size < frames * CHANNELS) apart = FloatArray(frames * CHANNELS)
            apart.fill(0f, 0, count * CHANNELS)
            for (item in voices) if (item.sounding && item.edmSound == sound) item.render(apart, 0, count, shapes)
            channel.process(apart, scratch, edmParts[sound] * frames + from, count, pump)
        }
        if (shapes.bowedHall.sounding || voices.any { it.sounding && it.isBowed }) {
            if (apart.size < frames * CHANNELS) apart = FloatArray(frames * CHANNELS)
            apart.fill(0f, 0, count * CHANNELS)
            for (item in voices) if (item.sounding && item.isBowed) item.render(apart, 0, count, shapes)
            shapes.bowedHall.process(apart, 0, scratch, Instrument.CHORD.ordinal * frames + from, count)
        }
        for (part in 0 until PARTS) {
            val hall = shapes.vocalHalls[part]
            if (!hall.sounding && voices.none { it.sounding && it.isVocal && it.part == part }) continue
            if (apart.size < frames * CHANNELS) apart = FloatArray(frames * CHANNELS)
            apart.fill(0f, 0, count * CHANNELS)
            for (item in voices) if (item.sounding && item.isVocal && item.part == part) item.render(apart, 0, count, shapes)
            hall.process(apart, 0, scratch, part * frames + from, count)
        }
    }

    private fun begin(message: dynamic) {
        if (message.type == "kick") return pump.kick(message.beat as Double, message.depth as Float)
        if (message.type == "cut") {
            for (item in voices) if (item.sounding) item.release(message.fade as Double)
            for (channel in shapes.channels) channel.hush()
            shapes.bowedHall.hush()
            return
        }
        val part = message.part as Int
        // 同じ楽器の前の音は、離してから鳴らす（本家と同じ）。押している鍵盤はそのまま。
        if (message.choke == true) for (item in voices) if (item.sounding && item.part == part && item.held < 0 && !item.added) item.release()
        val item = voices.firstOrNull { !it.sounding } ?: voices.minBy { it.level }
        item.part = part
        item.sound = message.sound as Int
        item.added = message.added == true
        if (item.edmSound >= 0) edmParts[item.edmSound] = part
        item.held = if (message.held == true) message.midi as Int else -1
        val gate = if (message.held == true) Int.MAX_VALUE else ((message.gate as Double) * sampleRate).toInt()
        item.start(message, gate, sampleRate, shapes)
    }

    /** つまみを、段差の雑音が出ない速さで行き先へ近づける。 */
    private fun turnKnobs(frames: Int) {
        if (!moving) return
        val near = (1 - exp(-frames / (KNOB_SECONDS * sampleRate))).toFloat()
        moving = false
        for (i in knobs.indices) {
            val now = knobs[i]
            var turned = false
            for (k in now.indices) {
                if (now[k] == targets[i][k]) continue
                turned = true
                val left = targets[i][k] - now[k]
                if (left > CLOSE || left < -CLOSE) {
                    now[k] += left * near
                    moving = true
                } else {
                    now[k] = targets[i][k]
                }
            }
            if (turned) shapes.set(i, now)
        }
    }

    private companion object {
        /** 出口の数（コード・ベース・リード）。 */
        const val PARTS = 3

        /** 同時に鳴らせる音の数。足りなければ、いちばん小さい音から譲る。 */
        const val VOICES = 32
        const val KNOB_SECONDS = 0.018
        const val CLOSE = 0.0005f
        val FM_SOUNDS = FmSound.entries.size
        val GUITARS = FM_SOUNDS + StringSound.entries.size
        val EDM = GUITARS + GuitarSound.entries.size
        val BOWED = EDM + EdmSound.entries.size
        val VOCAL = BOWED + 1

        val STILL = ToneSynth.Modulation()
        val VIBRATO = with(ToneSynth) { timbre(Instrument.LEAD).withVibrato(1f).modulation }

        fun vibrato(depth: Double): ToneSynth.Modulation =
            if (depth <= 0.0) STILL else ToneSynth.Modulation(VIBRATO.vibratoHz, depth, VIBRATO.vibratoDelay)

        fun knobsOf(sound: FmSound) = FloatArray(FmKnob.entries.size) { sound.knobs[FmKnob.entries[it]] }
        fun knobsOf(sound: GuitarSound) = FloatArray(GuitarKnob.entries.size) { sound.knobs[GuitarKnob.entries[it]] }
        fun knobsOf(sound: EdmSound) = FloatArray(EdmKnob.entries.size) { sound.knobs[EdmKnob.entries[it]] }
        fun knobsOf(sound: StringSound) = FloatArray(StringKnob.entries.size) { sound.knobs[StringKnob.entries[it]] }
    }
}
