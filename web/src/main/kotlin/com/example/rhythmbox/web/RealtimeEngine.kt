package com.example.rhythmbox.web

import com.example.rhythmbox.core.Accompaniment
import com.example.rhythmbox.core.AddedKind
import com.example.rhythmbox.core.Appreciation
import com.example.rhythmbox.core.BassStyle
import com.example.rhythmbox.core.Bassline
import com.example.rhythmbox.core.Chord
import com.example.rhythmbox.core.DRUM_COUNT
import com.example.rhythmbox.core.DrumKit
import com.example.rhythmbox.core.DrumSynth
import com.example.rhythmbox.core.EdmBand
import com.example.rhythmbox.core.GameScene
import com.example.rhythmbox.core.Genre
import com.example.rhythmbox.core.GuitarSound
import com.example.rhythmbox.core.Instrument
import com.example.rhythmbox.core.NoteRole
import com.example.rhythmbox.core.Pattern
import com.example.rhythmbox.core.PlaybackEngine
import com.example.rhythmbox.core.PlaybackPlan
import com.example.rhythmbox.core.ROW_BASS
import com.example.rhythmbox.core.ROW_CHORD
import com.example.rhythmbox.core.STEPS_PER_BAR
import com.example.rhythmbox.core.Song
import com.example.rhythmbox.core.SongBuilder
import com.example.rhythmbox.core.SoundSet
import com.example.rhythmbox.core.ToneSynth
import com.example.rhythmbox.core.Voice
import com.example.rhythmbox.core.midiName
import com.example.rhythmbox.core.noteRole
import com.example.rhythmbox.core.polished
import com.example.rhythmbox.core.secondsPerStep
import com.example.rhythmbox.core.stage
import kotlin.math.abs
import kotlin.random.Random
import kotlinx.browser.window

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

/** 鳴らすだけになった音。[track] は出すトラック、[rate] は読み出す速さ。 */
internal class Shot(val track: Int, val buffer: dynamic, val level: Float = 1f, val rate: Double = 1.0)

/** [shot] を [time] から [out] へ鳴らす。終わり際に [FADE_SECONDS] のフェードをかけて、ぶつ切りを防ぐ。 */
private fun playShot(ctx: dynamic, out: dynamic, shot: Shot, time: Double, sampleRate: Int) {
    val source = ctx.createBufferSource()
    source.buffer = shot.buffer
    source.playbackRate.value = shot.rate
    val gain = ctx.createGain()
    val duration = (shot.buffer.length as Int).toDouble() / sampleRate / shot.rate
    val fadeStart = time + (duration - FADE_SECONDS).coerceAtLeast(0.0)
    gain.gain.setValueAtTime(shot.level, time)
    gain.gain.setValueAtTime(shot.level, fadeStart)
    gain.gain.linearRampToValueAtTime(0.0, time + duration)
    source.connect(gain)
    gain.connect(out)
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
        val velocity: Float = 1f,
        /** [midi] と一緒に、1 つの音として鳴らす弦（[midi] からの半音）。 */
        val strings: List<Int>? = null,
        /** 打ち込みには無い、付け足した音（分散和音）か。 */
        val added: Boolean = false,
    )

    /** ドラムの 1 打。 */
    class DrumHit(val absoluteStep: Int, val voice: Int, val level: Pattern.Level, val bar: Int)

    /** [band] なら、強弱も拾う（専用の弾き方では、弾き方が強弱で決まる）。[set] は、コードとベースを鳴らす音。 */
    fun extractBlock(
        plan: PlaybackPlan,
        blockStartBar: Int,
        bpm: Int,
        timbreOf: (Instrument) -> ToneSynth.Timbre,
        bassStyle: BassStyle,
        sampleRate: Int,
        band: Boolean,
        set: SoundSet,
        /** ひとりでに付く伴奏の音色。 */
        addedTimbreOf: (AddedKind) -> ToneSynth.Timbre,
    ): List<NoteSpec> {
        val specs = mutableListOf<NoteSpec>()
        val chordTimbre = timbreOf(Instrument.CHORD)
        val bassTimbre = timbreOf(Instrument.BASS)
        val leadTimbre = timbreOf(Instrument.LEAD)

        for (localBar in 0 until Appreciation.BLOCK) {
            val bar = blockStartBar + localBar
            val pattern = plan.patternAt(bar)
            val patternBar = plan.patternBarAt(bar)
            val busy = EdmBand.busy(pattern)
            fun struck(timbre: ToneSynth.Timbre, level: Pattern.Level, step: Int) =
                with(ToneSynth) { timbre.struck(if (band) level else Pattern.Level.NORMAL, bar, step, busy) }

            for (step in 0 until STEPS_PER_BAR) {
                val absoluteStep = bar * STEPS_PER_BAR + step

                if (pattern.isOn(ROW_CHORD, step)) {
                    val chord = plan.chordAt(bar, step)
                    val nextHit = pattern.nextHit(ROW_CHORD, step)
                    val level = if (band) pattern.levelAt(ROW_CHORD, step) else Pattern.Level.NORMAL
                    val gate = PlaybackEngine.chordFrames(
                        set, level, PlaybackEngine.holdFrames(nextHit - step, chordTimbre.maxGateSteps, bpm, sampleRate), sampleRate,
                    )
                    val velocity = PlaybackEngine.chordVelocity(set, level, struck(chordTimbre, level, step).second)
                    if (set.gathers) {
                        val strings = if (set.guitar) GuitarSound.strings(chord) else chord.voicing()
                        specs += NoteSpec(absoluteStep, Instrument.CHORD, strings[0], gate, chordTimbre, velocity, strings.map { it - strings[0] })
                    } else for (midi in chord.voicing()) {
                        specs += NoteSpec(absoluteStep, Instrument.CHORD, midi, gate, chordTimbre, velocity)
                    }
                }

                if (band) for (note in Accompaniment.added(set, pattern, step, plan.chordAt(bar, step).voicing())) {
                    val timbre = addedTimbreOf(note.kind)
                    val gate = PlaybackEngine.holdFrames(note.steps, timbre.maxGateSteps, bpm, sampleRate)
                    specs += NoteSpec(absoluteStep, Instrument.CHORD, note.midi, gate, timbre, note.velocity, note.offsets?.toList(), added = true)
                }

                if (pattern.isOn(ROW_BASS, step)) {
                    val chord = plan.chordAt(bar, step)
                    val nextHit = pattern.nextHit(ROW_BASS, step)
                    val midi = Bassline.noteAt(
                        chord = chord,
                        next = plan.nextChordAt(bar, step),
                        hitIndex = plan.bassHitIndex(bar, step),
                        last = nextHit >= plan.nextChangeStepAt(bar, step),
                        style = bassStyle,
                    )
                    val (leap, strength) = if (band && set.leaps) Bassline.hit(set, pattern.levelAt(ROW_BASS, step)) else 0 to 1f
                    val gate = PlaybackEngine.holdFrames(nextHit - step, bassTimbre.maxGateSteps, bpm, sampleRate)
                    specs += NoteSpec(absoluteStep, Instrument.BASS, midi + leap, gate, bassTimbre, strength)
                }

                val leadMidi = pattern.leadAt(patternBar, step)
                if (Pattern.isNote(leadMidi)) {
                    val gate = leadHoldFrames(plan, bar, step, leadTimbre, bpm, sampleRate)
                    // ほかの音のメロディは、これまでどおり、いつも同じ強さで弾く。
                    val (timbre, velocity) =
                        if (leadTimbre.wave is ToneSynth.Waveform.Edm || band) struck(leadTimbre, pattern.leadLevelAt(patternBar, step), step) else leadTimbre to 1f
                    specs += NoteSpec(absoluteStep, Instrument.LEAD, leadMidi, gate, timbre, velocity)
                }
            }
        }
        return specs
    }

    /** [bar] から [Appreciation.BLOCK] 小節ぶんの、ドラムの打点だけを拾う。 */
    fun extractDrumHits(plan: PlaybackPlan, blockStartBar: Int): List<DrumHit> {
        val hits = mutableListOf<DrumHit>()
        for (localBar in 0 until Appreciation.BLOCK) {
            val bar = blockStartBar + localBar
            val pattern = plan.patternAt(bar)
            for (step in 0 until STEPS_PER_BAR) {
                val absoluteStep = bar * STEPS_PER_BAR + step
                for (voice in 0 until DRUM_COUNT) {
                    if (pattern.isOn(voice, step)) hits += DrumHit(absoluteStep, voice, pattern.levelAt(voice, step), bar)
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
    /** テンポは、聴きながら変えられる。 */
    var status: Appreciation.Status,
    /** ステップごとの和音。 */
    val chords: List<Chord>,
    /** 和音を弾き直すステップ。 */
    val chordHits: Set<Int>,
    val lead: List<SeenNote>,
    val bass: List<SeenNote>,
    /** ステップごとの、鳴る太鼓（[Voice] の番号のビット）。 */
    val drums: IntArray,
    /** そのうち、強く叩くもの。 */
    val accents: IntArray,
) {
    /** 頭から [steps] ステップぶんだけにしたもの。 */
    fun upTo(steps: Int) =
        SeenBlock(startStep, status, chords.take(steps), chordHits, lead, bass, drums.copyOf(steps), accents.copyOf(steps))
}

/**
 * 聴いたところまでの曲。[last] 番目のブロックで終わり、さかのぼれるのは、同じ場面
 * （ジャンル・調・テンポが同じあいだ）の [blocks] ブロックぶん。
 */
class Heard(val plan: PlaybackPlan, val last: Int, val blocks: Int, val status: Appreciation.Status) {
    val bars: Int get() = blocks * Appreciation.BLOCK
}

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
 *
 * 曲調（ジャンル）を変えるときは、新しい流れ（[Tune]）を裏で用意する（[change]）。できたら、
 * 次の小節から 2 小節で今の曲を終わらせるか、DJ 風につないで（[close]）、そのあとに続ける。
 * ステップの番号は通しなので、絵は途切れずに流れ続ける。
 */
class LiveAppreciation internal constructor(
    genre: Genre?,
    scene: GameScene?,
    /** 音の出口。音を出せるようになってから呼ぶ。 */
    private val mixerOn: (dynamic) -> MixerGraph,
    /** 自分で選んだ音色と、音の長さ・揺れ。変えたら [remake] を呼ぶ。 */
    private val soundNow: () -> Pair<ListeningSound, Song>,
    private val sampleRate: Int = PlaybackEngine.DEFAULT_SAMPLE_RATE,
) {
    /** 用意した（している）1 ブロック。 */
    private class Block(val index: Int, val plan: PlaybackPlan, var seen: SeenBlock) {
        /** ブロックの中のステップごとに、鳴らす音。鳴らしたら捨てる。 */
        var sounds = HashMap<Int, MutableList<Shot>>()

        /** そのうち、FM 音源に鳴らしてもらう音（楽器の番号と中身）。 */
        var fmNotes = HashMap<Int, MutableList<Pair<Int, FmNote>>>()

        /** 何回目の作り直しか。途中でまた変わったら、古いほうの続きは作らない。 */
        var take = 0
    }

    /**
     * ひとつの曲調の流れ。調は選ばせず、場面ごとに移り変わる（本家と同じ）。
     * おまかせなら、約 90 秒ごとにジャンルも替わる。
     */
    private inner class Tune(
        val stream: Appreciation.Stream,
        /** 終わりの 2 小節か。 */
        val closing: Boolean = false,
        /** DJ 風につないで始めるつもりで、調とテンポを決めてあるもの。 */
        val handoff: Appreciation.Handoff? = null,
    ) {
        constructor(genre: Genre?, scene: GameScene?, handoff: Appreciation.Handoff? = null) : this(
            Appreciation.Stream(genre, null, scene, random = Random(Random.Default.nextInt()), wander = genre == null, opening = handoff),
            handoff = handoff,
        )

        /** 何回目の [turnTo] で加わったか。 */
        var turn = 0

        /** 全体の何ステップ目から鳴らすか。決まるまでは仮に 0。 */
        var origin = 0
        val blocks = HashMap<Int, Block>()

        /** ブロックごとの、場面に入って何ブロック目か（1 から）。過ぎたブロックのぶんも残す。 */
        val depths = HashMap<Int, Int>()

        /** 音まで用意し終えたブロック数と、着手したブロック数。 */
        var prepared = 0
        var queued = 0

        /** 少しずつ進める用意の残り。1 つが長くならないよう、[CHUNK_SIZE] 音ずつに分ける。 */
        val work = ArrayDeque<() -> Unit>()

        /** [index] 番目のブロックの終わりで、曲が終わるか、DJ 風に次のジャンルへつなぐか。 */
        fun ends(index: Int): Boolean = blocks[index]?.seen?.status?.let { it.ending || it.djTransition } == true

        private val outs = HashMap<Int, dynamic>()

        fun out(track: Int): dynamic {
            val known = outs[track]
            if (known != null) return known
            val made = ctx.createGain()
            made.connect(mixer!!.input(track))
            outs[track] = made
            return made
        }

        /** [time] から消していく。伸びている音が、次の曲調に重ならないように。 */
        fun fade(time: Double) {
            for (out in outs.values) out.gain.setTargetAtTime(0.0, time, FADE_OUT_SECONDS)
            mixer?.fm?.cut(time, FADE_OUT_SECONDS)
        }
    }

    /** 鳴っている流れと、その前後。始まる順に並ぶ。 */
    private val tunes = ArrayDeque(listOf(Tune(genre, scene)))

    /** 裏で用意している、次の曲調。 */
    private var pending: Tune? = null

    /** 曲調が替わった回数。絵が、替わり目をなじませるのに使う。 */
    var turns = 0
        private set

    /** 選んだ曲調が、まだ聞こえていない。 */
    val changing: Boolean get() = pending != null || tunes.last().origin > (heardStep() ?: 0.0)

    /** [step] で、おまかせの曲が終わりの 2 小節に入っている。 */
    fun endingAt(step: Int): Boolean {
        val seen = seenAt(step) ?: return false
        return seen.status.ending && seen.chords.size == BLOCK_STEPS && step - seen.startStep >= BLOCK_STEPS - ENDING_STEPS
    }

    /** [step] で、おまかせの曲が DJ 風のつなぎの 2 小節に入っている。 */
    fun djAt(step: Int): Boolean {
        val seen = seenAt(step) ?: return false
        if (seen.status.progression == Appreciation.BRIDGE) return true
        return seen.status.djTransition && seen.chords.size == BLOCK_STEPS && step - seen.startStep >= BLOCK_STEPS - ENDING_STEPS
    }

    /** いちばん新しい曲調が始まるステップ。 */
    val turnStep: Int get() = tunes.last().origin

    /** いまの（替わる途中なら、次の）テンポ。 */
    val bpm: Int get() = status.bpm

    val status: Appreciation.Status get() = tunes.last().let { it.blocks[blockAt(it)] ?: it.blocks.values.first() }.seen.status

    /** 最近作った音。古いものから捨てる。 */
    private val recentSounds = LinkedHashMap<RealtimeNotes.NoteSpec, dynamic>()

    /** 予約した直近のステップ（鳴る時刻, 番号, 1 ステップの秒数）。 */
    private val onsets = ArrayDeque<Triple<Double, Int, Double>>()

    // ドラムは音源そのものは声部ごとに固定（キック・スネア…）なので、
    // ネイティブ AudioBuffer への変換は声部ごとに 1 回だけ行い、使い回す
    // （打点のたびに毎回変換し直すと、ブロックの境目で無駄な計算が
    // 積み重なってメインスレッドが詰まる。実機で実測して確認済み）。

    private var ctx: dynamic = null
    private var mixer: MixerGraph? = null
    private var transport: dynamic = null
    private var scheduleId: dynamic = null

    /** 次に予約するステップ。 */
    private var absoluteStep = 0
    private var pumping = false

    /** 音色を変えて、作り直している。 */
    private var remaking = false
    private var remakes = 0

    fun seenAt(step: Int): SeenBlock? = seenIn(tunes.lastOrNull { it.origin <= step }, step)

    /** いちばん新しい曲調が無かったとしたら、[step] にあったもの。 */
    fun formerAt(step: Int): SeenBlock? {
        return seenIn(tunes.lastOrNull { it.turn < turns && it.origin <= step }, step)
    }

    private fun seenIn(tune: Tune?, step: Int): SeenBlock? =
        if (tune == null) null else tune.blocks[(step - tune.origin) / BLOCK_STEPS]?.seen

    /** [tune] の、いま鳴らしている（まだなら最初の）ブロック。 */
    private fun blockAt(tune: Tune): Int = (absoluteStep - tune.origin).coerceAtLeast(0) / BLOCK_STEPS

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

    /**
     * いま聴いているところまでの曲。ブロックが始まったばかり（1 小節目）なら、聴き終えた前のブロックまでにする。
     * 曲を終わらせる 2 小節のあいだは、終わった曲のほうを返す。
     */
    fun heard(): Heard? {
        val step = heardStep()?.toInt() ?: return null
        val at = tunes.indexOfLast { it.origin <= step && !it.closing }
        if (at < 0) return null
        val tune = tunes[at]
        val reached = minOf(step, (tunes.getOrNull(at + 1)?.origin ?: Int.MAX_VALUE) - 1) - tune.origin
        val now = reached / BLOCK_STEPS
        val begun = reached % BLOCK_STEPS < STEPS_PER_BAR && reached == step - tune.origin
        val last = if (begun && (tune.depths[now] ?: 1) > 1) now - 1 else now
        val block = tune.blocks[last] ?: return null
        return Heard(block.plan, last, tune.depths.getValue(last), block.seen.status)
    }

    // --- 用意 ---------------------------------------------------------------

    /** [tune] の次のブロックの用意を、残りに積む（まだ実行はしない）。 */
    private fun enqueueBlock(tune: Tune) {
        val index = tune.queued++
        tune.work.addLast {
            if (index > 0) tune.stream.grow() // ブロック 0 は Stream の init { grow() } で既にできている
            val plan = tune.stream.plan()
            val status = tune.stream.status
            val block = Block(index, plan, seenBlock(plan, index, status, tune.origin))
            tune.blocks.remove(index - KEPT_BLOCKS)
            tune.blocks[index] = block
            tune.depths[index] = status.blocksIntoEra
            tune.work.addLast { enqueueSounds(tune, block) }
        }
    }

    /**
     * [block] の音を作る仕事を積み、そろったら差し替える。何を鳴らすかを拾うのは一度に済ませ、
     * 重い音の計算は 1 音ずつに分ける。
     */
    private fun enqueueSounds(tune: Tune, block: Block) {
        val status = block.seen.status
        val first = block.index * BLOCK_STEPS
        val take = ++block.take
        // まだ一度もそろっていないブロックは、古い音のままでも先に鳴らせるようにする。
        fun stale() = take != block.take && tune.prepared > block.index
        fun ahead(spec: RealtimeNotes.NoteSpec) = tune === pending || tune.origin + spec.absoluteStep >= absoluteStep
        val sounds = HashMap<Int, MutableList<Shot>>()
        fun add(step: Int, shot: Shot) {
            sounds.getOrPut(step - first) { mutableListOf() }.add(shot)
        }
        // 作り直すときは、もう過ぎた音は要らない。
        val (computed, played) = specsOf(block.plan, block.index, status).filter(::ahead)
            .partition { it.timbre.wave !is ToneSynth.Waveform.Live }
        // FM 音源と弦の音は、鳴らすときに計算してもらう。用意するものは無い。
        val fmNotes = HashMap<Int, MutableList<Pair<Int, FmNote>>>()
        for (spec in played) {
            val seconds = spec.gateFrames.toDouble() / sampleRate
            val note = spec.timbre.fmNote(spec.midi, seconds, spec.velocity, spec.strings?.toIntArray(), added = spec.added) ?: continue
            fmNotes.getOrPut(spec.absoluteStep - first) { mutableListOf() }.add(spec.instrument.ordinal to note)
        }
        for (chunk in computed.chunked(CHUNK_SIZE)) {
            tune.work.addLast {
                if (!stale()) for (spec in chunk) {
                    if (ahead(spec)) add(spec.absoluteStep, Shot(spec.instrument.trackIndex, bufferOf(spec), spec.velocity))
                }
            }
        }
        val kit = soundNow().first.kit(status.recipe)
        // ドラムの波形は、そろうまで少しずつ作る。
        fun makeDrums() {
            if (!stale() && DrumBuffers.advance(ctx, kit)) tune.work.addFirst(::makeDrums)
        }
        tune.work.addLast(::makeDrums)
        tune.work.addLast finish@{
            if (stale()) return@finish
            val hits = RealtimeNotes.extractDrumHits(block.plan, block.index * Appreciation.BLOCK)
            for (hit in hits) {
                // 強弱を付けるのは、専用のキットだけ。ほかのキットは、これまでどおりの平らな音で流す。
                val stage = kit.stage
                val step = hit.absoluteStep % STEPS_PER_BAR
                val (index, level) = if (stage != null) DrumBuffers.hit(kit, hit.voice, hit.level, hit.bar, step) else hit.voice to 1f
                val rate = if (stage?.human == true) PlaybackEngine.drumRateAt(hit.bar, step, hit.voice) else 1.0
                add(hit.absoluteStep, Shot(hit.voice, DrumBuffers.of(ctx, kit, index), level, rate))
            }
            block.sounds = sounds
            block.fmNotes = fmNotes
            tune.prepared = maxOf(tune.prepared, block.index + 1)
        }
    }

    private fun specsOf(plan: PlaybackPlan, index: Int, status: Appreciation.Status): List<RealtimeNotes.NoteSpec> {
        val (sound, levels) = soundNow()
        return RealtimeNotes.extractBlock(
            plan,
            index * Appreciation.BLOCK,
            status.bpm,
            { sound.timbre(it, status.recipe, levels) },
            sound.bass(status.recipe),
            sampleRate,
            band = status.recipe.band != null,
            set = sound.toneSet(status.recipe),
            addedTimbreOf = { sound.added(it, levels) },
        )
    }

    /** 絵に描くためのもの。番号は、[origin] から始まる全体の通しにする。 */
    private fun seenBlock(plan: PlaybackPlan, index: Int, status: Appreciation.Status, origin: Int): SeenBlock {
        val start = index * BLOCK_STEPS
        val specs = specsOf(plan, index, status)
        val chords = List(BLOCK_STEPS) { plan.chordAt((start + it) / STEPS_PER_BAR, it % STEPS_PER_BAR) }
        fun notes(instrument: Instrument) = specs.filter { it.instrument == instrument }.map {
            val length = it.gateFrames / (secondsPerStep(status.bpm) * sampleRate)
            SeenNote(origin + it.absoluteStep, length, it.midi, noteRole(it.midi, chords[it.absoluteStep - start], status.key))
        }
        val drums = IntArray(BLOCK_STEPS)
        val accents = IntArray(BLOCK_STEPS)
        for (hit in RealtimeNotes.extractDrumHits(plan, index * Appreciation.BLOCK)) {
            val at = hit.absoluteStep - start
            drums[at] = drums[at] or (1 shl hit.voice)
            if (hit.level == Pattern.Level.ACCENT) accents[at] = accents[at] or (1 shl hit.voice)
        }
        return SeenBlock(
            startStep = origin + start,
            status = status,
            chords = chords,
            chordHits = specs.filter { it.instrument == Instrument.CHORD && !it.added }.map { origin + it.absoluteStep }.toSet(),
            lead = notes(Instrument.LEAD),
            bass = notes(Instrument.BASS),
            drums = drums,
            accents = accents,
        )
    }

    /** 同じ音は繰り返し出てくるので、最近作ったものは使い回す。 */
    private fun bufferOf(spec: RealtimeNotes.NoteSpec): dynamic {
        val sound = spec.copy(absoluteStep = 0, velocity = 1f)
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

    /** 用意を 1 つ進める。鳴っている流れのすぐ先が足りていれば、次の曲調を先に作る。 */
    private fun pumpOnce() {
        // 終わりの 2 小節は、もうすぐ鳴る。
        val closing = tunes.firstOrNull { it.closing && it.work.isNotEmpty() }
        if (closing != null) {
            closing.work.removeFirst().invoke()
            return
        }
        val latest = tunes.last()
        val next = pending
        val tune = if (next != null && latest.prepared > blockAt(latest) + 1) next else latest
        val wanted = if (tune === next) 1 else blockAt(tune) + LOOKAHEAD_BLOCKS + 1
        if (tune.work.isEmpty() && tune.queued < wanted) enqueueBlock(tune)
        tune.work.removeFirstOrNull()?.invoke()
        if (latest.work.isEmpty()) remaking = false
        if (next != null && next.prepared > 0) turnTo(next)
    }

    private fun startPumping() {
        if (pumping) return
        pumping = true
        fun tick() {
            if (!pumping) return
            pumpOnce()
            // 曲調や音色を待っているあいだは、休みを短くして早く替える。
            BackgroundPlay.soon(if (pending != null || remaking) HURRIED_INTERVAL_MS else PUMP_INTERVAL_MS, ::tick)
        }
        tick()
    }

    /**
     * [tune] の [index] 番目のブロックまで、待たずに用意し終える。[pumpOnce] が再生に
     * 追いつけなかった場合の安全弁で、鳴らし始めのほかは、普段はここに来ない。
     */
    private fun forcePrepared(tune: Tune, index: Int) {
        while (tune.prepared <= index) {
            if (tune.work.isEmpty()) enqueueBlock(tune)
            tune.work.removeFirst().invoke()
        }
    }

    // --- 聴きながら変える ----------------------------------------------------

    /** 曲調を変える。null ならおまかせ。用意ができたところで、今の曲を終わらせるか、DJ 風につないでから替わる。 */
    fun change(genre: Genre?, scene: GameScene?) {
        val from = seenAt(absoluteStep)?.status
        pending = Tune(genre, scene, from?.let { Appreciation.handoff(it, genre, scene) })
    }

    /** 用意のできた曲調へ、次の小節から 2 小節かけて渡す。 */
    private fun turnTo(next: Tune) {
        pending = null
        turns++
        // まだ鳴り始めていない曲調は、飛ばされた。終わりかけているなら、その続きにする。
        while (tunes.size > 1 && tunes.last().origin > absoluteStep && !tunes.last().closing) tunes.removeLast()
        val now = tunes.last()
        next.origin = if (now.closing && now.origin + ENDING_STEPS > absoluteStep) {
            now.origin + ENDING_STEPS
        } else {
            // 音を作り、絵がなじむ間をとって、1 拍は先にする。
            val line = (absoluteStep + TURN_STEPS + STEPS_PER_BAR - 1) / STEPS_PER_BAR * STEPS_PER_BAR
            val at = line - now.origin
            val rest = BLOCK_STEPS - at % BLOCK_STEPS
            when {
                // 始まったばかりの曲は、終わらせるほど鳴っていない。
                at < ENDING_STEPS || rest == BLOCK_STEPS && now.ends(at / BLOCK_STEPS - 1) -> line
                // おまかせで、ちょうど終わるところだった。
                rest <= ENDING_STEPS && now.ends(at / BLOCK_STEPS) -> line + rest
                else -> line + close(now, line, next)
            }
        }
        next.turn = turns
        for (block in next.blocks.values) block.seen = seenBlock(block.plan, block.index, block.seen.status, next.origin)
        tunes.addLast(next)
        while (tunes.size > KEPT_TUNES) tunes.removeFirst()
    }

    /** [now] を [line] から終わらせ、[next] へ渡す。終わりまでの長さを返す。 */
    private fun close(now: Tune, line: Int, next: Tune): Int {
        val at = (line - now.origin) / BLOCK_STEPS
        val sounding = now.blocks[at] ?: return 0
        val here = sounding.seen.status
        val closed = here.copy(section = SongBuilder.Section.OUTRO, ending = false, djTransition = false, nextBpm = null)
        // 用意しているあいだに、おまかせで別の曲へ移っていたら、調もテンポもつながらない。
        val first = next.stream.status.takeIf { next.handoff?.from == here.key && abs(next.handoff.bpm - here.bpm) <= Appreciation.DJ_BPM_WINDOW }
        val status = if (first != null) closed.copy(progression = Appreciation.BRIDGE, djTransition = true, nextBpm = next.handoff!!.bpm)
        else closed.copy(progression = Appreciation.ENDING)
        val plan = if (first != null) now.stream.bridge(next.blocks.getValue(0).seen.status.key) else now.stream.ending(at)
        val ending = Tune(now.stream, closing = true)
        ending.origin = line
        ending.turn = turns
        val block = Block(0, plan, seenBlock(plan, 0, status, line).upTo(ENDING_STEPS))
        ending.blocks[0] = block
        ending.queued = 1
        enqueueSounds(ending, block)
        tunes.addLast(ending)
        return ENDING_STEPS
    }

    /**
     * テンポを変える。[done] は、つまみから手を離したとき。用意してある音の長さは、
     * そのときに作り直す。
     */
    fun setBpm(bpm: Int, done: Boolean) {
        val tune = tunes.last()
        tune.stream.setBpm(bpm)
        val at = blockAt(tune)
        val upcoming = tune.blocks.values.filter { it.index >= at }
        for (block in upcoming) block.seen.status = block.seen.status.copy(bpm = bpm)
        if (tune.origin <= absoluteStep) transport.bpm.value = bpm
        if (done) for (block in upcoming.sortedBy { it.index }) enqueueSounds(tune, block)
    }

    /** 音色が変わった。流れている音を止めずに、これから鳴るぶんを作り直す。 */
    fun remake() {
        if (ctx == null) return
        val asked = ++remakes
        for (tune in listOfNotNull(tunes.last(), pending)) {
            val at = if (tune === pending) 0 else blockAt(tune)
            for (block in tune.blocks.values.filter { it.index >= at }.sortedBy { it.index }) {
                // 拾い直すのも、まとめてやると音が遅れるので、絵のぶんと音のぶんに分け、1 ブロックずつにする。
                tune.work.addLast {
                    if (asked == remakes) block.seen = seenBlock(block.plan, block.index, block.seen.status, tune.origin)
                }
                tune.work.addLast { if (asked == remakes) enqueueSounds(tune, block) }
            }
        }
        remaking = true
    }

    // --- 再生 ---------------------------------------------------------------

    /**
     * ユーザー操作（クリック）から呼ぶ。AudioContext はユーザー操作無しでは
     * 開始できないので、ブロックの用意も ctx ができてから。
     */
    fun start(onReady: () -> Unit) {
        Tone.start().then({ FmPlayer.load(Tone.getContext().rawContext) }).then({
            val t = Tone.getTransport()
            transport = t
            checkBeatsOften()
            ctx = Tone.getContext().rawContext
            mixer = mixerOn(ctx)
            forcePrepared(tunes.last(), 1) // 最初の再生に間に合うよう、1 ブロック先までは待って用意する
            t.bpm.value = bpm
            startPumping()
            scheduleId = t.scheduleRepeat({ time: Double -> playStep(time) }, "16n")
            t.start()
            onReady()
            Unit
        })
    }

    /** 1 ステップぶんを予約する。用意済みのものを鳴らすだけにする。 */
    private fun playStep(time: Double) {
        val tune = tunes.last { it.origin <= absoluteStep }
        val at = absoluteStep - tune.origin
        if (at == 0) for (old in tunes) if (old.origin < tune.origin) old.fade(time)
        val index = at / BLOCK_STEPS
        // 万一用意が追いつけていなければ、ここで済ませる（音が飛ぶよりはまし）。
        if (tune.prepared <= index) forcePrepared(tune, index)
        val block = tune.blocks.getValue(index)
        val bpm = block.seen.status.bpm
        if (at % BLOCK_STEPS == 0) {
            transport.bpm.cancelScheduledValues(time)
            transport.bpm.value = bpm
            mixer!!.djReset(time)
            mixer!!.polish(soundNow().first.toneSet(block.seen.status.recipe).polished, time)
        }
        // 手で替えたときのつなぎは、2 小節だけの流れになっている。
        if (at % BLOCK_STEPS == (if (tune.closing) 0 else BLOCK_STEPS - ENDING_STEPS) && block.seen.status.djTransition) {
            val targetBpm = block.seen.status.nextBpm ?: bpm
            val sweepSec = ENDING_STEPS * secondsPerStep((bpm + targetBpm) / 2)
            if (targetBpm != bpm) {
                transport.bpm.cancelScheduledValues(time)
                transport.bpm.setValueAtTime(bpm, time)
                transport.bpm.rampTo(targetBpm, sweepSec, time)
            }
            mixer!!.djSweep(time, sweepSec)
        }
        val sounds = block.sounds.remove(at % BLOCK_STEPS)
        if (sounds != null) for (shot in sounds) playShot(ctx, tune.out(shot.track), shot, time, sampleRate)
        val beat = secondsPerStep(bpm) * 4
        mixer!!.fm?.tempo(beat)
        val seen = block.seen
        if (seen.drums[at % BLOCK_STEPS] shr Voice.KICK.ordinal and 1 == 1) mixer!!.fm?.kick(time, beat, soundNow().first.toneSet(seen.status.recipe).pump)
        val fmNotes = block.fmNotes.remove(at % BLOCK_STEPS)
        if (fmNotes != null) for ((part, notes) in fmNotes.groupBy({ it.first }, { it.second })) mixer!!.fm?.play(part, notes, time, choke = false)

        if (SoundMonitor.on) watch(block.seen, time, secondsPerStep(bpm))

        if (onsets.size >= KEPT_ONSETS) onsets.removeFirst()
        onsets.addLast(Triple(time, absoluteStep, secondsPerStep(bpm)))
        absoluteStep++
    }

    /** このステップで鳴る音を、[SoundMonitor] に知らせる。 */
    private fun watch(seen: SeenBlock, time: Double, stepSeconds: Double) {
        val (sound, levels) = soundNow()
        val recipe = seen.status.recipe
        fun tell(instrument: Instrument, what: String, steps: Double) =
            SoundMonitor.tone(instrument, sound.timbre(instrument, recipe, levels), what, time, steps * stepSeconds)
        val at = absoluteStep - seen.startStep
        val kit = sound.kit(recipe)
        for (voice in Voice.entries) if (seen.drums[at] shr voice.ordinal and 1 == 1) {
            val level = if (seen.accents[at] shr voice.ordinal and 1 == 1) Pattern.Level.ACCENT else Pattern.Level.NORMAL
            SoundMonitor.drum(kit, DrumBuffers.nameOf(kit, voice, level), time)
        }
        if (absoluteStep in seen.chordHits) tell(Instrument.CHORD, seen.chords[at].name, CHORD_SHOWN_STEPS)
        for (note in seen.bass) if (note.step == absoluteStep) tell(Instrument.BASS, midiName(note.midi), note.length)
        for (note in seen.lead) if (note.step == absoluteStep) tell(Instrument.LEAD, midiName(note.midi), note.length)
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
            for (tune in tunes) tune.fade(ctx.currentTime as Double)
            mixer?.djReset(ctx.currentTime as Double)
            mixer?.fm?.stop(FADE_OUT_SECONDS)
        }
        pumping = false
        pending = null
    }

    private companion object {
        /** 再生中のブロックより、常にこの個数ぶん先まで用意しておく。 */
        const val LOOKAHEAD_BLOCKS = 2

        const val BLOCK_STEPS = Appreciation.BLOCK * STEPS_PER_BAR

        /** 残すブロック数（用意が済んだ先のぶんと、絵に残る過ぎたばかりのぶん）。 */
        const val KEPT_BLOCKS = LOOKAHEAD_BLOCKS + 3

        /** 残す曲調（と終わりの 2 小節）の数。絵には、2 小節ほど前までが見えている。 */
        const val KEPT_TUNES = 6

        const val ENDING_STEPS = Appreciation.ENDING_BARS * STEPS_PER_BAR

        /** 曲調を替えるのを、少なくとも何ステップ先にするか。 */
        const val TURN_STEPS = 4

        /** 前の曲調や、止めたあとの音を消す速さ（秒）。 */
        const val FADE_OUT_SECONDS = 0.08

        const val KEPT_ONSETS = 32

        /** [SoundMonitor] で、コードを鳴っている表示にしておく長さ。 */
        const val CHORD_SHOWN_STEPS = 4.0

        /** 用意 1 回あたりに計算する音の数。 */
        const val CHUNK_SIZE = 1

        /** 使い回すために残しておく音の数。 */
        const val KEPT_SOUNDS = 64

        /** 用意を進める間隔（ミリ秒）。後ろは、曲調や音色を待っているあいだ。 */
        const val PUMP_INTERVAL_MS = 15
        const val HURRIED_INTERVAL_MS = 4
    }
}
