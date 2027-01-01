package com.example.rhythmbox.web

import com.example.rhythmbox.core.DRUM_COUNT
import com.example.rhythmbox.core.DrumKit
import com.example.rhythmbox.core.DrumSynth
import com.example.rhythmbox.core.LiveKit
import com.example.rhythmbox.core.Pattern
import com.example.rhythmbox.core.PlaybackEngine
import com.example.rhythmbox.core.Voice

/**
 * ドラムの波形。パターン画面と鑑賞モードで、同じものを使う。
 *
 * 生ドラム（[LiveKit]）は行より音の数が多く、左右もある。計算も重いので、少しずつ作れるようにしてある。
 */
internal object DrumBuffers {
    private val sampleRate = PlaybackEngine.DEFAULT_SAMPLE_RATE
    private val kits = mutableMapOf<DrumKit, Array<dynamic>>()

    fun size(kit: DrumKit): Int = if (kit == DrumKit.LIVE) LiveKit.SIZE else DRUM_COUNT

    private fun buffers(kit: DrumKit): Array<dynamic> = kits.getOrPut(kit) { arrayOfNulls<Any>(size(kit)).unsafeCast<Array<dynamic>>() }

    fun ready(kit: DrumKit): Boolean = buffers(kit).none { it == null }

    /** 途中まで作った、生ドラムの音。 */
    private val making = mutableMapOf<Int, Iterator<FloatArray?>>()

    /** [kit] の [index] 番目の音。まだ無ければ作る。 */
    fun of(ctx: dynamic, kit: DrumKit, index: Int): dynamic {
        while (buffers(kit)[index] == null) work(ctx, kit, index)
        return buffers(kit)[index]
    }

    /** まだ無い音を、短い時間で済むぶんだけ作る。全部そろっていれば false。 */
    fun advance(ctx: dynamic, kit: DrumKit): Boolean {
        val index = buffers(kit).indexOfFirst { it == null }
        if (index >= 0) work(ctx, kit, index)
        return index >= 0
    }

    private fun work(ctx: dynamic, kit: DrumKit, index: Int) {
        if (kit != DrumKit.LIVE) {
            buffers(kit)[index] = toAudioBuffer(ctx, DrumSynth.render(Voice.entries[index], sampleRate, kit), sampleRate, channels = 1)
            return
        }
        val samples = making.getOrPut(index) { LiveKit.making(index, sampleRate).iterator() }.next() ?: return
        making.remove(index)
        buffers(kit)[index] = toAudioBuffer(ctx, samples, sampleRate, channels = 2)
    }

    /** [bar] 小節目の [step] で、[voice] の行を [level] の強さで打ったときの音の番号と大きさ。 */
    fun hit(kit: DrumKit, voice: Int, level: Pattern.Level, bar: Int, step: Int): Pair<Int, Float> =
        if (kit == DrumKit.LIVE) LiveKit.soundAt(voice, level, bar, step) to LiveKit.gainOf(level) else voice to level.gain

    /** [SoundMonitor] に出す名前。 */
    fun nameOf(kit: DrumKit, voice: Voice, level: Pattern.Level): String =
        if (kit == DrumKit.LIVE && LiveKit.isCrash(voice.ordinal, level)) "シンバル" else voice.label
}
