package com.example.rhythmbox.web

import com.example.rhythmbox.core.Appreciation
import com.example.rhythmbox.core.BassStyle
import com.example.rhythmbox.core.Bassline
import com.example.rhythmbox.core.DRUM_COUNT
import com.example.rhythmbox.core.DrumSynth
import com.example.rhythmbox.core.Instrument
import com.example.rhythmbox.core.MusicKey
import com.example.rhythmbox.core.Genre
import com.example.rhythmbox.core.Pattern
import com.example.rhythmbox.core.PlaybackEngine
import com.example.rhythmbox.core.PlaybackPlan
import com.example.rhythmbox.core.ROW_BASS
import com.example.rhythmbox.core.ROW_CHORD
import com.example.rhythmbox.core.STEPS_PER_BAR
import com.example.rhythmbox.core.SongBuilder
import com.example.rhythmbox.core.SoundSet
import com.example.rhythmbox.core.ToneSynth
import org.khronos.webgl.Float32Array
import org.khronos.webgl.set
import kotlin.random.Random

/**
 * tone（npm）は webpack にバンドルされるので、グローバル変数ではなく
 * モジュールとして import する。中身は実行時に触るだけで型を作り込む
 * 必要が薄いので dynamic で済ませてある。
 */
@JsModule("tone")
@JsNonModule
external object Tone {
    fun start(): dynamic
    fun getTransport(): dynamic
    fun getContext(): dynamic
    fun now(): Double
}

/** 鳴らし終わりにぶつ切りの音割れが乗らないよう、最後にかける短いフェード。 */
private const val FADE_SECONDS = 0.03

/** Kotlin で計算した FloatArray（L/R 交互）を、ネイティブの AudioBuffer に詰める。 */
private fun toAudioBuffer(ctx: dynamic, samples: FloatArray, sampleRate: Int): dynamic {
    val frames = samples.size / 2
    val buffer = ctx.createBuffer(2, frames, sampleRate)
    val left = Float32Array(frames)
    val right = Float32Array(frames)
    for (i in 0 until frames) {
        left[i] = samples[i * 2]
        right[i] = samples[i * 2 + 1]
    }
    buffer.copyToChannel(left, 0)
    buffer.copyToChannel(right, 1)
    return buffer
}

/** [buffer] を [time] から鳴らす。終わり際に [FADE_SECONDS] のフェードをかけて、ぶつ切りを防ぐ。 */
private fun playBuffer(ctx: dynamic, buffer: dynamic, time: Double, sampleRate: Int) {
    val source = ctx.createBufferSource()
    source.buffer = buffer
    val gain = ctx.createGain()
    val duration = (buffer.length as Int).toDouble() / sampleRate
    val fadeStart = time + (duration - FADE_SECONDS).coerceAtLeast(0.0)
    gain.gain.setValueAtTime(1.0, time)
    gain.gain.setValueAtTime(1.0, fadeStart)
    gain.gain.linearRampToValueAtTime(0.0, time + duration)
    source.connect(gain)
    gain.connect(ctx.destination)
    source.start(time)
}

/**
 * 打ち込み（[PlaybackPlan]）の 1 ブロックぶんを、個別の和音・ベース・リードの
 * バッファに変換する（ドラムは [LiveAppreciation] 側で別に扱う。音源が
 * 数種類しか無く、鳴らすたびに変換し直す意味が無いため）。
 *
 * [PlaybackEngine.fireStep]（本体の一括ミックス）と同じ「次の打点までの
 * ステップ数で鍵の長さを決める」考え方を、鑑賞モード限定
 * （[com.example.rhythmbox.core.ChordStyle.BLOCK] 固定・スイング無し・
 * メトロノーム無し）の分だけ写したもの。
 *
 * 鍵を押している長さ（[PlaybackEngine.holdFrames]）ぶんだけを計算し、
 * 減衰の尾（tailFrames）は計算しない。元の [PlaybackEngine.renderSingleTone]
 * どおりに ADSR の減衰がほぼ無音になるまで（リリース時間の 8 倍ぶん）
 * 計算すると、和音 1 音で数十万サンプルぶんの計算・コピーが発生し、
 * ブロックの境目でメインスレッドが 1 秒近く詰まって音が遅れる不具合に
 * なっていた（実機ブラウザで実測して確認済み）。鍵を離したあとの滑らかな
 * 終わりは、ネイティブの GainNode による短いフェード（[playBuffer] 参照）に
 * 任せることで、計算量を鍵の長さだけに抑えている。
 */
private object RealtimeNotes {
    data class Event(val absoluteStep: Int, val buffer: FloatArray)

    fun extractBlock(
        plan: PlaybackPlan,
        blockStartBar: Int,
        bpm: Int,
        chip: Boolean,
        leadVoice: ToneSynth.LeadVoice,
        bassStyle: BassStyle,
        sampleRate: Int,
    ): List<Event> {
        val events = mutableListOf<Event>()
        val soundSet = if (chip) SoundSet.CHIP else SoundSet.NORMAL
        val chordTimbre = ToneSynth.timbre(Instrument.CHORD, leadVoice, soundSet)
        val bassTimbre = ToneSynth.timbre(Instrument.BASS, leadVoice, soundSet)
        val leadTimbre = ToneSynth.timbre(Instrument.LEAD, if (chip) leadVoice else ToneSynth.LeadVoice.SQUARE)

        for (localBar in 0 until Appreciation.BLOCK) {
            val bar = blockStartBar + localBar
            val pattern = plan.patternAt(bar)
            val patternBar = plan.patternBarAt(bar)

            for (step in 0 until STEPS_PER_BAR) {
                val absoluteStep = bar * STEPS_PER_BAR + step

                if (pattern.isOn(ROW_CHORD, step)) {
                    val chord = plan.chordAt(bar, step)
                    val nextHit = pattern.nextHit(ROW_CHORD, step)
                    val gate = PlaybackEngine.holdFrames(nextHit - step, chordTimbre.maxGateSteps, bpm, sampleRate)
                    for (midi in chord.voicing()) {
                        events += Event(
                            absoluteStep,
                            PlaybackEngine.renderSingleTone(Instrument.CHORD, midi, gate, 0, sampleRate, chordTimbre),
                        )
                    }
                }

                if (pattern.isOn(ROW_BASS, step)) {
                    val chord = plan.chordAt(bar, step)
                    val nextHit = pattern.nextHit(ROW_BASS, step)
                    val midi = Bassline.noteAt(
                        chord = chord,
                        next = plan.nextChordAt(bar, step),
                        hitIndex = pattern.hitIndex(ROW_BASS, step),
                        last = nextHit >= plan.nextChangeStepAt(bar, step),
                        style = bassStyle,
                    )
                    val gate = PlaybackEngine.holdFrames(nextHit - step, bassTimbre.maxGateSteps, bpm, sampleRate)
                    events += Event(
                        absoluteStep,
                        PlaybackEngine.renderSingleTone(Instrument.BASS, midi, gate, 0, sampleRate, bassTimbre),
                    )
                }

                val leadMidi = pattern.leadAt(patternBar, step)
                if (Pattern.isNote(leadMidi)) {
                    val gate = leadHoldFrames(plan, bar, step, leadTimbre, bpm, sampleRate)
                    events += Event(
                        absoluteStep,
                        PlaybackEngine.renderSingleTone(Instrument.LEAD, leadMidi, gate, 0, sampleRate, leadTimbre),
                    )
                }
            }
        }
        return events
    }

    /** [bar] から [Appreciation.BLOCK] 小節ぶんの、ドラムの打点だけを拾う。 */
    fun extractDrumHits(plan: PlaybackPlan, blockStartBar: Int): List<Pair<Int, Int>> {
        val hits = mutableListOf<Pair<Int, Int>>() // absoluteStep to voice
        for (localBar in 0 until Appreciation.BLOCK) {
            val bar = blockStartBar + localBar
            val pattern = plan.patternAt(bar)
            for (step in 0 until STEPS_PER_BAR) {
                val absoluteStep = bar * STEPS_PER_BAR + step
                for (voice in 0 until DRUM_COUNT) {
                    if (pattern.isOn(voice, step)) hits += absoluteStep to voice
                }
            }
        }
        return hits
    }

    /**
     * [PlaybackEngine] 内部の leadGate と同じ考え方。タイが続くあいだは
     * 小節をまたいでも伸ばし続け（[MAX_HOLD_STEPS] を上限に）、タイが無い
     * 音は「次の音まで（音色ごとの上限つき）」で切る。
     */
    private const val MAX_HOLD_STEPS = STEPS_PER_BAR * 4

    private fun leadHoldFrames(
        plan: PlaybackPlan,
        bar: Int,
        step: Int,
        timbre: ToneSynth.Timbre,
        bpm: Int,
        sampleRate: Int,
    ): Long {
        var held = 1
        var cursorBar = bar
        var cursorStep = step
        while (held < MAX_HOLD_STEPS) {
            cursorStep++
            if (cursorStep >= STEPS_PER_BAR) {
                cursorStep = 0
                cursorBar++
                if (cursorBar >= plan.barCount) break
            }
            val pattern = plan.patternAt(cursorBar)
            if (pattern.leadAt(plan.patternBarAt(cursorBar), cursorStep) != Pattern.TIE) break
            held++
        }
        return if (held > 1) {
            PlaybackEngine.holdFrames(held, Int.MAX_VALUE, bpm, sampleRate)
        } else {
            val pattern = plan.patternAt(bar)
            val next = pattern.nextLead(plan.patternBarAt(bar), step)
            PlaybackEngine.holdFrames(next - step, timbre.maxGateSteps, bpm, sampleRate)
        }
    }
}

/**
 * 鑑賞モードのライブ再生。[Appreciation.Stream] を伸ばし続けながら、
 * Tone.js の Transport で正確なタイミングで鳴らす。
 *
 * 音の計算は core（[DrumSynth]・[PlaybackEngine.renderSingleTone]）がそのまま
 * やる。Tone.js に任せるのは「いつ鳴らすか」だけ（web/README.md 参照）。
 */
class LiveAppreciation(
    genre: Genre?,
    key: MusicKey?,
    private val drumSamples: List<FloatArray>,
    private val chipDrumSamples: List<FloatArray>,
    private val sampleRate: Int = PlaybackEngine.DEFAULT_SAMPLE_RATE,
) {
    private val stream = Appreciation.Stream(genre, key, random = Random(Random.Default.nextInt()))

    private val blockBpm = mutableListOf<Int>()
    private val blockSection = mutableListOf<SongBuilder.Section>()
    private var preparedBlocks = 0

    // ドラムは音源そのものは声部ごとに固定（キック・スネア…）なので、
    // ネイティブ AudioBuffer への変換は声部ごとに 1 回だけ行い、使い回す
    // （打点のたびに毎回変換し直すと、ブロックの境目で無駄な計算が
    // 積み重なってメインスレッドが詰まる。実機で実測して確認済み）。
    private var normalDrumBuffers: List<dynamic>? = null
    private var chipDrumBuffers: List<dynamic>? = null

    // ネイティブの AudioBuffer に変換済みのイベント。鳴らし終えたステップは
    // 即座に捨てる（鑑賞モードは終わりが無いので、貯め続けると際限なく増える）。
    private val scheduledByStep = HashMap<Int, MutableList<dynamic>>()

    private var ctx: dynamic = null
    private var transport: dynamic = null
    private var scheduleId: dynamic = null
    private var absoluteStep = 0

    var currentBar = 0
        private set
    var currentStep = 0
        private set

    fun plan(): PlaybackPlan = stream.plan()
    fun sectionAt(bar: Int): SongBuilder.Section? = blockSection.getOrNull(bar / Appreciation.BLOCK)

    private fun drumBuffersFor(chip: Boolean): List<dynamic> {
        if (chip) {
            val cached = chipDrumBuffers
            if (cached != null) return cached
            val converted = chipDrumSamples.map { toAudioBuffer(ctx, it, sampleRate) }
            chipDrumBuffers = converted
            return converted
        }
        val cached = normalDrumBuffers
        if (cached != null) return cached
        val converted = drumSamples.map { toAudioBuffer(ctx, it, sampleRate) }
        normalDrumBuffers = converted
        return converted
    }

    private fun prepareBlock(blockIndex: Int) {
        if (blockIndex > 0) stream.grow() // ブロック 0 は Stream の init { grow() } で既にできている
        val status = stream.status
        blockBpm += status.bpm
        blockSection += status.section
        val plan = stream.plan()
        val blockStartBar = blockIndex * Appreciation.BLOCK

        val events = RealtimeNotes.extractBlock(
            plan,
            blockStartBar,
            status.bpm,
            status.recipe.chip,
            status.recipe.leadVoice,
            status.recipe.bassStyle,
            sampleRate,
        )
        val localCtx = ctx
        for (ev in events) {
            val native = toAudioBuffer(localCtx, ev.buffer, sampleRate)
            scheduledByStep.getOrPut(ev.absoluteStep) { mutableListOf() }.add(native)
        }

        val drumBuffers = drumBuffersFor(status.recipe.chip)
        for ((absoluteStep, voice) in RealtimeNotes.extractDrumHits(plan, blockStartBar)) {
            scheduledByStep.getOrPut(absoluteStep) { mutableListOf() }.add(drumBuffers[voice])
        }

        preparedBlocks = blockIndex + 1
    }

    private fun ensurePrepared(uptoBlockInclusive: Int) {
        while (preparedBlocks <= uptoBlockInclusive) prepareBlock(preparedBlocks)
    }

    /**
     * ユーザー操作（クリック）から呼ぶ。AudioContext はユーザー操作無しでは
     * 開始できないので、ブロックの用意（[prepareBlock]）も ctx ができてから。
     */
    fun start(onReady: () -> Unit) {
        Tone.start().then({
            val t = Tone.getTransport()
            transport = t
            ctx = Tone.getContext().rawContext
            ensurePrepared(1) // 1 ブロック先まで用意しておく
            t.bpm.value = blockBpm[0]
            absoluteStep = 0

            scheduleId = t.scheduleRepeat({ time: Double ->
                val block = absoluteStep / (Appreciation.BLOCK * STEPS_PER_BAR)
                val stepInBlock = absoluteStep % STEPS_PER_BAR
                if (absoluteStep % (Appreciation.BLOCK * STEPS_PER_BAR) == 0) {
                    t.bpm.value = blockBpm[block]
                }
                // 再生中のブロックの 1 つ先までは常に用意しておく（生成が追いつかずに
                // 音が途切れないように）。
                ensurePrepared(block + 1)

                scheduledByStep.remove(absoluteStep)?.forEach { buffer ->
                    playBuffer(ctx, buffer, time, sampleRate)
                }

                currentBar = absoluteStep / STEPS_PER_BAR
                currentStep = stepInBlock
                absoluteStep++
                Unit
            }, "16n")

            t.start()
            onReady()
            Unit
        })
    }

    fun stop() {
        // dynamic には Kotlin の let/also 等の拡張関数は使えない（.let と書くと
        // そのままプロパティ名として JS 側に渡り、無ければ落ちる）。素の null
        // チェックで済ませる。
        val t = transport
        if (t != null) {
            val id = scheduleId
            if (id != null) t.clear(id)
            t.stop()
        }
        scheduledByStep.clear()
    }
}
