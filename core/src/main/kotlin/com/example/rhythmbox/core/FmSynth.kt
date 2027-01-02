package com.example.rhythmbox.core

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt
import kotlinx.serialization.Serializable

/** FM 音源のつまみ。並びは画面の並びでもある。 */
enum class FmKnob(val label: String) {
    BRIGHT("明るさ"),
    METAL("金属感"),
    ATTACK("アタック"),
    RING("余韻"),
    WOBBLE("揺れ"),
    ROUGH("荒さ"),
}

/** つまみ 6 つの位置（どれも 0〜1）。 */
@Serializable
data class FmKnobs(
    val bright: Float = 0.5f,
    val metal: Float = 0f,
    val attack: Float = 0f,
    val ring: Float = 0.5f,
    val wobble: Float = 0f,
    val rough: Float = 0f,
) {
    operator fun get(knob: FmKnob): Float = when (knob) {
        FmKnob.BRIGHT -> bright
        FmKnob.METAL -> metal
        FmKnob.ATTACK -> attack
        FmKnob.RING -> ring
        FmKnob.WOBBLE -> wobble
        FmKnob.ROUGH -> rough
    }

    fun with(knob: FmKnob, value: Float): FmKnobs {
        val v = safe(value)
        return when (knob) {
            FmKnob.BRIGHT -> copy(bright = v)
            FmKnob.METAL -> copy(metal = v)
            FmKnob.ATTACK -> copy(attack = v)
            FmKnob.RING -> copy(ring = v)
            FmKnob.WOBBLE -> copy(wobble = v)
            FmKnob.ROUGH -> copy(rough = v)
        }
    }

    /** 壊れたファイルの値も、0〜1 に収める。 */
    fun coerced(): FmKnobs =
        FmKnobs(safe(bright), safe(metal), safe(attack), safe(ring), safe(wobble), safe(rough))

    private fun safe(value: Float): Float = if (value.isNaN()) 0f else value.coerceIn(0f, 1f)
}

/**
 * 揺らす側の音 1 つ。[ratio] は鳴らす高さの何倍か、[depth] は揺らす深さ、
 * [decay] は浅くなっていく速さ（秒）、[rest] は浅くなったあとに残る割合。
 */
internal class FmOperator(val ratio: Double, val depth: Double, val decay: Double, val rest: Double)

/**
 * FM 音源の音色。どれも自作で、市販の音源の音色データは使っていない。
 *
 * 1 音は「本体」2 つでできていて、それぞれを別の音で揺らす。[body] は 1 つめの本体を
 * 揺らして音色の芯を作り、[strike] は 2 つめを揺らして叩いた瞬間のきらめきを作る。
 * [metal] は半端な比率で 1 つめを揺らし、鐘のような濁りを足す（「金属感」のつまみ）。
 *
 * 本体 2 つの高さをずらすと厚みは出るが、同じくらいの強さだと、打ち消し合って音の芯が
 * 消えては戻る（うねり）。ずらすなら、片方を小さくする。[body] の深さが 2.4 あたりを通ると、
 * 同じように芯が抜けるので、減っていく途中で通らない深さにする。
 */
@Serializable
enum class FmSound(
    val label: String,
    /** 本体 2 つの、鳴らす高さに対する比率と、2 つめを混ぜる割合。 */
    internal val first: Double,
    internal val second: Double,
    internal val mix: Double,
    internal val body: FmOperator,
    internal val strike: FmOperator,
    internal val metal: FmOperator,
    /** 揺れが深くなるまでの時間。管楽器は、吹き始めてから明るくなる。 */
    internal val rise: Double,
    internal val decay: Double,
    internal val sustain: Double,
    internal val release: Double,
    internal val gain: Double,
    /** つまみのはじめの位置。 */
    val knobs: FmKnobs,
) {
    EPIANO(
        "エレピ", 1.0, 1.0, 0.42,
        FmOperator(1.0, 1.25, 1.1, 0.25), FmOperator(7.0, 0.75, 0.16, 0.02), FmOperator(3.46, 1.6, 0.4, 0.08),
        rise = 0.0, decay = 1.9, sustain = 0.0, release = 0.22, gain = 0.193,
        FmKnobs(0.5f, 0.12f, 0.05f, 0.5f, 0.22f, 0.05f),
    ),
    // 余韻のつまみは左寄りから始める。真ん中より右だと、指を離しても 3 秒近く残り、旋律の音が重なって濁る。
    BELL(
        "ベル", 1.0, 2.76, 0.3,
        FmOperator(3.5, 1.5, 1.6, 0.3), FmOperator(5.4, 0.7, 0.5, 0.1), FmOperator(1.41, 1.5, 1.3, 0.25),
        rise = 0.0, decay = 2.6, sustain = 0.0, release = 0.9, gain = 0.2,
        FmKnobs(0.5f, 0.4f, 0.02f, 0.25f, 0.12f, 0f),
    ),
    BASS(
        "ベース", 1.0, 0.5, 0.36,
        FmOperator(1.0, 1.0, 0.35, 0.5), FmOperator(2.0, 0.8, 0.09, 0.05), FmOperator(2.41, 1.5, 0.12, 0.06),
        rise = 0.0, decay = 0.7, sustain = 0.35, release = 0.07, gain = 0.51,
        FmKnobs(0.5f, 0.08f, 0.02f, 0.45f, 0f, 0.18f),
    ),
    BRASS(
        "ブラス", 1.0, 1.0015, 0.2,
        FmOperator(1.0, 1.55, 0.5, 0.8), FmOperator(1.0, 1.7, 0.6, 0.7), FmOperator(2.6, 1.2, 0.3, 0.12),
        rise = 0.055, decay = 0.8, sustain = 0.78, release = 0.11, gain = 0.29,
        FmKnobs(0.5f, 0.05f, 0.34f, 0.45f, 0.16f, 0.22f),
    ),
}

/** 曲に書いてあるつまみの位置。まだ触っていない音色は、はじめの位置。 */
fun Map<FmSound, FmKnobs>.of(sound: FmSound): FmKnobs = this[sound] ?: sound.knobs

/** つまみの位置を、音を作るときの数に直したもの。何度も使い回す（音声スレッドで物を作らない）。 */
class FmShape {
    internal var bright = 0.0
    internal var metal = 0.0
    internal var metalRest = 0.0

    /** 立ち上がりの長さ（秒）。1.5 ミリ秒から 0.63 秒まで。 */
    var attack = 0.0
        private set

    /** 減っていく長さの倍率。1/5 から 5 倍まで。 */
    var ring = 1.0
        private set
    internal var rough = 0.0
    internal var push = 1.0
    internal var wobble = 0.0

    fun set(knobs: FmKnobs) =
        set(knobs.bright, knobs.metal, knobs.attack, knobs.ring, knobs.wobble, knobs.rough)

    fun set(bright: Float, metal: Float, attack: Float, ring: Float, wobble: Float, rough: Float) {
        this.bright = (bright * 2.0).pow(1.6) // 真ん中で 1 倍、右いっぱいで約 3 倍
        this.metal = metal.toDouble().pow(1.3) * 3.4
        metalRest = metal * 0.25 // 金属感は、上げるほど長く残る
        this.attack = 0.0015 * 420.0.pow(attack.toDouble())
        this.ring = 5.0.pow(ring * 2.0 - 1.0)
        this.rough = rough.toDouble().pow(1.2) * 1.7 / (4 * PI) // 直前 2 サンプルの平均で、周の数にする
        push = 1.0 + rough * rough * 1.3 // 荒さを上げるほど、揺らす深さも足す
        this.wobble = wobble.toDouble()
    }
}

/**
 * FM 音源の 1 音。
 *
 * 音量や揺らす深さは [CONTROL] サンプルごとに決め直し、そのあいだは滑らかにつなぐ。
 * [FmShape] を毎回読むので、鳴っている音もつまみに付いてくる。
 */
class FmVoice {
    /** まだ音が残っているか。 */
    var sounding = false
        private set

    /** 今の音量（発音中の音を選ぶときに使う）。 */
    var level = 0f
        private set

    private var sound = FmSound.EPIANO
    private var rate = 44_100
    private var hz = 0.0
    private var velocity = 1.0
    private var stretch = 1.0
    private var soft = 1.0
    private var tilt = 1.0
    private var modulation = ToneSynth.Modulation()
    private val offsets = IntArray(MAX_ARPEGGIO)
    private var offsetCount = 0
    private var offsetTicks = ToneSynth.ARPEGGIO_TICKS

    /** 鳴り始めてからのフレーム数と、鍵を離すフレーム。 */
    private var at = 0
    private var gate = 0
    private var fade = 1.0

    /** 急いで消すときの速さ（秒）。0 なら音色どおりに消える。 */
    private var hurry = 0.0
    private var lfo = 0.0
    private var wanted = 0.0
    private var amp = 0.0
    private var left = 1.0
    private var right = 1.0

    // 本体 2 つと、揺らす音 3 つの位相（1.0 で 1 周）と、1 サンプルで進む量。
    private var p1 = 0.0
    private var p2 = 0.0
    private var q1 = 0.0
    private var q2 = 0.0
    private var q3 = 0.0
    private var s1 = 0.0
    private var s2 = 0.0
    private var r1 = 0.0
    private var r2 = 0.0
    private var r3 = 0.0

    // 揺らす深さ（周の数）の、行き先と今の値。
    private var d1 = 0.0
    private var d2 = 0.0
    private var d3 = 0.0
    private var i1 = 0.0
    private var i2 = 0.0
    private var i3 = 0.0

    /** 自分で自分を揺らすための、直前の 2 サンプル。 */
    private var f1 = 0.0
    private var f2 = 0.0

    /**
     * [clock] は曲の時計（秒）。同じ時刻に鳴り始めた音は、ゆれがそろう。
     * [stretch] は「音の伸び」の倍率。
     */
    fun start(
        sound: FmSound,
        midi: Int,
        velocity: Float,
        gateFrames: Int,
        sampleRate: Int,
        clock: Double = 0.0,
        stretch: Double = 1.0,
        modulation: ToneSynth.Modulation = ToneSynth.Modulation(),
        arpeggio: IntArray? = null,
        arpeggioTicks: Int = ToneSynth.ARPEGGIO_TICKS,
    ) {
        sounding = true
        this.sound = sound
        rate = sampleRate
        hz = ToneSynth.frequency(midi)
        this.velocity = velocity.toDouble()
        this.stretch = stretch
        this.modulation = modulation
        offsetCount = min(arpeggio?.size ?: 0, MAX_ARPEGGIO)
        for (i in 0 until offsetCount) offsets[i] = arpeggio!![i]
        offsetTicks = arpeggioTicks
        soft = min(1.6, 2.0.pow((57 - midi) / 30.0)) // 高い音ほど浅く揺らす
        tilt = min(1.25, 2.0.pow((60 - midi) / 60.0))
        at = 0
        gate = gateFrames.coerceAtLeast(1)
        fade = 1.0
        hurry = 0.0
        lfo = clock
        wanted = 0.0
        amp = 0.0
        level = 0f
        p1 = 0.0
        p2 = 0.0
        q1 = 0.0
        q2 = 0.0
        q3 = 0.0
        f1 = 0.0
        f2 = 0.0
    }

    /** 鍵を離す。[hurry] 秒を渡すと、音色の余韻を待たずに消す。 */
    fun release(hurry: Double = 0.0) {
        if (gate > at) gate = at
        this.hurry = hurry
    }

    fun silence() {
        sounding = false
        level = 0f
    }

    /** [out]（左右交互）の [offset] フレーム目から [count] フレームを足し込む。 */
    fun render(out: FloatArray, offset: Int, count: Int, shape: FmShape, gainLeft: Float, gainRight: Float) {
        var done = 0
        while (done < count) {
            val phase = at % CONTROL
            if (phase == 0) {
                control(shape)
                if (!sounding) return
            }
            val frames = min(count - done, CONTROL - phase)
            if (gainLeft > 0f || gainRight > 0f) {
                sing(out, offset + done, frames, shape.rough, gainLeft * left, gainRight * right)
            } else {
                amp = wanted
            }
            at += frames
            done += frames
        }
    }

    private fun sing(out: FloatArray, offset: Int, frames: Int, rough: Double, gainLeft: Double, gainRight: Double) {
        val mix = sound.mix
        val direct = 1.0 - mix
        var write = offset * CHANNELS
        for (k in 0 until frames) {
            i1 += (d1 - i1) * NEAR
            i2 += (d2 - i2) * NEAR
            i3 += (d3 - i3) * NEAR
            amp += (wanted - amp) * NEAR
            val back = (f1 + f2) * rough
            val m1 = ToneSynth.sine(q1 + back)
            f2 = f1
            f1 = m1.toDouble()
            var bend = m1 * i1
            // 聞こえないほど浅い揺れは、計算ごと飛ばす。
            if (i3 > FAINT) bend += ToneSynth.sine(q3) * i3
            var glint = back * STRIKE_ROUGH
            if (i2 > FAINT) glint += ToneSynth.sine(q2) * i2
            val y = (ToneSynth.sine(p1 + bend) * direct + ToneSynth.sine(p2 + glint) * mix) * amp
            out[write] += (y * gainLeft).toFloat()
            out[write + 1] += (y * gainRight).toFloat()
            write += CHANNELS
            p1 += s1
            p2 += s2
            q1 += r1
            q2 += r2
            q3 += r3
        }
        p1 -= floor(p1)
        p2 -= floor(p2)
        q1 -= floor(q1)
        q2 -= floor(q2)
        q3 -= floor(q3)
    }

    /** 時間とつまみで変わる分を決め直す。 */
    private fun control(shape: FmShape) {
        val seconds = at.toDouble() / rate
        val step = CONTROL.toDouble() / rate
        val ring = shape.ring * stretch
        val slow = sqrt(ring)

        val wobble = shape.wobble
        val speed = WOBBLE_HZ + wobble * WOBBLE_MORE_HZ
        if (at == 0) lfo = (lfo * speed).let { it - floor(it) }
        val wave = ToneSynth.sine(lfo)
        val side = ToneSynth.sine(lfo + 0.25)
        lfo += speed * step
        val pan = side * wobble * 0.42
        val tremolo = 1.0 - wobble * 0.32 * (0.5 + 0.5 * wave)
        left = (1.0 - pan) * tremolo
        right = (1.0 + pan) * tremolo

        val tick = (seconds * ToneSynth.TICKS_PER_SECOND).toInt()
        var semitones = wave * wobble * wobble * 0.46
        if (modulation.vibratoDepth > 0.0) semitones += ToneSynth.semitoneOffset(modulation, tick)
        if (offsetCount > 0) semitones += offsets[ToneSynth.arpeggioIndex(tick, offsetCount, offsetTicks)]
        val pitch = if (semitones == 0.0) hz else hz * 2.0.pow(semitones / 12.0)
        s1 = pitch * sound.first / rate
        s2 = pitch * sound.second / rate
        r1 = pitch * sound.body.ratio / rate
        r2 = pitch * sound.strike.ratio / rate
        r3 = pitch * sound.metal.ratio / rate

        val bloom = if (sound.rise > 0.0) 1.0 - exp(-seconds / (sound.rise + shape.attack * 0.6)) else 1.0
        val touch = soft * bloom * (0.55 + 0.45 * velocity)
        d1 = depth(sound.body, shape.bright * shape.push * touch, seconds, slow, sound.first, pitch, 0.0)
        d2 = depth(sound.strike, shape.bright * touch, seconds, slow, sound.second, pitch, 0.0)
        d3 = depth(sound.metal, shape.metal * touch, seconds, slow, sound.first, pitch, shape.metalRest)
        if (at == 0) {
            i1 = d1
            i2 = d2
            i3 = d3
        }

        val up = min(1.0, seconds / shape.attack)
        val sustain = min(0.92, sound.sustain * slow)
        val body = sustain + (1.0 - sustain) * exp(-max(0.0, seconds - shape.attack) / (sound.decay * ring))
        if (at >= gate) fade *= exp(-step / (if (hurry > 0.0) hurry else sound.release * ring))
        wanted = up * (2.0 - up) * body * fade * velocity * sound.gain * tilt
        level = wanted.toFloat()
        // 立ち上がりの途中で離した音も、消えきったら終える。
        if ((at > shape.attack * rate + ATTACK_MARGIN || fade < SILENT) && wanted < SILENT) silence()
    }

    /** 揺らす深さ（周の数）。聞こえる範囲を超える倍音が折り返して濁らない深さで止める。 */
    private fun depth(
        operator: FmOperator,
        amount: Double,
        seconds: Double,
        slow: Double,
        carrier: Double,
        pitch: Double,
        moreRest: Double,
    ): Double {
        val rest = min(0.9, operator.rest + moreRest)
        val remaining = rest + (1.0 - rest) * exp(-seconds / (operator.decay * slow))
        val most = max(0.0, (rate * TOP - pitch * carrier) / (pitch * operator.ratio) - 1.0)
        return min(most, operator.depth * amount * remaining) / (2 * PI)
    }

    private companion object {
        const val CONTROL = 32

        /** 1 サンプルごとに、行き先へ近づく割合。 */
        const val NEAR = 0.03

        /** これより浅い揺れ（周の数）は聞こえない。 */
        const val FAINT = 1e-4
        const val SILENT = 1e-4
        const val ATTACK_MARGIN = 200
        const val WOBBLE_HZ = 4.3
        const val WOBBLE_MORE_HZ = 1.9

        /** 荒さが、2 つめの本体に回る割合。 */
        const val STRIKE_ROUGH = 0.6

        /** サンプリング周波数の、どこまでを使うか。 */
        const val TOP = 0.46
        const val MAX_ARPEGGIO = 8
    }
}
