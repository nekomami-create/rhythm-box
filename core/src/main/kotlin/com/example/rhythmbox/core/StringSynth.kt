package com.example.rhythmbox.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.serialization.Serializable

/** 弦の音のつまみ。並びは画面の並びでもある。 */
enum class StringKnob(val label: String) {
    PLACE("弾く場所"),
    PICK("弾く硬さ"),
    RING("余韻"),
    FRESH("弦の新しさ"),
    STIFF("弦の硬さ"),
    BODY("胴の大きさ"),
}

/** つまみ 6 つの位置（どれも 0〜1）。 */
@Serializable
data class StringKnobs(
    val place: Float = 0.5f,
    val pick: Float = 0.5f,
    val ring: Float = 0.5f,
    val fresh: Float = 0.5f,
    val stiff: Float = 0.3f,
    val body: Float = 0.5f,
) {
    operator fun get(knob: StringKnob): Float = when (knob) {
        StringKnob.PLACE -> place
        StringKnob.PICK -> pick
        StringKnob.RING -> ring
        StringKnob.FRESH -> fresh
        StringKnob.STIFF -> stiff
        StringKnob.BODY -> body
    }

    fun with(knob: StringKnob, value: Float): StringKnobs {
        val v = safe(value)
        return when (knob) {
            StringKnob.PLACE -> copy(place = v)
            StringKnob.PICK -> copy(pick = v)
            StringKnob.RING -> copy(ring = v)
            StringKnob.FRESH -> copy(fresh = v)
            StringKnob.STIFF -> copy(stiff = v)
            StringKnob.BODY -> copy(body = v)
        }
    }

    /** 壊れたファイルの値も、0〜1 に収める。 */
    fun coerced(): StringKnobs =
        StringKnobs(safe(place), safe(pick), safe(ring), safe(fresh), safe(stiff), safe(body))

    private fun safe(value: Float): Float = if (value.isNaN()) 0f else value.coerceIn(0f, 1f)
}

/** 胴の響き 1 つ。[hz] の高さで、[q] が大きいほど細く長く響く。 */
internal class BodyMode(val hz: Double, val q: Double, val gain: Double)

/** はじく弦の音色。どれも計算で作っていて、録音した音は使っていない。 */
@Serializable
enum class StringSound(
    val label: String,
    /** 音の高さどおりの成分と、4 kHz あたりの成分が、1/1000 に減るまでの秒数。 */
    internal val ring: Double,
    internal val glint: Double,
    /** 弾いた瞬間の、こすれる音の量。 */
    internal val scrape: Double,
    /** はじいた音の、高い成分の多さ。 */
    internal val tilt: Double,
    /** 弦の音がそのまま聞こえる量と、胴の響き。 */
    internal val direct: Double,
    internal val modes: List<BodyMode>,
    /** 弾き終えた音が消えるまでの速さ（秒）。琴とハープは、手で止めずに響かせる。 */
    internal val release: Double,
    /** 和音を弾くときに、隣の弦へ移るまでの秒数。 */
    val strum: Double,
    internal val gain: Double,
    /** つまみのはじめの位置。 */
    val knobs: StringKnobs,
) {
    GUITAR(
        "ギター", 5.8, 0.44, 0.075, 2.2, 0.58,
        listOf(
            BodyMode(106.0, 6.5, 1.35), BodyMode(208.0, 7.0, 1.40), BodyMode(315.0, 7.5, 1.00),
            BodyMode(450.0, 8.0, 0.85), BodyMode(820.0, 8.0, 0.55), BodyMode(1850.0, 4.5, 0.35),
        ),
        release = 0.06, strum = 0.011, gain = 1.06,
        StringKnobs(0.66f, 0.54f, 0.54f, 0.46f, 0.25f, 0.55f),
    ),
    BASS(
        "ベース", 6.0, 0.30, 0.04, 1.5, 0.9,
        listOf(BodyMode(90.0, 4.0, 0.4), BodyMode(240.0, 5.0, 0.2)),
        release = 0.045, strum = 0.0, gain = 0.92,
        StringKnobs(0.75f, 0.47f, 0.5f, 0.5f, 0.5f, 0.5f),
    ),
    KOTO(
        "琴", 3.2, 0.50, 0.16, 4.0, 0.5,
        listOf(
            BodyMode(180.0, 12.0, 0.7), BodyMode(370.0, 14.0, 0.8), BodyMode(640.0, 12.0, 0.7),
            BodyMode(1100.0, 10.0, 0.6), BodyMode(2400.0, 4.0, 0.5),
        ),
        release = 0.30, strum = 0.03, gain = 1.25,
        StringKnobs(0.39f, 0.89f, 0.5f, 0.5f, 0.5f, 0.5f),
    ),
    HARP(
        "ハープ", 5.0, 0.45, 0.02, 2.0, 0.7,
        listOf(BodyMode(150.0, 8.0, 0.6), BodyMode(320.0, 9.0, 0.6), BodyMode(700.0, 7.0, 0.35)),
        release = 0.45, strum = 0.03, gain = 0.8,
        StringKnobs(0.9f, 0.4f, 0.55f, 0.5f, 0.15f, 0.6f),
    ),
}

/** 曲に書いてあるつまみの位置。まだ触っていない音色は、はじめの位置。 */
fun Map<StringSound, StringKnobs>.of(sound: StringSound): StringKnobs = this[sound] ?: sound.knobs

/** 音色とつまみの位置を、音を作るときの数に直したもの。何度も使い回す（音声スレッドで物を作らない）。 */
class StringShape {
    internal var sound = StringSound.GUITAR
        private set

    /** 変わるたびに増える。鳴っている弦は、変わったときだけ計算し直す。 */
    internal var version = 0
        private set

    /** 弦の端からはじく場所までの割合。 */
    internal var place = 0.0
    /** はじく動きの長さ（秒）。短いほど硬い。 */
    internal var touch = 0.0
    internal var scrape = 0.0
    internal var ring = 0.0
    internal var glint = 0.0
    internal var release = 0.0
    internal var stiff = 0.0

    internal var modes = 0
    internal val turn = DoubleArray(MAX_MODES)
    internal val keep = DoubleArray(MAX_MODES)
    internal val gain = DoubleArray(MAX_MODES)

    fun set(sound: StringSound, knobs: StringKnobs, sampleRate: Int) =
        set(sound, knobs.place, knobs.pick, knobs.ring, knobs.fresh, knobs.stiff, knobs.body, sampleRate)

    fun set(
        sound: StringSound, place: Float, pick: Float, ring: Float, fresh: Float, stiff: Float, body: Float, sampleRate: Int,
    ) {
        this.sound = sound
        version++
        this.place = 0.02 * 25.0.pow(place.toDouble()) // 端のすぐそばから、真ん中まで
        touch = 0.0024 * 0.027.pow(pick.toDouble())
        scrape = sound.scrape * (0.3 + pick * 1.1)
        // 左いっぱいは手で押さえた音、右いっぱいは 4 倍長く。
        val long = (if (ring < 0.5f) 14.0 else 4.0).pow(ring * 2.0 - 1.0)
        this.ring = sound.ring * long
        glint = sound.glint * long * 6.0.pow(fresh * 2.0 - 1.0)
        release = sound.release * long.coerceIn(0.4, 3.0)
        this.stiff = 0.65 * stiff.toDouble().pow(1.2)

        val size = 2.0.pow((0.5 - body) * 2.0) // 胴が大きいほど、低く響く
        modes = min(sound.modes.size, MAX_MODES)
        for (i in 0 until modes) {
            val mode = sound.modes[i]
            val w = 2 * PI * mode.hz * size / sampleRate
            val r = exp(-w / (2 * mode.q))
            turn[i] = 2 * r * cos(w)
            keep[i] = -r * r
            gain[i] = mode.gain * (1 - r) * 2 * sin(w)
        }
    }

    internal companion object {
        const val MAX_MODES = 6
    }
}

/**
 * 弦 1 本の、1 つの向きの揺れ。
 *
 * はじいた形は両側へ走る波になり、端で跳ね返って戻ってくる。1 往復ぶんの波を輪にして
 * 回し、1 周ごとに、失われるぶん（高い音ほど速い）と、硬さによる遅れを足す。
 */
private class StringWave {
    private var line = FloatArray(START_SIZE)
    private var mask = START_SIZE - 1
    private var write = 0

    private var whole = 0
    private var keep = 0.0
    private var dull = 0.0
    private var stiff = 0.0

    /** 1 サンプルに満たない長さの分。揺らすときだけ、なめらかに動かせるほうの式を使う。 */
    private var tune = 0.0
    private var bent = false
    private var h0 = 0.0
    private var h1 = 0.0
    private var h2 = 0.0
    private var h3 = 0.0

    private var low = 0.0
    private var tx = 0.0
    private var ty = 0.0
    private var x1 = 0.0
    private var y1 = 0.0
    private var x2 = 0.0
    private var y2 = 0.0
    private var x3 = 0.0
    private var y3 = 0.0

    fun clear(longest: Int) {
        if (line.size < longest) {
            var size = line.size
            while (size < longest) size *= 2
            line = FloatArray(size)
            mask = size - 1
        } else {
            line.fill(0f)
        }
        write = 0
        low = 0.0
        tx = 0.0
        ty = 0.0
        x1 = 0.0
        y1 = 0.0
        x2 = 0.0
        y2 = 0.0
        x3 = 0.0
        y3 = 0.0
    }

    /** [ring] と [glint] は、[hz] の成分と高い成分が 1/1000 に減るまでの秒数。 */
    fun lose(hz: Double, rate: Int, ring: Double, glint: Double, stiff: Double) {
        val w = 2 * PI * hz / rate
        val high = min(2 * PI * max(GLINT_HZ, hz * 3) / rate, PI * 0.95)
        val want = 10.0.pow(-3.0 / (hz * ring))
        val ratio = min(1.0, 10.0.pow(-3.0 / (hz * glint)) / want)
        val cosLow = cos(w)
        val cosHigh = cos(high)
        var from = 0.0
        var to = MOST_DULL
        repeat(HALVINGS) {
            val a = (from + to) / 2
            val gain = sqrt((1 - 2 * a * cosLow + a * a) / (1 - 2 * a * cosHigh + a * a))
            if (gain > ratio) from = a else to = a
        }
        dull = (from + to) / 2
        this.stiff = -stiff
        // 高い音は 1 周が短い。遅れのほうが長くなるなら、くもりと硬さを減らす。
        val round = rate / hz
        while (round - lag(w) < SHORTEST && (dull > 0.01 || this.stiff < -0.01)) {
            dull *= 0.7
            this.stiff *= 0.7
        }
        keep = min(MOST_KEPT, want * sqrt(1 - 2 * dull * cosLow + dull * dull) / (1 - dull)) * (1 - dull)
    }

    private fun lag(w: Double): Double {
        val s = sin(w)
        val c = cos(w)
        val filter = atan2(dull * s, 1 - dull * c)
        val bend = -(atan2(-s, stiff + c) - atan2(-stiff * s, 1 + stiff * c))
        return (filter + STAGES * bend) / w
    }

    /** 1 周の長さを [hz] に合わせる。[bend] は、鳴らしながら高さを動かす音。 */
    fun tune(hz: Double, rate: Int, bend: Boolean) {
        val w = 2 * PI * hz / rate
        val rest = max(SHORTEST - 1, rate / hz - lag(w))
        bent = bend
        if (bend) {
            whole = rest.toInt()
            val d = rest - whole
            h0 = -d * (d - 1) * (d - 2) / 6
            h1 = (d + 1) * (d - 1) * (d - 2) / 2
            h2 = -(d + 1) * d * (d - 2) / 2
            h3 = (d + 1) * d * (d - 1) / 6
        } else {
            whole = (rest - 0.5).toInt()
            val d = rest - whole
            tune = sin((1 - d) * w / 2) / sin((1 + d) * w / 2)
        }
    }

    /** [push] から読んだ力を加えながら [frames] 進め、揺れを [out] に [share] 倍で足す。 */
    fun run(push: FloatArray, pushAt: Int, pushed: Int, out: DoubleArray, frames: Int, share: Double) {
        val line = line
        val mask = mask
        val c = stiff
        for (k in 0 until frames) {
            var v = if (bent) {
                line[(write - whole + 1) and mask] * h0 + line[(write - whole) and mask] * h1 +
                    line[(write - whole - 1) and mask] * h2 + line[(write - whole - 2) and mask] * h3
            } else {
                val x = line[(write - whole) and mask].toDouble()
                ty = tune * x + tx - tune * ty
                tx = x
                ty
            }
            low = keep * v + dull * low
            v = low
            y1 = c * v + x1 - c * y1
            x1 = v
            y2 = c * y1 + x2 - c * y2
            x2 = y1
            y3 = c * y2 + x3 - c * y3
            x3 = y2
            v = y3
            if (pushAt + k < pushed) v += push[pushAt + k]
            line[write] = v.toFloat()
            write = (write + 1) and mask
            out[k] += v * share
        }
    }

    companion object {
        const val START_SIZE = 2048
        const val GLINT_HZ = 4000.0
        const val HALVINGS = 24
        const val MOST_DULL = 0.98
        const val MOST_KEPT = 0.99995
        const val STAGES = 3
        const val SHORTEST = 4.0
    }
}

/**
 * はじいた弦の 1 音（物理モデル）。
 *
 * 弦は縦と横に揺れ、向きごとに減る速さがわずかに違うので、速く減って長く残る。
 * 「弾く場所」と「弾く硬さ」は弾いた瞬間に決まり、残りのつまみは鳴っている音にも効く。
 */
class StringVoice {
    /** まだ音が残っているか。 */
    var sounding = false
        private set

    /** 今の音量（発音中の音を選ぶときに使う）。 */
    var level = 0f
        private set

    private val up = StringWave()
    private val side = StringWave()
    private var push = FloatArray(StringWave.START_SIZE)
    private var pushed = 0
    private val mono = DoubleArray(CONTROL)
    private val m1 = DoubleArray(StringShape.MAX_MODES)
    private val m2 = DoubleArray(StringShape.MAX_MODES)

    private var rate = 44_100
    private var midi = 60
    private var hz = 0.0
    private var velocity = 1.0
    private var stretch = 1.0
    private var clock = 0.0
    private var modulation = ToneSynth.Modulation()
    private val offsets = IntArray(MAX_ARPEGGIO)
    private var offsetCount = 0
    private var offsetTicks = ToneSynth.ARPEGGIO_TICKS

    /** はじくまで待つフレーム数（和音の弦を、順にはじくため）。 */
    private var wait = 0

    /** はじいてからのフレーム数と、手を離すフレーム。 */
    private var at = 0
    private var gate = 0
    private var hurry = 0.0
    private var fade = 1.0
    private var fadeTo = 1.0
    private var seen = -1
    private var tuned = 0.0
    private var moving = false
    private var peak = 0.0

    /**
     * [order] は、和音の何番めの弦か。弦から弦へ移る時間だけ遅れてはじく。
     * ほかは [FmVoice.start] と同じ。
     */
    fun start(
        sound: StringSound,
        midi: Int,
        velocity: Float,
        gateFrames: Int,
        sampleRate: Int,
        clock: Double = 0.0,
        stretch: Double = 1.0,
        modulation: ToneSynth.Modulation = ToneSynth.Modulation(),
        arpeggio: IntArray? = null,
        arpeggioTicks: Int = ToneSynth.ARPEGGIO_TICKS,
        order: Int = 0,
    ) {
        sounding = true
        rate = sampleRate
        this.midi = midi
        hz = ToneSynth.frequency(midi)
        this.velocity = velocity.toDouble()
        this.stretch = stretch
        this.clock = clock
        this.modulation = modulation
        offsetCount = min(arpeggio?.size ?: 0, MAX_ARPEGGIO)
        for (i in 0 until offsetCount) offsets[i] = arpeggio!![i]
        offsetTicks = arpeggioTicks
        moving = offsetCount > 1 || modulation.vibratoDepth > 0.0
        wait = (order * sound.strum * sampleRate).toInt()
        at = 0
        gate = (gateFrames - wait).coerceAtLeast(1)
        hurry = 0.0
        fade = 1.0
        fadeTo = 1.0
        peak = 0.0
        level = velocity * WAITING_LEVEL
    }

    /** 弦に手を触れて止める。[hurry] 秒を渡すと、音色の余韻を待たずに消す。 */
    fun release(hurry: Double = 0.0) {
        if (wait > 0) return silence()
        if (gate > at) gate = at
        this.hurry = hurry
    }

    fun silence() {
        sounding = false
        level = 0f
    }

    /** [out]（左右交互）の [offset] フレーム目から [count] フレームを足し込む。 */
    fun render(out: FloatArray, offset: Int, count: Int, shape: StringShape, gainLeft: Float, gainRight: Float) {
        var done = min(wait, count)
        wait -= done
        while (done < count && sounding) {
            val phase = at % CONTROL
            if (phase == 0) {
                if (at == 0) pluck(shape)
                control(shape)
                if (!sounding) return
            }
            val frames = min(count - done, CONTROL - phase)
            sing(out, offset + done, frames, shape, gainLeft.toDouble(), gainRight.toDouble())
            at += frames
            done += frames
        }
    }

    /** はじく動きを作る。 */
    private fun pluck(shape: StringShape) {
        val round = rate / hz
        val longest = (rate / LOWEST_HZ).toInt()
        up.clear(longest)
        side.clear(longest)
        if (push.size < longest) push = FloatArray(longest)
        m1.fill(0.0)
        m2.fill(0.0)
        seen = -1

        // 強く弾くほど、動きは短く鋭くなる。端から跳ね返った分が重なって、弾く場所の音色になる。
        val width = max(3, (rate * shape.touch * (1.5 - 0.8 * velocity)).toInt())
        val back = max(1, (round * shape.place).toInt())
        pushed = min(push.size, back + width * 2 + TAIL)
        val leak = exp(-2 * PI * hz * shape.sound.tilt / rate)
        var seed = midi * 7919 + (clock * 1000).toInt() * 31 + 17
        var body = 0.0
        var scrape = shape.scrape / 14
        val scrapeKeep = exp(-1.0 / (rate * SCRAPE_SECONDS))
        for (i in 0 until pushed) {
            seed = seed * 1_103_515_245 + 12_345
            body = body * leak + seed / 2_147_483_648.0 * scrape
            scrape *= scrapeKeep
            if (i < width) body += (1 - cos(2 * PI * (i + 0.5) / width)) / width
            push[i] = body.toFloat()
        }
        var power = 0.0
        var top = 0.0
        for (i in pushed - 1 downTo 0) {
            val echo = if (i >= back) push[i - back] else 0f
            val value = (push[i] - echo) * min(1.0, (pushed - i) / 200.0)
            push[i] = value.toFloat()
            power += value * value
            top = max(top, abs(value))
        }
        // つまみや音の高さで、音量が変わりすぎないようにそろえる。鋭い音は、出だしの山で止める。
        val even = min(0.25 / sqrt(max(power, 1e-12) / round) * min(1.25, (165 / hz).pow(0.15)), MOST_PUSH / max(top, 1e-9))
        for (i in 0 until pushed) push[i] = (push[i] * even).toFloat()
    }

    /** 時間とつまみで変わる分を決め直す。 */
    private fun control(shape: StringShape) {
        var pitch = hz
        if (moving) {
            val tick = (at.toDouble() / rate * ToneSynth.TICKS_PER_SECOND).toInt()
            var semitones = ToneSynth.semitoneOffset(modulation, tick)
            if (offsetCount > 0) semitones += offsets[ToneSynth.arpeggioIndex(tick, offsetCount, offsetTicks)]
            if (semitones != 0.0) pitch = min(hz * 2.0.pow(semitones / 12.0), rate / 8.0)
        }
        val fresh = seen != shape.version
        if (fresh) {
            seen = shape.version
            val ring = shape.ring * stretch
            val glint = shape.glint * stretch
            up.lose(hz, rate, ring, glint, shape.stiff)
            side.lose(hz, rate, ring * SIDE_RING, glint * SIDE_GLINT, shape.stiff)
        }
        if (fresh || pitch != tuned) {
            tuned = pitch
            up.tune(pitch * UP_DETUNE, rate, moving)
            side.tune(pitch * SIDE_DETUNE, rate, moving)
        }
        fade = fadeTo
        if (at >= gate) {
            val seconds = if (hurry > 0.0) hurry else shape.release * stretch.coerceIn(0.5, 2.0)
            fadeTo = fade * exp(-CONTROL / (seconds * rate))
        }
        peak *= PEAK_KEEP
        level = (peak * fade).toFloat()
        if (at > pushed && level < SILENT) silence()
    }

    private fun sing(out: FloatArray, offset: Int, frames: Int, shape: StringShape, gainLeft: Double, gainRight: Double) {
        mono.fill(0.0)
        up.run(push, at, pushed, mono, frames, 0.7)
        side.run(push, at, pushed, mono, frames, 0.5)
        val sound = shape.sound
        val amp = velocity * sound.gain
        val from = at % CONTROL
        val slope = (fadeTo - fade) / CONTROL
        val modes = shape.modes
        var write = offset * CHANNELS
        for (k in 0 until frames) {
            val v = mono[k]
            var y = v * sound.direct
            for (i in 0 until modes) {
                val o = v + shape.turn[i] * m1[i] + shape.keep[i] * m2[i]
                m2[i] = m1[i]
                m1[i] = o
                y += o * shape.gain[i]
            }
            y *= amp
            val size = abs(y)
            if (size > peak) peak = size
            y *= fade + slope * (from + k)
            out[write] += (y * gainLeft).toFloat()
            out[write + 1] += (y * gainRight).toFloat()
            write += CHANNELS
        }
    }

    private companion object {
        const val CONTROL = 32
        const val SILENT = 1e-4f
        const val PEAK_KEEP = 0.98
        const val WAITING_LEVEL = 0.3f
        const val TAIL = 400
        const val MOST_PUSH = 0.55
        const val SCRAPE_SECONDS = 0.0019

        /** 鳴らせるいちばん低い音。 */
        const val LOWEST_HZ = 24.0

        /** 2 つの向きの、高さのわずかな違いと、横向きの減る速さ。 */
        const val UP_DETUNE = 1.0002
        const val SIDE_DETUNE = 0.9997
        const val SIDE_RING = 0.32
        const val SIDE_GLINT = 0.6
        const val MAX_ARPEGGIO = 8
    }
}
