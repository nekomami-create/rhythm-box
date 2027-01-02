package com.example.rhythmbox.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh
import kotlinx.serialization.Serializable

/** EDM の楽器。並びは画面の並びでもある。 */
@Serializable
enum class EdmSound(val label: String, val knobs: EdmKnobs, internal val gain: Double) {
    /** ノコギリ波を何十本も重ねた、分厚い和音。 */
    CHORD("シンセ", EdmKnobs(pump = 0.92f, room = 0.45f), 1.0),

    /** 和音の上で鳴る、メロディ。 */
    LEAD("リード", EdmKnobs(pump = 0.64f, echo = 0.45f, room = 0.4f), 1.0),

    /** はじくような短い音。静かなところのメロディと、2 回めの盛り上がりの分散和音に使う。 */
    PLUCK("プラック", EdmKnobs(pump = 0.9f, echo = 0.6f, room = 0.5f), 1.0),

    /** 地鳴りのような低い音に、ノコギリ波を重ねたベース。 */
    BASS("ベース", EdmKnobs(pump = 0.92f), 1.0),
}

/** EDM の楽器のつまみ。並びは画面の並びでもある。 */
enum class EdmKnob(val label: String) {
    BRIGHT("明るさ"),
    WIDE("厚み"),
    LENGTH("長さ"),
    PUMP("うねり"),
    ECHO("こだま"),
    ROOM("響き"),
}

/** つまみ 6 つの位置（どれも 0〜1）。うねり・こだま・響きは、0 なら掛けない。 */
@Serializable
data class EdmKnobs(
    val bright: Float = 0.5f,
    val wide: Float = 0.5f,
    val length: Float = 0.5f,
    val pump: Float = 0.9f,
    val echo: Float = 0f,
    val room: Float = 0f,
) {
    operator fun get(knob: EdmKnob): Float = when (knob) {
        EdmKnob.BRIGHT -> bright
        EdmKnob.WIDE -> wide
        EdmKnob.LENGTH -> length
        EdmKnob.PUMP -> pump
        EdmKnob.ECHO -> echo
        EdmKnob.ROOM -> room
    }

    fun with(knob: EdmKnob, value: Float): EdmKnobs {
        val v = safe(value)
        return when (knob) {
            EdmKnob.BRIGHT -> copy(bright = v)
            EdmKnob.WIDE -> copy(wide = v)
            EdmKnob.LENGTH -> copy(length = v)
            EdmKnob.PUMP -> copy(pump = v)
            EdmKnob.ECHO -> copy(echo = v)
            EdmKnob.ROOM -> copy(room = v)
        }
    }

    /** 壊れたファイルの値も、0〜1 に収める。 */
    fun coerced(): EdmKnobs = EdmKnobs(safe(bright), safe(wide), safe(length), safe(pump), safe(echo), safe(room))

    private fun safe(value: Float): Float = if (value.isNaN()) 0f else value.coerceIn(0f, 1f)
}

/** [sound] のつまみの位置。回していなければ、はじめの位置。 */
fun Map<EdmSound, EdmKnobs>.of(sound: EdmSound): EdmKnobs = this[sound] ?: sound.knobs

/** 明るさ・厚み・長さのつまみから決まる値。真ん中なら、どれも 1。 */
class EdmShape {
    internal var bright = 1.0
        private set
    internal var wide = 1.0
        private set
    internal var hold = 1.0
        private set
    internal var tail = 1.0
        private set

    fun set(bright: Float, wide: Float, length: Float) {
        this.bright = 2.0.pow((bright - 0.5) * 2 * BRIGHT_OCTAVES)
        this.wide = max(0.04, (wide * 2.0).pow(1.5))
        hold = min(1.0, 0.25 + length * 1.5)
        // 右へ回しきると、音を離したあとも長く残る。
        tail = if (length < 0.5f) 0.5 + length else 1 + (length - 0.5) * 12
    }

    fun set(knobs: EdmKnobs) = set(knobs.bright, knobs.wide, knobs.length)

    private companion object {
        const val BRIGHT_OCTAVES = 1.5
    }
}

/**
 * キックのたびにほかの音をいったん引っ込めて、次のキックまでに戻す。EDM の「うねり」の正体。
 * 何回でも呼べるよう、次の何フレームかの引っ込め具合（0〜1）を [duck] に並べる。
 */
class EdmPump(private val sampleRate: Int) {
    var duck = FloatArray(0)
        private set
    private var at = Int.MAX_VALUE
    private var length = 1
    private var now = 0f
    private var depth = 1f
    private val near = (1 - exp(-1.0 / (0.0012 * sampleRate))).toFloat()

    /** キックが鳴った。[beat] は 1 拍の秒数、[depth] は引っ込む深さ（[SoundSet.pump]）。 */
    fun kick(beat: Double, depth: Float = 1f) {
        this.depth = depth
        at = 0
        length = max(1, (beat * RECOVERY * sampleRate).toInt())
    }

    fun clear() {
        at = Int.MAX_VALUE
        now = 0f
    }

    fun advance(count: Int) {
        if (duck.size < count) duck = FloatArray(count)
        for (k in 0 until count) {
            val target = if (at < length) CURVE[at * (CURVE.size - 1) / length] * depth else 0f
            if (at < length) at++
            now += near * (target - now)
            duck[k] = now
        }
    }

    private companion object {
        /** 1 拍のうち、元の大きさに戻るまでの割合。 */
        const val RECOVERY = 0.62
        val CURVE = FloatArray(513) { (1 - it / 512.0).pow(1.3).toFloat() }
    }
}

/** 楽器 1 つ分の音をまとめて受け取り、こだま・響き・うねりを掛ける。 */
class EdmChannel(sampleRate: Int) {
    private val pedals = GuitarPedals(sampleRate, LONGEST_ECHO)
    private var depth = 0f
    private var wet = FloatArray(0)

    /** 楽器が鳴りやんだあとも、こだまや響きが残っている。 */
    val sounding: Boolean get() = pedals.sounding

    fun set(pump: Float, echo: Float, room: Float) {
        depth = pump
        pedals.set(0f, echo, room)
    }

    fun set(knobs: EdmKnobs) = set(knobs.pump, knobs.echo, knobs.room)

    /** こだまを、曲の速さに合わせる（付点 8 分）。[beat] は 1 拍の秒数。 */
    fun follow(beat: Double) = pedals.time(beat * 0.75)

    fun hush() = pedals.hush()

    fun clear() = pedals.clear()

    fun process(dry: FloatArray, out: FloatArray, offset: Int, count: Int, pump: EdmPump) {
        val from = if (pedals.active) {
            if (wet.size < count * CHANNELS) wet = FloatArray(count * CHANNELS)
            wet.fill(0f, 0, count * CHANNELS)
            pedals.process(dry, 0, wet, 0, count)
            wet
        } else {
            dry
        }
        for (k in 0 until count) {
            val gain = 1 - depth * pump.duck[k]
            out[(offset + k) * CHANNELS] += from[k * CHANNELS] * gain
            out[(offset + k) * CHANNELS + 1] += from[k * CHANNELS + 1] * gain
        }
    }

    private companion object {
        const val LONGEST_ECHO = 0.8
    }
}

/**
 * EDM の 1 音。和音は、まとめて 1 つの音として鳴らす。
 *
 * 強さ（velocity）は、大きさではなく弾き方を表す（[EdmBand.strength]）。ふつうに弾けば
 * フィルターの開いた音、弱く弾けば、静かなところの伸ばす音か、だんだん開いていく刻みになる。
 * はじく音は、強さが 1 を超えると、ガラスの鈴のように光る音になる（[Accompaniment]）。
 */
class EdmVoice {
    private enum class Mode { PAD, WASH, RISE, STAB, HELD, LEAD, PLUCK, GLASS, BASS }

    var sounding = false
        private set
    var level = 0f
        private set

    private var sound = EdmSound.CHORD
    private var mode = Mode.STAB
    private var shape = EdmShape()
    private var rate = 44_100
    private var at = 0
    private var gate = 0
    private var hold = 0
    private var tail = 0.05
    private var attack = 0.002
    private var hurry = 0.0
    private var strength = 1.0
    private var modulation = ToneSynth.Modulation()

    // ノコギリ波の束。
    private var count = 0
    private val phase = DoubleArray(MOST)
    private val step = DoubleArray(MOST)
    private val left = DoubleArray(MOST)
    private val right = DoubleArray(MOST)
    private val pitch = DoubleArray(MOST)
    private val spread = DoubleArray(MOST)
    private var random = 1

    // ベースの、いちばん低い音。
    private var deep = 0.0
    private var deepStep = 0.0

    private val lineLeft = DoubleArray(CONTROL)
    private val lineRight = DoubleArray(CONTROL)
    private val filters = Array(2) { Array(3) { Biquad() } }
    private val warm = Biquad()
    private var gainNow = 0.0
    private var fade = 1.0
    private var bright = 8000.0
    private var closed = 2000.0
    private var closing = 0.12

    /**
     * [midi] を弾く。[offsets] は、和音の構成音（[midi] からの半音）。[gate] フレームで離す。
     * [clock] は曲の頭からの秒数で、波のそろい方を音ごとに変えるのに使う。
     */
    fun start(
        sound: EdmSound,
        midi: Int,
        velocity: Float,
        gateFrames: Int,
        sampleRate: Int,
        clock: Double = 0.0,
        stretch: Double = 1.0,
        modulation: ToneSynth.Modulation = ToneSynth.Modulation(),
        offsets: IntArray? = null,
        shape: EdmShape = EdmShape(),
    ) {
        this.sound = sound
        this.shape = shape
        this.modulation = modulation
        rate = sampleRate
        at = 0
        gate = gateFrames.coerceAtLeast(1)
        hurry = 0.0
        fade = 1.0
        gainNow = 0.0
        count = 0
        random = (midi * 131 + (clock * 1000).toInt() * 31 + sound.ordinal * 7) * 2 + 1
        for (channel in filters) for (filter in channel) filter.clear()
        warm.clear()
        val soft = velocity < EdmBand.SOFT_BELOW
        val rise = EdmBand.riseOf(velocity)
        val seconds = gate.toDouble() / rate
        strength = if (soft && sound != EdmSound.BASS) 1.0 else velocity.toDouble().coerceAtMost(1.0)
        when (sound) {
            EdmSound.CHORD -> {
                val notes = IntArray(min(offsets?.size ?: 1, NOTES)) { midi + (offsets?.get(it) ?: 0) }
                val low = midi - 12
                mode = when {
                    soft && velocity < EdmBand.PAD_FROM -> Mode.WASH
                    soft && velocity < EdmBand.RISE_FROM -> Mode.PAD
                    soft -> Mode.RISE
                    seconds > 0.9 -> Mode.HELD
                    else -> Mode.STAB
                }
                val extra = when (mode) {
                    Mode.WASH -> emptyList()
                    Mode.PAD -> listOf(low)
                    Mode.RISE -> listOf(midi + 12)
                    Mode.HELD -> listOf(low, midi + 12)
                    else -> listOf(low, midi + 12, (notes.getOrNull(1) ?: midi) + 12)
                }.filter { it >= LOWEST }
                val scale = 1 / sqrt((notes.size + extra.size).toDouble())
                val layers = if (mode == Mode.WASH) 5 else 7
                val detune = if (mode == Mode.PAD) 0.2 else if (mode == Mode.WASH) 0.12 else 0.16
                for (note in notes) saws(note, layers, detune, scale)
                for (note in extra) saws(note, layers, detune, scale)
                when (mode) {
                    Mode.WASH -> {
                        envelope(0.18, seconds, 0.35)
                        filter(720.0, 1080.0, seconds, 0.18)
                    }
                    Mode.PAD -> {
                        envelope(0.03, seconds, 0.12)
                        filter(500 + 1400 * rise, 700 + 1800 * rise, seconds, 0.6)
                    }
                    Mode.RISE -> {
                        envelope(0.002, min(seconds * GATE, 0.18), 0.05)
                        val open = 800 * 2.0.pow(3.4 * rise)
                        filter(open, open * 0.35, 0.12, 0.6 + 0.3 * rise)
                    }
                    Mode.HELD -> {
                        envelope(0.004, seconds, 0.15)
                        filter(8500.0, 900.0, 0.9, 1.05)
                    }
                    else -> {
                        envelope(0.002, seconds * GATE, 0.05)
                        filter(9000.0, 3150.0, 0.12, 1.0)
                    }
                }
            }
            EdmSound.LEAD -> {
                mode = Mode.LEAD
                saws(midi, 5, 0.11, 1.0)
                saws(midi + 12, 3, 0.09, 0.35)
                envelope(0.004, seconds * GATE, 0.07)
                filter(8500.0, 3800.0, 0.2, 1.0)
            }
            EdmSound.PLUCK -> if (velocity > GLASS_FROM) {
                mode = Mode.GLASS
                deep = 0.0
                deepStep = ToneSynth.frequency(midi) / rate
                // 左右の大きさだけを使う。
                count = 1
                pitch[0] = 0.0
                left[0] = 1.0
                right[0] = 1.0
                lean(if ((velocity * 100).roundToInt() % 2 == 0) GLASS_SIDE else -GLASS_SIDE)
                strength = (velocity - 1) * 2.0
                envelope(0.001, 0.012, 0.13)
            } else {
                mode = Mode.PLUCK
                saws(midi, 3, 0.08, 1.0)
                envelope(0.002, 0.04, 0.09)
                val open = if (soft) 2600 + 3000 * rise else 4200.0
                filter(open * 1.8, open * 0.25, 0.06, if (soft) 1.0 else 0.5)
                // 分散和音は、左右に振り分ける。
                if (!soft) lean(if (midi % 2 == 0) 0.45 else -0.45)
            }
            EdmSound.BASS -> {
                mode = Mode.BASS
                var low = midi
                while (low > DEEPEST + 11) low -= 12
                while (low < DEEPEST) low += 12
                // 1 オクターブ跳ねる音は、跳ねたまま残す。
                if (midi >= Chord.BASS_BASE_MIDI + 12) low += 12
                deep = 0.0
                deepStep = ToneSynth.frequency(low) / rate
                saws(low + 12, 2, 0.06, 1.0)
                for (i in 0 until count) {
                    left[i] = 1.0
                    right[i] = 1.0
                }
                envelope(0.003, seconds * GATE, 0.013)
                filter(900.0, 405.0, 0.07, 1.0)
            }
        }
        tail *= stretch
        sounding = true
        level = strength.toFloat()
    }

    private fun envelope(attack: Double, hold: Double, tail: Double) {
        this.attack = attack
        this.hold = (hold * rate).toInt()
        this.tail = tail
    }

    private fun filter(open: Double, closed: Double, seconds: Double, gain: Double) {
        bright = open
        this.closed = closed
        closing = seconds
        strength *= gain
    }

    /** 高さを少しずつずらしたノコギリ波を [voices] 本重ねて、左右に広げる。 */
    private fun saws(midi: Int, voices: Int, detune: Double, scale: Double) {
        val middle = (voices - 1) / 2.0
        for (k in 0 until voices) {
            if (count == MOST) return
            val side = (k - middle) / middle
            val pan = side * 0.9 * (if (k % 2 == 1) 1 else -1)
            val gain = (if (side == 0.0) 0.9 else 0.6) / voices * 1.6 * scale
            pitch[count] = ToneSynth.frequency(midi) / rate
            spread[count] = side * detune
            left[count] = gain * sqrt(1 - pan)
            right[count] = gain * sqrt(1 + pan)
            random = random * 1_103_515_245 + 12_345
            phase[count] = (random ushr 8) / 16_777_216.0
            count++
        }
    }

    private fun lean(pan: Double) {
        for (i in 0 until count) {
            left[i] *= sqrt(1 - pan)
            right[i] *= sqrt(1 + pan)
        }
    }

    /** 音を離す。[hurry] 秒を渡すと、その速さで消す。 */
    fun release(hurry: Double = 0.0) {
        // はじいた音は、離しても余韻が変わらない。
        if ((mode == Mode.PLUCK || mode == Mode.GLASS) && hurry <= 0.0) return
        if (hold > at) hold = at
        this.hurry = hurry
    }

    fun silence() {
        sounding = false
        level = 0f
    }

    /** [out]（左右交互）の [offset] フレーム目から足し込む。 */
    fun render(out: FloatArray, offset: Int, count: Int, gainLeft: Float, gainRight: Float) {
        var done = 0
        while (done < count && sounding) {
            val from = at % CONTROL
            if (from == 0) compute()
            if (!sounding) return
            val frames = min(count - done, CONTROL - from)
            for (k in 0 until frames) {
                val i = (offset + done + k) * CHANNELS
                out[i] += (lineLeft[from + k] * gainLeft).toFloat()
                out[i + 1] += (lineRight[from + k] * gainRight).toFloat()
            }
            at += frames
            done += frames
        }
    }

    /** 次の [CONTROL] フレームを作る。 */
    private fun compute() {
        val t = at.toDouble() / rate
        val bend = if (modulation.vibratoDepth > 0.0) ToneSynth.semitoneOffset(modulation, (t * ToneSynth.TICKS_PER_SECOND).toInt()) else 0.0
        lineLeft.fill(0.0)
        lineRight.fill(0.0)
        if (mode != Mode.GLASS) for (i in 0 until count) {
            step[i] = pitch[i] * 2.0.pow((spread[i] * shape.wide + bend) / 12)
            if (step[i] < 0.45) saw(i)
        }

        val amount = exp(-t / closing)
        val cut = (closed + (bright - closed) * amount) * shape.bright
        val limit = rate * 0.45
        if (mode == Mode.BASS) {
            bass(t)
        } else if (mode == Mode.GLASS) {
            glass(t)
        } else {
            val thin = if (mode == Mode.WASH) 300.0 else if (mode == Mode.PAD) 220.0 else 180.0
            for (channel in 0..1) {
                val line = if (channel == 0) lineLeft else lineRight
                val (one, two, high) = filters[channel]
                one.lowPass(min(cut, limit), 0.54, rate.toDouble())
                two.lowPass(min(cut, limit), 1.31, rate.toDouble())
                if (sound == EdmSound.CHORD) high.highPass(thin, 0.7, rate.toDouble())
                for (k in line.indices) {
                    val x = two.next(one.next(line[k]))
                    line[k] = if (sound == EdmSound.CHORD) high.next(x) else x
                }
            }
        }

        // 大きさの動き。つまみの「長さ」は、押さえている長さと、離したあとの両方に効く。
        val last = (hold * (if (hold > rate * 20) 1.0 else shape.hold)).toInt()
        val seconds = if (hurry > 0.0) hurry else tail * shape.tail * (if (mode == Mode.PLUCK || mode == Mode.GLASS) shape.hold else 1.0)
        val end = at + CONTROL
        if (end > last) fade *= exp(-min(CONTROL, end - last) / (seconds * rate))
        val target = min(1.0, end / (attack * rate)) * fade * strength * GAINS[sound.ordinal]
        for (k in 0 until CONTROL) {
            val gain = gainNow + (target - gainNow) * (k + 1) / CONTROL
            lineLeft[k] *= gain
            lineRight[k] *= gain
        }
        gainNow = target
        level = (strength * fade).toFloat()
        if (fade < SILENT) silence()
    }

    /** ノコギリ波 1 本を足す。折り返しの雑音が出ないよう、角だけ丸める。 */
    private fun saw(i: Int) {
        val d = step[i]
        val l = left[i]
        val r = right[i]
        var p = phase[i]
        for (k in 0 until CONTROL) {
            var x = 2 * p - 1
            if (p < d) {
                val z = p / d - 1
                x += z * z
            } else if (p > 1 - d) {
                val z = (p - 1) / d + 1
                x -= z * z
            }
            lineLeft[k] += x * l
            lineRight[k] += x * r
            p += d
            if (p >= 1) p -= 1.0
        }
        phase[i] = p
    }

    /** 光る音。整数倍の高さだけで揺らすので、和音とぶつからない。叩いた瞬間だけ、硬い響きが混じる。 */
    private fun glass(t: Double) {
        // 高い音ほど倍音を減らし、折り返しの雑音を出さない。
        val edge = exp(-t / 0.045) * min(1.0, 0.03 / deepStep) * shape.bright.coerceAtMost(2.0)
        val halo = 0.34 * exp(-t / 0.09)
        for (k in 0 until CONTROL) {
            val p = 2 * PI * deep
            val x = (sin(p + 1.3 * edge * sin(3 * p)) + halo * sin(4 * p + 0.7 * edge * sin(7 * p))) * 0.4
            lineLeft[k] = x * left[0]
            lineRight[k] = x * right[0]
            deep += deepStep
            if (deep >= 1) deep -= 1.0
        }
    }

    private fun bass(t: Double) {
        val wah = 0.45 + 0.55 * exp(-t / closing)
        val body = filters[0][0].lowPass(min(900 * shape.bright, rate * 0.45), 0.7, rate.toDouble())
        warm.lowPass(260.0, 0.7, rate.toDouble())
        for (k in 0 until CONTROL) {
            val saws = lineLeft[k] * 0.55
            val sine = sin(2 * PI * deep)
            val growl = tanh(((body.next(saws) * wah + warm.next(saws) * 0.6) * 0.8 + sin(4 * PI * deep) * 0.8) * 1.3)
            val x = tanh(1.6 * sine) * 0.5 + growl * 0.27
            lineLeft[k] = x
            lineRight[k] = x
            deep += deepStep
            if (deep >= 1) deep -= 1.0
        }
    }

    private companion object {
        /** 音の動きを決め直す間隔（フレーム）。 */
        const val CONTROL = 32

        /** 1 つの音に重ねる、ノコギリ波と和音の音の数。 */
        const val MOST = 64
        const val NOTES = 5

        /** 次の音までのうち、鳴らしておく割合。短く切ると、うねりが際立つ。 */
        const val GATE = 0.86

        /** いちばん低い音（ベースと、和音に足す低い音）。 */
        const val DEEPEST = 28
        const val LOWEST = 40
        const val SILENT = 0.0004

        /** はじく音の強さがこれを超えたら、光る音。[GLASS_SIDE] は左右に振り分ける幅。 */
        const val GLASS_FROM = 1.05f
        const val GLASS_SIDE = 0.8

        /** 楽器ごとの大きさ。[EdmSound] の並び。 */
        val GAINS = doubleArrayOf(1.06, 0.62, 0.64, 0.58)
    }
}
