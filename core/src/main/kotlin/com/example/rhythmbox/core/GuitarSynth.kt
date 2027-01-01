package com.example.rhythmbox.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlinx.serialization.Serializable

/**
 * ロックの楽器。[GuitarVoice] が鳴らす。
 *
 * [drive] は歪みの深さ。[thick] は、スピーカーの箱の低い響き（dB）。
 */
@Serializable
enum class GuitarSound(
    val label: String,
    internal val drive: Double,
    internal val thick: Double,
    internal val gain: Double,
    /** つまみのはじめの位置。 */
    val knobs: GuitarKnobs = GuitarKnobs(),
) {
    /** 左右に 1 人ずつ、2 人で弾く伴奏。ルート・5 度・オクターブをまとめて歪ませる。 */
    POWER("ギター", 11.0, 2.5, 0.21),

    /** ハードロック向け。歪みが深く、低いほうが太い。 */
    HEAVY("重いギター", 26.0, 5.0, 0.2),

    /** メロディを弾くギター。長く伸び、後ろにこだまが付く（[GuitarPedals]）。 */
    LEAD("リード", 26.0, 0.0, 0.138, GuitarKnobs(echo = GuitarPedals.LEAD_ECHO)),

    /** FM 音源のベースを、軽く歪ませたもの。 */
    BASS("ベース", 0.73, 0.0, 1.2),
    ;

    companion object {
        /** これより弱く弾くと、弦を手で押さえた短い音（ズクズク）になる。 */
        const val MUTED_BELOW = 0.7f

        /** 歪んだギターで弾く [chord]。明るい・暗いを決める 3 度は、濁るので弾かない。 */
        fun strings(chord: Chord): List<Int> {
            val low = LOWEST_MIDI + (chord.root - LOWEST_MIDI).mod(12)
            val intervals = chord.quality.intervals
            val fifth = if (7 in intervals) 7 else intervals.firstOrNull { it == 6 || it == 8 } ?: 7
            return listOf(low, low + fifth, low + 12)
        }

        /** いちばん低い弦（E2）。 */
        private const val LOWEST_MIDI = 40
    }
}

/** 弦 1 本。はじいた形の波が輪を回り、1 周ごとに少しずつ減って、くもっていく。 */
private class Wire {
    private var line = DoubleArray(0)
    private var write = 0
    private var last = 0.0
    private var keep = 0.0
    private var dull = 0.0
    private var whole = 0
    private var h0 = 0.0
    private var h1 = 0.0
    private var h2 = 0.0
    private var h3 = 0.0

    /** はじくまで待つフレーム数。 */
    var wait = 0
    private var amp = 0.0

    /** [ring] は 1/1000 に減るまでの秒数、[dull] は 1 周ごとのくもり、[pick] は弾く場所。 */
    fun pluck(hz: Double, rate: Int, ring: Double, dull: Double, pick: Double, amp: Double, wait: Int, seed: Int) {
        var size = 1024
        while (size < 2 * (rate / LOWEST_HZ + SPARE)) size *= 2
        if (line.size != size) line = DoubleArray(size)
        this.dull = dull
        this.amp = amp
        this.wait = wait
        last = 0.0
        keep = 10.0.pow(-3.0 / (hz * ring))
        val round = (rate / hz).toInt()
        val near = max(1, (round * pick).toInt())
        var random = seed * 7919 + 17
        fun noise(): Double {
            random = random * 1_103_515_245 + 12_345
            return random / 2_147_483_648.0
        }
        noise()
        // 角のある波に、ピックがこすれる雑音を混ぜる。
        var soft = 0.0
        var mean = 0.0
        for (i in 0 until round) {
            soft += 0.6 * (noise() - soft)
            val shape = if (i < near) 1 - i.toDouble() / near else -(i - near).toDouble() / (round - near) * 0.35
            line[i] = soft * 0.55 + shape * 0.8
            mean += line[i]
        }
        mean /= round
        // 端で跳ね返った分が重なって、弾く場所の音色になる。輪の続きの分だけ、余分に書いておく。
        val first = near
        for (i in 0 until round) line[size / 2 + i] = line[i] - mean - 0.6 * (line[(i + first) % round] - mean)
        for (i in 0 until round + SPARE) line[i] = line[size / 2 + i % round]
        write = round + SPARE
        tune(hz, rate)
    }

    fun tune(hz: Double, rate: Int) {
        val rest = rate / hz - dull
        whole = rest.toInt()
        val d = rest - whole
        h0 = -d * (d - 1) * (d - 2) / 6
        h1 = (d + 1) * (d - 1) * (d - 2) / 2
        h2 = -(d + 1) * d * (d - 2) / 2
        h3 = (d + 1) * d * (d - 1) / 6
    }

    fun run(out: DoubleArray, frames: Int) {
        val line = line
        val mask = line.size - 1
        val from = min(wait, frames)
        wait -= from
        for (k in from until frames) {
            val at = write - whole
            val x = line[(at + 1) and mask] * h0 + line[at and mask] * h1 + line[(at - 1) and mask] * h2 + line[(at - 2) and mask] * h3
            line[write and mask] = ((1 - dull) * x + dull * last) * keep
            last = x
            write = (write + 1) and mask
            out[k] += x * amp
        }
    }

    private companion object {
        const val LOWEST_HZ = 70.0
        const val SPARE = 4
    }
}

/** ギター 1 本と、歪ませるアンプ。弦の音を重ねてから、まとめて歪ませる。 */
private class Amp {
    private val wires = Array(GuitarVoice.STRINGS) { Wire() }
    private var count = 0

    private val tight = Biquad()
    private val push = Biquad()
    private val smooth = Biquad()
    private val settle = Biquad()
    private val cabinet = Array(6) { Biquad() }
    private var drive = 1.0
    private var level = 1.0
    private var thick = 0.0
    private var lead = false
    private var fine = 44_100.0
    private var seen = -1

    // 2 倍の細かさで歪ませる。そのままだと、折り返した雑音が混ざる。
    private val rises = DoubleArray(HALF)
    private var riseAt = 0
    private val falls = DoubleArray(TAPS)
    private var fallAt = 0

    fun start(
        sound: GuitarSound, shape: GuitarShape, hz: DoubleArray, count: Int, rate: Int, ring: Double, muted: Boolean, spread: Double, wait: Int, seed: Int,
    ) {
        this.count = count
        lead = sound == GuitarSound.LEAD
        for (i in 0 until count) {
            val jitter = ((seed * 31 + i * 17).mod(61) - 30) / 30.0 * 0.03
            hz[i] *= 2.0.pow((spread + if (lead) 0.0 else jitter) / 12)
            wires[i].pluck(
                hz[i], rate,
                ring = ring,
                dull = if (muted) 0.42 else 0.16,
                pick = if (muted) 0.1 else 0.14,
                amp = (if (i == 0) 1.0 else 0.8) * (if (muted) 1.1 else 1.0),
                wait = wait + (i * (if (muted) 0.0015 else 0.004) * rate).toInt(),
                seed = seed + i,
            )
        }
        fine = rate.toDouble()
        tight.highPass(if (lead) 250.0 else if (muted) 85.0 else 105.0, 0.7, fine)
        push.peak(800.0, 0.6, 5.0, fine)
        smooth.lowPass(9000.0, 0.7, fine * 2)
        settle.highPass(60.0, 0.7, fine * 2)
        // スピーカーの箱。低い響きと 2〜3 kHz の張りを残して、上は落とす。
        cabinet[0].highPass(75.0, 0.8, fine)
        cabinet[2].peak(420.0, 0.9, -3.5, fine)
        thick = if (muted) sound.thick + 2.5 else sound.thick
        seen = -1
        follow(shape)
        for (each in cabinet) each.clear()
        for (each in arrayOf(tight, push, smooth, settle)) each.clear()
        rises.fill(0.0)
        falls.fill(0.0)
    }

    /** つまみが動いていたら、アンプの設定を合わせる。 */
    fun follow(shape: GuitarShape) {
        if (seen == shape.version) return
        seen = shape.version
        drive = shape.drive
        level = shape.level
        cabinet[1].peak(if (lead) 380.0 else 130.0, 1.0, thick + shape.low, fine)
        cabinet[3].peak(2400.0, 1.1, 4.5 + shape.high, fine)
        cabinet[4].lowPass(4800.0 * shape.open, 0.75, fine)
        cabinet[5].lowPass(5400.0 * shape.open, 0.9, fine)
    }

    fun bend(hz: DoubleArray, rate: Int) {
        for (i in 0 until count) wires[i].tune(hz[i], rate)
    }

    fun run(out: DoubleArray, frames: Int) {
        for (k in 0 until frames) out[k] = 0.0
        for (i in 0 until count) wires[i].run(out, frames)
        for (k in 0 until frames) {
            riseAt = (riseAt + HALF - 1) % HALF
            rises[riseAt] = push.next(tight.next(out[k]))
            for (phase in 0..1) {
                var x = 0.0
                var at = riseAt
                var tap = phase
                while (tap < TAPS) {
                    x += rises[at] * FILTER[tap]
                    at++
                    if (at == HALF) at = 0
                    tap += 2
                }
                val first = clip(drive * 2 * x + LEAN) - CENTER
                fallAt = (fallAt + TAPS - 1) % TAPS
                falls[fallAt] = clip(2.6 * settle.next(smooth.next(first)))
            }
            var y = 0.0
            var at = fallAt
            for (tap in 0 until TAPS) {
                y += falls[at] * FILTER[tap]
                at++
                if (at == TAPS) at = 0
            }
            for (each in cabinet) y = each.next(y)
            out[k] = y * level
        }
    }

    companion object {
        const val TAPS = 32
        const val HALF = TAPS / 2

        /** 上と下で、つぶれ方を少し変える。 */
        const val LEAN = 0.25
        val CENTER = clip(LEAN)

        /** 2 倍の細かさとの行き来に使う、折り返しを止めるフィルタ。 */
        val FILTER = DoubleArray(TAPS) {
            val x = PI * (it - (TAPS - 1) / 2.0) / 2 * 0.9
            sin(x) / x * (0.5 - 0.5 * cos(2 * PI * (it + 0.5) / TAPS))
        }.also { taps ->
            val sum = taps.sum()
            for (i in taps.indices) taps[i] /= sum
        }

        /** なめらかに頭打ちにする（tanh に近い、軽い式）。 */
        fun clip(x: Double): Double = when {
            x >= 3 -> 1.0
            x <= -3 -> -1.0
            else -> x * (27 + x * x) / (27 + 9 * x * x)
        }
    }
}

/** ベースのアンプ。軽く歪ませてから、低い響きと弦の当たる音の量を変える。 */
private class BassAmp {
    private val lows = Array(CHANNELS) { Biquad() }
    private val highs = Array(CHANNELS) { Biquad() }
    private var rate = 44_100.0
    private var drive = 1.0
    private var level = 1.0
    private var flat = true
    private var seen = -1

    fun start(sampleRate: Int) {
        rate = sampleRate.toDouble()
        seen = -1
        for (each in lows) each.clear()
        for (each in highs) each.clear()
    }

    fun follow(shape: GuitarShape) {
        if (seen == shape.version) return
        seen = shape.version
        drive = shape.drive
        level = shape.level
        flat = shape.low == 0.0 && shape.high == 0.0
        for (each in lows) each.peak(80.0, 0.7, shape.low, rate)
        for (each in highs) each.peak(700.0, 0.5, shape.high, rate)
    }

    fun next(channel: Int, x: Float): Double {
        val y = Amp.clip(drive * x) * level
        return if (flat) y else highs[channel].next(lows[channel].next(y))
    }
}

/**
 * ロックの 1 音。和音は、弦をまとめて 1 つの音として鳴らす。
 *
 * 歪ませるのは、弦の音を全部重ねたあと。1 本ずつ歪ませて足すと、ギターの唸りが出ない。
 */
class GuitarVoice {
    /** まだ音が残っているか。 */
    var sounding = false
        private set

    /** 今の音量（発音中の音を選ぶときに使う）。 */
    var level = 0f
        private set

    private var sound = GuitarSound.POWER
    private var shape = GuitarShape(sound)
    private var tone: BassAmp? = null

    // 使わないあいだは場所を取らないよう、初めて鳴らすときに作る。
    private var left: Amp? = null
    private var right: Amp? = null
    private var bass: FmVoice? = null

    private val mono = DoubleArray(CONTROL)
    private val other = DoubleArray(CONTROL)
    private var plain = FloatArray(0)
    private val pitches = DoubleArray(STRINGS)
    private val bent = DoubleArray(STRINGS)
    private var count = 1

    private var rate = 44_100
    private var modulation = ToneSynth.Modulation()
    private var at = 0
    private var gate = 0
    private var fade = 1.0
    private var fadeKeep = 1.0
    private var hurry = 0.0
    private var muted = false
    private var mute = 1.0
    private var muteKeep = 1.0
    private var bite = 0.0
    private var biteKeep = 1.0
    private var strength = 1.0

    /** [offsets] は、[midi] と一緒に弾く弦（[midi] からの半音）。ほかは [FmVoice.start] と同じ。 */
    fun start(
        sound: GuitarSound,
        midi: Int,
        velocity: Float,
        gateFrames: Int,
        sampleRate: Int,
        clock: Double = 0.0,
        stretch: Double = 1.0,
        modulation: ToneSynth.Modulation = ToneSynth.Modulation(),
        offsets: IntArray? = null,
        shape: GuitarShape = GuitarShape(sound),
    ) {
        this.sound = sound
        this.shape = shape
        sounding = true
        rate = sampleRate
        if (sound == GuitarSound.BASS) {
            val voice = bass ?: FmVoice().also { bass = it }
            voice.start(FmSound.BASS, midi, velocity, gateFrames, sampleRate, clock, stretch, modulation)
            (tone ?: BassAmp().also { tone = it }).start(sampleRate)
            level = velocity * 0.5f
            return
        }
        this.modulation = modulation
        at = 0
        gate = gateFrames.coerceAtLeast(1)
        fade = 1.0
        hurry = 0.0
        val lead = sound == GuitarSound.LEAD
        muted = !lead && velocity < GuitarSound.MUTED_BELOW
        mute = 1.0
        muteKeep = if (muted) exp(-1.0 / (rate * 0.11 * stretch)) else 1.0
        bite = if (lead) 0.15 else 0.45
        biteKeep = exp(-1.0 / (rate * 0.028))
        // 押さえた音は、弱く弾いた音ではない。歪みで大きさがそろうので、少しだけ下げる。
        strength = if (muted) 0.8 else if (lead) velocity.toDouble() else velocity.toDouble().coerceAtMost(1.15)
        count = if (offsets == null || lead) 1 else min(offsets.size, STRINGS)
        for (i in 0 until count) pitches[i] = ToneSynth.frequency(midi + (offsets?.get(i) ?: 0))
        val ring = (if (muted) 0.32 else if (lead) 9.0 else 3.5) * stretch
        val seed = midi * 131 + (clock * 1000).toInt() * 31
        val one = left ?: Amp().also { left = it }
        pitches.copyInto(bent)
        // 2 人は、音の高さも弾くタイミングも、ほんの少しだけずれる。
        one.start(sound, shape, bent, count, rate, ring, muted, if (lead) 0.0 else -0.035, if (lead) 0 else late(seed), seed)
        if (!lead) {
            val two = right ?: Amp().also { right = it }
            pitches.copyInto(bent)
            two.start(sound, shape, bent, count, rate, ring, muted, 0.04, late(seed + 7), seed + 100)
        }
        level = strength.toFloat()
    }

    private fun late(seed: Int): Int = ((seed * 1_103_515_245 + 12_345) ushr 16).mod(1000) * rate / 1000 * 5 / 1000

    /** 弦を止める。[hurry] 秒を渡すと、その速さで消す。 */
    fun release(hurry: Double = 0.0) {
        if (sound == GuitarSound.BASS) {
            bass?.release(hurry)
            return
        }
        if (gate > at) gate = at
        this.hurry = hurry
    }

    fun silence() {
        sounding = false
        level = 0f
    }

    /** [out]（左右交互）の [offset] フレーム目から足し込む。[bassShape] は、ベースのつまみの位置。 */
    fun render(out: FloatArray, offset: Int, count: Int, bassShape: FmShape, gainLeft: Float, gainRight: Float) {
        if (sound == GuitarSound.BASS) return renderBass(out, offset, count, bassShape, gainLeft, gainRight)
        var done = 0
        while (done < count && sounding) {
            val phase = at % CONTROL
            if (phase == 0) control()
            if (!sounding) return
            val frames = min(count - done, CONTROL - phase)
            sing(out, offset + done, frames, gainLeft, gainRight)
            at += frames
            done += frames
        }
    }

    private fun renderBass(out: FloatArray, offset: Int, count: Int, shape: FmShape, gainLeft: Float, gainRight: Float) {
        val voice = bass ?: return silence()
        if (plain.size < count * CHANNELS) plain = FloatArray(count * CHANNELS)
        plain.fill(0f, 0, count * CHANNELS)
        voice.render(plain, 0, count, shape, 1f, 1f)
        val left = gainLeft * sound.gain
        val right = gainRight * sound.gain
        val tone = tone!!
        tone.follow(this.shape)
        for (k in 0 until count) {
            val at = (offset + k) * CHANNELS
            out[at] += (tone.next(0, plain[k * CHANNELS]) * left).toFloat()
            out[at + 1] += (tone.next(1, plain[k * CHANNELS + 1]) * right).toFloat()
        }
        level = voice.level
        sounding = voice.sounding
    }

    private fun control() {
        left?.follow(shape)
        right?.follow(shape)
        if (modulation.vibratoDepth > 0.0) {
            val semitones = ToneSynth.semitoneOffset(modulation, (at.toDouble() / rate * ToneSynth.TICKS_PER_SECOND).toInt())
            for (i in 0 until count) bent[i] = pitches[i] * 2.0.pow(semitones / 12)
            left?.bend(bent, rate)
        }
        fadeKeep = if (at < gate) 1.0 else {
            // 長く伸ばした音は、手を離したあともゆっくり消える。
            val seconds = if (hurry > 0.0) hurry else if (gate > rate) LONG_RELEASE else RELEASE
            exp(-1.0 / (seconds * rate))
        }
        level = (strength * fade * mute).toFloat()
        if (fade * mute < SILENT) silence()
    }

    private fun sing(out: FloatArray, offset: Int, frames: Int, gainLeft: Float, gainRight: Float) {
        val lead = sound == GuitarSound.LEAD
        left!!.run(mono, frames)
        if (!lead) right!!.run(other, frames)
        val amp = strength * sound.gain
        var write = offset * CHANNELS
        for (k in 0 until frames) {
            var size = amp * fade * mute * (1 + bite)
            if (at + k < RISE) size *= (at + k).toDouble() / RISE
            fade *= fadeKeep
            mute *= muteKeep
            bite *= biteKeep
            val a = mono[k] * size
            val b = if (lead) a else other[k] * size
            out[write] += ((if (lead) a else a * 0.95 + b * 0.05) * gainLeft).toFloat()
            out[write + 1] += ((if (lead) b else b * 0.95 + a * 0.05) * gainRight).toFloat()
            write += CHANNELS
        }
    }

    internal companion object {
        const val STRINGS = 3
        const val CONTROL = 32
        const val RISE = 40
        const val RELEASE = 0.005
        const val LONG_RELEASE = 0.12
        const val SILENT = 0.001
    }
}
