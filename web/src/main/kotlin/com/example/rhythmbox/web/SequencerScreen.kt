package com.example.rhythmbox.web

import com.example.rhythmbox.core.Bassline
import com.example.rhythmbox.core.CHORD_SLOTS
import com.example.rhythmbox.core.Chord
import com.example.rhythmbox.core.ChordProgressions
import com.example.rhythmbox.core.ChordQuality
import com.example.rhythmbox.core.ChordSuggester
import com.example.rhythmbox.core.DrumKit
import com.example.rhythmbox.core.DrumSynth
import com.example.rhythmbox.core.Instrument
import com.example.rhythmbox.core.MelodyGenerator
import com.example.rhythmbox.core.MusicKey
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
import com.example.rhythmbox.core.Voicing
import com.example.rhythmbox.core.chordSlotOf
import com.example.rhythmbox.core.chordStepOf
import com.example.rhythmbox.core.secondsPerStep
import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.HTMLSelectElement
import org.w3c.dom.events.Event
import org.w3c.dom.pointerevents.PointerEvent
import kotlin.random.Random

/**
 * 「パターン」画面（Android 版の Sequencer 画面に相当）と、その譜面だけを
 * [LeadRoll] に差し替えた「リード」画面（[showLead]）。段階的に機能を
 * 増やしている途中で、今はドラム・コード・ベースの打ち込みグリッド、
 * 再生、ランダム生成、強弱・ミュート、パターン A〜H の切り替え、帯での
 * コード配置、ミキサー、曲の保存、複数小節のパターン、進行の一括配置、
 * 元に戻す、クリア、コピー、ハネ、リードの打ち込みと自動生成が使える（第 12 段）。
 *
 * 打ち込み・和音・テンポ・ミキサーの設定は、すべて [SongStore] の開いている曲に
 * 直接書く。変えれば勝手に保存される。
 *
 * 切り替えは本家と同じく、再生中でもその場で行い、再生位置は引き継ぐ。
 * 打ち込みとコードはパターンごと、ミキサーの設定は全パターン共通。
 *
 * 強弱は右クリックか長押しでマスごとに 普通→強→弱→普通 と
 * 巡回する（[Pattern.cycleLevelAt]、本家の長押しと同じ）。
 *
 * 音量・定位・ミュート・残響は [MixerGraph] のノードが受け持つ。ミュート中も
 * 音は流し続けて出口で絞るので、解除したら途中からでもすぐ聞こえる（本家と同じ）。
 *
 * ランダム生成は [SongEditor.drawRhythm]（本家と同じ、曲の状態に依存しない
 * 関数）をそのまま使う。ドラムだけでなく CHD/BAS 行の打点も作られ、
 * [Pattern.withRhythmOf] が全行をまとめて置き換える。
 *
 * コードはパターンごとの和音が基本で、帯（8 分音符ごとの枠）に置くと、
 * そこから次に置いた枠か小節の終わりまで差し替わる。何がいつ鳴るかは
 * 本家と同じ [PlaybackPlan] に決めさせる。帯は「何の和音か」だけを決め、
 * いつ鳴るかは CHD 行の打点のまま。
 *
 * グリッドと帯には、パターンの中の 1 小節（[bar]）だけを出す。再生中は鳴って
 * いる小節に付いていき、自分で小節を選ぶか何かを書き換えたら、そこに留まる。
 *
 * 打ち込み・和音・小節の変更は [edit] を通し、1 手ずつ戻せる。本家は曲ごと
 * 巻き戻すが、ここではミキサーやテンポを巻き込まない。
 *
 * 決まった長さ（1〜8 小節）のループなので、鑑賞モードのような先読みは不要。
 * 鳴らす音（[ToneNote]）は、打ち込みや設定を変えたときに**再生中の
 * コールバックの外**で用意しておき（[prepareNotes]）、ステップごとの
 * コールバックは用意済みのものを鳴らすだけに専念させる。
 */
object SequencerScreen {
    private const val LONG_PRESS_MS = 450

    /** 何手まで戻せるか。変えていない部分は使い回されるので、多くても場所を取らない。 */
    private const val MAX_UNDO = 100

    /** 試聴の長さ（秒）。 */
    private const val PREVIEW_SECONDS = 0.6

    /** 試聴を予約する先（秒）。今すぐにすると、準備のあいだに頭が欠けることがある。 */
    private const val PREVIEW_DELAY_SECONDS = 0.04

    /** リードの波形を先に用意しておく高さ（ピアノロールに出る範囲）。 */
    private val LEAD_RANGE = MelodyGenerator.LOWEST_MIDI..MelodyGenerator.HIGHEST_MIDI

    /** 停止したとき、伸びている和音とベースを消すまでの速さ（秒）。 */
    private const val STOP_FADE_SECONDS = 0.08

    private val sampleRate = PlaybackEngine.DEFAULT_SAMPLE_RATE

    private val qualityChoices = listOf(
        ChordQuality.MAJOR to "メジャー",
        ChordQuality.MINOR to "マイナー",
        ChordQuality.SEVENTH to "セブンス",
        ChordQuality.MINOR_SEVENTH to "マイナーセブンス",
        ChordQuality.MAJOR_SEVENTH to "メジャーセブンス",
        ChordQuality.SUS4 to "サスフォー",
        ChordQuality.DIMINISHED to "ディミニッシュ",
    ).let { named ->
        // 読み込んだ曲は、ここに無い種類の和音も使う。
        named + (ChordQuality.entries - named.map { it.first }.toSet()).map { it to it.suffix }
    }

    private val patterns: List<Pattern> get() = SongStore.song.patterns
    private var selected = 0

    /** グリッドに出している、パターンの中の小節。 */
    private var bar = 0

    /** 選んでいるパターンの再生プラン。どの小節のどこで何の和音が鳴るかを引く。 */
    private var plan = PlaybackPlan(emptyList(), emptyList())

    /** 選んでいるパターン。 */
    private var pattern: Pattern
        get() = patterns[selected]
        set(value) = edit { it.withPattern(selected, value) }

    /**
     * 帯に何も置いていないときに、この小節で鳴る和音。
     *
     * 本家と同じく、曲構成で使っているパターンならそのブロックの小節ごとの和音、
     * 使っていなければパターンの和音（全小節で共通）になる。
     */
    private var chord: Chord
        get() = plan.barAt(bar).chord
        set(value) = edit { song ->
            val block = blockOf(song)
            if (block == null) {
                song.withPatternChord(selected, value)
            } else {
                val fallback = song.patternChord(selected)
                // ブロックより長いパターンでも小節ごとに変えられるよう、足りないぶんを埋めておく。
                val size = maxOf(block.repeat, block.chords.size, pattern.barCount)
                val chords = List(size) { if (it == bar) value else block.chordAt(it, fallback) }
                song.copy(arrangement = song.arrangement.map { if (it === block) it.copy(chords = chords) else it })
            }
        }

    /** 選んでいるパターンの和音を決めている、曲構成のブロック（[PlaybackPlan.single] と同じ選び方）。 */
    private fun blockOf(song: Song) = song.arrangement.firstOrNull { it.patternIndex == selected }

    /** 書き換える前の曲と、そのとき開いていた所。 */
    private class Snapshot(val song: Song, val selected: Int, val bar: Int, val lead: Boolean)

    private val undoStack = ArrayDeque<Snapshot>()

    /** 選んでいるパターンの中身か和音を書き換える。何も変わらなければ、戻す対象にもしない。 */
    private fun edit(change: (Song) -> Song) {
        val before = SongStore.song
        val after = change(before)
        if (withContentOf(before, after) == before) return
        undoStack.addLast(Snapshot(before, selected, bar, lead))
        if (undoStack.size > MAX_UNDO) undoStack.removeFirst()
        SongStore.update { after }
    }

    /** 1 手戻して、変わった所を開く。 */
    private fun undo() {
        val last = undoStack.removeLastOrNull() ?: return
        SongStore.update { withContentOf(it, last.song) }
        selected = last.selected
        bar = last.bar
        onEdited()
        redrawGrid()
        if (lead != last.lead) showScreen(if (last.lead) "lead" else "pattern")
        roll.scrollToNotes(plan, bar)
    }

    /** [song] の打ち込みと和音だけを [source] のものにする（音の設定と曲名はそのまま）。 */
    private fun withContentOf(song: Song, source: Song): Song = song.copy(
        patterns = source.patterns,
        patternChords = source.patternChords,
        arrangement = source.arrangement,
    )

    private val bpm: Int get() = SongStore.song.bpm

    private var ctx: dynamic = null
    private var transport: dynamic = null
    private var scheduleId: dynamic = null
    private var graph: MixerGraph? = null
    private var tones: TonePlayer? = null

    /** 変換済みのドラム。もう一方のキットは、選ばれてから少しずつ用意する。 */
    private val drumKits = mutableMapOf<DrumKit, List<dynamic>>()

    /** パターンごとに、小節の順で並べた用意済みの音。 */
    private val prepared = MutableList(Song.PATTERN_COUNT) { emptyList<BarNotes>() }

    /** [prepared] を用意したときのパターン。選んでいないものが書き換わったら気付けるように。 */
    private val preparedFrom = MutableList<Pattern?>(Song.PATTERN_COUNT) { null }

    /** 止め合う組ごとに、最後に鳴らしたドラム。 */
    private val ringingDrums = mutableMapOf<Voice, dynamic>()

    /** 今回の再生の和音・ベース・リードが通る所。停止したらここを絞る。 */
    private var chordOut: dynamic = null
    private var bassOut: dynamic = null
    private var leadOut: dynamic = null

    /** 最後に鳴らしたリード。まだ伸びていれば、次の音で離す。 */
    private var ringingLead: RingingLead? = null

    private class RingingLead(val out: dynamic, val released: Double, val release: Double)

    private var playing = false
    private var playBar = 0
    private var playStep = 0

    /** 鳴っている小節を画面に出し続けるか（本人の設定）。 */
    private var follow = true

    /** 自分で小節を選んだか書き換えたので、次に再生するまで付いていかない。 */
    private var followSuspended = false
    private val following get() = follow && !followSuspended

    /** マスを押している最中。指の下で小節が入れ替わらないようにする。 */
    private var pressing = false

    private val rowViews = mutableMapOf<Int, Pair<HTMLElement, HTMLButtonElement>>()
    private lateinit var cells: List<List<HTMLElement>>
    private lateinit var tabs: List<HTMLButtonElement>
    private lateinit var chordSlots: List<HTMLElement>
    private lateinit var barTabs: List<HTMLButtonElement>
    private lateinit var roll: LeadRoll

    /** 譜面にリードを出しているか。 */
    private var lead = false

    /** 曲の調。リードの色分けと、コードや旋律の候補に使う。 */
    private var key = MusicKey(0)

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
            // 行の番号は、ミキサーのトラック番号と同じ並び（コードとベースはドラムの後ろ）。
            muteButton.addEventListener("click", { MixerDialog.toggleMute(row) })
            rowViews[row] = rowDiv to muteButton
            rowDiv.appendChild(muteButton)

            val rowCells = mutableListOf<HTMLElement>()
            for (step in 0 until STEPS_PER_BAR) {
                val cell = document.createElement("div") as HTMLElement
                bindCell(
                    cell,
                    onTap = {
                        pattern = pattern.toggleAt(bar, row, step)
                        cell.className = seqCellClass(pattern.at(bar), row, step)
                        onEdited()
                    },
                    onLongPress = {
                        pattern = pattern.cycleLevelAt(bar, row, step)
                        cell.className = seqCellClass(pattern.at(bar), row, step)
                        onEdited()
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

        val tabBar = byId<HTMLElement>("seq-patterns")
        tabs = patterns.mapIndexed { index, item ->
            val tab = document.createElement("button") as HTMLButtonElement
            tab.type = "button"
            tab.textContent = item.name
            tab.addEventListener("click", {
                selected = index
                bar = 0
                showSelectedPattern()
            })
            tabBar.appendChild(tab)
            tab
        }
        initBars()
        initLead()

        fun onChordChange() {
            chord = Chord(root = chordRootSelect.value.toInt(), quality = ChordQuality.valueOf(chordQualitySelect.value))
            onEdited()
        }
        chordRootSelect.addEventListener("change", { onChordChange() })
        chordQualitySelect.addEventListener("change", { onChordChange() })
        MixerDialog.init(
            onLevels = {
                redrawMutes()
                graph?.apply(MixerDialog.song)
            },
            onSound = {
                prepareLeadWaves(thenRefresh = true)
                if (ctx != null) prepareKit(MixerDialog.song.drumKit)
            },
        )

        val styleSelect = byId<HTMLSelectElement>("seq-rhythm-style")
        styleSelect.setOptions(listOf("auto" to "おまかせ") + RhythmStyle.entries.map { it.name to it.label })
        val scopeSelect = byId<HTMLSelectElement>("seq-rhythm-scope")
        val randomizeButton = byId<HTMLButtonElement>("seq-randomize")
        randomizeButton.onclick = {
            val style = styleSelect.value.takeUnless { it == "auto" }?.let { RhythmStyle.valueOf(it) }
            val target = bar.takeIf { scopeSelect.value == "bar" }
            edit { SongEditor.withGeneratedRhythm(it, listOf(selected), target, style, Random) }
            onEdited()
            redrawGrid()
        }

        byId<HTMLButtonElement>("seq-undo").onclick = { undo() }
        byId<HTMLButtonElement>("seq-clear-bar").onclick = {
            pattern = pattern.withRhythmAt(bar, Pattern.empty(pattern.name))
            onEdited()
            redrawGrid()
        }
        byId<HTMLButtonElement>("seq-clear").onclick = { clearPattern() }
        initCopy()

        val button = byId<HTMLButtonElement>("seq-toggle")
        val bpmInput = byId<HTMLInputElement>("seq-bpm")
        button.onclick = {
            if (playing) {
                stopPlayback()
            } else {
                startPlayback()
            }
        }
        bpmInput.addEventListener("change", {
            val entered = bpmInput.value.toIntOrNull()
            if (entered != null) SongStore.update { it.copy(bpm = entered.coerceIn(Song.MIN_BPM, Song.MAX_BPM)) }
            showSong()
        })

        SongStore.onOpened = {
            if (playing) stopPlayback()
            selected = 0
            bar = 0
            undoStack.clear()
            showSong()
        }
        SongStore.onChangedElsewhere = {
            // 戻すと、別のタブでの変更まで消してしまう。
            undoStack.clear()
            showSong()
        }
        showSong()
    }

    /** 開いている曲の内容を、画面と音の両方に行き渡らせる。 */
    private fun showSong() {
        SongsDialog.showName()
        byId<HTMLInputElement>("seq-bpm").value = bpm.toString()
        MixerDialog.refresh()
        redrawMutes()
        showSelectedPattern()
        val t = transport
        if (t != null) t.bpm.value = bpm
        graph?.apply(MixerDialog.song)
        prepareAllNotes()
        if (ctx != null) prepareKit(MixerDialog.song.drumKit)
    }

    private fun showSelectedPattern() {
        refreshPlan()
        redrawTabs()
        showBar(bar)
        roll.scrollToNotes(plan, bar)
    }

    private fun refreshPlan() {
        val song = SongStore.song
        plan = PlaybackPlan.single(song, selected)
        key = song.key ?: ChordSuggester.detectKey(SongEditor.chords(song))
    }

    /** 譜面をリードと打ち込みで切り替える。再生・パターン・小節はそのまま。 */
    fun showLead(on: Boolean) {
        lead = on
        byId<HTMLElement>("screen-pattern").classList.toggle("lead", on)
        byId<HTMLElement>("seq-heading").textContent = if (on) "リード" else "パターン"
        redrawRoll()
        roll.scrollToNotes(plan, bar)
    }

    private fun initLead() {
        val hold = byId<HTMLSelectElement>("lead-hold")
        roll = LeadRoll(
            ::bindCell,
            onTap = { step, midi ->
                val next = if (pattern.leadAt(bar, step) == midi) Pattern.REST else midi
                pattern = withLeadBars(pattern).withLead(bar, step, next)
                onEdited()
                if (next != Pattern.REST && !playing) previewLead(midi)
            },
            onHold = { step ->
                pattern = withLeadBars(pattern).let {
                    if (hold.value == "level") it.cycleLeadLevel(bar, step) else stretched(it, step)
                }
                onEdited()
            },
            onKey = ::previewLead,
        )
        val mute = byId<HTMLButtonElement>("lead-mute")
        val track = Instrument.LEAD.trackIndex
        mute.textContent = Instrument.LEAD.shortLabel
        mute.onclick = { MixerDialog.toggleMute(track) }
        rowViews[track] = byId<HTMLElement>("lead-head") to mute

        val scope = byId<HTMLSelectElement>("lead-scope")
        byId<HTMLButtonElement>("lead-randomize").onclick = {
            edit { song ->
                when (scope.value) {
                    "bar" -> withMelody(song, selected, bar)
                    "all" -> SongEditor.usedPatterns(song, selected).fold(song) { acc, index -> withMelody(acc, index) }
                    else -> withMelody(song, selected)
                }
            }
            onEdited()
            roll.scrollToNotes(plan, bar)
        }
        byId<HTMLButtonElement>("lead-clear-bar").onclick = {
            pattern = withLeadBars(pattern).clearLead(bar)
            onEdited()
        }
        byId<HTMLButtonElement>("lead-clear").onclick = {
            val rhythm = pattern.clearAllLeads()
            pattern = withLeadBars(rhythm)
            bar = bar.coerceAtMost(rhythm.barCount - 1)
            onEdited()
            redrawGrid()
        }
    }

    /**
     * 旋律を [bars] 小節ぶん持たせる。打ち込みより短い旋律は繰り返して鳴るので、
     * そのまま 1 か所を書き換えると、ほかの小節まで変わってしまう。
     */
    private fun withLeadBars(pattern: Pattern, bars: Int = pattern.barCount): Pattern {
        val now = pattern.leadBars
        if (now.size == bars) return pattern
        // core の withLeads は、増えた小節の強弱を写さない。
        fun repeated(masks: List<Int>) =
            if (masks.isEmpty()) masks else List(bars) { masks.getOrElse(it.mod(now.size)) { 0 } }
        return pattern.withLeads(List(bars) { now[it.mod(now.size)] })
            .copy(leadAccents = repeated(pattern.leadAccents), leadGhosts = repeated(pattern.leadGhosts))
    }

    /** [step] の手前の音をそこまで伸ばす。音そのものなら、伸ばしたぶんを元に戻す（本家と同じ）。 */
    private fun stretched(pattern: Pattern, step: Int): Pattern {
        val head = pattern.stretchTarget(bar, step)
        if (head < 0) return pattern
        val until = if (head == step) head + pattern.tieRun(bar, head) else step
        return pattern.withLeadTie(bar, head, until)
    }

    /**
     * パターン [index] の旋律を作り直した曲。[only] を渡すと、その小節だけにする。
     *
     * 長さと繋ぎ方は本家と同じ（曲構成で繰り返すパターンは、その小節数ぶん作る）。
     * 本家と違い、小節の途中に置いた和音にも合わせる。
     */
    private fun withMelody(song: Song, index: Int, only: Int? = null): Song {
        val before = song.pattern(index)
        val repeat = song.arrangement.firstOrNull { it.patternIndex == index }?.repeat ?: 1
        val bars = if (only != null) before.barCount else maxOf(before.barCount, repeat).coerceAtMost(Pattern.MAX_BARS)
        val whole = withLeadBars(before, bars)
        val chords = PlaybackPlan.single(song.withPattern(index, whole), index)
        val written = if (only != null) listOf(only) else (0 until bars).toList()
        val leads = MelodyGenerator.generateBars(
            chords = written.map { chords.chordAt(it) },
            key = key,
            random = Random,
            previous = when {
                only != null -> whole.leadBars.getOrNull(only - 1)
                index > 0 -> song.pattern(index - 1).leadBars.lastOrNull()
                else -> null
            },
            chordChanges = written.map { at ->
                val step = chords.nextChangeStepAt(at, 0)
                if (step < STEPS_PER_BAR) MelodyGenerator.ChordChange(chords.chordAt(at, step), step) else null
            },
        )
        // 前の旋律に付けた強弱が、新しい音に残らないよう、消してから書く。
        val melody = written.foldIndexed(whole) { at, acc, line ->
            acc.clearLead(line).let { it.withLeads(it.leadBars.toMutableList().apply { set(line, leads[at]) }) }
        }
        return song.withPattern(index, melody)
    }

    private fun previewLead(midi: Int) {
        withAudio {
            val gate = (sampleRate * PREVIEW_SECONDS).toLong()
            val note = tones!!.note(Instrument.LEAD, midi, timbreOf(Instrument.LEAD), gate, 1f)
            playLead(note, (ctx.currentTime as Double) + PREVIEW_DELAY_SECONDS, graph!!.input(Instrument.LEAD.trackIndex))
        }
    }

    /** リードは単音。前の音がまだ伸びていたら、離してから鳴らす（本家と同じ）。 */
    private fun playLead(note: ToneNote, time: Double, destination: dynamic) {
        val previous = ringingLead
        if (previous != null && previous.released > time) previous.out.gain.setTargetAtTime(0.0, time, previous.release)
        val out = ctx.createGain()
        out.connect(destination)
        tones!!.play(note, time, out)
        ringingLead = RingingLead(out, time + note.gateSeconds, note.timbre.release)
    }

    private fun redrawRoll() {
        if (!lead) return
        roll.draw(plan, bar, key)
        byId<HTMLElement>("lead-key").textContent = "暗＝キー ${key.name} の外"
    }

    /** パターンの [index] 小節目を画面に出す。 */
    private fun showBar(index: Int) {
        bar = index.coerceIn(0, plan.barCount - 1)
        redrawGrid()
        redrawBars()
        redrawChords()
    }

    /** 小節を選ぶ帯。＋ / − がパターンの長さそのものを変える。 */
    private fun initBars() {
        val bars = byId<HTMLElement>("seq-bars")
        val more = byId<HTMLButtonElement>("seq-bar-add")
        barTabs = List(Pattern.MAX_BARS) { index ->
            val tab = document.createElement("button") as HTMLButtonElement
            tab.type = "button"
            tab.appendChild(document.createElement("span").also { it.textContent = "${index + 1}" })
            tab.appendChild(document.createElement("small"))
            tab.addEventListener("click", {
                suspendFollow()
                showBar(index)
            })
            bars.insertBefore(tab, more)
            tab
        }
        more.onclick = { resize(pattern.barCount + 1) }
        byId<HTMLButtonElement>("seq-bar-remove").onclick = { resize(pattern.barCount - 1) }
        byId<HTMLButtonElement>("seq-follow").onclick = {
            follow = !following
            followSuspended = false
            redrawBars()
        }
    }

    private fun resize(count: Int) {
        pattern = withLeadBars(pattern, count).withBarCount(count)
        bar = bar.coerceAtMost(count - 1)
        onEdited()
        redrawGrid()
    }

    /** 打ち込みを消して 1 小節に戻す。リードも消えるが、この画面には出ていないので先に知らせる。 */
    private fun clearPattern() {
        val question = "パターン ${pattern.name} には、リード画面で作った旋律も入っています。一緒に消しますか？"
        if (pattern.leadNoteCount() > 0 && !window.confirm(question)) return
        pattern = pattern.cleared()
        bar = 0
        onEdited()
        redrawGrid()
    }

    private fun initCopy() {
        val dialog = byId<HTMLElement>("copy-dialog")
        val targets = byId<HTMLElement>("copy-targets")
        byId<HTMLButtonElement>("seq-copy").onclick = {
            byId<HTMLElement>("copy-title").textContent = "パターン ${pattern.name} のコピー先"
            targets.innerHTML = ""
            patterns.forEachIndexed { index, item ->
                val button = document.createElement("button") as HTMLButtonElement
                button.type = "button"
                button.className = "seq-tab" + (if (item.isEmpty()) "" else " filled")
                button.textContent = item.name
                button.disabled = index == selected
                button.onclick = {
                    dialog.asDynamic().close()
                    copyTo(index)
                }
                targets.appendChild(button)
            }
            dialog.asDynamic().showModal()
        }
        byId<HTMLButtonElement>("copy-cancel").onclick = { dialog.asDynamic().close() }
        // 中身は子要素が覆っているので、dialog 自身へのクリックは枠の外（背景）だけ。
        dialog.addEventListener("click", { e: Event -> if (e.target == dialog) dialog.asDynamic().close() })
    }

    /**
     * 選んでいるパターンを [target] へ写して、写した先を開く。
     *
     * 本家が写すのはパターンの和音までで、曲構成の和音で鳴っているパターンは、写した先で
     * 響きが変わる。ここでは、写した先で違う和音になる小節の頭にコードを置いて揃える。
     */
    private fun copyTo(target: Int) {
        val source = pattern
        val chords = plan.bars.map { it.chord }
        // 「戻す」で開くのは、変わったほう（写した先）。
        selected = target
        bar = 0
        edit { song ->
            val copied = song
                .withPattern(target, source.copy(name = song.pattern(target).name))
                .withPatternChord(target, chords.first())
            val there = PlaybackPlan.single(copied, target).bars.map { it.chord }
            val matched = chords.indices.fold(copied.pattern(target)) { acc, at ->
                val same = there[at] == chords[at] || acc.chordSlotAt(at, 0) != null
                if (same) acc else acc.withChordAt(at, 0, chords[at])
            }
            copied.withPattern(target, matched)
        }
        onEdited()
        redrawGrid()
    }

    private fun suspendFollow() {
        if (playing) followSuspended = true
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
            pressing = true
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
            cell.addEventListener(type, {
                pressing = false
                cancelTimer()
            })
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

    private fun openChordPicker(slot: Int) {
        // 選んでいる間に、画面の小節が先へ進まないようにする。
        suspendFollow()
        redrawBars()
        val step = chordStepOf(slot)
        val placed = pattern.chordSlotAt(bar, slot)
        val before = when {
            step > 0 -> plan.chordAt(bar, step - 1)
            bar > 0 -> plan.chordAt(bar - 1, STEPS_PER_BAR - 1)
            else -> null
        }
        ChordPicker.open(
            title = (if (plan.barCount > 1) "${bar + 1} 小節目・" else "") + "${slot / 2 + 1} 拍目" + (if (slot % 2 == 1) "の裏" else ""),
            suggestionTitle = (before?.let { "${it.name} のつぎに合うコード" } ?: "このキーでよく使うコード") + "（${key.name}）",
            current = placed ?: plan.chordAt(bar, step),
            removable = placed != null,
            suggestions = ChordSuggester.suggest(before, key),
            onPreview = ::previewChord,
            onPick = {
                pattern = pattern.withChordAt(bar, step, it)
                onEdited()
            },
            onRemove = { removeChord(slot) },
            progressions = { ChordProgressions.seeds(key) },
            barsLeft = plan.barCount - bar,
            onProgression = ::placeProgression,
            onClearAll = {
                pattern = pattern.withoutChords()
                onEdited()
            }.takeIf { pattern.hasChords },
        )
    }

    /**
     * 進行をまるごと置く。[overBars] なら開いている小節から 1 小節に 1 つずつ、
     * そうでなければ開いている小節の中に等間隔で。通り道に前から置いてあった
     * コードは外す（残すと、名前どおりの流れに鳴らない。本家と同じ）。
     */
    private fun placeProgression(chords: List<Chord>, overBars: Boolean) {
        pattern = if (overBars) {
            ChordProgressions.overBars(chords, bar, pattern.barCount).fold(pattern) { acc, at ->
                acc.withoutChordsAt(at.bar).withChordAt(at.bar, 0, at.chord)
            }
        } else {
            ChordProgressions.spread(chords).fold(pattern.withoutChordsAt(bar)) { acc, at ->
                acc.withChordAt(bar, chordStepOf(at.slot), at.chord)
            }
        }
        onEdited()
    }

    private fun removeChord(slot: Int) {
        pattern = pattern.withoutChordAt(bar, chordStepOf(slot))
        onEdited()
    }

    private fun previewChord(chord: Chord) {
        withAudio {
            val mix = MixerDialog.song
            val timbre = timbreOf(Instrument.CHORD)
            // 前の和音が無いので転回形は選び直さず、低いルートだけ設定に合わせる（本家と同じ）。
            val low = mix.chordVoicing.lowRoot && !mix.chordStyle.chipArpeggio
            val voicing = (if (low) listOf(Voicing.lowRoot(chord)) else emptyList()) + chord.voicing()
            val gate = (sampleRate * PREVIEW_SECONDS).toLong()
            val player = tones!!
            val notes = voicing.map { player.note(Instrument.CHORD, it, timbre, gate, 1f) }
            val start = (ctx.currentTime as Double) + PREVIEW_DELAY_SECONDS
            for (note in notes) player.play(note, start, graph!!.input(ROW_CHORD))
        }
    }

    private fun redrawMutes() {
        for ((row, view) in rowViews) {
            val muted = MixerDialog.isMuted(row)
            view.first.classList.toggle("muted", muted)
            view.second.setAttribute("aria-pressed", muted.toString())
        }
    }

    /** 帯を描き直す。置いていない枠には、そこで実際に鳴る和音を薄く出す。 */
    private fun redrawChords() {
        val perBar = plan.barCount > 1 && blockOf(SongStore.song) != null
        byId<HTMLElement>("seq-chord-label").textContent = if (perBar) "${bar + 1} 小節目のコード" else "基本のコード"
        byId<HTMLSelectElement>("seq-chord-root").value = chord.root.toString()
        byId<HTMLSelectElement>("seq-chord-quality").value = chord.quality.name
        chordSlots.forEachIndexed { slot, cell ->
            val placed = pattern.chordSlotAt(bar, slot)
            val name = (placed ?: plan.chordAt(bar, chordStepOf(slot))).name
            cell.className = "seq-chord" + (if (slot % 2 == 0) " beat" else "") + (if (placed != null) " on" else "") +
                (if (name.length > 4) " long" else "")
            cell.textContent = name
            cell.title = name
        }
        redrawRoll()
    }

    /** 選んでいるパターンを書き換えたあと。グリッドのマスは、書き換えた側で描き直す。 */
    private fun onEdited() {
        suspendFollow()
        refreshPlan()
        if (ctx != null) {
            // 元に戻したときや、旋律を全パターンに作ったときは、ほかのパターンも変わっている。
            for (index in patterns.indices) {
                if (index == selected || patterns[index] !== preparedFrom[index]) prepareNotes(index)
            }
        }
        redrawTabs()
        redrawBars()
        redrawChords()
    }

    private fun redrawBars() {
        val count = plan.barCount
        barTabs.forEachIndexed { index, tab ->
            tab.className = "seq-bar" +
                (if (index >= count) " hidden" else "") +
                (if (index == bar) " active" else "") +
                (if (playing && index == playBar) " playing" else "")
            tab.setAttribute("aria-pressed", (index == bar).toString())
            if (index < count) {
                val name = plan.chordAt(index).name
                tab.lastElementChild!!.textContent = name
                tab.setAttribute("aria-label", "${index + 1} 小節目（$name）")
            }
        }
        byId<HTMLElement>("seq-bars").classList.toggle("many", count > 4)
        byId<HTMLButtonElement>("seq-bar-add").disabled = count >= Pattern.MAX_BARS
        byId<HTMLButtonElement>("seq-bar-remove").disabled = count <= 1
        for (id in listOf("seq-clear-bar", "lead-clear-bar")) byId<HTMLElement>(id).classList.toggle("hidden", count <= 1)
        val button = byId<HTMLButtonElement>("seq-follow")
        button.classList.toggle("hidden", count <= 1)
        button.setAttribute("aria-pressed", following.toString())
    }

    private fun redrawTabs() {
        tabs.forEachIndexed { index, tab ->
            tab.className = "seq-tab" +
                (if (index == selected) " active" else "") +
                (if (!patterns[index].isEmpty()) " filled" else "")
            tab.setAttribute("aria-pressed", (index == selected).toString())
        }
        byId<HTMLButtonElement>("seq-undo").disabled = undoStack.isEmpty()
    }

    /** パターンの中身をグリッド全体に描き直す（ランダム生成や切り替えのあと）。 */
    private fun redrawGrid() {
        val grid = pattern.at(bar)
        for ((row, _) in rows) {
            for (step in 0 until STEPS_PER_BAR) {
                cells[row][step].className = seqCellClass(grid, row, step)
            }
        }
    }

    private fun seqCellClass(grid: Pattern, row: Int, step: Int): String {
        val on = grid.isOn(row, step)
        val level = grid.levelAt(row, step)
        val classes = StringBuilder("seq-cell")
        if (step % 4 == 0) classes.append(" beat")
        if (row >= ROW_CHORD) classes.append(" melodic")
        if (on) classes.append(" on")
        if (level == Pattern.Level.GHOST) classes.append(" ghost")
        if (level == Pattern.Level.ACCENT) classes.append(" accent")
        return classes.toString()
    }

    /**
     * ドラムを 1 発鳴らす。本家と同じく、打点の位置で高さをわずかに揺らし、
     * 同じ音色の前の音は止める（ハイハットはクローズドとオープンで止め合う）。
     */
    private fun playDrum(buffer: dynamic, grid: Pattern, voice: Voice, time: Double, destination: dynamic) {
        val source = ctx.createBufferSource()
        source.buffer = buffer
        source.playbackRate.value = PlaybackEngine.drumRateAt(playBar, playStep, voice.ordinal)
        val gainNode = ctx.createGain()
        gainNode.gain.value = grid.levelAt(voice.ordinal, playStep).gain
        source.connect(gainNode)
        gainNode.connect(destination)
        val group = if (voice == Voice.OPEN_HAT) Voice.CLOSED_HAT else voice
        val previous = ringingDrums[group]
        if (previous != null) previous.stop(time)
        source.start(time)
        ringingDrums[group] = source
    }

    /**
     * [kit] を 1 音色ずつ用意する。再生中にキットを替えても音が途切れないよう
     * 小分けにして、揃うまでは今までのキットで鳴らし続ける。
     */
    private fun prepareKit(kit: DrumKit) {
        if (kit in drumKits) return
        val buffers = mutableListOf<dynamic>()
        fun next() {
            buffers.add(drumBuffer(kit, Voice.entries[buffers.size]))
            if (buffers.size < Voice.entries.size) window.setTimeout(::next, 0) else drumKits[kit] = buffers
        }
        next()
    }

    private fun drumBuffer(kit: DrumKit, voice: Voice): dynamic =
        toAudioBuffer(ctx, DrumSynth.render(voice, sampleRate, kit), sampleRate, channels = 1)

    /** 1 小節ぶんの打ち込みと、ステップごとに鳴らすコード・ベース・リードの音。 */
    private class BarNotes(
        val grid: Pattern,
        val chord: Map<Int, List<ToneNote>>,
        val bass: Map<Int, ToneNote>,
        val lead: Map<Int, ToneNote>,
    )

    /**
     * 全パターンぶんを用意し直す（再生開始時と、全パターンに効く設定の変更時）。
     * 先に用意しておくことで、再生中の A〜H 切り替えでは計算が走らない。
     */
    private fun prepareAllNotes() {
        if (ctx == null) return
        for (index in patterns.indices) prepareNotes(index)
    }

    /** リードの波形を裏で用意している最中か。[refreshAfter] なら、揃ったところで全部の音を作り直す。 */
    private var preparingLead = false
    private var refreshAfter = false

    /**
     * リードで使う高さの波形を、1 つずつ用意する。旋律を作ったり音色を替えたり
     * したときにまとめて計算すると、遅い端末では再生中の音が遅れるため。
     * 揃うまでは、今までの音色で鳴らし続ける。
     */
    private fun prepareLeadWaves(thenRefresh: Boolean) {
        if (ctx == null) return
        refreshAfter = refreshAfter || thenRefresh
        if (preparingLead) return
        preparingLead = true
        fun next() {
            val timbre = timbreOf(Instrument.LEAD)
            val player = tones!!
            val midi = LEAD_RANGE.firstOrNull { !player.hasWave(Instrument.LEAD, it, timbre) }
            if (midi != null) {
                player.waveOf(Instrument.LEAD, midi, timbre)
                window.setTimeout(::next, 0)
                return
            }
            preparingLead = false
            if (refreshAfter) prepareAllNotes()
            refreshAfter = false
        }
        next()
    }

    private fun prepareNotes(index: Int) {
        prepared[index] = notesOf(PlaybackPlan.single(SongStore.song, index))
        preparedFrom[index] = patterns[index]
    }

    /** 「音色」「伸び」「揺れ」を反映した音色。揺れるのはリードだけ。 */
    private fun timbreOf(instrument: Instrument): ToneSynth.Timbre {
        val mix = MixerDialog.song
        return with(ToneSynth) {
            val base = timbre(instrument, mix.leadVoice, mix.soundSet).withHold(mix.track(instrument.trackIndex).hold)
            if (instrument == Instrument.LEAD) base.withVibrato(mix.leadVibrato) else base
        }
    }

    private fun notesOf(plan: PlaybackPlan): List<BarNotes> = List(plan.barCount) { barNotesOf(plan, it) }

    /** 何を鳴らすかは [PlaybackEngine] の fireStep と同じ決め方。 */
    private fun barNotesOf(plan: PlaybackPlan, bar: Int): BarNotes {
        val mix = MixerDialog.song
        val player = tones!!
        val pattern = plan.patternAt(bar)
        val chordTimbre = timbreOf(Instrument.CHORD)
        val bassTimbre = timbreOf(Instrument.BASS)
        val chordNotes = mutableMapOf<Int, List<ToneNote>>()
        val bassNotes = mutableMapOf<Int, ToneNote>()
        val leadTimbre = timbreOf(Instrument.LEAD)
        val leadNotes = mutableMapOf<Int, ToneNote>()
        val leadBar = plan.patternBarAt(bar)
        for (step in 0 until STEPS_PER_BAR) {
            if (pattern.isOn(ROW_CHORD, step)) {
                val gate = PlaybackEngine.holdFrames(
                    pattern.nextHit(ROW_CHORD, step) - step, chordTimbre.maxGateSteps, bpm, sampleRate,
                )
                val velocity = pattern.levelAt(ROW_CHORD, step).gain
                val voicing = voicingAt(plan, bar, step)
                chordNotes[step] = if (mix.chordStyle.chipArpeggio) {
                    listOf(player.arpeggio(voicing, mix.arpeggioSpeed.ticks, chordTimbre, gate, velocity))
                } else {
                    mix.chordStyle.notesAt(voicing, pattern.hitIndex(ROW_CHORD, step))
                        .map { player.note(Instrument.CHORD, it, chordTimbre, gate, velocity) }
                }
            }
            if (pattern.isOn(ROW_BASS, step)) {
                val nextHit = pattern.nextHit(ROW_BASS, step)
                val midi = Bassline.noteAt(
                    chord = plan.chordAt(bar, step),
                    next = plan.nextChordAt(bar, step),
                    hitIndex = pattern.hitIndex(ROW_BASS, step),
                    last = nextHit >= plan.nextChangeStepAt(bar, step),
                    style = mix.bassStyle,
                )
                val gate = PlaybackEngine.holdFrames(nextHit - step, bassTimbre.maxGateSteps, bpm, sampleRate)
                bassNotes[step] =
                    player.note(Instrument.BASS, midi, bassTimbre, gate, pattern.levelAt(ROW_BASS, step).gain)
            }
            val leadMidi = pattern.leadAt(leadBar, step)
            if (Pattern.isNote(leadMidi)) {
                val gate = RealtimeNotes.leadHoldFrames(plan, bar, step, leadTimbre, bpm, sampleRate)
                leadNotes[step] =
                    player.note(Instrument.LEAD, leadMidi, leadTimbre, gate, pattern.leadLevelAt(leadBar, step).gain)
            }
        }
        return BarNotes(pattern, chordNotes, bassNotes, leadNotes)
    }

    /** 「積み方」を反映した和音の音。高速アルペジオには低いルートを足さない（本家と同じ）。 */
    private fun voicingAt(plan: PlaybackPlan, bar: Int, step: Int): List<Int> {
        val mix = MixerDialog.song
        val chord = plan.chordAt(bar, step)
        val notes = if (mix.chordVoicing.smooth) plan.voicingAt(bar, step) else chord.voicing()
        if (!mix.chordVoicing.lowRoot || mix.chordStyle.chipArpeggio) return notes
        return listOf(Voicing.lowRoot(chord)) + notes
    }

    /** 音を出せる状態にしてから [block] を呼ぶ（ブラウザは操作を受けるまで音を出せない）。 */
    private fun withAudio(block: () -> Unit) {
        Tone.start().then({
            if (ctx == null) {
                ctx = Tone.getContext().rawContext
                tones = TonePlayer(ctx, sampleRate)
                graph = MixerGraph(ctx).also { it.apply(MixerDialog.song) }
                prepareLeadWaves(thenRefresh = false)
            }
            block()
        })
    }

    private fun startPlayback() {
        playing = true
        followSuspended = false
        playBar = 0
        playStep = 0
        byId<HTMLElement>("seq-toggle").textContent = "停止"
        redrawBars()
        withAudio {
            if (!playing) return@withAudio
            val t = Tone.getTransport()
            transport = t
            var kit = MixerDialog.song.drumKit
            if (kit !in drumKits) drumKits[kit] = Voice.entries.map { drumBuffer(kit, it) }
            prepareAllNotes()
            val mixer = graph!!
            val player = tones!!
            chordOut = ctx.createGain()
            chordOut.connect(mixer.input(ROW_CHORD))
            bassOut = ctx.createGain()
            bassOut.connect(mixer.input(ROW_BASS))
            leadOut = ctx.createGain()
            leadOut.connect(mixer.input(Instrument.LEAD.trackIndex))
            t.bpm.value = bpm

            scheduleId = t.scheduleRepeat({ beat: Double ->
                // ハネは、裏の 16 分を後ろへずらすだけ。拍の刻みそのものは動かさない。
                val late = if (playStep % 2 == 0) 0.0 else PlaybackEngine.swingFactor(MixerDialog.song.swing, 0) - 1.0
                val time = beat + late * secondsPerStep(bpm)
                // 毎ステップ最新の状態を読む。ここでは何も計算せず、用意済みのものを
                // 鳴らすだけ。短いパターンに切り替えたら頭の小節へ戻る。
                val bars = prepared[selected]
                if (playBar >= bars.size) playBar = 0
                val now = bars[playBar]
                if (MixerDialog.song.drumKit in drumKits) kit = MixerDialog.song.drumKit
                val drums = drumKits.getValue(kit)
                for (voice in Voice.entries) {
                    if (now.grid.isOn(voice.ordinal, playStep)) {
                        playDrum(drums[voice.ordinal], now.grid, voice, time, mixer.input(voice.ordinal))
                    }
                }
                now.chord[playStep]?.forEach { player.play(it, time, chordOut) }
                now.bass[playStep]?.let { player.play(it, time, bassOut) }
                now.lead[playStep]?.let { playLead(it, time, leadOut) }
                showPlayhead()
                playStep++
                if (playStep == STEPS_PER_BAR) {
                    playStep = 0
                    playBar++
                }
                Unit
            }, "16n")
            t.start()
        }
    }

    /** 鳴っている位置を示す。グリッドで光るのは、鳴っている小節を開いているときだけ。 */
    private fun showPlayhead() {
        if (following && !pressing && bar != playBar) showBar(playBar)
        barTabs.forEachIndexed { index, tab -> tab.classList.toggle("playing", index == playBar) }
        val step = if (bar == playBar) playStep else -1
        roll.showStep(if (lead) step else -1)
        for (row in cells) {
            for (s in row.indices) {
                row[s].classList.toggle("playing", s == step)
            }
        }
        chordSlots.forEachIndexed { slot, cell -> cell.classList.toggle("playing", step >= 0 && slot == chordSlotOf(step)) }
    }

    private fun stopPlayback() {
        playing = false
        byId<HTMLElement>("seq-toggle").textContent = "再生"
        val t = transport
        if (t != null) {
            val id = scheduleId
            if (id != null) t.clear(id)
            t.stop()
            for (out in listOf(chordOut, bassOut, leadOut)) out.gain.setTargetAtTime(0.0, ctx.currentTime, STOP_FADE_SECONDS)
        }
        for (row in cells) {
            for (cell in row) cell.classList.remove("playing")
        }
        for (cell in chordSlots + barTabs) cell.classList.remove("playing")
        roll.showStep(-1)
    }
}
