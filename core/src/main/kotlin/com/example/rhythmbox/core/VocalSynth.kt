package com.example.rhythmbox.core

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt
import kotlinx.serialization.Serializable

/**
 * 人の声・コーラスの音色。録音は使わず、声帯に近い波形と息のノイズを
 * フォルマントフィルタに通して計算で作る。
 */
@Serializable
enum class VocalSound(
    val label: String,
    internal val formants: DoubleArray,
    internal val qs: DoubleArray,
    internal val formantGains: DoubleArray,
    internal val sineMix: Double,
    internal val glottalTiltHz: Double,
    internal val breath: Double,
    internal val breathAttack: Double,
    internal val chestGain: Double,
    internal val singers: Int,
    internal val formantSpread: Double,
    internal val detune: Double,
    internal val vibRate: Double,
    internal val vibDelay: Double,
    internal val vibDepth: Double,
    internal val attack: Double,
    internal val release: Double,
    internal val panWidth: Double,
    internal val scoop: Double,
    internal val gain: Double,
) {
    /** 口を閉じた鼻歌っぽいソロ。 */
    HUM(
        label = "ハミング",
        formants = doubleArrayOf(260.0, 1020.0, 2250.0, 3200.0),
        qs = doubleArrayOf(6.0, 8.0, 10.0, 12.0),
        formantGains = doubleArrayOf(1.65, 0.52, 0.32, 0.14),
        sineMix = 0.42,
        glottalTiltHz = 420.0,
        breath = 0.025,
        breathAttack = 0.04,
        chestGain = 0.35,
        singers = 1,
        formantSpread = 0.0,
        detune = 0.0,
        vibRate = 5.1,
        vibDelay = 0.22,
        vibDepth = 0.18,
        attack = 0.085,
        release = 0.28,
        panWidth = 0.0,
        scoop = 0.42,
        gain = 0.68,
    ),

    /** 4 人ぶんを左右に広げた「うー / おー」のコーラス。 */
    CHORUS(
        label = "コーラス（うー）",
        formants = doubleArrayOf(385.0, 840.0, 2520.0, 3450.0),
        qs = doubleArrayOf(6.5, 9.0, 12.0, 12.0),
        formantGains = doubleArrayOf(1.45, 0.85, 0.48, 0.22),
        sineMix = 0.18,
        glottalTiltHz = 720.0,
        breath = 0.06,
        breathAttack = 0.07,
        chestGain = 0.20,
        singers = 4,
        formantSpread = 0.07,
        detune = 0.10,
        vibRate = 4.9,
        vibDelay = 0.28,
        vibDepth = 0.14,
        attack = 0.26,
        release = 0.65,
        panWidth = 0.78,
        scoop = 0.0,
        gain = 0.46,
    ),

    /** 口を開けた「あー」の広がりのある合唱パッド。 */
    CHOIR(
        label = "クワイア（あー）",
        formants = doubleArrayOf(690.0, 1190.0, 2720.0, 3580.0),
        qs = doubleArrayOf(7.0, 9.0, 12.0, 12.0),
        formantGains = doubleArrayOf(1.30, 1.05, 0.55, 0.26),
        sineMix = 0.10,
        glottalTiltHz = 950.0,
        breath = 0.05,
        breathAttack = 0.06,
        chestGain = 0.34,
        singers = 4,
        formantSpread = 0.08,
        detune = 0.11,
        vibRate = 4.8,
        vibDelay = 0.30,
        vibDepth = 0.15,
        attack = 0.28,
        release = 0.75,
        panWidth = 0.82,
        scoop = 0.0,
        gain = 0.42,
    ),

    /** 明るくて立ち上がりの速い、人工ボイス風のソロリード。 */
    SYNTH_VOICE(
        label = "シンセボイス",
        formants = doubleArrayOf(760.0, 1680.0, 2950.0, 3950.0),
        qs = doubleArrayOf(7.5, 9.5, 11.0, 12.0),
        formantGains = doubleArrayOf(1.15, 1.05, 0.72, 0.38),
        sineMix = 0.06,
        glottalTiltHz = 2200.0,
        breath = 0.03,
        breathAttack = 0.11,
        chestGain = 0.08,
        singers = 1,
        formantSpread = 0.0,
        detune = 0.0,
        vibRate = 6.2,
        vibDelay = 0.24,
        vibDepth = 0.10,
        attack = 0.014,
        release = 0.09,
        panWidth = 0.0,
        scoop = 0.0,
        gain = 0.42,
    ),
}

/**
 * 人の声・コーラスの 1 音（和音はまとめて鳴らせる）。
 *
 * 線形フィルタの性質を使い、各歌い手の声帯波形を和音の全音分まとめてから
 * フォルマントフィルタに 1 回だけ通すことで、音質を保ったまま軽くしてある。
 */
class VocalVoice {
    var sounding = false
        private set
    var level = 0f
        private set

    private var sound = VocalSound.HUM
    private var rate = 44_100
    private var at = 0
    private var gate = 0
    private var tail = 0.28
    private var hurry = 0.0
    private var strength = 1.0
    private var fade = 1.0
    private var gainNow = 0.0
    private var modulation = ToneSynth.Modulation()

    // 歌い手ごとの状態（最大 4 人）。
    private var singerCount = 1
    private val f0 = Array(MAX_SINGERS) { Biquad() }
    private val f1 = Array(MAX_SINGERS) { Biquad() }
    private val f2 = Array(MAX_SINGERS) { Biquad() }
    private val f3 = Array(MAX_SINGERS) { Biquad() }
    private val breathFilter = Array(MAX_SINGERS) { Biquad() }
    private val chestFilter = Array(MAX_SINGERS) { Biquad() }
    private val hpFilter = Array(MAX_SINGERS) { Biquad() }
    private val singerLeft = DoubleArray(MAX_SINGERS)
    private val singerRight = DoubleArray(MAX_SINGERS)
    private val singerVibRate = DoubleArray(MAX_SINGERS)
    private val singerVibPhase = DoubleArray(MAX_SINGERS)
    private val singerDriftRate = DoubleArray(MAX_SINGERS)
    private val singerDriftPhase = DoubleArray(MAX_SINGERS)
    private val singerDetune = DoubleArray(MAX_SINGERS)
    private val singerSeed = IntArray(MAX_SINGERS)

    // 音源（和音の数 × 歌い手の数）。
    private var noteCount = 1
    private val noteHz = DoubleArray(MAX_NOTES)
    private val phase = DoubleArray(MAX_SOURCES)
    private val glottal = DoubleArray(MAX_SOURCES)

    private val singerVoiced = DoubleArray(CONTROL)
    private val lineLeft = DoubleArray(CONTROL)
    private val lineRight = DoubleArray(CONTROL)

    private var random = 1

    private fun nextRand(): Double {
        random = random * 1_103_515_245 + 12_345
        return (random ushr 8) / 16_777_216.0
    }

    private fun nextRand(seedIndex: Int): Double {
        val next = singerSeed[seedIndex] * 1_103_515_245 + 12_345
        singerSeed[seedIndex] = next
        return (next ushr 8) / 16_777_216.0
    }

    /**
     * [midi] と [offsets]（[midi] からの半音）の音を、[sound] の声で鳴らす。
     * [clock] は曲の頭からの秒数で、ゆらぎの始まりを音ごとに変える。
     */
    fun start(
        sound: VocalSound,
        midi: Int,
        velocity: Float,
        gateFrames: Int,
        sampleRate: Int,
        clock: Double = 0.0,
        stretch: Double = 1.0,
        modulation: ToneSynth.Modulation = ToneSynth.Modulation(),
        offsets: IntArray? = null,
    ) {
        this.sound = sound
        this.rate = sampleRate
        this.modulation = modulation
        at = 0
        gate = gateFrames.coerceAtLeast(1)
        tail = sound.release * stretch.coerceIn(0.4, 2.5)
        hurry = 0.0
        fade = 1.0
        gainNow = 0.0
        strength = velocity.toDouble().coerceIn(0.0, 1.5)
        random = (midi * 193 + (clock * 1000).toInt() * 37 + sound.ordinal * 19 + 11) * 2 + 1

        singerCount = sound.singers.coerceIn(1, MAX_SINGERS)
        noteCount = min(offsets?.size ?: 1, MAX_NOTES).coerceAtLeast(1)
        for (n in 0 until noteCount) {
            noteHz[n] = ToneSynth.frequency(midi + (offsets?.get(n) ?: 0))
        }

        val scale = 1.0 / sqrt((noteCount * singerCount).toDouble())
        val fine = sampleRate.toDouble()
        for (s in 0 until singerCount) {
            val norm = if (singerCount <= 1) 0.0 else (s.toDouble() / (singerCount - 1)) * 2.0 - 1.0
            val formantScale = 1.0 + norm * sound.formantSpread + (nextRand() - 0.5) * sound.formantSpread * 0.35
            singerDetune[s] = norm * sound.detune + (nextRand() - 0.5) * sound.detune * 0.4
            val pan = norm * sound.panWidth
            singerLeft[s] = scale * sqrt(0.5 * (1.0 - pan))
            singerRight[s] = scale * sqrt(0.5 * (1.0 + pan))
            singerVibRate[s] = sound.vibRate + (nextRand() - 0.5) * 0.9
            singerVibPhase[s] = nextRand()
            singerDriftRate[s] = 0.22 + nextRand() * 0.25
            singerDriftPhase[s] = nextRand()
            singerSeed[s] = ((midi * 131 + s * 97 + (clock * 1000).toInt() * 17 + 13) * 2 + 1)

            f0[s].bandPass(sound.formants[0] * formantScale, sound.qs[0], fine).clear()
            f1[s].bandPass(sound.formants[1] * formantScale, sound.qs[1], fine).clear()
            f2[s].bandPass(sound.formants[2] * formantScale, sound.qs[2], fine).clear()
            f3[s].bandPass(sound.formants[3] * formantScale, sound.qs[3], fine).clear()
            breathFilter[s].bandPass(2100.0 * (0.9 + 0.2 * nextRand()), 1.0, fine).clear()
            chestFilter[s].lowPass(250.0, 0.85, fine).clear()
            hpFilter[s].highPass(90.0, 0.707, fine).clear()

            for (n in 0 until noteCount) {
                val idx = s * MAX_NOTES + n
                phase[idx] = nextRand()
                glottal[idx] = 0.0
            }
        }
        sounding = true
        level = (strength * 0.2).toFloat()
    }

    /** 声を止める。[hurry] 秒を渡すと、その速さで消す。 */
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
        val fine = rate.toDouble()
        val dt = 1.0 / fine
        val t = at * dt
        val extBend = if (modulation.vibratoDepth > 0.0) {
            ToneSynth.semitoneOffset(modulation, (t * ToneSynth.TICKS_PER_SECOND).toInt())
        } else {
            0.0
        }
        val scoopProgress = (t / SCOOP_SECONDS).coerceIn(0.0, 1.0)
        val scoopSmooth = scoopProgress * scoopProgress * (3.0 - 2.0 * scoopProgress)
        val scoopOffset = -sound.scoop * (1.0 - scoopSmooth)
        val vibRamp = ((t - sound.vibDelay) / VIB_RAMP).coerceIn(0.0, 1.0)
        val tiltAlpha = 1.0 - exp(-2.0 * PI * sound.glottalTiltHz * dt)
        val sineMix = sound.sineMix
        val sawMix = 1.0 - sineMix
        val fg0 = sound.formantGains[0]
        val fg1 = sound.formantGains[1]
        val fg2 = sound.formantGains[2]
        val fg3 = sound.formantGains[3]
        val chestGain = sound.chestGain
        val airEnv = sound.breath + sound.breathAttack * exp(-t / BREATH_DECAY)

        lineLeft.fill(0.0)
        lineRight.fill(0.0)

        val blockDt = CONTROL * dt
        for (s in 0 until singerCount) {
            val vp = singerVibPhase[s]
            val vib = sound.vibDepth * vibRamp * ToneSynth.sine(vp)
            val nextVp = vp + singerVibRate[s] * blockDt
            singerVibPhase[s] = if (nextVp >= 1.0) nextVp - 1.0 else nextVp

            val dp = singerDriftPhase[s]
            val drift = 0.03 * ToneSynth.sine(dp)
            val nextDp = dp + singerDriftRate[s] * blockDt
            singerDriftPhase[s] = if (nextDp >= 1.0) nextDp - 1.0 else nextDp

            val ratio = 2.0.pow((singerDetune[s] + vib + drift + scoopOffset + extBend) / 12.0)
            singerVoiced.fill(0.0)

            for (n in 0 until noteCount) {
                val idx = s * MAX_NOTES + n
                val step = (noteHz[n] * ratio * dt).coerceIn(1e-5, 0.45)
                var p = phase[idx]
                var g = glottal[idx]
                for (k in 0 until CONTROL) {
                    var saw = 2.0 * p - 1.0
                    if (p < step) {
                        val z = p / step
                        saw += z + z - z * z - 1.0
                    } else if (p > 1.0 - step) {
                        val z = (p - 1.0) / step
                        saw += z * z + z + z + 1.0
                    }
                    val sine = ToneSynth.sine(p)
                    p += step
                    if (p >= 1.0) p -= 1.0
                    g += tiltAlpha * (saw - g)
                    singerVoiced[k] += g * sawMix + sine * sineMix
                }
                phase[idx] = p
                glottal[idx] = g
            }

            val b0 = f0[s]
            val b1 = f1[s]
            val b2 = f2[s]
            val b3 = f3[s]
            val bf = breathFilter[s]
            val cf = chestFilter[s]
            val hf = hpFilter[s]
            val sl = singerLeft[s]
            val sr = singerRight[s]
            for (k in 0 until CONTROL) {
                val voiced = singerVoiced[k]
                val white = nextRand(s) * 2.0 - 1.0
                val src = voiced + bf.next(white) * airEnv
                var y = b0.next(src) * fg0 - b1.next(src) * fg1 + b2.next(src) * fg2 - b3.next(src) * fg3
                if (chestGain > 0.0) y += cf.next(voiced) * chestGain
                y = hf.next(y)
                lineLeft[k] += y * sl
                lineRight[k] += y * sr
            }
        }

        val end = at + CONTROL
        val atkProgress = min(1.0, end / (sound.attack * fine))
        val up = atkProgress * atkProgress * (3.0 - 2.0 * atkProgress)
        if (end > gate) {
            val seconds = if (hurry > 0.0) hurry else tail
            val tau = max(0.01, seconds * 0.35)
            fade *= exp(-min(CONTROL, end - gate) / (tau * fine))
        }
        val target = up * fade * strength * sound.gain
        for (k in 0 until CONTROL) {
            val g = gainNow + (target - gainNow) * (k + 1) / CONTROL
            lineLeft[k] *= g
            lineRight[k] *= g
        }
        gainNow = target
        level = (up * fade * strength).toFloat()
        if (end > gate && fade < SILENT) silence()
    }

    internal companion object {
        const val CONTROL = 32
        const val MAX_NOTES = 5
        const val MAX_SINGERS = 4
        const val MAX_SOURCES = MAX_NOTES * MAX_SINGERS
        const val SCOOP_SECONDS = 0.055
        const val VIB_RAMP = 0.24
        const val BREATH_DECAY = 0.09
        const val SILENT = 0.0005
    }
}
