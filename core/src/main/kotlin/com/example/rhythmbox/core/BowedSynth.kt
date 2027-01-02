package com.example.rhythmbox.core

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * 弓で弾くストリングスの 1 音（和音全体をまとめて鳴らす）。
 *
 * 1 音ごとに 4 人の奏者（少しずれた高さと、それぞれ別のゆらぎ）を重ね、
 * 木の胴の共鳴（チェロの低みと、バイオリンの駒の張り）と、弓の立ち上がりに合わせた
 * こもりの変化を掛ける。録音した音は使わない。
 */
class BowedVoice {
    var sounding = false
        private set
    var level = 0f
        private set

    private var rate = 44_100
    private var at = 0
    private var gate = 0
    private var tail = RELEASE_SECONDS
    private var hurry = 0.0
    private var strength = 1.0
    private var gainNow = 0.0
    private var fade = 1.0
    private var modulation = ToneSynth.Modulation()

    // 奏者ごとの状態。
    private var count = 0
    private val pitch = DoubleArray(MOST)
    private val phase = DoubleArray(MOST)
    private val detune = DoubleArray(MOST)
    private val vibRate = DoubleArray(MOST)
    private val vibPhase = DoubleArray(MOST)
    private val vibDepth = DoubleArray(MOST)
    private val left = DoubleArray(MOST)
    private val right = DoubleArray(MOST)

    private val lineLeft = DoubleArray(CONTROL)
    private val lineRight = DoubleArray(CONTROL)
    private val filters = Array(2) { Array(4) { Biquad() } }

    /**
     * [midi] と [offsets]（[midi] からの半音）の和音を、ストリングスで弾く。
     * [clock] は曲の頭からの秒数で、ゆらぎの始まりを音ごとに変える。
     */
    fun start(
        midi: Int,
        velocity: Float,
        gateFrames: Int,
        sampleRate: Int,
        clock: Double = 0.0,
        stretch: Double = 1.0,
        modulation: ToneSynth.Modulation = ToneSynth.Modulation(),
        offsets: IntArray? = null,
    ) {
        rate = sampleRate
        this.modulation = modulation
        at = 0
        gate = gateFrames.coerceAtLeast(1)
        tail = RELEASE_SECONDS * stretch.coerceIn(0.4, 2.5)
        hurry = 0.0
        fade = 1.0
        gainNow = 0.0
        strength = velocity.toDouble().coerceIn(0.0, 1.5)
        count = 0

        var random = (midi * 197 + (clock * 1000).toInt() * 43 + 17) * 2 + 1
        fun nextRand(): Double {
            random = random * 1_103_515_245 + 12_345
            return (random ushr 8) / 16_777_216.0
        }

        val chordNotes = IntArray(min(offsets?.size ?: 1, MAX_NOTES)) { midi + (offsets?.get(it) ?: 0) }
        val entries = mutableListOf<Pair<Int, Double>>()
        // チェロの低いルート。
        if (midi - 12 >= CELLO_LOWEST) entries += (midi - 12) to 0.72
        for (note in chordNotes) entries += note to 1.0
        // いちばん上の音を 1 オクターブ上で薄く重ねる第 1 バイオリン。
        val top = chordNotes.maxOrNull()?.plus(12)
        if (top != null && top <= VIOLIN_HIGHEST) entries += top to 0.45

        val scale = 1.0 / sqrt(entries.sumOf { it.second * it.second }.coerceAtLeast(1.0))
        val fine = rate.toDouble()
        for ((note, weight) in entries) {
            val baseHz = ToneSynth.frequency(note)
            for (k in 0 until PLAYERS) {
                if (count == MOST) break
                val side = (k - (PLAYERS - 1) / 2.0) / ((PLAYERS - 1) / 2.0) // -1..1
                val pan = side * 0.78 * (if (note % 2 == 0) 1.0 else -1.0)
                val amp = weight * scale / PLAYERS * 1.45
                pitch[count] = baseHz / fine
                phase[count] = nextRand()
                val spread = 0.07 + 0.06 * absFrac(k * 0.618 + nextRand() * 0.2)
                detune[count] = side * spread
                vibRate[count] = 4.6 + 0.9 * nextRand()
                vibPhase[count] = nextRand()
                vibDepth[count] = 0.11 + 0.04 * nextRand()
                left[count] = amp * sqrt(1.0 - pan)
                right[count] = amp * sqrt(1.0 + pan)
                count++
            }
        }

        for (ch in 0..1) {
            val f = filters[ch]
            f[0].highPass(150.0, 0.7, fine)
            f[1].peak(280.0, 1.0, 2.5, fine)
            f[2].peak(2400.0, 1.2, 2.5, fine)
            f[3].lowPass(2200.0, 0.7, fine)
            for (b in f) b.clear()
        }
        sounding = true
        level = strength.toFloat() * 0.2f
    }

    private fun absFrac(x: Double): Double = x - kotlin.math.floor(x)

    /** 弓を離す。[hurry] 秒を渡すと、その速さで消す。 */
    fun release(hurry: Double = 0.0) {
        if (gate > at) gate = at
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

    private fun compute() {
        val t = at.toDouble() / rate
        val extBend = if (modulation.vibratoDepth > 0.0) {
            ToneSynth.semitoneOffset(modulation, (t * ToneSynth.TICKS_PER_SECOND).toInt())
        } else {
            0.0
        }
        val vibRamp = ((t - VIB_DELAY) / VIB_RAMP).coerceIn(0.0, 1.0)
        val dt = CONTROL.toDouble() / rate

        lineLeft.fill(0.0)
        lineRight.fill(0.0)
        for (i in 0 until count) {
            val vp = vibPhase[i]
            val vib = vibDepth[i] * vibRamp * ToneSynth.sine(vp)
            val nextVp = vp + vibRate[i] * dt
            vibPhase[i] = if (nextVp >= 1.0) nextVp - 1.0 else nextVp
            val step = pitch[i] * 2.0.pow((detune[i] + vib + extBend) / 12.0)
            if (step >= 0.45) continue
            val l = left[i]
            val r = right[i]
            var p = phase[i]
            for (k in 0 until CONTROL) {
                var x = 2.0 * p - 1.0
                if (p < step) {
                    val z = p / step - 1.0
                    x += z * z
                } else if (p > 1.0 - step) {
                    val z = (p - 1.0) / step + 1.0
                    x -= z * z
                }
                lineLeft[k] += x * l
                lineRight[k] += x * r
                p += step
                if (p >= 1.0) p -= 1.0
            }
            phase[i] = p
        }

        // 弓の立ち上がりと、離したあとの余韻。
        val end = at + CONTROL
        val attackProgress = min(1.0, end / (ATTACK_SECONDS * rate))
        val up = attackProgress * attackProgress * (3.0 - 2.0 * attackProgress) // smoothstep
        if (end > gate) {
            val seconds = if (hurry > 0.0) hurry else tail
            fade *= exp(-min(CONTROL, end - gate) / (seconds * rate))
        }
        val target = up * fade * strength * GAIN
        val cut = min(2200.0 + 1600.0 * up, rate * 0.45)

        for (ch in 0..1) {
            val line = if (ch == 0) lineLeft else lineRight
            val f = filters[ch]
            f[3].lowPass(cut, 0.7, rate.toDouble())
            for (k in 0 until CONTROL) {
                val gain = gainNow + (target - gainNow) * (k + 1) / CONTROL
                var x = line[k]
                x = f[0].next(x)
                x = f[1].next(x)
                x = f[2].next(x)
                x = f[3].next(x)
                line[k] = x * gain
            }
        }
        gainNow = target
        level = (up * fade * strength).toFloat()
        if (end > gate && fade < SILENT) silence()
    }

    internal companion object {
        const val CONTROL = 32
        const val MAX_NOTES = 5
        const val PLAYERS = 4
        const val MOST = (MAX_NOTES + 2) * PLAYERS
        const val CELLO_LOWEST = 40
        const val VIOLIN_HIGHEST = 84
        const val ATTACK_SECONDS = 0.26
        const val RELEASE_SECONDS = 0.70
        const val VIB_DELAY = 0.25
        const val VIB_RAMP = 0.25
        const val SILENT = 0.0005
        const val GAIN = 0.24
    }
}
