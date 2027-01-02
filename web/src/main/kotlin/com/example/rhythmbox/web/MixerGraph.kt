package com.example.rhythmbox.web

import com.example.rhythmbox.core.Instrument
import com.example.rhythmbox.core.PlaybackEngine
import com.example.rhythmbox.core.Polish
import com.example.rhythmbox.core.Reverb
import com.example.rhythmbox.core.RoomSize
import com.example.rhythmbox.core.Song
import com.example.rhythmbox.core.TRACK_COUNT
import com.example.rhythmbox.core.panLeft
import com.example.rhythmbox.core.panRight
import com.example.rhythmbox.core.polished
import kotlinx.browser.window
import org.khronos.webgl.Float32Array
import org.khronos.webgl.set

/**
 * ミキサーの音の通り道。[PlaybackEngine.render] と同じ順（トラックの音量と
 * 定位 → 残響 → 仕上げ → 抑え）を、ネイティブのノードで組む。
 *
 * 音量・定位・ミュート・残響の量はノードの値を動かすだけなので、
 * 再生中につまみを回しても音の計算は走らない。
 */
internal class MixerGraph(private val ctx: dynamic) {
    private class Track(val input: dynamic, val left: dynamic, val right: dynamic)

    private val bus = gain(1.0)

    /** 残響の量。応答は右端（1.0）で作ってあるので、つまみの値がそのまま倍率になる。 */
    private val wet = gain(0.0)
    /** DJ 風つなぎで低域を抜いてせり上げるハイパスフィルタ。普段は素通し。 */
    private val djFilter: dynamic = ctx.createBiquadFilter()
    private val tracks: List<Track>

    /** メトロノームの入り口。音量・ミュート・残響・仕上げを通さず、抑えの手前で足す（本家と同じ）。 */
    val click: dynamic = gain(1.0)

    /** FM 音源。読み込めなかったときは null。 */
    val fm: FmPlayer?

    /** 仕上げを掛ける道と、掛けない道。どちらか片方だけを開ける。 */
    private val shaped = gain(1.0)
    private val plain = gain(0.0)
    private var shaping = true

    private val rooms = mutableMapOf<RoomSize, dynamic>()
    private val roomsInProgress = mutableSetOf<RoomSize>()
    private var connectedRoom: RoomSize? = null
    private var wantedRoom: RoomSize? = null

    init {
        val limiter = ctx.createWaveShaper()
        limiter.curve = limiterCurve()
        val toLimiter = gain(1.0 / LIMITER_RANGE)
        val polish = polishNode()
        djFilter.type = "highpass"
        djFilter.frequency.value = DJ_BYPASS_HZ
        djFilter.Q.value = 1.1
        bus.connect(djFilter)
        for (path in listOf(shaped, plain)) {
            djFilter.connect(path)
            wet.connect(path)
        }
        shaped.connect(polish)
        polish.connect(toLimiter)
        plain.connect(toLimiter)
        click.connect(toLimiter)
        toLimiter.connect(limiter)
        limiter.connect(ctx.destination)

        tracks = List(TRACK_COUNT) {
            val input = gain(1.0)
            val splitter = ctx.createChannelSplitter(2)
            val merger = ctx.createChannelMerger(2)
            val left = ctx.createGain()
            val right = ctx.createGain()
            left.gain.value = 0.0
            right.gain.value = 0.0
            input.connect(splitter)
            splitter.connect(left, 0)
            splitter.connect(right, 1)
            left.connect(merger, 0, 0)
            right.connect(merger, 0, 1)
            merger.connect(bus)
            Track(input, left, right)
        }
        val melodic = Instrument.entries.map { input(it.trackIndex) }
        if (scope == null) {
            scope = ctx.createAnalyser()
            scope.fftSize = SCOPE_SIZE
        }
        for (input in melodic) input.connect(scope)
        fm = FmPlayer.create(ctx, melodic)
    }

    /** DJ 風つなぎで [startTime] から [duration] 秒かけて低域を抜き、ドロップで一気に開く。 */
    fun djSweep(startTime: Double, duration: Double) {
        djFilter.frequency.cancelScheduledValues(startTime)
        djFilter.frequency.setValueAtTime(24.0, startTime)
        djFilter.frequency.exponentialRampToValueAtTime(880.0, startTime + duration)
        djFilter.frequency.setTargetAtTime(DJ_BYPASS_HZ, startTime + duration, 0.012)
    }

    /** DJ フィルタを素通しに戻す。 */
    fun djReset(time: Double) {
        djFilter.frequency.cancelScheduledValues(time)
        djFilter.frequency.setValueAtTime(DJ_BYPASS_HZ, time)
    }

    /** 曲とは別に、音を試すための入り口。楽器ごとの音量は通さず、残響と仕上げは曲と同じ。 */
    fun trialInput(level: Double): dynamic {
        val input = gain(level)
        input.connect(bus)
        input.connect(scope)
        return input
    }

    /** [track] の音をつなぐ先。 */
    fun input(track: Int): dynamic = tracks[track].input

    /** 開いている曲に合わせる。 */
    fun applySong(song: Song) {
        apply(song)
        polish(song.soundSet.polished)
        fm?.knobs(song)
    }

    /** [at]（省くと今）から、仕上げを掛けるかどうかを変える。 */
    fun polish(on: Boolean, at: Double = ctx.currentTime as Double) {
        if (on == shaping) return
        shaping = on
        glide(shaped.gain, if (on) 1f else 0f, at)
        glide(plain.gain, if (on) 0f else 1f, at)
    }

    /**
     * [Polish] の応答を録って、畳み込みにする。[Reverb] と同じく線形で、左右も混ぜないので、
     * 両側に衝撃を入れた 1 回で、本家と同じ音になる。
     */
    private fun polishNode(): dynamic {
        val rate = (ctx.sampleRate as Number).toInt()
        val frames = (Polish.RESPONSE_SECONDS * rate).toInt()
        val response = FloatArray(frames * 2)
        response[0] = 1f
        response[1] = 1f
        Polish(rate).process(response, 0, frames)
        val convolver = ctx.createConvolver()
        convolver.normalize = false
        convolver.buffer = toAudioBuffer(ctx, response, rate, channels = 2)
        return convolver
    }

    /** 音量・定位・ミュート・残響を [song] に合わせる。 */
    fun apply(song: Song) {
        tracks.forEachIndexed { index, track ->
            val setting = song.track(index)
            val level = if (setting.muted) 0f else song.masterVolume * setting.volume
            glide(track.left.gain, level * panLeft(setting.pan))
            glide(track.right.gain, level * panRight(setting.pan))
        }
        glide(wet.gain, song.reverb.coerceIn(0f, 1f))
        wantedRoom = if (song.reverb > 0f) song.roomSize else null
        connectRoom()
    }

    /** 望みの広さにつなぎ替える。応答がまだ無ければ、できてからつなぐ。 */
    private fun connectRoom() {
        val wanted = wantedRoom
        if (wanted == connectedRoom) return
        if (wanted != null && wanted !in rooms) {
            prepareRoom(wanted)
            return
        }
        val old = connectedRoom
        if (old != null) {
            bus.disconnect(rooms[old])
            rooms[old].disconnect()
        }
        if (wanted != null) {
            bus.connect(rooms[wanted])
            rooms[wanted].connect(wet)
        }
        connectedRoom = wanted
    }

    /**
     * [Reverb] に 1 サンプルの衝撃を通して応答を録り、畳み込みに使う。
     * [Reverb] は線形で時間によって変わらないので、これで本家と同じ残響になる。
     *
     * 再生中にも呼ばれるので、音の時刻合わせを邪魔しないよう小分けにする。
     */
    private fun prepareRoom(room: RoomSize) {
        if (!roomsInProgress.add(room)) return
        val rate = (ctx.sampleRate as Number).toInt()
        val samples = FloatArray((room.tailSeconds * rate).toInt() * 2)
        samples[0] = 1f
        samples[1] = 1f
        val reverb = Reverb(rate)
        var done = 0
        fun work() {
            val count = minOf(REVERB_CHUNK, samples.size / 2 - done)
            reverb.process(samples, done, count, 1f, room)
            done += count
            if (done < samples.size / 2) {
                BackgroundPlay.soon(0, ::work)
                return
            }
            // 乾いた音は別の道で足すので、応答からは抜く。
            samples[0] -= 1f
            samples[1] -= 1f
            val convolver = ctx.createConvolver()
            convolver.normalize = false
            convolver.buffer = toAudioBuffer(ctx, samples, rate, channels = 2)
            rooms[room] = convolver
            connectRoom()
        }
        work()
    }

    /** 左右 2 チャンネルに固定した GainNode（モノラルの音は両側に同じものが入る）。 */
    private fun gain(value: Double): dynamic {
        val node = ctx.createGain()
        node.channelCount = 2
        node.channelCountMode = "explicit"
        node.gain.value = value
        return node
    }

    /**
     * つまみを動かしたときに段差の雑音が出ないよう、ごく短い時間で近づける。
     *
     * 最後に値を置いて締めくくる。ブラウザは音の通っていないトラックの計算を休むので、
     * 近づけるだけだと、次の音が鳴ったところで動き始めて、頭が欠ける。
     */
    private fun glide(param: dynamic, value: Float, now: Double = ctx.currentTime as Double) {
        param.cancelScheduledValues(now)
        param.setTargetAtTime(value, now, GLIDE_SECONDS)
        param.setValueAtTime(value, now + GLIDE_SECONDS * 8)
    }

    /**
     * [PlaybackEngine.limit] の形をした抑え。WaveShaper は -1..1 の入力しか
     * 受けないので、[LIMITER_RANGE] で割ってから通す。
     *
     * 本家は左右の大きいほうに合わせて両方を抑えるが、これは左右別々。
     * 違いが出るのは、片側に振った音が大きすぎて抑えられているときだけ。
     */
    private fun limiterCurve(): Float32Array {
        val curve = Float32Array(LIMITER_POINTS)
        val middle = (LIMITER_POINTS - 1) / 2
        for (i in 0 until LIMITER_POINTS) {
            curve[i] = PlaybackEngine.limit((i - middle).toFloat() / middle * LIMITER_RANGE)
        }
        return curve
    }

    companion object {
        private const val GLIDE_SECONDS = 0.01
        private const val DJ_BYPASS_HZ = 10.0
        private const val REVERB_CHUNK = 4096
        private const val LIMITER_RANGE = 8
        private const val LIMITER_POINTS = 8193
        const val SCOPE_SIZE = 2048

        /** コード・ベース・リードの波の形を見る口（FM 音源の画面）。どの出口の音もまとめて見る。 */
        var scope: dynamic = null
            private set
    }
}
