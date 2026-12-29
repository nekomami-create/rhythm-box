package com.example.rhythmbox.web

import com.example.rhythmbox.core.Appreciation
import com.example.rhythmbox.core.BassStyle
import com.example.rhythmbox.core.Bassline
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
import kotlin.math.roundToInt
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

/**
 * 打ち込み（[PlaybackPlan]）の 1 ブロックぶんを、個別の音のバッファに変換する。
 *
 * [PlaybackEngine.fireStep]（本体の一括ミックス）と同じ「次の打点までの
 * ステップ数で鍵の長さを決める」考え方を、鑑賞モード限定
 * （[com.example.rhythmbox.core.ChordStyle.BLOCK] 固定・スイング無し・
 * メトロノーム無し）の分だけ写したもの。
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
        drumSamples: List<FloatArray>,
        chipDrumSamples: List<FloatArray>,
        sampleRate: Int,
    ): List<Event> {
        val events = mutableListOf<Event>()
        val samples = if (chip) chipDrumSamples else drumSamples
        val soundSet = if (chip) SoundSet.CHIP else SoundSet.NORMAL
        val chordTimbre = ToneSynth.timbre(Instrument.CHORD, leadVoice, soundSet)
        val bassTimbre = ToneSynth.timbre(Instrument.BASS, leadVoice, soundSet)
        val leadTimbre = ToneSynth.timbre(Instrument.LEAD, if (chip) leadVoice else ToneSynth.LeadVoice.SQUARE)

        fun tailFrames(releaseSeconds: Double): Int = (releaseSeconds * sampleRate * 8).roundToInt() + 1

        for (localBar in 0 until Appreciation.BLOCK) {
            val bar = blockStartBar + localBar
            val pattern = plan.patternAt(bar)
            val patternBar = plan.patternBarAt(bar)

            for (step in 0 until STEPS_PER_BAR) {
                val absoluteStep = bar * STEPS_PER_BAR + step

                for (voice in samples.indices) {
                    if (pattern.isOn(voice, step)) {
                        events += Event(absoluteStep, samples[voice])
                    }
                }

                if (pattern.isOn(ROW_CHORD, step)) {
                    val chord = plan.chordAt(bar, step)
                    val nextHit = pattern.nextHit(ROW_CHORD, step)
                    val gate = PlaybackEngine.holdFrames(nextHit - step, chordTimbre.maxGateSteps, bpm, sampleRate)
                    val tail = tailFrames(chordTimbre.release)
                    for (midi in chord.voicing()) {
                        events += Event(
                            absoluteStep,
                            PlaybackEngine.renderSingleTone(Instrument.CHORD, midi, gate, tail, sampleRate, chordTimbre),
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
                    val tail = tailFrames(bassTimbre.release)
                    events += Event(
                        absoluteStep,
                        PlaybackEngine.renderSingleTone(Instrument.BASS, midi, gate, tail, sampleRate, bassTimbre),
                    )
                }

                val leadMidi = pattern.leadAt(patternBar, step)
                if (Pattern.isNote(leadMidi)) {
                    val gate = leadHoldFrames(plan, bar, step, leadTimbre, bpm, sampleRate)
                    val tail = tailFrames(leadTimbre.release)
                    events += Event(
                        absoluteStep,
                        PlaybackEngine.renderSingleTone(Instrument.LEAD, leadMidi, gate, tail, sampleRate, leadTimbre),
                    )
                }
            }
        }
        return events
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

    private fun prepareBlock(blockIndex: Int) {
        if (blockIndex > 0) stream.grow() // ブロック 0 は Stream の init { grow() } で既にできている
        val status = stream.status
        blockBpm += status.bpm
        blockSection += status.section
        val events = RealtimeNotes.extractBlock(
            stream.plan(),
            blockIndex * Appreciation.BLOCK,
            status.bpm,
            status.recipe.chip,
            status.recipe.leadVoice,
            status.recipe.bassStyle,
            drumSamples,
            chipDrumSamples,
            sampleRate,
        )
        // この時点で ctx は必ず用意済み（prepareBlock は start() の中、
        // AudioContext ができたあとにしか呼ばれない）。
        val localCtx = ctx
        for (ev in events) {
            val native = toAudioBuffer(localCtx, ev.buffer, sampleRate)
            scheduledByStep.getOrPut(ev.absoluteStep) { mutableListOf() }.add(native)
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
                    val source = ctx.createBufferSource()
                    source.buffer = buffer
                    source.connect(ctx.destination)
                    source.start(time)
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
