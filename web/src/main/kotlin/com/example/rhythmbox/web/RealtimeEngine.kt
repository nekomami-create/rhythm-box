package com.example.rhythmbox.web

import com.example.rhythmbox.core.Appreciation
import com.example.rhythmbox.core.BassStyle
import com.example.rhythmbox.core.Bassline
import com.example.rhythmbox.core.Chord
import com.example.rhythmbox.core.DRUM_COUNT
import com.example.rhythmbox.core.DrumSynth
import com.example.rhythmbox.core.Genre
import com.example.rhythmbox.core.Instrument
import com.example.rhythmbox.core.MusicKey
import com.example.rhythmbox.core.NoteRole
import com.example.rhythmbox.core.Pattern
import com.example.rhythmbox.core.PlaybackEngine
import com.example.rhythmbox.core.PlaybackPlan
import com.example.rhythmbox.core.ROW_BASS
import com.example.rhythmbox.core.ROW_CHORD
import com.example.rhythmbox.core.STEPS_PER_BAR
import com.example.rhythmbox.core.SoundSet
import com.example.rhythmbox.core.ToneSynth
import com.example.rhythmbox.core.Voice
import com.example.rhythmbox.core.noteRole
import com.example.rhythmbox.core.secondsPerStep
import kotlinx.browser.window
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

/** 次に鳴らす音が無いかを見に行く間隔（秒）。 */
private const val BEAT_CHECK_SECONDS = 0.015

/**
 * 先に予約しておく長さ（0.1 秒）はそのままで、予約しに行く回数を増やす。
 *
 * 既定の 0.05 秒ごとだと、予約が鳴る直前まで遅れることがあり、画面の処理が
 * 少し長引いただけで音が遅れる。細かく見に行けば、その余裕が増える。
 * 先に予約する長さのほうを延ばすと、操作が音に出るまでが遅くなる。
 */
fun checkBeatsOften() {
    Tone.getContext().updateInterval = BEAT_CHECK_SECONDS
}

/** 鳴らし終わりにぶつ切りの音割れが乗らないよう、最後にかける短いフェード。 */
private const val FADE_SECONDS = 0.03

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
 * 打ち込み（[PlaybackPlan]）から、和音・ベース・リードの「何を・いつ・どれだけ
 * 鍵を押すか」だけを拾う（まだ音は計算しない。音の計算＝[PlaybackEngine.renderSingleTone]
 * は重いので、[LiveAppreciation] 側でバックグラウンドに分割して呼ぶ）。
 *
 * [PlaybackEngine.fireStep]（本体の一括ミックス）と同じ「次の打点までの
 * ステップ数で鍵の長さを決める」考え方を、鑑賞モード限定
 * （[com.example.rhythmbox.core.ChordStyle.BLOCK] 固定・スイング無し・
 * メトロノーム無し）の分だけ写したもの。
 */
internal object RealtimeNotes {
    data class NoteSpec(
        val absoluteStep: Int,
        val instrument: Instrument,
        val midi: Int,
        val gateFrames: Long,
        val timbre: ToneSynth.Timbre,
    )

    fun extractBlock(
        plan: PlaybackPlan,
        blockStartBar: Int,
        bpm: Int,
        chip: Boolean,
        leadVoice: ToneSynth.LeadVoice,
        bassStyle: BassStyle,
        sampleRate: Int,
    ): List<NoteSpec> {
        val specs = mutableListOf<NoteSpec>()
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
                        specs += NoteSpec(absoluteStep, Instrument.CHORD, midi, gate, chordTimbre)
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
                    specs += NoteSpec(absoluteStep, Instrument.BASS, midi, gate, bassTimbre)
                }

                val leadMidi = pattern.leadAt(patternBar, step)
                if (Pattern.isNote(leadMidi)) {
                    val gate = leadHoldFrames(plan, bar, step, leadTimbre, bpm, sampleRate)
                    specs += NoteSpec(absoluteStep, Instrument.LEAD, leadMidi, gate, leadTimbre)
                }
            }
        }
        return specs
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

    fun leadHoldFrames(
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

/** 絵に描く 1 音。長さは聞こえているあいだ（鍵を押している長さ）。 */
class SeenNote(val step: Int, val length: Double, val midi: Int, val role: NoteRole)

/**
 * 1 ブロックぶんの「何がいつ鳴るか」。絵を描くのに使う。
 *
 * 1 コマごとに曲全体の並び（[Appreciation.Stream.plan]）を作り直すと、流すほど
 * 重くなる。ブロックを用意するときに一度だけ拾い、過ぎたものは捨てる。
 */
class SeenBlock(
    val startStep: Int,
    val status: Appreciation.Status,
    /** ステップごとの和音。 */
    val chords: List<Chord>,
    /** 和音を弾き直すステップ。 */
    val chordHits: Set<Int>,
    val lead: List<SeenNote>,
    val bass: List<SeenNote>,
    /** ステップごとの、鳴る太鼓（[Voice] の番号のビット）。 */
    val drums: IntArray,
)

/**
 * 鑑賞モードのライブ再生。[Appreciation.Stream] を伸ばし続けながら、
 * Tone.js の Transport で正確なタイミングで鳴らす。
 *
 * 音の計算は core（[DrumSynth]・[PlaybackEngine.renderSingleTone]）がそのまま
 * やる。Tone.js に任せるのは「いつ鳴らすか」だけ（web/README.md 参照）。
 *
 * ブロック（[Appreciation.BLOCK] 小節）ぶんの音を用意する処理は重いので
 * （和音・ベース・リードの各ノートの音を実際に計算する必要がある）、
 * Tone.Transport のステップごとのコールバック（音を正確なタイミングで
 * 鳴らすための、詰まらせてはいけない処理）の中で同期的にやると、メイン
 * スレッドが詰まって音が遅れる・飛ぶ不具合になる（実機ブラウザで実測して
 * 確認済み）。そこで、用意そのものは [window.setTimeout] による
 * バックグラウンドのポンプ（[pump]）に小分け（[CHUNK_SIZE] 音ずつ）にして
 * 任せ、常に再生中のブロックより [LOOKAHEAD_BLOCKS] 個分先まで用意できて
 * いる状態を保つ。ステップごとのコールバックは「もう用意できているものを
 * 鳴らす」だけの軽い処理に専念させる。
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

    /** 最近作った音。古いものから捨てる。 */
    private val recentSounds = LinkedHashMap<RealtimeNotes.NoteSpec, dynamic>()

    /** 絵に描くための、鳴っているブロックの前後。 */
    private val seen = HashMap<Int, SeenBlock>()

    /** 予約した直近のステップ（鳴る時刻, 番号, 1 ステップの秒数）。 */
    private val onsets = ArrayDeque<Triple<Double, Int, Double>>()

    // 音の計算まで完全に終わって scheduledByStep に積み終わったブロック数。
    private var preparedBlocks = 0

    // 用意ジョブを積み終わった（＝まだ終わっていなくても着手済みの）ブロック数。
    private var queuedBlocks = 0

    // 再生位置より何ブロック先まで用意しておきたいか（Transport のコールバックが
    // 再生が進むにつれて伸ばしていく）。
    private var targetPreparedBlocks = 0

    // バックグラウンドで少しずつ進める用意ジョブのキュー。1 つのジョブが
    // 長くなりすぎないよう、音 1 つぶんの計算ではなく [CHUNK_SIZE] 音ぶんを
    // 1 ジョブにまとめてある（細かすぎるとタイマーの間隔がボトルネックになる）。
    private val workQueue = ArrayDeque<() -> Unit>()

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
    private var pumpTimerActive = false

    fun seenAt(step: Int): SeenBlock? = seen[step.floorDiv(BLOCK_STEPS)]

    /**
     * いま聞こえているのは何ステップ目か（端数つき）。まだ何も聞こえていなければ null。
     * 音は少し先の時刻で予約するので、予約した番号ではなく、鳴る時刻から求める。
     */
    fun heardStep(): Double? {
        if (ctx == null) return null
        val latency = (ctx.outputLatency as? Double) ?: 0.0
        val now = (ctx.currentTime as Double) - latency
        val (time, step, seconds) = onsets.lastOrNull { it.first <= now } ?: return null
        return step + ((now - time) / seconds).coerceIn(0.0, 1.0)
    }

    private fun drumBuffersFor(chip: Boolean): List<dynamic> {
        if (chip) {
            val cached = chipDrumBuffers
            if (cached != null) return cached
            val converted = chipDrumSamples.map { toAudioBuffer(ctx, it, sampleRate, channels = 1) }
            chipDrumBuffers = converted
            return converted
        }
        val cached = normalDrumBuffers
        if (cached != null) return cached
        val converted = drumSamples.map { toAudioBuffer(ctx, it, sampleRate, channels = 1) }
        normalDrumBuffers = converted
        return converted
    }

    /**
     * [blockIndex] の用意ジョブをキューに積む（まだ実行はしない）。
     * 「何を鳴らすか」を拾う部分（[RealtimeNotes.extractBlock]）は軽いので
     * 1 ジョブにまとめ、実際に音を計算する重い部分だけ [CHUNK_SIZE] 音ずつの
     * 小さいジョブに分けてある。
     */
    private fun enqueueBlock(blockIndex: Int) {
        workQueue.addLast {
            if (blockIndex > 0) stream.grow() // ブロック 0 は Stream の init { grow() } で既にできている
            val status = stream.status
            blockBpm += status.bpm
            val plan = stream.plan()
            val blockStartBar = blockIndex * Appreciation.BLOCK

            val specs = RealtimeNotes.extractBlock(
                plan,
                blockStartBar,
                status.bpm,
                status.recipe.chip,
                status.recipe.leadVoice,
                status.recipe.bassStyle,
                sampleRate,
            )
            val drumHits = RealtimeNotes.extractDrumHits(plan, blockStartBar)
            val drumBuffers = drumBuffersFor(status.recipe.chip)
            seen.remove(blockIndex - KEPT_BLOCKS)
            seen[blockIndex] = seenBlock(plan, blockIndex, status, specs, drumHits)

            workQueue.addLast {
                for ((step, voice) in drumHits) {
                    scheduledByStep.getOrPut(step) { mutableListOf() }.add(drumBuffers[voice])
                }
            }

            var i = 0
            while (i < specs.size) {
                val chunk = specs.subList(i, minOf(i + CHUNK_SIZE, specs.size))
                workQueue.addLast {
                    for (spec in chunk) {
                        scheduledByStep.getOrPut(spec.absoluteStep) { mutableListOf() }.add(bufferOf(spec))
                    }
                }
                i += CHUNK_SIZE
            }

            workQueue.addLast { preparedBlocks = blockIndex + 1 }
        }
        queuedBlocks = blockIndex + 1
    }

    private fun seenBlock(
        plan: PlaybackPlan,
        blockIndex: Int,
        status: Appreciation.Status,
        specs: List<RealtimeNotes.NoteSpec>,
        drumHits: List<Pair<Int, Int>>,
    ): SeenBlock {
        val start = blockIndex * BLOCK_STEPS
        val chords = List(BLOCK_STEPS) { plan.chordAt((start + it) / STEPS_PER_BAR, it % STEPS_PER_BAR) }
        fun notes(instrument: Instrument) = specs.filter { it.instrument == instrument }.map {
            val length = it.gateFrames / (secondsPerStep(status.bpm) * sampleRate)
            SeenNote(it.absoluteStep, length, it.midi, noteRole(it.midi, chords[it.absoluteStep - start], status.key))
        }
        val drums = IntArray(BLOCK_STEPS)
        for ((step, voice) in drumHits) drums[step - start] = drums[step - start] or (1 shl voice)
        return SeenBlock(
            startStep = start,
            status = status,
            chords = chords,
            chordHits = specs.filter { it.instrument == Instrument.CHORD }.map { it.absoluteStep }.toSet(),
            lead = notes(Instrument.LEAD),
            bass = notes(Instrument.BASS),
            drums = drums,
        )
    }

    /** 同じ音は繰り返し出てくるので、最近作ったものは使い回す。 */
    private fun bufferOf(spec: RealtimeNotes.NoteSpec): dynamic {
        val sound = spec.copy(absoluteStep = 0)
        val known = recentSounds.remove(sound)
        val buffer: dynamic = known ?: toAudioBuffer(
            ctx,
            PlaybackEngine.renderSingleTone(spec.instrument, spec.midi, spec.gateFrames, 0, sampleRate, spec.timbre),
            sampleRate,
            channels = 2,
        )
        recentSounds[sound] = buffer // 使ったものを後ろへ
        if (recentSounds.size > KEPT_SOUNDS) recentSounds.remove(recentSounds.keys.first())
        return buffer
    }

    /** キューに積まれたジョブを 1 つ実行する（無ければ次のブロックぶんを積む）。 */
    private fun pumpOnce() {
        if (workQueue.isEmpty() && queuedBlocks <= targetPreparedBlocks) {
            enqueueBlock(queuedBlocks)
        }
        if (workQueue.isNotEmpty()) {
            workQueue.removeFirst().invoke()
        }
    }

    private fun startPumpLoop() {
        if (pumpTimerActive) return
        pumpTimerActive = true
        fun tick() {
            if (!pumpTimerActive) return
            pumpOnce()
            window.setTimeout(::tick, PUMP_INTERVAL_MS)
        }
        tick()
    }

    private fun stopPumpLoop() {
        pumpTimerActive = false
    }

    /**
     * [uptoBlockInclusive] まで同期的に（待たずに）用意し終える。バックグラウンド
     * の [pumpOnce] が再生に追いつけなかった場合の安全弁。普段はここに来ない
     * （[LOOKAHEAD_BLOCKS] ぶんの余裕があるため）。
     */
    private fun forcePrepared(uptoBlockInclusive: Int) {
        if (uptoBlockInclusive + 1 > targetPreparedBlocks) targetPreparedBlocks = uptoBlockInclusive + 1
        while (preparedBlocks <= uptoBlockInclusive) {
            if (workQueue.isEmpty()) {
                if (queuedBlocks > uptoBlockInclusive) break
                enqueueBlock(queuedBlocks)
            }
            workQueue.removeFirst().invoke()
        }
    }

    /**
     * ユーザー操作（クリック）から呼ぶ。AudioContext はユーザー操作無しでは
     * 開始できないので、ブロックの用意も ctx ができてから。
     */
    fun start(onReady: () -> Unit) {
        Tone.start().then({
            val t = Tone.getTransport()
            transport = t
            checkBeatsOften()
            ctx = Tone.getContext().rawContext
            forcePrepared(1) // 最初の再生に間に合うよう、1 ブロック先までは待って用意する
            t.bpm.value = blockBpm[0]
            absoluteStep = 0
            startPumpLoop()

            scheduleId = t.scheduleRepeat({ time: Double ->
                val block = absoluteStep / (Appreciation.BLOCK * STEPS_PER_BAR)
                if (absoluteStep % (Appreciation.BLOCK * STEPS_PER_BAR) == 0) {
                    t.bpm.value = blockBpm[block]
                }
                // 常に再生中のブロックより LOOKAHEAD_BLOCKS 個先まで用意したい、と
                // バックグラウンドのポンプに伝える（実際の重い計算はここではやらない）。
                if (block + LOOKAHEAD_BLOCKS > targetPreparedBlocks) {
                    targetPreparedBlocks = block + LOOKAHEAD_BLOCKS
                }
                // 万一バックグラウンドの用意が追いつけていなければ、ここで強制的に
                // 済ませる（音が飛ぶよりはまし。普段は発動しない安全弁）。
                if (preparedBlocks <= block) forcePrepared(block)

                scheduledByStep.remove(absoluteStep)?.forEach { buffer ->
                    playBuffer(ctx, buffer, time, sampleRate)
                }

                if (onsets.size >= KEPT_ONSETS) onsets.removeFirst()
                onsets.addLast(Triple(time, absoluteStep, secondsPerStep(blockBpm[block])))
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
        stopPumpLoop()
        workQueue.clear()
        scheduledByStep.clear()
    }

    private companion object {
        /** 再生中のブロックより、常にこの個数ぶん先まで用意しておく。 */
        const val LOOKAHEAD_BLOCKS = 2

        const val BLOCK_STEPS = Appreciation.BLOCK * STEPS_PER_BAR

        /** 絵のために残すブロック数（用意が済んだ先のぶんと、過ぎたばかりのぶん）。 */
        const val KEPT_BLOCKS = LOOKAHEAD_BLOCKS + 3

        const val KEPT_ONSETS = 32

        /** バックグラウンドの用意ジョブ 1 つあたりに計算する音の数。 */
        const val CHUNK_SIZE = 1

        /** 使い回すために残しておく音の数。 */
        const val KEPT_SOUNDS = 64

        /** バックグラウンドの用意ジョブを回す間隔（ミリ秒）。 */
        const val PUMP_INTERVAL_MS = 15
    }
}
