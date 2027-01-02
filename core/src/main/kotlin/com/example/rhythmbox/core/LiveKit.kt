package com.example.rhythmbox.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh
import kotlin.random.Random

/**
 * 生ドラム風のキット（[DrumKit.LIVE]）。録音は使わず、皮・胴・金物の響きを計算して作る。
 *
 * 1 発ごとに、左右の位置と小さな部屋の響きまで入れてあるので、波形は左右交互。
 * 打ち込みの行は増やさずに、2 つの音を足してある。
 * - 強くしたオープンハイハットは、シンバル（ジャーン）になる。
 * - タムは、拍の中の位置で、高い・中くらい・低いを叩き分ける。
 */
object LiveKit : StageKit {
    private val CRASH_LEFT = DRUM_COUNT
    private val CRASH_RIGHT = DRUM_COUNT + 1
    private val TOM_MIDDLE = DRUM_COUNT + 2
    private val TOM_LOW = DRUM_COUNT + 3

    override val size = DRUM_COUNT + 4
    override val human = true

    override fun soundAt(voice: Int, level: Pattern.Level, bar: Int, step: Int): Int = when {
        isCrash(voice, level) -> if (bar / 4 % 2 == 0) CRASH_LEFT else CRASH_RIGHT
        voice != Voice.TOM.ordinal -> voice
        step % 4 == 3 -> TOM_LOW
        step % 4 == 2 -> TOM_MIDDLE
        else -> voice
    }

    private fun isCrash(voice: Int, level: Pattern.Level): Boolean =
        voice == Voice.OPEN_HAT.ordinal && level == Pattern.Level.ACCENT

    /** 強弱。人が叩いたときの幅に合わせて、ほかのキットより狭い。 */
    override fun gainOf(voice: Int, level: Pattern.Level): Float = when (level) {
        Pattern.Level.GHOST -> 0.62f
        Pattern.Level.NORMAL -> 1f
        Pattern.Level.ACCENT -> 1.1f
    }

    override fun nameOf(voice: Int, level: Pattern.Level): String? = if (isCrash(voice, level)) "シンバル" else null

    override fun midiOf(voice: Int, level: Pattern.Level): Int? = if (isCrash(voice, level)) 49 else null

    override fun rowOf(index: Int): Int = when (index) {
        CRASH_LEFT, CRASH_RIGHT -> Voice.OPEN_HAT.ordinal
        TOM_MIDDLE, TOM_LOW -> Voice.TOM.ordinal
        else -> index
    }

    private var made: Pair<Int, List<FloatArray>>? = null

    override fun samples(sampleRate: Int): List<FloatArray> =
        made?.takeIf { it.first == sampleRate }?.second
            ?: List(size) { render(it, sampleRate) }.also { made = sampleRate to it }

    /** [index] の音 1 つ（左右交互）。 */
    fun render(index: Int, sampleRate: Int): FloatArray = making(index, sampleRate).last()!!

    /**
     * [render] を、短い仕事に分けたもの。途中は null を、最後にできた音を返す。
     * シンバルは響きが長くて重いので、画面と音が同じスレッドで動くブラウザでは、合間を空けながら作る。
     */
    override fun making(index: Int, sampleRate: Int): Sequence<FloatArray?> = sequence {
        val rate = sampleRate.toDouble()
        suspend fun SequenceScope<FloatArray?>.metal(metal: Metal): DoubleArray {
            while (metal.more()) yield(null)
            return metal.out
        }
        val room = when (index) {
            Voice.KICK.ordinal -> Room(kick(rate), 1.0, 0.0, 0.25, sampleRate)
            Voice.SNARE.ordinal -> Room(snare(rate), 1.0, 0.03, 0.75, sampleRate)
            Voice.CLOSED_HAT.ordinal ->
                Room(metal(Metal(30, 60, 3200.0, 14000.0, 0.03, 0.12, 0.35, 6000.0, rate)), 0.5, 0.35, 0.12, sampleRate)
            Voice.OPEN_HAT.ordinal ->
                Room(metal(Metal(40, 90, 2600.0, 14000.0, 0.18, 0.7, 0.3, 5000.0, rate)), 0.26, 0.35, 0.12, sampleRate)
            Voice.TOM.ordinal -> Room(tom(165.0, rate), 0.95, -0.4, 0.6, sampleRate)
            TOM_MIDDLE -> Room(tom(128.0, rate), 0.95, 0.05, 0.6, sampleRate)
            TOM_LOW -> Room(tom(98.0, rate), 0.95, 0.45, 0.6, sampleRate)
            CRASH_LEFT -> Room(metal(Metal(50, 200, 1800.0, 13000.0, 0.46, 2.65, 0.42, 2400.0, rate)), 0.22, -0.5, 0.18, sampleRate)
            CRASH_RIGHT -> Room(metal(Metal(51, 200, 1900.0, 13500.0, 0.42, 2.65, 0.42, 2400.0, rate)), 0.22, 0.5, 0.18, sampleRate)
            // 手拍子や木の音は標準のキットのものを、同じ部屋で鳴らす。
            else -> {
                val dry = DrumSynth.render(Voice.entries[index], sampleRate)
                Room(DoubleArray(dry.size) { dry[it].toDouble() }, 0.7, if (index == Voice.CLAP.ordinal) 0.0 else -0.25, 0.6, sampleRate)
            }
        }
        while (room.more()) yield(null)
        yield(room.out)
    }

    private fun Random.noise() = nextDouble() * 2 - 1

    private fun kick(rate: Double): DoubleArray {
        val random = Random(10)
        val beater = Biquad().bandPass(3200.0, 0.8, rate)
        val soft = Biquad().lowPass(6500.0, 0.7, rate)
        var phase = 0.0
        return DoubleArray((rate * 0.4).toInt()) {
            val t = it / rate
            phase += 2 * PI * (54 + 130 * exp(-t / 0.011) + 20 * exp(-t / 0.06)) / rate
            val click = soft.next(beater.next(random.noise())) * exp(-t / 0.006)
            tanh(1.7 * (sin(phase) * exp(-t / 0.105) + 0.9 * click)) * 0.9
        }
    }

    private fun snare(rate: Double): DoubleArray {
        val random = Random(20)
        // 皮の響きは、整数倍に並ばない。
        val modes = listOf(1.0 to 1.0, 1.59 to 0.55, 2.14 to 0.35, 2.3 to 0.25, 2.92 to 0.2)
        val phases = DoubleArray(modes.size)
        val high = Biquad().highPass(1500.0, 0.6, rate)
        val wires = Biquad().peak(3800.0, 0.8, 5.0, rate)
        val low = Biquad().lowPass(9500.0, 0.7, rate)
        val stick = Biquad().bandPass(2100.0, 0.7, rate)
        return DoubleArray((rate * 0.45).toInt()) {
            val t = it / rate
            var skin = 0.0
            modes.forEachIndexed { k, (ratio, size) ->
                phases[k] += 2 * PI * 196 * ratio * (1 + 0.18 * exp(-t / 0.012)) / rate
                skin += size * sin(phases[k]) * exp(-t / (0.095 / sqrt(ratio)))
            }
            val rattle = low.next(wires.next(high.next(random.noise()))) * (0.75 * exp(-t / 0.085) + 0.25 * exp(-t / 0.19))
            val crack = stick.next(random.noise()) * exp(-t / 0.007)
            tanh(1.5 * (0.6 * skin + 0.75 * rattle + 1.3 * crack)) * 0.85
        }
    }

    private fun tom(hz: Double, rate: Double): DoubleArray {
        val random = Random(60)
        val stick = Biquad().bandPass(2500.0, 0.8, rate)
        var one = 0.0
        var two = 0.0
        return DoubleArray((rate * 0.6).toInt()) {
            val t = it / rate
            val bend = 1 + 0.35 * exp(-t / 0.03)
            one += 2 * PI * hz * bend / rate
            two += 2 * PI * hz * 1.59 * bend / rate
            tanh(1.4 * (sin(one) * exp(-t / 0.2) + 0.35 * sin(two) * exp(-t / 0.1) + stick.next(random.noise()) * exp(-t / 0.008))) * 0.8
        }
    }

    /** 金物。高さの並ばない響きをたくさん重ね、高いものから消えていく。 */
    private class Metal(
        seed: Int, private val count: Int, private val low: Double, private val high: Double,
        private val decay: Double, length: Double, private val hiss: Double, cut: Double, private val rate: Double,
    ) {
        val out = DoubleArray((rate * length).toInt())
        private val random = Random(seed)
        private val body = Biquad().highPass(cut, 0.7, rate)
        private val air = Biquad().highPass(3200.0, 0.6, rate)
        private var layers = 0
        private var at = 0

        /** 少しだけ作る。できあがっていれば false。 */
        fun more(): Boolean {
            if (layers < count) {
                repeat(minOf(LAYERS, count - layers)) { layer() }
                return true
            }
            if (at == out.size) return false
            finish(minOf(at + FRAMES, out.size))
            return true
        }

        private fun layer() {
            layers++
            val hz = low * (high / low).pow(random.nextDouble())
            val ring = decay * (0.35 + 0.9 * random.nextDouble()) * (low / hz).pow(0.35) * 1.6
            val phase = random.nextDouble() * 2 * PI
            val size = random.nextDouble(0.4, 1.0) / sqrt(count.toDouble())
            if (hz > rate * 0.45) return
            // 1 つ前と 2 つ前から次が決まる形で、減っていく正弦波を作る（sin を毎回引くより、ずっと軽い）。
            val w = 2 * PI * hz / rate
            val keep = exp(-1 / (rate * ring))
            val turn = 2 * keep * cos(w)
            val fall = -keep * keep
            var y1 = size * sin(phase - w) / keep
            var y2 = size * sin(phase - 2 * w) / (keep * keep)
            val out = out
            for (i in 0 until min(out.size, (rate * ring * 9).toInt())) {
                val y = turn * y1 + fall * y2
                y2 = y1
                y1 = y
                out[i] += y
            }
        }

        private fun finish(until: Int) {
            for (i in at until until) {
                val t = i / rate
                val noise = air.next(random.noise()) * (0.6 * exp(-t / (decay * 0.5)) + 0.5 * exp(-t / 0.012))
                out[i] = body.next(out[i] + hiss * noise) * (1 - exp(-t / 0.0006))
            }
            at = until
        }
    }

    /** [dry] を左右の [pan] に置き、部屋の響きを [send] だけ足す。長さの違う 8 本の遅れを混ぜ合わせた、小さな部屋。 */
    private class Room(private val dry: DoubleArray, gain: Double, pan: Double, send: Double, private val sampleRate: Int) {
        private val frames = dry.size + (sampleRate * ROOM_TAIL).toInt()
        val out = FloatArray(frames * CHANNELS)
        private val left = gain * sqrt(1 - pan)
        private val right = gain * sqrt(1 + pan)
        private val wet = gain * send * ROOM_LEVEL
        private val lines = ROOM.map { DoubleArray(max(1, it * sampleRate / 44_100)) }
        private val keep = DoubleArray(lines.size) { 10.0.pow(-3.0 * lines[it].size / (sampleRate * ROOM_SECONDS)) }
        private val heads = IntArray(lines.size)
        private val dark = DoubleArray(lines.size)
        private val now = DoubleArray(lines.size)
        private val wait = sampleRate / 105
        private val thin = Biquad().highPass(180.0, 0.7, sampleRate.toDouble())
        private var at = 0

        /** 少しだけ作る。できあがっていれば false。 */
        fun more(): Boolean {
            if (at == frames) return false
            val until = minOf(at + FRAMES, frames)
            for (i in at until until) frame(i)
            at = until
            return true
        }

        private fun frame(i: Int) {
            val fed = thin.next(if (i >= wait && i - wait < dry.size) dry[i - wait] else 0.0)
            var sum = 0.0
            for (k in now.indices) {
                now[k] = lines[k][heads[k]]
                sum += now[k]
            }
            for (k in now.indices) {
                val line = lines[k]
                dark[k] += 0.55 * (now[k] - sum / 4 - dark[k])
                line[heads[k]] = fed * (if (k % 2 == 0) 0.5 else -0.5) + dark[k] * keep[k]
                heads[k] = if (heads[k] + 1 == line.size) 0 else heads[k] + 1
            }
            val x = if (i < dry.size) dry[i] else 0.0
            val end = min(1.0, (frames - i) / (sampleRate * 0.05))
            out[i * CHANNELS] = ((x * left + (now[0] + now[2] - now[4] + now[6]) * wet) * end * LEVEL).toFloat()
            out[i * CHANNELS + 1] = ((x * right + (now[1] - now[3] + now[5] + now[7]) * wet) * end * LEVEL).toFloat()
        }
    }

    /** 1 回の仕事の大きさ。 */
    private const val LAYERS = 12
    private const val FRAMES = 8192

    private val ROOM = intArrayOf(887, 1051, 1213, 1427, 1613, 1811, 2003, 2269).toList()
    private const val ROOM_SECONDS = 0.55
    private const val ROOM_TAIL = 0.45
    private const val ROOM_LEVEL = 0.28

    /** ほかのキットと、音量をそろえる。 */
    private const val LEVEL = 0.74
}
