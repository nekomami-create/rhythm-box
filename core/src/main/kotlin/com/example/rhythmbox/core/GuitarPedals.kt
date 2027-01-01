package com.example.rhythmbox.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlinx.serialization.Serializable

/** ロックの楽器のつまみ。並びは画面の並びでもある。前の 3 つがアンプ、後ろの 3 つが足もとのエフェクター。 */
enum class GuitarKnob(val label: String) {
    DRIVE("歪み"),
    LOW("低音"),
    HIGH("高音"),
    SWAY("揺れ"),
    ECHO("こだま"),
    ROOM("響き"),
}

/** つまみ 6 つの位置（どれも 0〜1）。揺れ・こだま・響きは、0 なら掛けない。 */
@Serializable
data class GuitarKnobs(
    val drive: Float = 0.5f,
    val low: Float = 0.5f,
    val high: Float = 0.5f,
    val sway: Float = 0f,
    val echo: Float = 0f,
    val room: Float = 0f,
) {
    operator fun get(knob: GuitarKnob): Float = when (knob) {
        GuitarKnob.DRIVE -> drive
        GuitarKnob.LOW -> low
        GuitarKnob.HIGH -> high
        GuitarKnob.SWAY -> sway
        GuitarKnob.ECHO -> echo
        GuitarKnob.ROOM -> room
    }

    fun with(knob: GuitarKnob, value: Float): GuitarKnobs {
        val v = safe(value)
        return when (knob) {
            GuitarKnob.DRIVE -> copy(drive = v)
            GuitarKnob.LOW -> copy(low = v)
            GuitarKnob.HIGH -> copy(high = v)
            GuitarKnob.SWAY -> copy(sway = v)
            GuitarKnob.ECHO -> copy(echo = v)
            GuitarKnob.ROOM -> copy(room = v)
        }
    }

    /** 壊れたファイルの値も、0〜1 に収める。 */
    fun coerced(): GuitarKnobs = GuitarKnobs(safe(drive), safe(low), safe(high), safe(sway), safe(echo), safe(room))

    private fun safe(value: Float): Float = if (value.isNaN()) 0f else value.coerceIn(0f, 1f)
}

/** [sound] のつまみの位置。回していなければ、はじめの位置。 */
fun Map<GuitarSound, GuitarKnobs>.of(sound: GuitarSound): GuitarKnobs = this[sound] ?: sound.knobs

/** アンプのつまみの位置から決まる値。真ん中なら [GuitarSound] の値そのもの。 */
class GuitarShape(private val sound: GuitarSound) {
    /** 歪みの深さと、深さが変わっても同じ大きさに聞こえるようにする倍率。 */
    internal var drive = sound.drive
        private set
    internal var level = 1.0
        private set

    /** 箱の低い響きと、張りのある高さの持ち上げ（dB）。 */
    internal var low = 0.0
        private set
    internal var high = 0.0
        private set

    /** こもり具合。1 より小さいと、早いうちから高い音が落ちる。 */
    internal var open = 1.0
        private set

    /** 変わるたびに増える。鳴っている音は、これを見て作り直す。 */
    internal var version = 0
        private set

    fun set(drive: Float, low: Float, high: Float) {
        val turn = (drive - 0.5) * 2
        val bass = sound == GuitarSound.BASS
        this.drive = sound.drive * (if (turn < 0) (if (bass) 3.0 else 24.0) else (if (bass) 20.0 else 6.0)).pow(turn)
        this.low = (low - 0.5) * 2 * (if (bass) 7.0 else 11.0)
        this.high = (high - 0.5) * 2 * (if (bass) 14.0 else 9.0)
        // 持ち上げた分だけ大きく聞こえるので、全体を少し引く。
        val extra = this.high * (if (bass) 0.0 else if (this.high > 0) 0.5 else 0.28) + this.low * (if (bass) 0.5 else 0.15)
        level = levelAt(sound, drive.toDouble()) * 10.0.pow(-extra / 20)
        open = 2.0.pow((high - 0.5) * 2 * OPEN_OCTAVES)
        version++
    }

    fun set(knobs: GuitarKnobs) = set(knobs.drive, knobs.low, knobs.high)

    private companion object {
        const val OPEN_OCTAVES = 0.8

        /** 歪みのつまみ 0・1/4・1/2・3/4・1 での、音の大きさの合わせ方。 */
        val LEVELS = mapOf(
            GuitarSound.POWER to doubleArrayOf(2.6, 1.4, 1.0, 0.94, 0.92),
            GuitarSound.HEAVY to doubleArrayOf(2.19, 1.20, 1.0, 0.98, 0.98),
            GuitarSound.LEAD to doubleArrayOf(2.35, 1.21, 1.0, 0.98, 0.98),
            GuitarSound.BASS to doubleArrayOf(2.96, 1.72, 1.0, 0.27, 0.15),
        )

        fun levelAt(sound: GuitarSound, drive: Double): Double {
            val levels = LEVELS.getValue(sound)
            val at = drive * (levels.size - 1)
            val from = min(at.toInt(), levels.size - 2)
            return levels[from] * (levels[from + 1] / levels[from]).pow(at - from)
        }
    }
}

/**
 * 足もとのエフェクター。揺れ → こだま → 響きの順に、1 つの楽器の音へまとめて掛ける。
 * 掛けていないものは計算もしない。
 */
class GuitarPedals(private val sampleRate: Int, longestEcho: Double = FIRST_ECHO) {
    private var sway = 0f
    private var echo = 0f
    private var room = 0f

    // 揺れ: 遅れが伸び縮みする、もう 1 人分の音を重ねる。
    private val swayLine = FloatArray((sampleRate * 0.03).toInt() * CHANNELS)
    private var swayAt = 0
    private var turn = 0.0

    // こだま: 左へ 1 回、右へもう 1 回返ってくる。
    private var first = (sampleRate * FIRST_ECHO).toInt()
    private var second = first * 2
    private val echoFrames = (sampleRate * longestEcho).toInt() * 2 + 1
    private val echoLine = FloatArray(echoFrames * CHANNELS)
    private var echoAt = 0

    // 響き: 長さの違う 8 本の遅れを混ぜ合わせた部屋。
    private val walls = ROOM.map { FloatArray(max(1, (it * sampleRate / 44_100.0).toInt())) }
    private val heads = IntArray(ROOM.size)
    private val dark = FloatArray(ROOM.size)
    private val now = FloatArray(ROOM.size)
    private val keep = FloatArray(ROOM.size)
    private var thin = 0f

    /** 最後に音が残っていてからのフレーム数。 */
    private var idle = second + 1

    /** 掛けるものがあるか、前に掛けた音がまだ残っている。 */
    val active: Boolean get() = sway > 0f || echo > 0f || room > 0f || sounding
    val sounding: Boolean get() = idle <= second

    /** 残っている音の大きさ。[hush] すると小さくなっていく。 */
    private var wet = 1f
    private var falling = false
    private val fall = exp(-1.0 / (0.02 * sampleRate)).toFloat()

    fun set(sway: Float, echo: Float, room: Float) {
        this.sway = sway
        this.echo = echo
        if (room != this.room) {
            this.room = room
            val seconds = 0.8 + 2.2 * room
            for (i in keep.indices) keep[i] = 10.0.pow(-3.0 * walls[i].size / (sampleRate * seconds)).toFloat()
        }
    }

    /** こだまが 1 回めに返ってくるまでの秒数を変える。 */
    fun time(seconds: Double) {
        first = (sampleRate * seconds).toInt().coerceIn(1, echoFrames / 2)
        second = first * 2
    }

    fun set(knobs: GuitarKnobs) = set(knobs.sway, knobs.echo, knobs.room)

    fun clear() {
        swayLine.fill(0f)
        echoLine.fill(0f)
        for (wall in walls) wall.fill(0f)
        dark.fill(0f)
        thin = 0f
        idle = second + 1
        wet = 1f
        falling = false
    }

    /** 残っている音を、段差が出ないように素早く消す。 */
    fun hush() {
        falling = sounding
    }

    /** [dry]（左右交互）に掛けて、[out] へ足す。 */
    fun process(dry: FloatArray, dryOffset: Int, out: FloatArray, offset: Int, count: Int) {
        val size = echoFrames
        val back = echo * ECHO_LEVEL
        // 深く回すと、2 回では終わらずに、だんだん遠くなりながら続く。
        val again = max(0f, echo - LEAD_ECHO) * 0.9f
        val reverb = room * ROOM_LEVEL
        for (k in 0 until count) {
            if (falling) {
                wet *= fall
                if (wet < 0.001f) clear()
            }
            var left = dry[(dryOffset + k) * CHANNELS]
            var right = dry[(dryOffset + k) * CHANNELS + 1]
            var loud = abs(left) + abs(right)
            if (sway > 0f) {
                swayLine[swayAt] = left
                swayLine[swayAt + 1] = right
                val a = swayed(0, turn)
                val b = swayed(1, turn + 0.25)
                left = left * (1 - 0.3f * sway) + a * 0.75f * sway
                right = right * (1 - 0.3f * sway) + b * 0.75f * sway
                swayAt = (swayAt + CHANNELS) % swayLine.size
                turn += (0.5 + 0.5 * sway) / sampleRate
                if (turn >= 1) turn -= 1.0
            }
            val near = echoLine[(echoAt - first + size) % size * CHANNELS]
            val far = echoLine[(echoAt - second + size) % size * CHANNELS + 1]
            val feed = far * again * wet
            echoLine[echoAt * CHANNELS] = left + feed
            echoLine[echoAt * CHANNELS + 1] = right + feed
            echoAt = (echoAt + 1) % size
            loud += abs(feed)
            left += near * back * wet
            right += far * back * (8f / 11) * wet
            if (room > 0f) {
                val middle = (left + right) * 0.5f
                thin += 0.03f * (middle - thin)
                loud += reverberate(middle - thin)
                left += (now[0] + now[2] - now[4] + now[6]) * reverb * wet
                right += (now[1] - now[3] + now[5] + now[7]) * reverb * wet
            }
            idle = if (loud > FAINT) 0 else min(idle + 1, size)
            val at = (offset + k) * CHANNELS
            out[at] += left
            out[at + 1] += right
        }
    }

    /** [channel] の、少し前の音。遅れは 6〜14 ミリ秒のあいだを行き来する。 */
    private fun swayed(channel: Int, turn: Double): Float {
        val length = swayLine.size / CHANNELS
        val late = (0.010 + 0.004 * sin(2 * PI * turn)) * sampleRate
        val whole = late.toInt()
        val part = (late - whole).toFloat()
        val at = swayAt / CHANNELS - whole + length
        val x = swayLine[at % length * CHANNELS + channel]
        val y = swayLine[(at - 1) % length * CHANNELS + channel]
        return x + (y - x) * part
    }

    /** 部屋へ 1 つ入れて、返ってきた音を [now] に置く。返すのは、残っている音の大きさ。 */
    private fun reverberate(fed: Float): Float {
        var sum = 0f
        var loud = 0f
        for (i in now.indices) {
            now[i] = walls[i][heads[i]]
            sum += now[i]
            loud += abs(now[i])
        }
        for (i in now.indices) {
            val wall = walls[i]
            dark[i] += 0.5f * (now[i] - sum / 4 - dark[i])
            wall[heads[i]] = fed * (if (i % 2 == 0) 0.5f else -0.5f) + dark[i] * keep[i]
            heads[i] = if (heads[i] + 1 == wall.size) 0 else heads[i] + 1
        }
        return loud
    }

    internal companion object {
        val ROOM = intArrayOf(1103, 1327, 1559, 1801, 2053, 2311, 2579, 2851)
        const val ROOM_LEVEL = 0.55f

        /** こだまが 1 回めに返ってくるまでの秒数。 */
        const val FIRST_ECHO = 0.27
        const val ECHO_LEVEL = 0.55f

        /** メロディのギターの、はじめのこだま。 */
        const val LEAD_ECHO = 0.4f

        /** これより小さくなったら、もう聞こえない。 */
        const val FAINT = 2e-5f
    }
}
