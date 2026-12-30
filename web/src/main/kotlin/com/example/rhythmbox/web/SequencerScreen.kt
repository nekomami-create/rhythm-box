package com.example.rhythmbox.web

import com.example.rhythmbox.core.Bar
import com.example.rhythmbox.core.Bassline
import com.example.rhythmbox.core.BassStyle
import com.example.rhythmbox.core.CHORD_SLOTS
import com.example.rhythmbox.core.Chord
import com.example.rhythmbox.core.ChordQuality
import com.example.rhythmbox.core.ChordSuggester
import com.example.rhythmbox.core.DrumKit
import com.example.rhythmbox.core.DrumSynth
import com.example.rhythmbox.core.Instrument
import com.example.rhythmbox.core.Pattern
import com.example.rhythmbox.core.PlaybackEngine
import com.example.rhythmbox.core.PlaybackPlan
import com.example.rhythmbox.core.RhythmStyle
import com.example.rhythmbox.core.ROW_BASS
import com.example.rhythmbox.core.ROW_CHORD
import com.example.rhythmbox.core.Song
import com.example.rhythmbox.core.SongEditor
import com.example.rhythmbox.core.STEPS_PER_BAR
import com.example.rhythmbox.core.ToneSynth
import com.example.rhythmbox.core.Voice
import com.example.rhythmbox.core.chordSlotOf
import com.example.rhythmbox.core.chordStepOf
import kotlinx.browser.document
import kotlinx.browser.window
import org.khronos.webgl.Float32Array
import org.khronos.webgl.set
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.HTMLSelectElement
import org.w3c.dom.events.Event
import org.w3c.dom.pointerevents.PointerEvent
import kotlin.random.Random

/**
 * 「パターン」画面（Android 版の Sequencer 画面に相当）。段階的に機能を
 * 増やしている途中で、今はドラム・コード・ベースの打ち込みグリッド、
 * 再生、ランダム生成、強弱・ミュート、パターン A〜H の切り替え、帯での
 * コード配置ができる（第 6 段）。ミキサーはまだ無い。
 *
 * 切り替えは本家と同じく、再生中でもその場で行い、再生位置は引き継ぐ。
 * 打ち込みとコードはパターンごと、ベースの動き方とミュートは全パターン共通。
 *
 * 強弱は右クリックか長押しでマスごとに 普通→強→弱→普通 と
 * 巡回する（[Pattern.cycleLevelAt]、本家の長押しと同じ）。ドラムは
 * トリガー時に [Pattern.Level.gain] 倍の GainNode をかけるだけで済むので
 * 事前計算は不要。コード・ベースは音量が鳴る音そのものに焼き込まれて
 * いる（[PlaybackEngine.renderSingleTone] の velocity 引数）ので、強弱を
 * 変えたときも [recomputeTonalBuffers] で再計算する。
 *
 * ミュートは行ごとのボタンで切り替える、画面の中だけの状態（本家の
 * Song.tracks のような曲全体の設定ではない簡略版）。ミュート中の行は
 * ステップ毎のコールバックでトリガーをスキップするだけで、打ち込み自体は
 * 消さない。
 *
 * ランダム生成は [SongEditor.drawRhythm]（本家と同じ、曲の状態に依存しない
 * 関数）をそのまま使う。ドラムだけでなく CHD/BAS 行の打点も作られ、
 * [Pattern.withRhythmOf] が全行をまとめて置き換える。
 *
 * コードはパターンごとの和音が基本で、帯（8 分音符ごとの枠）に置くと、
 * そこから次に置いた枠か小節の終わりまで差し替わる。何がいつ鳴るかは
 * 本家と同じ [PlaybackPlan] に決めさせる。帯は「何の和音か」だけを決め、
 * いつ鳴るかは CHD 行の打点のまま。鳴る和音・ベーススタイル・CHD/BAS 行の
 * 打ち込み・BPM を変えたら [recomputeTonalBuffers] で音を作り直す。
 *
 * 鑑賞モードと違って決まった長さ（1 小節）のループなので、先読みや
 * バックグラウンドでの用意は不要。ドラムの音源は声部ごとに 1 回だけ
 * ネイティブ AudioBuffer に変換して使い回す。コード・ベースは「鍵を
 * 押している長さ」だけ計算し（鑑賞モードの詰まり修正と同じ理由で、
 * ADSR のリリースの尾は計算しない。終わりは短いフェードで）、打ち込みや
 * コード選択が変わるたびに**再生中のコールバックの外**（クリックや
 * change イベントのハンドラ）で再計算しておく。ステップごとの
 * コールバックは「もう計算済みのものを鳴らす」だけに専念させてある。
 */
object SequencerScreen {
    private const val LONG_PRESS_MS = 450

    /** 試聴の長さ（1 拍）。長くすると計算が重くなり、再生中の音が遅れる。 */
    private const val PREVIEW_STEPS = 4

    private val sampleRate = PlaybackEngine.DEFAULT_SAMPLE_RATE
    private val drumClips by lazy { DrumSynth.renderAll(sampleRate, DrumKit.NORMAL) }
    private val chordTimbre by lazy { ToneSynth.timbre(Instrument.CHORD) }
    private val bassTimbre by lazy { ToneSynth.timbre(Instrument.BASS) }

    private val qualityChoices = listOf(
        ChordQuality.MAJOR to "メジャー",
        ChordQuality.MINOR to "マイナー",
        ChordQuality.SEVENTH to "セブンス",
        ChordQuality.MINOR_SEVENTH to "マイナーセブンス",
        ChordQuality.MAJOR_SEVENTH to "メジャーセブンス",
        ChordQuality.SUS4 to "サスフォー",
        ChordQuality.DIMINISHED to "ディミニッシュ",
    )

    private val patterns = Song.defaultPatterns().toMutableList()
    private val patternChords = Song.defaultPatternChords().toMutableList()
    private var selected = 0

    /** 選んでいるパターン。 */
    private var pattern: Pattern
        get() = patterns[selected]
        set(value) { patterns[selected] = value }

    /** 選んでいるパターンの和音。 */
    private var chord: Chord
        get() = patternChords[selected]
        set(value) { patternChords[selected] = value }

    private var bassStyle = BassStyle.ROOT
    private var bpm = 120

    private var ctx: dynamic = null
    private var transport: dynamic = null
    private var scheduleId: dynamic = null
    private var nativeDrumBuffers: List<dynamic>? = null
    private val tonal = MutableList(Song.PATTERN_COUNT) { TonalNotes(emptyMap(), emptyMap()) }
    private val toneCache = mutableMapOf<String, dynamic>()
    private var playing = false
    private var absoluteStep = 0
    private val mutedRows = mutableSetOf<Int>()

    private lateinit var cells: List<List<HTMLElement>>
    private lateinit var tabs: List<HTMLButtonElement>
    private lateinit var chordSlots: List<HTMLElement>

    /** グリッドの行。ドラムのあとにコード・ベースが並ぶ（Android 版の stepRows と同じ順）。 */
    private val rows: List<Pair<Int, String>> =
        Voice.entries.map { it.ordinal to it.shortLabel } +
            listOf(ROW_CHORD to Instrument.CHORD.shortLabel, ROW_BASS to Instrument.BASS.shortLabel)

    fun init() {
        val grid = byId<HTMLElement>("seq-grid")
        val builtRows = mutableListOf<List<HTMLElement>>()
        for ((row, label) in rows) {
            val rowDiv = document.createElement("div") as HTMLElement
            rowDiv.className = "seq-row"
            val muteButton = document.createElement("button") as HTMLButtonElement
            muteButton.className = "seq-mute" + (if (row >= ROW_CHORD) " melodic" else "")
            muteButton.type = "button"
            muteButton.textContent = label
            muteButton.setAttribute("aria-label", "$label をミュート")
            muteButton.setAttribute("aria-pressed", "false")
            muteButton.addEventListener("click", {
                if (!mutedRows.add(row)) mutedRows.remove(row)
                muteButton.setAttribute("aria-pressed", (row in mutedRows).toString())
                rowDiv.classList.toggle("muted", row in mutedRows)
            })
            rowDiv.appendChild(muteButton)

            val rowCells = mutableListOf<HTMLElement>()
            for (step in 0 until STEPS_PER_BAR) {
                val cell = document.createElement("div") as HTMLElement
                cell.className = seqCellClass(row, step)
                bindCell(
                    cell,
                    onTap = {
                        pattern = pattern.toggleAt(0, row, step)
                        cell.className = seqCellClass(row, step)
                        onPatternEdited()
                    },
                    onLongPress = {
                        pattern = pattern.cycleLevelAt(0, row, step)
                        cell.className = seqCellClass(row, step)
                        onPatternEdited()
                    },
                )
                rowDiv.appendChild(cell)
                rowCells += cell
            }
            grid.appendChild(rowDiv)
            builtRows += rowCells
        }
        cells = builtRows

        val band = byId<HTMLElement>("seq-chords")
        chordSlots = List(CHORD_SLOTS) { slot ->
            val cell = document.createElement("button") as HTMLButtonElement
            cell.type = "button"
            bindCell(
                cell,
                onTap = { openChordPicker(slot) },
                onLongPress = { removeChord(slot) },
            )
            band.appendChild(cell)
            cell
        }

        val chordRootSelect = byId<HTMLSelectElement>("seq-chord-root")
        chordRootSelect.setOptions(Chord.ROOT_NAMES.mapIndexed { i, n -> i.toString() to n })
        val chordQualitySelect = byId<HTMLSelectElement>("seq-chord-quality")
        chordQualitySelect.setOptions(qualityChoices.map { (q, label) -> q.name to label })
        val bassStyleSelect = byId<HTMLSelectElement>("seq-bass-style")
        bassStyleSelect.setOptions(BassStyle.entries.map { it.name to it.label })

        fun showSelectedPattern() {
            chordRootSelect.value = chord.root.toString()
            chordQualitySelect.value = chord.quality.name
            redrawGrid()
            redrawTabs()
            redrawChords()
        }
        val tabBar = byId<HTMLElement>("seq-patterns")
        tabs = patterns.mapIndexed { index, item ->
            val tab = document.createElement("button") as HTMLButtonElement
            tab.type = "button"
            tab.textContent = item.name
            tab.addEventListener("click", {
                selected = index
                showSelectedPattern()
            })
            tabBar.appendChild(tab)
            tab
        }
        showSelectedPattern()

        fun onChordChange() {
            chord = Chord(root = chordRootSelect.value.toInt(), quality = ChordQuality.valueOf(chordQualitySelect.value))
            redrawChords()
            recomputeTonalBuffers()
        }
        chordRootSelect.addEventListener("change", { onChordChange() })
        chordQualitySelect.addEventListener("change", { onChordChange() })
        bassStyleSelect.addEventListener("change", {
            bassStyle = BassStyle.valueOf(bassStyleSelect.value)
            recomputeAllTonalBuffers()
        })

        val styleSelect = byId<HTMLSelectElement>("seq-rhythm-style")
        styleSelect.setOptions(listOf("auto" to "おまかせ") + RhythmStyle.entries.map { it.name to it.label })
        val randomizeButton = byId<HTMLButtonElement>("seq-randomize")
        randomizeButton.onclick = {
            val style = styleSelect.value.takeUnless { it == "auto" }?.let { RhythmStyle.valueOf(it) }
            pattern = pattern.withRhythmAt(0, SongEditor.drawRhythm(style, pattern.name, Random))
            redrawGrid()
            onPatternEdited()
        }

        val button = byId<HTMLButtonElement>("seq-toggle")
        val bpmInput = byId<HTMLInputElement>("seq-bpm")
        button.onclick = {
            if (playing) {
                stopPlayback()
                button.textContent = "再生"
            } else {
                bpm = bpmInput.value.toIntOrNull() ?: 120
                startPlayback()
                button.textContent = "停止"
            }
        }
        bpmInput.addEventListener("change", {
            bpm = bpmInput.value.toIntOrNull() ?: 120
            val t = transport
            if (t != null) t.bpm.value = bpm
            recomputeAllTonalBuffers()
        })
    }

    /**
     * マスの操作。タッチの長押しは自前で測る（iOS Safari は長押しで
     * contextmenu を出さず、Android は出すので、そのままだと機種で挙動が割れる）。
     */
    private fun bindCell(cell: HTMLElement, onTap: () -> Unit, onLongPress: () -> Unit) {
        var timer: Int? = null
        var touch = false
        var longPressed = false
        fun cancelTimer() {
            timer?.let { window.clearTimeout(it) }
            timer = null
        }
        cell.addEventListener("pointerdown", { e: Event ->
            cancelTimer()
            touch = (e as PointerEvent).pointerType != "mouse"
            longPressed = false
            if (touch) {
                timer = window.setTimeout({
                    longPressed = true
                    onLongPress()
                }, LONG_PRESS_MS)
            }
        })
        // 縦スクロールが始まると pointercancel、指がマスから外れると pointerleave が来る。
        for (type in listOf("pointerup", "pointercancel", "pointerleave")) {
            cell.addEventListener(type, { cancelTimer() })
        }
        cell.addEventListener("contextmenu", { e: Event ->
            e.preventDefault()
            if (!touch) onLongPress()
        })
        cell.addEventListener("click", {
            if (!longPressed) onTap()
            longPressed = false
        })
    }

    /** 1 小節ループとして見た再生プラン。どのステップで何の和音が鳴るかを引く。 */
    private fun planOf(index: Int) = PlaybackPlan(patterns, listOf(Bar(index, patternChords[index])))

    private fun openChordPicker(slot: Int) {
        val step = chordStepOf(slot)
        val plan = planOf(selected)
        val placed = pattern.chordSlotAt(0, slot)
        val before = if (step > 0) plan.chordAt(0, step - 1) else null
        val key = ChordSuggester.detectKey(patternChords)
        ChordPicker.open(
            title = "${slot / 2 + 1} 拍目" + (if (slot % 2 == 1) "の裏" else ""),
            suggestionTitle = (before?.let { "${it.name} のつぎに合うコード" } ?: "このキーでよく使うコード") + "（${key.name}）",
            current = placed ?: plan.chordAt(0, step),
            removable = placed != null,
            suggestions = ChordSuggester.suggest(before, key),
            onPreview = ::previewChord,
            onPick = {
                pattern = pattern.withChordAt(0, step, it)
                onChordsPlaced()
            },
            onRemove = { removeChord(slot) },
        )
    }

    private fun removeChord(slot: Int) {
        pattern = pattern.withoutChordAt(0, chordStepOf(slot))
        onChordsPlaced()
    }

    private fun onChordsPlaced() {
        redrawChords()
        recomputeTonalBuffers()
    }

    private fun previewChord(chord: Chord) {
        withAudio {
            val notes = chord.voicing().map { tone(Instrument.CHORD, chordTimbre, it, PREVIEW_STEPS, 1f) }
            val now = ctx.currentTime as Double
            for (note in notes) playTone(note, now)
        }
    }

    /** 帯を描き直す。置いていない枠には、そこで実際に鳴る和音を薄く出す。 */
    private fun redrawChords() {
        val plan = planOf(selected)
        chordSlots.forEachIndexed { slot, cell ->
            val placed = pattern.chordSlotAt(0, slot)
            val name = (placed ?: plan.chordAt(0, chordStepOf(slot))).name
            cell.className = "seq-chord" + (if (slot % 2 == 0) " beat" else "") + (if (placed != null) " on" else "") +
                (if (name.length > 4) " long" else "")
            cell.textContent = name
            cell.title = name
        }
    }

    private fun onPatternEdited() {
        redrawTabs()
        recomputeTonalBuffers()
    }

    private fun redrawTabs() {
        tabs.forEachIndexed { index, tab ->
            tab.className = "seq-tab" +
                (if (index == selected) " active" else "") +
                (if (!patterns[index].isEmpty()) " filled" else "")
            tab.setAttribute("aria-pressed", (index == selected).toString())
        }
    }

    /** パターンの中身をグリッド全体に描き直す（ランダム生成や切り替えのあと）。 */
    private fun redrawGrid() {
        for ((row, _) in rows) {
            for (step in 0 until STEPS_PER_BAR) {
                cells[row][step].className = seqCellClass(row, step)
            }
        }
    }

    private fun seqCellClass(row: Int, step: Int): String {
        val on = pattern.isOn(row, step)
        val level = pattern.levelAt(row, step)
        val classes = StringBuilder("seq-cell")
        if (step % 4 == 0) classes.append(" beat")
        if (row >= ROW_CHORD) classes.append(" melodic")
        if (on) classes.append(" on")
        if (level == Pattern.Level.GHOST) classes.append(" ghost")
        if (level == Pattern.Level.ACCENT) classes.append(" accent")
        return classes.toString()
    }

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

    /** 終わり際に短いフェードをかけて再生する（ぶつ切りのクリック音を防ぐ）。 */
    private fun playTone(buffer: dynamic, time: Double) {
        val localCtx = ctx
        val source = localCtx.createBufferSource()
        source.buffer = buffer
        val gain = localCtx.createGain()
        val duration = (buffer.length as Int).toDouble() / sampleRate
        val fadeSeconds = 0.03
        val fadeStart = time + (duration - fadeSeconds).coerceAtLeast(0.0)
        gain.gain.setValueAtTime(1.0, time)
        gain.gain.setValueAtTime(1.0, fadeStart)
        gain.gain.linearRampToValueAtTime(0.0, time + duration)
        source.connect(gain)
        gain.connect(localCtx.destination)
        source.start(time)
    }

    /** ドラムのように短い音を、強弱の倍率だけかけて再生する。 */
    private fun playWithGain(buffer: dynamic, time: Double, gain: Float) {
        val localCtx = ctx
        val source = localCtx.createBufferSource()
        source.buffer = buffer
        val gainNode = localCtx.createGain()
        gainNode.gain.setValueAtTime(gain, time)
        source.connect(gainNode)
        gainNode.connect(localCtx.destination)
        source.start(time)
    }

    /** 1 パターンぶんの、ステップごとに鳴らすコードとベースの音。 */
    private class TonalNotes(val chord: Map<Int, List<dynamic>>, val bass: Map<Int, dynamic>)

    /**
     * 選んでいるパターンの CHD/BAS の音を作り直す。同じ音は [toneCache] から
     * 使い回すので、実際に計算するのは変わった音だけ。ctx が無い
     * （まだ一度も再生していない）間は何もしない。
     */
    private fun recomputeTonalBuffers() {
        if (ctx != null) tonal[selected] = renderTonal(selected)
    }

    /**
     * 全パターンぶんを作り直す（再生開始時と、全パターンに効く設定の変更時）。
     * 先に用意しておくことで、再生中の A〜H 切り替えでは計算が走らない。
     */
    private fun recomputeAllTonalBuffers() {
        if (ctx == null) return
        toneCache.clear()
        for (index in patterns.indices) tonal[index] = renderTonal(index)
    }

    private fun renderTonal(index: Int): TonalNotes {
        val pattern = patterns[index]
        val plan = planOf(index)
        val chordNotes = mutableMapOf<Int, List<dynamic>>()
        val bassNotes = mutableMapOf<Int, dynamic>()
        for (step in 0 until STEPS_PER_BAR) {
            if (pattern.isOn(ROW_CHORD, step)) {
                val steps = pattern.nextHit(ROW_CHORD, step) - step
                val velocity = pattern.levelAt(ROW_CHORD, step).gain
                chordNotes[step] = plan.chordAt(0, step).voicing().map { tone(Instrument.CHORD, chordTimbre, it, steps, velocity) }
            }
            if (pattern.isOn(ROW_BASS, step)) {
                val nextHit = pattern.nextHit(ROW_BASS, step)
                val midi = Bassline.noteAt(
                    chord = plan.chordAt(0, step),
                    next = plan.nextChordAt(0, step),
                    hitIndex = pattern.hitIndex(ROW_BASS, step),
                    last = nextHit >= plan.nextChangeStepAt(0, step),
                    style = bassStyle,
                )
                bassNotes[step] = tone(Instrument.BASS, bassTimbre, midi, nextHit - step, pattern.levelAt(ROW_BASS, step).gain)
            }
        }
        return TonalNotes(chordNotes, bassNotes)
    }

    private fun tone(instrument: Instrument, timbre: ToneSynth.Timbre, midi: Int, steps: Int, velocity: Float): dynamic {
        val gate = PlaybackEngine.holdFrames(steps, timbre.maxGateSteps, bpm, sampleRate)
        return toneCache.getOrPut("$instrument/$midi/$gate/$velocity") {
            toAudioBuffer(ctx, PlaybackEngine.renderSingleTone(instrument, midi, gate, 0, sampleRate, timbre, velocity), sampleRate)
        }
    }

    /** 音を出せる状態にしてから [block] を呼ぶ（ブラウザは操作を受けるまで音を出せない）。 */
    private fun withAudio(block: () -> Unit) {
        Tone.start().then({
            ctx = Tone.getContext().rawContext
            block()
        })
    }

    private fun startPlayback() {
        playing = true
        withAudio {
            val t = Tone.getTransport()
            transport = t
            val cached = nativeDrumBuffers
            val natives = cached ?: drumClips.map { toAudioBuffer(ctx, it, sampleRate) }.also { nativeDrumBuffers = it }
            recomputeAllTonalBuffers()
            t.bpm.value = bpm
            absoluteStep = 0

            scheduleId = t.scheduleRepeat({ time: Double ->
                val step = absoluteStep % STEPS_PER_BAR
                // パターンは毎ステップ最新の状態を読む。ドラムは先読みも事前変換も
                // 不要（固定長ループならではの単純さ）。コード・ベースはここでは
                // 何も計算せず、クリック時に用意済みのバッファを鳴らすだけ。
                for (voice in Voice.entries) {
                    if (pattern.isOn(voice.ordinal, step) && voice.ordinal !in mutedRows) {
                        playWithGain(natives[voice.ordinal], time, pattern.levelAt(voice.ordinal, step).gain)
                    }
                }
                if (ROW_CHORD !in mutedRows) tonal[selected].chord[step]?.forEach { playTone(it, time) }
                if (ROW_BASS !in mutedRows) {
                    val bassBuffer = tonal[selected].bass[step]
                    if (bassBuffer != null) playTone(bassBuffer, time)
                }
                highlightStep(step)
                absoluteStep++
                Unit
            }, "16n")
            t.start()
        }
    }

    private fun highlightStep(step: Int) {
        for (row in cells) {
            for (s in row.indices) {
                row[s].classList.toggle("playing", s == step)
            }
        }
        chordSlots.forEachIndexed { slot, cell -> cell.classList.toggle("playing", slot == chordSlotOf(step)) }
    }

    private fun stopPlayback() {
        playing = false
        val t = transport
        if (t != null) {
            val id = scheduleId
            if (id != null) t.clear(id)
            t.stop()
        }
        for (row in cells) {
            for (cell in row) cell.classList.remove("playing")
        }
        for (cell in chordSlots) cell.classList.remove("playing")
    }
}
