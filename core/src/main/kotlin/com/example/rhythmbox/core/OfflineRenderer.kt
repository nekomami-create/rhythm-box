package com.example.rhythmbox.core

import kotlin.math.roundToInt

/**
 * 曲を音声ファイルに書き出すための、実時間を待たないレンダリング。
 *
 * 再生と同じ [PlaybackEngine] をそのまま使うので、書き出した音は
 * アプリで聴いている音と一致する（別経路で作り直すと必ずズレる）。
 */
object OfflineRenderer {

    /** 音の余韻を残すために、曲の終わりのあとも少しだけ描き続ける秒数。 */
    const val DEFAULT_TAIL_SECONDS = 2.0

    /** 1 回に描くフレーム数。 */
    private const val BLOCK = 4096

    /** 書き出した PCM のフレーム数（左右のペアを 1 と数える）。 */
    fun frames(samples: FloatArray): Int = samples.size / CHANNELS

    /** 書き出した PCM の長さ（秒）。 */
    fun seconds(samples: FloatArray, sampleRate: Int): Double =
        frames(samples).toDouble() / sampleRate

    /**
     * その曲を鳴らし切るのに要る余韻の秒数。
     * 残響を掛けていれば、その尾が消えるまで待つ（切ると末尾がぶつ切りになる）。
     */
    fun tailFor(song: Song, base: Double = DEFAULT_TAIL_SECONDS): Double =
        if (song.reverb > 0f) maxOf(base, song.roomSize.tailSeconds) else base

    /** [plan] を鳴らし切るのに必要なフレーム数（余韻ぶんを含む）。 */
    fun frameCount(
        plan: PlaybackPlan,
        bpm: Int,
        sampleRate: Int,
        tailSeconds: Double = DEFAULT_TAIL_SECONDS,
    ): Int {
        val steps = plan.barCount * STEPS_PER_BAR
        val body = steps * secondsPerStep(bpm) * sampleRate
        return (body + tailSeconds * sampleRate).roundToInt()
    }

    /**
     * [plan] を頭から終わりまで描いて PCM（-1.0..1.0）を返す。
     * 左右が交互に並ぶので、長さはフレーム数の [CHANNELS] 倍になる。
     * [onProgress] には 0.0〜1.0 が渡る。
     */
    fun render(
        song: Song,
        plan: PlaybackPlan,
        voiceSamples: List<FloatArray>,
        sampleRate: Int = PlaybackEngine.DEFAULT_SAMPLE_RATE,
        tailSeconds: Double = DEFAULT_TAIL_SECONDS,
        /** チップ音源のドラム。渡さなければ標準のものを使い回す。 */
        chipVoiceSamples: List<FloatArray> = voiceSamples,
        onProgress: ((Float) -> Unit)? = null,
    ): FloatArray {
        if (plan.isEmpty) return FloatArray(0)

        val steps = Steps(song, plan, voiceSamples, sampleRate, tailSeconds, chipVoiceSamples)
        val output = FloatArray(steps.total * CHANNELS)
        while (true) {
            val at = steps.written
            val block = steps.next() ?: break
            block.copyInto(output, at * CHANNELS)
            onProgress?.invoke(steps.progress)
        }
        return output
    }

    /**
     * 少しずつ描いていくレンダリング。長い曲でも全体を一度に持たずに済み、
     * 1 本しかスレッドが無い所（ブラウザ）でも合間に画面を動かせる。
     */
    class Steps(
        song: Song,
        plan: PlaybackPlan,
        voiceSamples: List<FloatArray>,
        sampleRate: Int = PlaybackEngine.DEFAULT_SAMPLE_RATE,
        tailSeconds: Double = DEFAULT_TAIL_SECONDS,
        chipVoiceSamples: List<FloatArray> = voiceSamples,
    ) {
        /** 全部で何フレームになるか。 */
        val total: Int =
            if (plan.isEmpty) 0 else frameCount(plan, song.bpm, sampleRate, tailFor(song, tailSeconds))

        /** 描き終えたフレーム数。 */
        var written = 0
            private set

        val progress: Float get() = if (total == 0) 1f else written.toFloat() / total

        private val block = FloatArray(BLOCK * CHANNELS)
        private val engine = PlaybackEngine(sampleRate, voiceSamples, chipVoiceSamples).also {
            it.config = EngineConfig(
                plan = plan,
                bpm = song.bpm,
                masterVolume = song.masterVolume,
                trackVolumes = song.tracks.map { track -> track.volume },
                mutes = song.tracks.map { track -> track.muted },
                trackPans = song.tracks.map { track -> track.pan },
                holds = song.tracks.map { track -> track.hold },
                swing = song.swing,
                chordStyle = song.chordStyle,
                leadVoice = song.leadVoice,
                leadVibrato = song.leadVibrato,
                drumKit = song.drumKit,
                soundSet = song.soundSet,
                fm = song.fm,
                strings = song.strings,
                guitars = song.guitars,
                edm = song.edm,
                arpeggioSpeed = song.arpeggioSpeed,
                reverb = song.reverb,
                polish = song.soundSet.polished,
                roomSize = song.roomSize,
                chordVoicing = song.chordVoicing,
                bassStyle = song.bassStyle,
                loop = false, // 書き出しは 1 回ぶんだけ
            )
            it.start()
        }

        /**
         * 続きを描いて返す（左右が交互）。描き終えていれば null。
         * 返した配列は次の呼び出しで上書きされる。
         */
        fun next(): FloatArray? {
            val count = minOf(BLOCK, total - written)
            if (count <= 0) return null
            engine.render(block)
            written += count
            return if (count == BLOCK) block else block.copyOf(count * CHANNELS)
        }
    }

    /** PCM を 16bit 整数に変換する（エンコーダに渡す形）。 */
    fun toPcm16(samples: FloatArray): ShortArray = ShortArray(samples.size) { index ->
        (samples[index].coerceIn(-1f, 1f) * 32767f).roundToInt().toShort()
    }
}
