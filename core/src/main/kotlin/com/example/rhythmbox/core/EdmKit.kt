package com.example.rhythmbox.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh
import kotlin.random.Random

/**
 * EDM のドラム（[DrumKit.EDM]）。録音は使わず、計算して作る。
 *
 * 打ち込みの行は増やさずに、強弱で音を足してある。
 * - 強くしたオープンハイハットは、シンバルと低い落下音になる。
 * - 弱くしたスネアは、4 小節のあいだに高くなっていく連打になる。
 * - 強くしたタムは、風のようにせり上がる音、弱くしたタムは、逆回しのシンバルになる。
 */
object EdmKit : StageKit {
    private val CRASH = DRUM_COUNT
    private val REVERSE = DRUM_COUNT + 1
    private val ROLL = DRUM_COUNT + 2
    private val RISER = ROLL + PARTS

    /** 4 小節を、半小節ずつに分けて作る。 */
    private const val PARTS = 8

    override val size = DRUM_COUNT + 2 + PARTS * 2
    override val human = false

    override fun soundAt(voice: Int, level: Pattern.Level, bar: Int, step: Int): Int {
        val part = bar.mod(PARTS / 2) * 2 + step / 8
        return when {
            voice == Voice.OPEN_HAT.ordinal && level == Pattern.Level.ACCENT -> CRASH
            voice == Voice.SNARE.ordinal && level == Pattern.Level.GHOST -> ROLL + part
            voice == Voice.TOM.ordinal && level == Pattern.Level.ACCENT -> RISER + part
            voice == Voice.TOM.ordinal && level == Pattern.Level.GHOST -> REVERSE
            else -> voice
        }
    }

    override fun gainOf(voice: Int, level: Pattern.Level): Float = when {
        // 弱いスネアと弱いタムは、別の音。大きさは音のほうに入れてある。
        voice == Voice.SNARE.ordinal || voice == Voice.TOM.ordinal -> if (level == Pattern.Level.ACCENT && voice == Voice.SNARE.ordinal) 1.15f else 1f
        level == Pattern.Level.GHOST -> if (voice == Voice.CLAP.ordinal) 0.35f else 0.62f
        level == Pattern.Level.ACCENT -> 1.1f
        else -> 1f
    }

    override fun rowOf(index: Int): Int = when {
        index < DRUM_COUNT -> index
        index == CRASH -> Voice.OPEN_HAT.ordinal
        index in ROLL until RISER -> Voice.SNARE.ordinal
        else -> Voice.TOM.ordinal
    }

    override fun nameOf(voice: Int, level: Pattern.Level): String? = when (soundAt(voice, level, 0, 0)) {
        CRASH -> "シンバル"
        ROLL -> "スネアの連打"
        RISER -> "せり上がる音"
        REVERSE -> "逆回しのシンバル"
        else -> null
    }

    override fun midiOf(voice: Int, level: Pattern.Level): Int? = when (soundAt(voice, level, 0, 0)) {
        CRASH -> 49
        RISER, REVERSE -> -1
        else -> null
    }

    private var made: Pair<Int, List<FloatArray>>? = null

    override fun samples(sampleRate: Int): List<FloatArray> =
        made?.takeIf { it.first == sampleRate }?.second
            ?: List(size) { making(it, sampleRate).last()!! }.also { made = sampleRate to it }

    override fun making(index: Int, sampleRate: Int): Sequence<FloatArray?> = sequence {
        val rate = sampleRate.toDouble()
        val sides = Array(2) { DoubleArray(0) }
        for (side in 0..1) {
            sides[side] = when {
                index == CRASH -> crash(side, rate).also { x -> boom(rate).forEachIndexed { i, low -> if (i < x.size) x[i] += low } }
                index == REVERSE -> reverse(side, rate)
                index in ROLL until RISER -> roll(index - ROLL, side, rate)
                index >= RISER -> riser(index - RISER, side, rate)
                else -> plain(Voice.entries[index], side, sampleRate)
            }
            yield(null)
        }
        // ハイハットの一瞬の山だけが飛び出さないよう、なだらかに抑える。
        yield(FloatArray(sides[0].size * CHANNELS) { PlaybackEngine.limit((sides[it % CHANNELS][it / CHANNELS] * LEVEL).toFloat()) })
    }

    private fun Random.noise() = nextDouble() * 2 - 1

    private fun plain(voice: Voice, side: Int, sampleRate: Int): DoubleArray {
        val rate = sampleRate.toDouble()
        fun panned(x: DoubleArray, gain: Double, pan: Double): DoubleArray {
            val g = gain * sqrt(1 + (if (side == 0) -pan else pan))
            return DoubleArray(x.size) { x[it] * g }
        }
        return when (voice) {
            Voice.KICK -> panned(kick(rate), 0.306, 0.0)
            Voice.SNARE -> snare(1.0, side, rate, 0.34)
            Voice.CLAP -> clap(side, rate)
            Voice.CLOSED_HAT -> panned(hat(0.022, 7500.0, rate), 0.098, -0.2)
            Voice.OPEN_HAT -> panned(hat(0.09, 6500.0, rate), 0.21, 0.15)
            Voice.TOM -> panned(tom(rate), 0.3, 0.1)
            else -> panned(DrumSynth.render(voice, sampleRate).let { x -> DoubleArray(x.size) { x[it].toDouble() } }, 0.25, -0.2)
        }
    }

    private fun kick(rate: Double): DoubleArray {
        val random = Random(1)
        var phase = 0.0
        return DoubleArray((rate * 0.5).toInt()) {
            val t = it / rate
            phase += 2 * PI * (48 + 150 * exp(-t / 0.018) + 500 * exp(-t / 0.0025)) / rate
            val body = sin(phase) * exp(-max(t - 0.05, 0.0) / 0.085)
            tanh(body * 2.2 + 0.4 * random.noise() * exp(-t / 0.002)) * 0.95
        }
    }

    private fun tom(rate: Double): DoubleArray {
        var phase = 0.0
        return DoubleArray((rate * 0.5).toInt()) {
            val t = it / rate
            phase += 2 * PI * (110 + 90 * exp(-t / 0.04)) / rate
            sin(phase) * exp(-t / 0.11)
        }
    }

    /** 何人かの手拍子が、少しずつずれて重なる。あとに、広い部屋の響きを足す。 */
    private fun clap(side: Int, rate: Double): DoubleArray {
        val random = Random(10 + side)
        val high = Biquad().highPass(900.0, 0.7, rate)
        val low = Biquad().lowPass(5200.0, 0.7, rate)
        return DoubleArray((rate * 0.9).toInt()) {
            val t = it / rate
            var hands = 0.0
            for (late in CLAPS) if (t >= late) hands += exp(-(t - late) / (if (late < 0.028) 0.007 else 0.07))
            low.next(high.next(random.noise() * 1.73 * (hands + 0.16 * exp(-t / 0.2) * min(1.0, t / 0.02)))) * 0.425
        }
    }

    private fun hat(decay: Double, cut: Double, rate: Double): DoubleArray {
        val random = Random(20)
        val one = Biquad().highPass(cut, 0.54, rate)
        val two = Biquad().highPass(cut, 1.31, rate)
        return DoubleArray((rate * decay * 5).toInt()) {
            val t = it / rate
            var metal = 0.0
            for (hz in HATS) metal += sign(sin(2 * PI * hz * t))
            two.next(one.next(random.noise() * 0.87 + metal / 8)) * exp(-t / decay) * (1 - exp(-t / 0.0008)) * 1.9
        }
    }

    private fun crash(side: Int, rate: Double): DoubleArray {
        val random = Random(30 + side)
        val high = Biquad().highPass(3500.0, 0.7, rate)
        return DoubleArray((rate * 2.6).toInt()) {
            val t = it / rate
            high.next(random.noise() * 1.73) * exp(-t / 0.45) * 0.085 * min(1.0, (2.6 - t) / 0.1)
        }
    }

    /** 低い音が、さらに下へ落ちていく。 */
    private fun boom(rate: Double): DoubleArray {
        var phase = 0.0
        return DoubleArray((rate * 1.8).toInt()) {
            val t = it / rate
            phase += 2 * PI * (34 + 46 * exp(-t / 0.12)) / rate
            sin(phase) * exp(-t / 0.55) * 0.3 * min(1.0, (1.8 - t) / 0.1)
        }
    }

    private fun reverse(side: Int, rate: Double): DoubleArray {
        val x = crash(side, rate)
        val frames = (HALF_BAR * rate).toInt()
        return DoubleArray(frames) { x[frames - 1 - it] * 0.5 * min(1.0, min(it / (rate * 0.05), (frames - 1 - it) / (rate * 0.006))) }
    }

    /** [pitch] 倍の高さのスネア。 */
    private fun snare(pitch: Double, side: Int, rate: Double, gain: Double): DoubleArray {
        val random = Random(40 + side)
        val high = Biquad().highPass(1500.0, 0.7, rate)
        return DoubleArray((rate * 0.45).toInt()) {
            val t = it / rate
            val wires = high.next(random.noise() * 1.73) * (exp(-t / 0.055) + 0.12 * exp(-t / 0.12))
            (sin(2 * PI * 190 * pitch * t) * exp(-t / 0.05) * 0.5 + wires * 0.55) * gain
        }
    }

    private fun roll(part: Int, side: Int, rate: Double): DoubleArray {
        val at = (part + 0.5) / PARTS
        return snare(1 + 0.9 * at, side, rate, (0.18 + 0.5 * at) * 0.85)
    }

    /**
     * 4 小節かけて低いほうから高いほうへ移っていく風の音の、[part] 番目。つながって聞こえるよう、
     * 前後を少し重ねる。最後の 1 拍は無音にする。
     */
    private fun riser(part: Int, side: Int, rate: Double): DoubleArray {
        val random = Random(50 + part * 2 + side)
        val bands = BANDS.map { (low, _) ->
            Biquad().highPass(low, 0.7, rate) to Biquad().lowPass(min(low * 2.5, rate * 0.45), 0.7, rate)
        }
        val stop = if (part == PARTS - 1) HALF_BAR / 2 else HALF_BAR
        val overlap = if (part == PARTS - 1) 0.02 else 0.06
        return DoubleArray(((stop + overlap) * rate).toInt()) { i ->
            val t = i / rate
            val at = (part + t / HALF_BAR) / PARTS
            val wind = random.noise() * 1.73
            var x = 0.0
            BANDS.forEachIndexed { k, (_, centre) ->
                val (high, low) = bands[k]
                x += low.next(high.next(wind)) * max(0.0, 1 - abs(at - centre) / WIDTHS[k])
            }
            val whistle = sin(2 * PI * 220 * LENGTH / (3 * LN2) * (2.0.pow(3 * at) - 1)) * at * at * 0.10
            val edge = min(1.0, min(if (part == 0) 1.0 else t / 0.06, (stop + overlap - t) / overlap))
            (x * at.pow(1.6) * 0.45 + whistle) * edge * 0.34
        }
    }

    private val CLAPS = doubleArrayOf(0.0, 0.01, 0.02, 0.029)
    private val HATS = doubleArrayOf(3070.0, 4120.0, 5430.0, 6210.0, 7390.0, 8870.0)

    /** せり上がる音の、帯の下端と、いちばん大きくなるところ。 */
    private val BANDS = listOf(600.0 to 0.3, 1800.0 to 0.65, 5000.0 to 1.0)
    private val WIDTHS = doubleArrayOf(0.4, 0.35, 0.4)
    private const val LN2 = 0.6931471805599453

    /** 半小節と 4 小節の長さ（秒）。このジャンルの真ん中の速さに合わせてある。 */
    private const val HALF_BAR = 0.952
    private const val LENGTH = HALF_BAR * PARTS
    private const val LEVEL = 1.9
}
