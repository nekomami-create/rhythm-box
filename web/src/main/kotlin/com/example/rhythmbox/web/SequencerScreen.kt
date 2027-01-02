package com.example.rhythmbox.web

import com.example.rhythmbox.core.Accompaniment
import com.example.rhythmbox.core.Bar
import com.example.rhythmbox.core.Bassline
import com.example.rhythmbox.core.CHORD_SLOTS
import com.example.rhythmbox.core.Chord
import com.example.rhythmbox.core.ChordProgressions
import com.example.rhythmbox.core.ChordStyle
import com.example.rhythmbox.core.ChordSuggester
import com.example.rhythmbox.core.DrumKit
import com.example.rhythmbox.core.DrumSynth
import com.example.rhythmbox.core.EdmBand
import com.example.rhythmbox.core.GenreOptions
import com.example.rhythmbox.core.GenreRecipe
import com.example.rhythmbox.core.GuitarSound
import com.example.rhythmbox.core.Instrument
import com.example.rhythmbox.core.MelodyGenerator
import com.example.rhythmbox.core.MusicKey
import com.example.rhythmbox.core.PadRecorder
import com.example.rhythmbox.core.Pattern
import com.example.rhythmbox.core.PlaybackEngine
import com.example.rhythmbox.core.PlaybackPlan
import com.example.rhythmbox.core.ROW_BASS
import com.example.rhythmbox.core.ROW_CHORD
import com.example.rhythmbox.core.RhythmStyle
import com.example.rhythmbox.core.STEPS_PER_BAR
import com.example.rhythmbox.core.Song
import com.example.rhythmbox.core.SongBuilder
import com.example.rhythmbox.core.SongEditor
import com.example.rhythmbox.core.SoundSet
import com.example.rhythmbox.core.ToneSynth
import com.example.rhythmbox.core.Transposer
import com.example.rhythmbox.core.Voice
import com.example.rhythmbox.core.Voicing
import com.example.rhythmbox.core.chordSlotOf
import com.example.rhythmbox.core.chordStepOf
import com.example.rhythmbox.core.secondsPerStep
import com.example.rhythmbox.core.stage
import kotlin.random.Random
import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLSelectElement
import org.w3c.dom.events.Event
import org.w3c.dom.pointerevents.PointerEvent

/** 同じ場所に出す譜面の種類。[screen] はタブの名前。 */
enum class SeqView(val screen: String, val heading: String) {
    RHYTHM("pattern", "パターン"),
    PAD("pad", "パッド"),
    LEAD("lead", "リード"),
}

/**
 * 何を鳴らすか（本家と同じ 3 通り）。[PATTERN] は開いているパターンのループ、
 * [CHAIN] は中身のあるパターンを A→B→C… と繋げたもの、[SONG] は曲構成の通し。
 */
enum class PlayMode { PATTERN, CHAIN, SONG }

/**
 * 「パターン」画面（Android 版の Sequencer 画面に相当）と、その譜面だけを
 * [LeadRoll] や [PadPanel] に差し替えた「リード」「パッド」画面（[show]）。段階的に機能を
 * 増やしている途中で、今はドラム・コード・ベースの打ち込みグリッド、
 * 再生、ランダム生成、強弱・ミュート、パターン A〜H の切り替え、帯での
 * コード配置、ミキサー、曲の保存、複数小節のパターン、進行の一括配置、
 * 元に戻す、クリア、コピー、ハネ、リードの打ち込みと自動生成、
 * パッドの演奏と録音が使える。曲構成の画面（[SongScreen]）から曲を通しで
 * 鳴らすのも、曲を書き換えて「戻す」のも、ここが受け持つ（第 15 段）。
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
 * パターンは決まった長さ（1〜8 小節）のループなので、鑑賞モードのような先読みは
 * 不要。曲の通しは長いので、鳴っている小節の少し先までを用意する（[prepareThroughBars]）。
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

    /** パッドの音を予約する先（秒）。立ち上がりが欠けない、いちばん短い所にする。 */
    private const val PAD_DELAY_SECONDS = 0.01

    /** リードの波形を先に用意しておく高さ（ピアノロールに出る範囲）。 */
    private val LEAD_RANGE = MelodyGenerator.LOWEST_MIDI..MelodyGenerator.HIGHEST_MIDI

    /** 叩いてから画面に届くまでの遅れとして見込む上限（秒）。 */
    private const val MAX_EVENT_WAIT_SECONDS = 0.3

    /** 停止したとき、伸びている和音とベースを消すまでの速さ（秒）。 */
    private const val STOP_FADE_SECONDS = 0.08

    /** 曲やチェーンを通しで鳴らすとき、何小節ぶん用意しておくか（鳴っている小節を含む）。 */
    private const val THROUGH_BARS_AHEAD = 3

    /** 曲の終わりで止めるとき、最後の音の余韻を待つ時間（秒）。 */
    private const val ENDING_SECONDS = 1.5

    private val sampleRate = PlaybackEngine.DEFAULT_SAMPLE_RATE

    private val patterns: List<Pattern> get() = SongStore.song.patterns
    /** 開いているパターンの番号。 */
    var selected = 0
        private set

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
    private val chord: Chord get() = plan.barAt(bar).chord

    /** 書き換える前の曲と、そのとき開いていた所。[sound] なら、テンポ・音色・調も一緒に戻す。 */
    private class Snapshot(val song: Song, val selected: Int, val bar: Int, val screen: String, val sound: Boolean)

    private val undoStack = ArrayDeque<Snapshot>()
    val canUndo: Boolean get() = undoStack.isNotEmpty()

    /**
     * 選んでいるパターンの中身か和音を書き換える。何も変わらなければ、戻す対象にもしない。
     * [joined] が直前の 1 手なら、それに含めて一緒に戻せるようにする（録音の 2 打目から）。
     */
    private fun edit(joined: Snapshot? = null, sound: Boolean = false, change: (Song) -> Song) {
        val before = SongStore.song
        val after = change(before)
        val changed = withContentOf(before, after).let { if (sound) withSoundOf(it, after) else it }
        if (changed == before) return
        if (joined == null || undoStack.lastOrNull() !== joined) {
            // 入口には「戻す」を出さないので、曲構成で戻したことにする。
            val screen = if (currentScreen == "home") "song" else currentScreen
            undoStack.addLast(Snapshot(before, selected, bar, screen, sound))
            if (undoStack.size > MAX_UNDO) undoStack.removeFirst()
        }
        SongStore.update { after }
    }

    /** 1 手戻して、変わった所を開く。 */
    fun undo() {
        val last = undoStack.removeLastOrNull() ?: return
        alreadyHeard.clear()
        SongStore.update {
            val content = withContentOf(it, last.song)
            if (last.sound) withSoundOf(content, last.song) else content
        }
        selected = last.selected
        bar = last.bar
        if (last.screen != "song") suspendFollow()
        showSong()
        if (currentScreen != last.screen) showScreen(last.screen)
    }

    /** 曲構成が変わったのに、隠れている譜面をまだ描き直していない。 */
    private var stale = false

    /**
     * 曲構成の画面から、並びとコード（と旋律）を書き換える。「戻す」で取り消せる。
     *
     * 隠れている譜面は、次に開くときに描き直す。編集のたびに描くと、遅い端末では
     * 再生中の音が遅れるため。
     */
    fun changeSong(change: (Song) -> Song) {
        edit(change = change)
        refreshHidden()
        swapNotes()
        SongScreen.redraw()
    }

    /** 譜面が隠れているあいだに曲が変わった。描き直しは、次に開くときに回す。 */
    private fun refreshHidden() {
        stale = true
        key = keyOf(SongStore.song)
        plan = PlaybackPlan.single(SongStore.song, selected)
    }

    /** オート作曲。開いている曲のパターンと曲構成を作り直す（本家の generateSong と同じ）。 */
    fun compose(recipe: GenreRecipe, bars: Int) {
        edit(sound = true) { SongBuilder.build(SongEditor.withGenreSound(it, recipe), recipe, key, bars, Random) }
        selected = SongBuilder.FIRST_PATTERN
        bar = 0
        showSong()
    }

    /** これから書き換えるパターンの番号。選んでいるあいだに、曲の先のパターンへ変わらないようにする。 */
    fun holdPattern(): Int {
        if (currentScreen != "song") {
            suspendFollow()
            redrawBars()
        }
        return selected
    }

    /** ジャンルの中身を、パターン [index] と曲構成に当てはめる。 */
    fun applyGenre(index: Int, recipe: GenreRecipe, options: GenreOptions) {
        edit(sound = true) { SongEditor.withGenre(it, index, recipe, options, key, Random) }
        showSong()
    }

    /** 選んでいるパターンのリズムを作り直す。[style] が null ならリズムの種類もおまかせ。 */
    fun generateRhythm(style: RhythmStyle?, onlyBar: Boolean) {
        val target = bar.takeIf { onlyBar }
        edit { SongEditor.withGeneratedRhythm(it, listOf(selected), target, style, Random) }
        onEdited()
        redrawGrid()
    }

    /** 曲まるごとのキーを [semitones] 半音だけ動かす。 */
    fun transpose(semitones: Int) {
        edit(sound = true) { Transposer.transpose(it, semitones) }
        showSong()
    }

    /**
     * 曲構成のコードを [change] で書き換える。[followMelody] なら、旋律も新しい
     * コードに合わせて作り直す（調も、指定が無ければ新しいコードから取り直す）。
     */
    fun changeSongChords(followMelody: Boolean, change: (song: Song, key: MusicKey) -> Song) = changeSong { song ->
        val rewritten = change(song, key)
        if (!followMelody) return@changeSong rewritten
        val newKey = keyOf(rewritten)
        rewritten.arrangement.map { it.patternIndex }.distinct()
            .fold(rewritten) { acc, index -> withMelody(acc, index, melodyKey = newKey) }
    }

    /** [song] の打ち込みと和音だけを [source] のものにする（音の設定と曲名はそのまま）。 */
    private fun withContentOf(song: Song, source: Song): Song = song.copy(
        patterns = source.patterns,
        patternChords = source.patternChords,
        arrangement = source.arrangement,
        chordPads = source.chordPads,
    )

    /** [song] のうち、曲を作り替えるときに決めるテンポ・音色・調だけを [source] のものにする。 */
    private fun withSoundOf(song: Song, source: Song): Song = song.copy(
        bpm = source.bpm,
        bassStyle = source.bassStyle,
        soundSet = source.soundSet,
        drumKit = source.drumKit,
        leadVoice = source.leadVoice,
        key = source.key,
    )

    private val bpm: Int get() = SongStore.song.bpm

    private var ctx: dynamic = null
    private var transport: dynamic = null
    private var scheduleId: dynamic = null
    private var graph: MixerGraph? = null
    private var tones: TonePlayer? = null

    /** パターンごとに、小節の順で並べた用意済みの音。 */
    private val prepared = MutableList(Song.PATTERN_COUNT) { emptyList<BarNotes>() }

    /** [prepared] を用意したときのパターン。選んでいないものが書き換わったら気付けるように。 */
    private val preparedFrom = MutableList<Pattern?>(Song.PATTERN_COUNT) { null }

    /** 通して鳴らす並び（曲構成かチェーン）。何小節目でどのパターンを何の和音で鳴らすか。 */
    private var throughPlan = PlaybackPlan(emptyList(), emptyList())

    /** [throughPlan] を作ったときの曲。 */
    private var throughFrom: Song? = null

    /** [throughPlan] の小節ごとの、用意済みの音。鳴っている小節の少し先までだけ持つ。 */
    private val throughNotes = mutableMapOf<Int, BarNotes>()

    /** トラックごとの、止め合う音。 */
    private val chokes = mutableMapOf<Int, ChokeGroup>()

    /** 今回の再生の和音・ベース・リードが通る所。停止したらここを絞る。 */
    private var chordOut: dynamic = null
    private var bassOut: dynamic = null
    private var leadOut: dynamic = null

    /** メトロノームの音（小節の頭・ほかの拍）。 */
    private var clicks: List<dynamic> = emptyList()

    /** 最近鳴らしたステップと、次に鳴らすステップが拍どおりなら来る時刻。 */
    private val recentSteps = RecentSteps()
    private var nextBeat = 0.0

    /** 叩いた音を打ち込みに入れているか。 */
    var recording = false
        private set

    /** 今回の録音の最初の 1 打。ここまでを 1 手で戻せるようにする。 */
    private var take: Snapshot? = null

    /**
     * 少し早く叩いて、まだ鳴っていないステップに録った音。叩いたときに鳴らしたので、
     * その回だけは打ち込みのほうを鳴らさない（すぐ後に二度鳴ってしまう）。
     */
    private val alreadyHeard = mutableSetOf<Triple<Int, Int, Int>>()

    /** 音色ごとに、パッドで何回叩いたか。高さの揺らぎを引く番号に使う（本家と同じ）。 */
    private val padHits = IntArray(Voice.entries.size)

    private var playing = false
    private var mode = PlayMode.PATTERN

    /** 再生を始めた回数。準備を待つあいだに、止めたり鳴らし直したりしたことに気付けるように。 */
    private var runs = 0

    /** 曲を最後まで鳴らし終えて、余韻を待っている。 */
    private var ending: Int? = null

    /** パターンの画面の再生で、音の入っているパターンをつなげて回すか（本人の選択）。 */
    private var linked = false

    /** つなげる相手がいるか。 */
    private val linkable: Boolean get() = chain.size > 1

    /** パターンの画面で再生を押したときの鳴らし方。 */
    private val loopMode: PlayMode get() = if (linked && linkable) PlayMode.CHAIN else PlayMode.PATTERN

    /** パターンか、つなげたパターンが鳴っている（曲の通しではない）。 */
    private val looping: Boolean get() = playing && mode != PlayMode.SONG

    /** 曲を最後まで鳴らしたら頭に戻るか。曲には保存しない（本家と同じ）。 */
    var loopSong = true
        private set

    /** 鳴っている並びの、頭から数えた小節。 */
    private var playBar = 0
    private var playStep = 0

    /** 鳴っている小節を画面に出し続けるか（本人の設定）。 */
    private var follow = true

    /** 自分で小節を選んだか書き換えたので、次に再生するまで付いていかない。 */
    private var followSuspended = false
    private val following get() = follow && !followSuspended

    /** 開いたままになっている小節。再生を追いかけて次々に変わるあいだは null。 */
    val heldBar: Int? get() = bar.takeUnless { playing && following }

    /** マスを押している最中。指の下で小節が入れ替わらないようにする。 */
    private var pressing = false

    private val rowViews = mutableMapOf<Int, Pair<HTMLElement, HTMLButtonElement>>()
    private lateinit var cells: List<List<HTMLElement>>
    private lateinit var tabs: List<HTMLButtonElement>
    private lateinit var chordSlots: List<HTMLElement>
    private lateinit var barTabs: List<HTMLButtonElement>
    private lateinit var roll: LeadRoll
    private lateinit var pads: PadPanel

    /** いま出している譜面。 */
    private var view = SeqView.RHYTHM

    /** 曲の調。リードの色分けと、コードや旋律の候補に使う。 */
    private var key = MusicKey(0)

    /** グリッドの行。ドラムのあとにコード・ベースが並ぶ（Android 版の stepRows と同じ順）。 */
    private val rows: List<Pair<Int, String>> =
        (Voice.entries.map { it.ordinal } + ROW_CHORD + ROW_BASS).map { it to Words.sound(it).name }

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
            muteButton.title = "${Words.sound(row).about} ・ 押すと音が止まる（ミュート）"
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

        val tabBar = byId<HTMLElement>("seq-patterns")
        tabs = patterns.mapIndexed { index, item ->
            val tab = document.createElement("button") as HTMLButtonElement
            tab.type = "button"
            tab.textContent = item.name
            tab.addEventListener("click", {
                selected = index
                bar = 0
                if (mode != PlayMode.PATTERN) suspendFollow()
                showSelectedPattern()
            })
            tabBar.appendChild(tab)
            tab
        }
        initBars()
        initLead()
        initPads()

        MixerDialog.init(
            onLevels = {
                redrawMutes()
                graph?.applySong(SongStore.song)
            },
        )
        SoundDialog.init(
            onSound = {
                prepareWaves(thenRefresh = true)
                if (ctx != null) prepareKit(SongStore.song.drumKit)
                graph?.applySong(SongStore.song)
            },
        )

        byId<HTMLButtonElement>("seq-clear-bar").onclick = {
            pattern = pattern.withRhythmAt(bar, Pattern.empty(pattern.name))
            onEdited()
            redrawGrid()
        }
        byId<HTMLButtonElement>("seq-clear").onclick = { clearPattern() }
        initCopy()

        val button = byId<HTMLButtonElement>("seq-toggle")
        button.onclick = { if (looping) stopPlayback() else startPlayback(loopMode) }
        byId<HTMLButtonElement>("loop-one").onclick = { chooseLoop(link = false) }
        byId<HTMLButtonElement>("loop-all").onclick = { chooseLoop(link = true) }
        byId<HTMLButtonElement>("song-loop").onclick = {
            loopSong = !loopSong
            redrawTransport()
        }
        redrawTransport()
        byId<HTMLButtonElement>("stop-all").onclick = { stop() }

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
    fun showSong() {
        SongsDialog.showName()
        TempoDialog.refresh()
        MixerDialog.refresh()
        SoundDialog.refresh()
        redrawMutes()
        if (currentScreen == "song" || currentScreen == "home") refreshHidden() else showSelectedPattern()
        val t = transport
        if (t != null) t.bpm.value = bpm
        graph?.applySong(SongStore.song)
        swapNotes()
        KnobScreen.stop()
        KnobScreen.applyKnobs()
        KnobScreen.redraw()
        SongScreen.redraw()
        HomeScreen.redraw()
    }

    private fun showSelectedPattern() {
        stale = false
        refreshPlan()
        redrawTabs()
        showBar(bar)
        roll.scrollToNotes(plan, bar)
    }

    /** 曲かチェーンを通しで鳴らしている。このあいだは、パターンごとの音は使わないので用意しない。 */
    private val playingThrough: Boolean get() = playing && mode != PlayMode.PATTERN

    /** いまの曲を通しで鳴らす並び。 */
    private fun planThrough(): PlaybackPlan = SongStore.song.let {
        if (mode == PlayMode.CHAIN) PlaybackPlan.chain(it, chain) else PlaybackPlan.arrangement(it)
    }

    /** チェーンで回すパターン。 */
    private val chain: List<Int> get() = SongEditor.usedPatterns(SongStore.song, selected)

    /** 通しで鳴らす並びを、いまの曲に合わせる。通しで鳴らしていなければ、何もしない。 */
    private fun refreshThrough() {
        if (!playingThrough) return
        val song = SongStore.song
        if (song !== throughFrom) {
            throughFrom = song
            throughPlan = planThrough()
        }
        throughNotes.clear()
        if (throughPlan.isEmpty) stopPlayback() else prepareThroughBars()
    }

    /** 鳴っている小節と、そのすぐ先を用意する。再生中は、コールバックの外で呼ぶ。 */
    private fun prepareThroughBars() {
        // 切り替えを待つあいだは、用意済みの小節で足りる。古い並びを新しい音色で作らない。
        if (ctx == null || throughPlan.isEmpty || swapping) return
        val wanted = List(THROUGH_BARS_AHEAD) { (playBar + it).mod(throughPlan.barCount) }
        throughNotes.keys.retainAll(wanted.toSet())
        for (at in wanted) throughNotes.getOrPut(at) { barNotesOf(throughPlan, at) }
    }

    private fun refreshPlan() {
        val song = SongStore.song
        plan = PlaybackPlan.single(song, selected)
        key = keyOf(song)
        redrawPads()
    }

    /** 譜面を切り替える。再生・パターン・小節はそのまま。[next] が null なら、ほかの画面へ移った。 */
    fun show(next: SeqView?) {
        if (next != SeqView.PAD) stopRecording()
        if (next == null) return
        view = next
        val classes = byId<HTMLElement>("screen-pattern").classList
        for (item in SeqView.entries) classes.toggle(item.screen, item == next)
        byId<HTMLElement>("seq-heading").textContent = next.heading
        if (stale) showSelectedPattern()
        redrawRoll()
        roll.scrollToNotes(plan, bar)
        redrawPads()
        if (next == SeqView.PAD) {
            // 最初の 1 打から遅れずに鳴るよう、開いたところで音を用意しておく。
            withAudio {
                prepareKit(SongStore.song.drumKit)
                prepareWaves(thenRefresh = false)
            }
        }
    }

    private fun initPads() {
        pads = PadPanel(object : PadPanel.Host {
            override fun hitRow(row: Int, event: Event) = hitPad(row, event)

            override fun hitChord(chord: Chord, event: Event) = hitChordPad(chord, event)

            // タッチは指を離すまで「操作」と見なされず、音を出し始められないことがある。
            override fun released() {
                if (ctx == null || ctx.state != "running") withAudio {}
            }

            override fun assign(index: Int) = assignPad(index)

            override fun modeChanged() = redrawPads()

            override fun changeSong(undoable: Boolean, change: (Song) -> Song) {
                if (undoable) edit(change = change) else SongStore.update(change)
                refreshPlan()
                redrawTabs()
                redrawRoll()
                prepareWaves(thenRefresh = false)
            }
        })
        byId<HTMLButtonElement>("pad-record").onclick = {
            if (recording) {
                stopRecording()
            } else {
                // 鳴っているパターンに合わせて叩くので、止まっているか曲の通しなら鳴らし始める（本家と同じ）。
                // つなげて鳴らしていても、録音するのは開いているパターンなので、そのパターンだけにする。
                linked = false
                if (!playing || mode != PlayMode.PATTERN) startPlayback(PlayMode.PATTERN)
                redrawLoopChoice()
                recording = true
                take = null
                followSuspended = false
                redrawBars()
                redrawPads()
            }
        }
        byId<HTMLButtonElement>("pad-clear").onclick = {
            pattern = if (pads.chordMode) {
                (0 until pattern.barCount).fold(pattern.withoutChords()) { acc, at ->
                    acc.withRhythmAt(at, acc.at(at).clearRow(ROW_CHORD))
                }
            } else {
                pattern.clearedRhythm()
            }
            onEdited(stay = !recording)
            redrawGrid()
        }
    }

    private fun stopRecording() {
        if (!recording) return
        recording = false
        redrawPads()
    }

    private fun redrawPads() {
        if (view != SeqView.PAD) return
        byId<HTMLElement>("screen-pattern").classList.toggle("pad-chords", pads.chordMode)
        pads.draw(SongStore.song, key, recording)
    }

    /** パッドを叩いた。まず鳴らし、録音中なら、耳で聞いていた位置に打ち込む。 */
    private fun hitPad(row: Int, event: Event) {
        val at = heardStep(event)
        val playingPlan = if (mode == PlayMode.PATTERN) plan else throughPlan
        val chord = if (at != null) playingPlan.chordAt(at.bar.mod(playingPlan.barCount), at.step) else this.chord
        withAudioNow {
            val now = ctx.currentTime as Double
            when (row) {
                ROW_CHORD -> soundChord(chord, now + PAD_DELAY_SECONDS)
                ROW_BASS -> soundPreview(Instrument.BASS, chord.bassMidi(), now + PAD_DELAY_SECONDS)
                else -> {
                    val kit = SongStore.song.drumKit
                    // 打ち込みと違ってループしないので、叩いた回数で揺らす。
                    val rate = PlaybackEngine.drumRateAt(0, padHits[row]++, 0)
                    playDrum(kit, Voice.entries[row], Pattern.Level.NORMAL, rate, now, graph!!.input(row))
                }
            }
        }
        if (at != null) record(row, at, chord = null)
    }

    /**
     * コードのパッドを叩いた。録音中は、CHD の行を打ち、その位置にコードを置く。
     *
     * 本家は小節（曲構成が無ければパターン）の和音ごと差し替えるので、1 小節に 2 つ
     * 弾くと前のほうも変わる。ここでは帯に置いて、弾いたとおりに鳴るようにする。
     */
    private fun hitChordPad(chord: Chord, event: Event) {
        val at = heardStep(event)
        withAudioNow { soundChord(chord, (ctx.currentTime as Double) + PAD_DELAY_SECONDS) }
        if (at != null) record(ROW_CHORD, at, chord)
    }

    private fun record(row: Int, at: Onset, chord: Chord?) {
        if (!recording) return
        val level = if (pads.accent) Pattern.Level.ACCENT else Pattern.Level.NORMAL
        val target = at.bar.mod(pattern.barCount)
        if (at.time == nextOnset().time) alreadyHeard += Triple(row, target, at.step)
        val last = undoStack.lastOrNull()
        edit(joined = take) { song ->
            val before = song.pattern(selected)
            val hit = before.withRhythmAt(target, PadRecorder.record(before.at(target), row, at.step, level))
            song.withPattern(selected, if (chord == null) hit else hit.withChordAt(target, at.step, chord))
        }
        if (undoStack.lastOrNull() !== last) take = undoStack.last()
        onEdited(stay = false)
        if (target == bar) redrawGrid()
    }

    /** [event] の瞬間に聞こえていた位置に、いちばん近いステップ。鳴っていなければ null。 */
    private fun heardStep(event: Event): Onset? {
        if (!playing || ctx == null) return null
        // 操作が届くまでの遅れと、音がスピーカーから出るまでの遅れ。後者は 2 つに分けて公開されている。
        // Tone.js が包んだ ctx には片方しか出てこないので、中の本物に聞く（教えないブラウザもある）。
        val native = ctx._nativeAudioContext ?: ctx
        val waited = ((window.performance.now() - event.timeStamp.toDouble()) / 1000).coerceIn(0.0, MAX_EVENT_WAIT_SECONDS)
        val latency = ((native.baseLatency as? Number)?.toDouble() ?: 0.0) + ((native.outputLatency as? Number)?.toDouble() ?: 0.0)
        return recentSteps.nearest((ctx.currentTime as Double) - latency - waited, nextOnset(), secondsPerStep(bpm))
    }

    /** まだ鳴らす予約をしていない、次のステップ。 */
    private fun nextOnset(): Onset {
        val at = if (playBar < playLength()) playBar else 0
        return Onset(nextBeat + swingDelay(playStep), at, playStep)
    }

    /** コードパッドの [index] 番目を選び直す。録音中は、長く押しただけで画面が開くと演奏が止まるので開かない。 */
    private fun assignPad(index: Int) {
        if (recording) return
        val chords = pads.chords
        val before = chords.getOrNull(index - 1)
        ChordPicker.open(
            title = "${index + 1} 番のパッド",
            suggestionTitle = "${key.name} に合うコード",
            current = chords[index],
            suggestions = ChordSuggester.suggest(before, key, chords.getOrNull(index + 1)),
            onPreview = ::previewChord,
            onPick = { picked ->
                edit { it.copy(chordPads = chords.mapIndexed { at, chord -> if (at == index) picked else chord }) }
                redrawTabs()
                redrawPads()
                prepareWaves(thenRefresh = false)
            },
        )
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
        mute.textContent = Words.sound(track).name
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
    private fun withLeadBars(pattern: Pattern, bars: Int = pattern.barCount): Pattern =
        if (pattern.leadBars.size == bars) pattern else pattern.withLeadsRepeated(bars)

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
    private fun withMelody(song: Song, index: Int, only: Int? = null, melodyKey: MusicKey = key): Song {
        val before = song.pattern(index)
        val repeat = song.arrangement.firstOrNull { it.patternIndex == index }?.repeat ?: 1
        val bars = if (only != null) before.barCount else maxOf(before.barCount, repeat).coerceAtMost(Pattern.MAX_BARS)
        val whole = withLeadBars(before, bars)
        val chords = PlaybackPlan.single(song.withPattern(index, whole), index)
        val written = if (only != null) listOf(only) else (0 until bars).toList()
        val leads = MelodyGenerator.generateBars(
            chords = written.map { chords.chordAt(it) },
            key = melodyKey,
            random = Random,
            previous = when {
                only != null -> whole.leadBars.getOrNull(only - 1)
                index > 0 -> song.pattern(index - 1).leadBars.lastOrNull()
                else -> null
            },
            chordChanges = written.map(chords::changesIn),
        )
        // 前の旋律に付けた強弱が、新しい音に残らないよう、消してから書く。
        val melody = written.foldIndexed(whole) { at, acc, line ->
            acc.clearLead(line).let { it.withLeads(it.leadBars.toMutableList().apply { set(line, leads[at]) }) }
        }
        return song.withPattern(index, melody)
    }

    private fun previewLead(midi: Int) {
        withAudio { soundPreview(Instrument.LEAD, midi, (ctx.currentTime as Double) + PREVIEW_DELAY_SECONDS) }
    }

    /** 1 音だけ鳴らす。 */
    private fun soundPreview(instrument: Instrument, midi: Int, time: Double) {
        val gate = (sampleRate * PREVIEW_SECONDS).toLong()
        val note = tones!!.note(instrument, midi, timbreOf(instrument), gate, 1f)
        playNotes(instrument, listOf(note), time, graph!!.input(instrument.trackIndex))
    }

    /** 同じ楽器の前の音がまだ伸びていたら、離してから鳴らす（本家と同じ）。 */
    private fun playNotes(instrument: Instrument, notes: List<ToneNote>, time: Double, destination: dynamic) {
        if (SoundMonitor.on) notes.maxByOrNull { it.gateSeconds }?.let { longest ->
            SoundMonitor.notes(instrument, longest.timbre, notes.flatMap { it.midis }, time, longest.gateSeconds)
        }
        val fm = notes.mapNotNull { it.fm }
        if (fm.isNotEmpty()) {
            graph!!.fm?.play(instrument.ordinal, fm, time, choke = true)
            return
        }
        val longest = notes.maxByOrNull { it.gateSeconds } ?: return
        val out = ctx.createGain()
        out.connect(destination)
        for (note in notes) tones!!.play(note, time, out)
        val release = longest.timbre.release
        chokes.getOrPut(instrument.trackIndex) { ChokeGroup() }
            .add(time, time + longest.gateSeconds) { out.gain.setTargetAtTime(0.0, it, release) }
    }

    private fun redrawRoll() {
        if (view != SeqView.LEAD) return
        roll.draw(plan, bar, key)
        byId<HTMLElement>("lead-key").textContent = "暗＝キー ${key.name} に無い音"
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
        pattern = pattern.withBarCount(count)
        bar = bar.coerceAtMost(count - 1)
        onEdited()
        redrawGrid()
    }

    /** 打ち込みを消して 1 小節に戻す。リードも消えるが、この画面には出ていないので先に知らせる。 */
    private fun clearPattern() {
        val question = "パターン ${pattern.name} の音をすべて消します。「リード」の画面で作ったメロディも消えます。消しますか？"
        if (pattern.leadNoteCount() > 0 && !window.confirm(question)) return
        pattern = pattern.cleared()
        bar = 0
        onEdited()
        redrawGrid()
    }

    private fun initCopy() {
        byId<HTMLButtonElement>("seq-copy").onclick = {
            holdPattern()
            PatternPicker.open(
                title = "パターン ${pattern.name} のコピー先",
                hint = "音・コード・メロディをコピーして、コピー先のパターンを開きます。枠が付いているパターンには、すでに音が入っています。選ぶと、入っている音は消えて置き換わります。",
                patterns = patterns,
                disabled = selected,
                onPick = ::copyTo,
            )
        }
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
            suggestionTitle = before?.let { "${it.name} の次に合うコード（${key.name}）" } ?: "${key.name} でよく使うコード",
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
    private fun placeProgression(seed: ChordProgressions.Seed, overBars: Boolean) {
        pattern = if (overBars) {
            ChordProgressions.place(pattern, seed, bar)
        } else {
            ChordProgressions.spread(seed.chords).fold(pattern.withoutChordsAt(bar)) { acc, at ->
                acc.withChordAt(bar, chordStepOf(at.slot), at.chord)
            }
        }
        onEdited()
    }

    private fun removeChord(slot: Int) {
        pattern = pattern.withoutChordAt(bar, chordStepOf(slot))
        onEdited()
    }

    fun previewChord(chord: Chord) {
        withAudio { soundChord(chord, (ctx.currentTime as Double) + PREVIEW_DELAY_SECONDS) }
    }

    private fun soundChord(chord: Chord, time: Double) {
        val timbre = timbreOf(Instrument.CHORD)
        val gate = (sampleRate * PREVIEW_SECONDS).toLong()
        val voicing = previewVoicing(chord)
        val notes = if (gathersNow) listOf(tones!!.arpeggio(voicing, 1, timbre, gate, 1f))
        else voicing.map { tones!!.note(Instrument.CHORD, it, timbre, gate, 1f) }
        playNotes(Instrument.CHORD, notes, time, graph!!.input(ROW_CHORD))
    }

    /** 前の和音が無いので転回形は選び直さず、低いルートだけ設定に合わせる（本家と同じ）。 */
    private fun previewVoicing(chord: Chord): List<Int> {
        if (guitarNow) return GuitarSound.strings(chord)
        val mix = SongStore.song
        val low = mix.chordVoicing.lowRoot && !mix.chordStyle.chipArpeggio
        return (if (low) listOf(Voicing.lowRoot(chord)) else emptyList()) + chord.voicing()
    }

    private fun redrawMutes() {
        for ((row, view) in rowViews) {
            val muted = SongStore.song.track(row).muted
            view.first.classList.toggle("muted", muted)
            view.second.setAttribute("aria-pressed", muted.toString())
        }
    }

    /** 帯を描き直す。置いていない枠には、そこで実際に鳴る和音を薄く出す。 */
    private fun redrawChords() {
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

    /**
     * 選んでいるパターンを書き換えたあと。グリッドのマスは、書き換えた側で描き直す。
     * [stay] なら、鳴っている小節に付いていくのを止めて、書き換えた小節に留まる。
     */
    private fun onEdited(stay: Boolean = true) {
        if (stay) suspendFollow()
        refreshPlan()
        if (ctx != null && !playingThrough) {
            // 元に戻したときや、旋律を全パターンに作ったときは、ほかのパターンも変わっている。
            for (index in patterns.indices) {
                if (index == selected || patterns[index] !== preparedFrom[index]) prepareNotes(index)
            }
        }
        refreshThrough()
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
                (if (playing && index == playingAt()?.patternBar) " playing" else "")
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
        // 曲の通しでは、1 小節のパターンでも次のパターンへ付いていける。
        button.classList.toggle("hidden", count <= 1 && !playingThrough)
        button.setAttribute("aria-pressed", following.toString())
    }

    private fun redrawTabs() {
        tabs.forEachIndexed { index, tab ->
            tab.className = "seq-tab" +
                (if (index == selected) " active" else "") +
                (if (!patterns[index].isEmpty()) " filled" else "") +
                (if (playingThrough && index == soundingPattern()) " playing" else "")
            tab.setAttribute("aria-pressed", (index == selected).toString())
        }
        Tools.showUndo()
        redrawLoopChoice()
    }

    /** 再生ボタンの隣の、「A だけ」か「A→B→C」か。編集のたびに呼ばれるので、変わったときだけ書き換える。 */
    private fun redrawLoopChoice() {
        val names = chain.map { patterns[it].name }
        val all = when {
            !linkable -> "つなげる"
            names.size <= 3 -> names.joinToString("→")
            else -> "${names[0]}→${names[1]}→…→${names.last()}"
        }
        // 鳴っているあいだは、鳴っているほうを示す。
        val through = if (looping) mode == PlayMode.CHAIN else loopMode == PlayMode.CHAIN
        val look = listOf("${patterns[selected].name}だけ", all, names.joinToString("→"), linkable, through)
        if (look == loopShown) return
        loopShown = look
        val one = byId<HTMLButtonElement>("loop-one")
        val link = byId<HTMLButtonElement>("loop-all")
        one.textContent = "${patterns[selected].name}だけ"
        one.setAttribute("aria-pressed", (!through).toString())
        link.textContent = all
        link.setAttribute("aria-pressed", through.toString())
        link.disabled = !linkable && !through
        link.title = if (linkable) "音が入っているパターンを、順につなげてくり返す（${names.joinToString("→")}）"
        else "音が入っているパターンが 2 つ以上あると、つなげて鳴らせます"
    }

    private var loopShown: List<Any>? = null

    /** くり返す範囲を選ぶ。鳴っていれば、止めずに、鳴っている位置から切り替える。 */
    private fun chooseLoop(link: Boolean) {
        linked = link
        if (looping && mode != loopMode) switchLoop()
        redrawLoopChoice()
    }

    private fun switchLoop() {
        stopRecording()
        val next = loopMode
        // 鳴っているパターンの、いまの小節。ほかのパターンを開いていれば、開いているほうの頭から。
        val at = if (mode == PlayMode.PATTERN) playBar else playingAt()?.patternBar ?: 0
        mode = next
        followSuspended = false
        recentSteps.clear()
        alreadyHeard.clear()
        playBar = at
        if (next == PlayMode.CHAIN) {
            // パターンの終わりまで来ていれば、そのまま次のパターンへ進む。
            val order = planThrough()
            val first = (0 until order.barCount).firstOrNull { order.barAt(it).patternIndex == selected }
            playBar = if (first == null) 0 else first + at
            throughFrom = null
            refreshThrough()
            prepareWaves(thenRefresh = false)
        } else {
            throughNotes.clear()
            prepareAllNotes()
        }
        redrawTabs()
        redrawBars()
        redrawTransport()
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
     * ドラムを 1 発鳴らす。同じ音色の前の音は止める（ハイハットはクローズドとオープンで止め合う。
     * 本家と同じ。生ドラムは部屋の響きが残るので、止めない）。[rate] は、同じ音が並ばないように
     * 高さをわずかに揺らすぶん。
     */
    private fun playDrum(
        kit: DrumKit, voice: Voice, strength: Pattern.Level, rate: Double, time: Double, destination: dynamic, bar: Int = 0, step: Int = 0,
    ) {
        SoundMonitor.drum(kit, DrumBuffers.nameOf(kit, voice, strength), time)
        val (index, level) = DrumBuffers.hit(kit, voice.ordinal, strength, bar, step)
        val buffer = DrumBuffers.of(ctx, kit, index)
        val source = ctx.createBufferSource()
        source.buffer = buffer
        source.playbackRate.value = rate
        val gainNode = ctx.createGain()
        gainNode.gain.value = level
        source.connect(gainNode)
        gainNode.connect(destination)
        source.start(time)
        if (kit.stage != null) return
        val group = if (voice == Voice.OPEN_HAT) Voice.CLOSED_HAT else voice
        chokes.getOrPut(group.ordinal) { ChokeGroup() }
            .add(time, time + (buffer.duration as Double) / rate) { source.stop(it) }
    }

    private fun playClick(time: Double) {
        SoundMonitor.drum(SongStore.song.drumKit, "メトロノーム", time)
        val source = ctx.createBufferSource()
        source.buffer = clicks[if (playStep == 0) 0 else 1]
        source.connect(graph!!.click)
        source.start(time)
    }

    /**
     * [kit] を 1 音色ずつ用意する。再生中にキットを替えても音が途切れないよう
     * 小分けにして、揃うまでは今までのキットで鳴らし続ける。
     */
    private fun prepareKit(kit: DrumKit, then: () -> Unit = {}) {
        fun next() {
            if (DrumBuffers.advance(ctx, kit)) BackgroundPlay.soon(0, ::next) else then()
        }
        next()
    }

    /** 1 小節ぶんの打ち込みと、ステップごとに鳴らすコード・ベース・リードの音。 */
    private class BarNotes(
        val grid: Pattern,
        val chord: Map<Int, List<ToneNote>>,
        val bass: Map<Int, ToneNote>,
        val lead: Map<Int, ToneNote>,
        /** ひとりでに付く伴奏（[Accompaniment]）。 */
        val added: Map<Int, List<FmNote>>,
    )

    /**
     * 全パターンぶんを用意し直す（再生開始時と、全パターンに効く設定の変更時）。
     * 先に用意しておくことで、再生中の A〜H 切り替えでは計算が走らない。
     */
    private fun prepareAllNotes() {
        if (ctx != null && !playingThrough) for (index in patterns.indices) prepareNotes(index)
        refreshThrough()
    }

    /** 新しい曲の波形を裏で作っていて、まだ前の音を鳴らしているか。 */
    private var swapping = false

    /** 切り替えの番号。待つあいだにまた書き換えられたら、前の切り替えはやめる。 */
    private var swaps = 0

    /**
     * 曲を大きく書き換えたあと、新しい音に切り替える。
     *
     * 調や音色が変わると波形がまとめて要り、一度に計算すると、遅い端末では再生中の
     * 音が遅れる。鳴っているあいだは、足りない波形を 1 つずつ作り、揃うまで前の音で続ける。
     */
    private fun swapNotes() {
        val run = ++swaps
        val player = tones
        swapping = playing && player != null && !(playingSong && SongStore.song.totalBars() == 0)
        if (!swapping) {
            finishSwap()
            return
        }
        var left: ArrayDeque<() -> Unit>? = null
        fun next() {
            if (run != swaps) return
            val jobs = left ?: ArrayDeque(player!!.missingIn(::visitUpcoming)).also { left = it }
            if (jobs.isNotEmpty()) {
                jobs.removeFirst()()
                BackgroundPlay.soon(0, ::next)
            } else {
                swapping = false
                finishSwap()
            }
        }
        // 画面の描き直しと重ならないよう、最初の 1 つも後に回す。
        BackgroundPlay.soon(0, ::next)
    }

    private fun finishSwap() {
        prepareAllNotes()
        if (ctx == null) return
        // 重い用意が重ならないよう、1 つずつ順に。曲の続きで要る波形も、出てくる前に揃えておく。
        prepareKit(SongStore.song.drumKit) { if (playingThrough) prepareWaves(thenRefresh = false) }
    }

    /** いまの曲で、すぐ鳴らす小節の音をひととおり引く。 */
    private fun visitUpcoming() {
        val song = SongStore.song
        if (!playingThrough) {
            for (index in patterns.indices) notesOf(PlaybackPlan.single(song, index))
            return
        }
        val next = planThrough()
        // 待つあいだに小節が進んでもよいよう、1 小節多めに見ておく。
        if (!next.isEmpty) for (ahead in 0..THROUGH_BARS_AHEAD) barNotesOf(next, (playBar + ahead).mod(next.barCount))
    }

    /** 波形を裏で用意している最中か。[refreshAfter] なら、揃ったところで全部の音を作り直す。 */
    private var preparingWaves = false
    private var refreshAfter = false

    /**
     * リードで使う高さと、パッドで鳴らす音の波形を、1 つずつ用意する。旋律を作ったり
     * 音色を替えたりしたときにまとめて計算すると、遅い端末では再生中の音が遅れるため。
     * 揃うまでは、今までの音色で鳴らし続ける。
     */
    private fun prepareWaves(thenRefresh: Boolean) {
        if (ctx == null) return
        refreshAfter = refreshAfter || thenRefresh
        if (preparingWaves) return
        preparingWaves = true
        fun next() {
            val player = tones!!
            for ((instrument, midis) in wantedWaves()) {
                val timbre = timbreOf(instrument)
                val midi = midis.firstOrNull { !player.hasWave(instrument, it, timbre) } ?: continue
                player.waveOf(instrument, midi, timbre)
                BackgroundPlay.soon(0, ::next)
                return
            }
            preparingWaves = false
            if (refreshAfter) prepareAllNotes()
            refreshAfter = false
        }
        next()
    }

    private fun wantedWaves(): List<Pair<Instrument, Iterable<Int>>> {
        val lead = Instrument.LEAD to LEAD_RANGE
        if (playingThrough) {
            // 先に出てくる和音から用意する。曲の終わりまで揃えば、あとは計算が要らない。
            val chords = throughPlan.changes.flatMap { voicingAt(throughPlan, it.bar, it.step) }.distinct()
            return listOf(Instrument.CHORD to chords, Instrument.BASS to throughPlan.changes.map { it.chord.bassMidi() }.distinct(), lead)
        }
        if (view != SeqView.PAD) return listOf(lead)
        val playable = plan.bars.map { it.chord } + pads.chords
        return listOf(
            Instrument.CHORD to playable.flatMap(::previewVoicing).distinct(),
            Instrument.BASS to playable.map { it.bassMidi() }.distinct(),
            lead,
        )
    }

    private fun prepareNotes(index: Int) {
        prepared[index] = notesOf(PlaybackPlan.single(SongStore.song, index))
        preparedFrom[index] = patterns[index]
    }

    /** 「音色」「伸び」「揺れ」を反映した音色。揺れるのはリードだけ。 */
    private fun timbreOf(instrument: Instrument): ToneSynth.Timbre {
        val mix = SongStore.song
        return with(ToneSynth) {
            val base = timbre(instrument, mix.leadVoice.orStandard(), mix.soundSet.orStandard(), mix.fm, mix.strings, mix.guitars, mix.edm).withHold(mix.track(instrument.trackIndex).hold)
            if (instrument == Instrument.LEAD) base.withVibrato(mix.leadVibrato) else base
        }
    }

    private fun notesOf(plan: PlaybackPlan): List<BarNotes> = List(plan.barCount) { barNotesOf(plan, it) }

    /** 何を鳴らすかは [PlaybackEngine] の fireStep と同じ決め方。 */
    private fun barNotesOf(plan: PlaybackPlan, bar: Int): BarNotes {
        val mix = SongStore.song
        val player = tones!!
        val pattern = plan.patternAt(bar)
        val chordTimbre = timbreOf(Instrument.CHORD)
        val bassTimbre = timbreOf(Instrument.BASS)
        val chordNotes = mutableMapOf<Int, List<ToneNote>>()
        val bassNotes = mutableMapOf<Int, ToneNote>()
        val leadTimbre = timbreOf(Instrument.LEAD)
        val leadNotes = mutableMapOf<Int, ToneNote>()
        val leadBar = plan.patternBarAt(bar)
        val busy = EdmBand.busy(pattern)
        val set = mix.soundSet.orStandard()
        val addedNotes = mutableMapOf<Int, List<FmNote>>()
        fun struck(timbre: ToneSynth.Timbre, level: Pattern.Level, step: Int) = with(ToneSynth) { timbre.struck(level, bar, step, busy) }
        for (step in 0 until STEPS_PER_BAR) {
            val added = Accompaniment.added(set, pattern, step, harmonicVoicingAt(plan, bar, step)).mapNotNull {
                val timbre = with(ToneSynth) { addedTimbre(it.kind, mix.fm, mix.edm).withHold(mix.track(Instrument.CHORD.trackIndex).hold) }
                val seconds = PlaybackEngine.holdFrames(it.steps, timbre.maxGateSteps, bpm, sampleRate).toDouble() / sampleRate
                timbre.fmNote(it.midi, seconds, it.velocity, strings = it.offsets, added = true)
            }
            if (added.isNotEmpty()) addedNotes[step] = added
            if (pattern.isOn(ROW_CHORD, step)) {
                val level = pattern.levelAt(ROW_CHORD, step)
                val gate = PlaybackEngine.chordFrames(
                    set, level, PlaybackEngine.holdFrames(pattern.nextHit(ROW_CHORD, step) - step, chordTimbre.maxGateSteps, bpm, sampleRate), sampleRate,
                )
                val velocity = PlaybackEngine.chordVelocity(set, level, struck(chordTimbre, level, step).second)
                val voicing = voicingAt(plan, bar, step)
                // 歪んだギターと EDM の和音は、まとめて 1 つの音にする。
                val strums = gathersNow && mix.chordStyle == ChordStyle.BLOCK
                chordNotes[step] = if (mix.chordStyle.chipArpeggio || strums) {
                    listOf(player.arpeggio(voicing, mix.arpeggioSpeed.ticks, chordTimbre, gate, velocity))
                } else {
                    mix.chordStyle.notesAt(voicing, pattern.hitIndex(ROW_CHORD, step))
                        .map { player.note(Instrument.CHORD, it, chordTimbre, gate, velocity) }
                }
            }
            if (pattern.isOn(ROW_BASS, step)) {
                val nextHit = pattern.nextHit(ROW_BASS, step)
                val (leap, strength) = Bassline.hit(set, pattern.levelAt(ROW_BASS, step))
                val midi = Bassline.noteAt(
                    chord = plan.chordAt(bar, step),
                    next = plan.nextChordAt(bar, step),
                    hitIndex = plan.bassHitIndex(bar, step),
                    last = nextHit >= plan.nextChangeStepAt(bar, step),
                    style = mix.bassStyle,
                )
                val gate = PlaybackEngine.holdFrames(nextHit - step, bassTimbre.maxGateSteps, bpm, sampleRate)
                bassNotes[step] =
                    player.note(Instrument.BASS, midi + leap, bassTimbre, gate, strength)
            }
            val leadMidi = pattern.leadAt(leadBar, step)
            if (Pattern.isNote(leadMidi)) {
                val gate = RealtimeNotes.leadHoldFrames(plan, bar, step, leadTimbre, bpm, sampleRate)
                val (timbre, velocity) = struck(leadTimbre, pattern.leadLevelAt(leadBar, step), step)
                leadNotes[step] = player.note(Instrument.LEAD, leadMidi, timbre, gate, velocity)
            }
        }
        return BarNotes(pattern, chordNotes, bassNotes, leadNotes, addedNotes)
    }

    /** コードを、まとめて 1 つの音として鳴らす曲か。 */
    private val gathersNow: Boolean get() = SongStore.song.soundSet.orStandard().gathers

    /** コードを、歪んだギターで弾く曲か。 */
    private val guitarNow: Boolean get() = SongStore.song.soundSet.orStandard().guitar

    /** 「積み方」を反映した和音の音。高速アルペジオには低いルートを足さない（本家と同じ）。 */
    private fun voicingAt(plan: PlaybackPlan, bar: Int, step: Int): List<Int> {
        val chord = plan.chordAt(bar, step)
        if (guitarNow) return GuitarSound.strings(chord)
        return harmonicVoicingAt(plan, bar, step)
    }

    /** 3 度・7 度も残した和音。ギターの伴奏にピアノを重ねるときなどに使う。 */
    private fun harmonicVoicingAt(plan: PlaybackPlan, bar: Int, step: Int): List<Int> {
        val mix = SongStore.song
        val chord = plan.chordAt(bar, step)
        val notes = if (mix.chordVoicing.smooth) plan.voicingAt(bar, step) else chord.voicing()
        if (!mix.chordVoicing.lowRoot || mix.chordStyle.chipArpeggio) return notes
        return listOf(Voicing.lowRoot(chord)) + notes
    }

    /** 音を出せる状態にしてから [block] を呼ぶ（ブラウザは操作を受けるまで音を出せない）。 */
    private fun withAudio(block: () -> Unit) {
        Tone.start().then({ FmPlayer.load(Tone.getContext().rawContext) }).then({
            if (ctx == null) {
                checkBeatsOften()
                ctx = Tone.getContext().rawContext
                tones = TonePlayer(ctx, sampleRate)
                graph = MixerGraph(ctx).also { it.applySong(SongStore.song) }
                clicks = listOf(true, false).map {
                    toAudioBuffer(ctx, DrumSynth.click(sampleRate, downbeat = it), sampleRate, channels = 1)
                }
                prepareWaves(thenRefresh = false)
            }
            block()
        })
    }

    /** 曲とは別に音を鳴らす画面のために、音の出口を渡す。 */
    internal fun withMixer(block: (dynamic, MixerGraph) -> Unit) = withAudio { block(ctx, graph!!) }

    /** [timbre] の 1 音を [destination] に鳴らす。[withMixer] の中で使う。 */
    internal fun playTone(
        instrument: Instrument, midi: Int, timbre: ToneSynth.Timbre, gate: Long, velocity: Float, time: Double, destination: dynamic,
    ) = tones!!.play(tones!!.note(instrument, midi, timbre, gate, velocity), time, destination)

    /** FM 音源と弦のつまみを、鳴っている音に行き渡らせる。 */
    fun applyKnobs() {
        graph?.fm?.knobs(SongStore.song)
    }

    /** すでに音を出せるなら、待たずにその場で [block] を呼ぶ（パッド用）。 */
    private fun withAudioNow(block: () -> Unit) {
        if (ctx != null && ctx.state == "running") block() else withAudio(block)
    }

    /** ハネ。裏の 16 分を後ろへずらすだけで、拍の刻みそのものは動かさない。 */
    private fun swingDelay(step: Int): Double =
        if (step % 2 == 0) 0.0 else (PlaybackEngine.swingFactor(SongStore.song.swing, 0) - 1.0) * secondsPerStep(bpm)

    /** 鳴らすか止める。別のものが鳴っていれば、そちらを止めて鳴らし始める（本家と同じ）。 */
    fun toggle(next: PlayMode) {
        if (playing && mode == next) stopPlayback() else startPlayback(next)
    }

    /** 鳴っている並びの長さ（小節）。 */
    private fun playLength(): Int = if (mode == PlayMode.PATTERN) prepared[selected].size else throughPlan.barCount

    /** 鳴っている並びの [at] 小節目の音。曲の先読みが間に合っていなければ、その場で作る。 */
    private fun notesAt(at: Int): BarNotes =
        if (mode == PlayMode.PATTERN) prepared[selected][at] else throughNotes.getOrPut(at) { barNotesOf(throughPlan, at) }

    /** 曲を通しで鳴らしているときの、いまの小節（曲の頭から数えた番号）。 */
    val songBar: Int? get() = throughBar.takeIf { playingSong }

    val playingSong: Boolean get() = playing && mode == PlayMode.SONG
    val playingPattern: Boolean get() = looping

    /** 曲かチェーンを通しで鳴らしているときの、いまの小節。 */
    private val throughBar: Int? get() = playBar.takeIf { playingThrough && it < throughPlan.barCount }

    /** 鳴っているパターンの番号。 */
    private fun soundingPattern(): Int = throughBar?.let { throughPlan.barAt(it).patternIndex } ?: selected

    /** 開いているパターンが鳴っていれば、その何小節目か。 */
    private fun playingAt(): Bar? {
        if (!playing) return null
        if (mode == PlayMode.PATTERN) return Bar(selected, Chord(), playBar)
        val here = throughPlan.barAt(throughBar ?: return null)
        // 曲構成では、パターンの長さを超えて繰り返せる。折り返した番号のほうが画面と噛み合う。
        return here.copy(patternBar = here.patternBar.mod(patterns[here.patternIndex].barCount))
            .takeIf { here.patternIndex == selected }
    }

    private val player = NowPlaying.Player({ SongStore.song.name }, { startPlayback(mode) }, ::stop)

    private fun redrawTransport() {
        byId<HTMLElement>("seq-toggle").showPlaying(looping)
        redrawLoopChoice()
        byId<HTMLElement>("song-loop").setAttribute("aria-pressed", loopSong.toString())
        byId<HTMLElement>("stop-all").classList.toggle("hidden", !playing)
        NowPlaying.set(player, playing)
        SongScreen.showPlaying()
        HomeScreen.redraw()
    }

    private fun startPlayback(next: PlayMode) {
        if (next == PlayMode.SONG && SongStore.song.totalBars() == 0) return
        if (playing) stopPlayback()
        // 時計（Transport）は 1 つなので、鑑賞モードと同時には鳴らせない（本家と同じ）。
        AppreciationScreen.stop()
        KnobScreen.stop()
        playing = true
        mode = next
        val run = ++runs
        // 鳴らし始めは、いまの曲を最初から用意する。
        swaps++
        swapping = false
        followSuspended = false
        playBar = 0
        playStep = 0
        recentSteps.clear()
        alreadyHeard.clear()
        throughFrom = null // 同じ曲でも、曲構成とチェーンでは並びが違う
        refreshThrough()
        redrawTransport()
        redrawBars()
        withAudio {
            if (!playing || run != runs) return@withAudio
            val t = Tone.getTransport()
            transport = t
            var kit = SongStore.song.drumKit
            for (index in 0 until DrumBuffers.size(kit)) DrumBuffers.of(ctx, kit, index)
            prepareAllNotes()
            if (playingThrough) prepareWaves(thenRefresh = false)
            val mixer = graph!!
            chordOut = ctx.createGain()
            chordOut.connect(mixer.input(ROW_CHORD))
            bassOut = ctx.createGain()
            bassOut.connect(mixer.input(ROW_BASS))
            leadOut = ctx.createGain()
            leadOut.connect(mixer.input(Instrument.LEAD.trackIndex))
            t.bpm.value = bpm

            scheduleId = t.scheduleRepeat(tick@{ beat: Double ->
                if (ending != null) return@tick
                if (playBar >= playLength()) {
                    // 短いパターンに切り替えたときも、頭の小節へ戻る。
                    playBar = 0
                    if (mode == PlayMode.SONG && !loopSong) {
                        val wait = beat - (ctx.currentTime as Double) + ENDING_SECONDS
                        ending = window.setTimeout({ stopPlayback() }, (wait * 1000).toInt())
                        return@tick
                    }
                }
                val time = beat + swingDelay(playStep)
                // 毎ステップ最新の状態を読む。ここでは何も計算せず、用意済みのものを鳴らすだけ。
                val now = notesAt(playBar)
                recentSteps.add(Onset(time, playBar, playStep))
                nextBeat = beat + secondsPerStep(bpm)
                fun fresh(row: Int) = alreadyHeard.isEmpty() || !alreadyHeard.remove(Triple(row, playBar, playStep))
                if (DrumBuffers.ready(SongStore.song.drumKit)) kit = SongStore.song.drumKit
                for (voice in Voice.entries) {
                    if (now.grid.isOn(voice.ordinal, playStep) && fresh(voice.ordinal)) {
                        val rate = if (kit.stage?.human == false) 1.0 else PlaybackEngine.drumRateAt(playBar, playStep, voice.ordinal)
                        val level = now.grid.levelAt(voice.ordinal, playStep)
                        playDrum(kit, voice, level, rate, time, mixer.input(voice.ordinal), playBar, playStep)
                    }
                }
                val quarter = secondsPerStep(bpm) * 4
                mixer.fm?.tempo(quarter)
                if (now.grid.isOn(Voice.KICK.ordinal, playStep)) mixer.fm?.kick(time, quarter, SongStore.song.soundSet.orStandard().pump)
                now.chord[playStep]?.let { if (fresh(ROW_CHORD)) playNotes(Instrument.CHORD, it, time, chordOut) }
                now.added[playStep]?.let { mixer.fm?.play(Instrument.CHORD.ordinal, it, time, choke = false) }
                now.bass[playStep]?.let { if (fresh(ROW_BASS)) playNotes(Instrument.BASS, listOf(it), time, bassOut) }
                now.lead[playStep]?.let { playNotes(Instrument.LEAD, listOf(it), time, leadOut) }
                if (pads.metronome && playStep % 4 == 0) playClick(time)
                showPlayhead()
                playStep++
                if (playStep == STEPS_PER_BAR) {
                    playStep = 0
                    playBar++
                    if (mode != PlayMode.PATTERN) BackgroundPlay.soon(0, ::prepareThroughBars)
                }
                Unit
            }, "16n")
            t.start()
        }
    }

    /** 鳴っている位置を示す。グリッドで光るのは、鳴っている小節を開いているときだけ。 */
    private fun showPlayhead() {
        if (following && !pressing) showSounding()
        val here = playingAt()?.patternBar
        barTabs.forEachIndexed { index, tab -> tab.classList.toggle("playing", index == here) }
        if (playStep == 0 && mode != PlayMode.PATTERN) {
            tabs.forEachIndexed { index, tab -> tab.classList.toggle("playing", index == soundingPattern()) }
            SongScreen.showPlaying()
        }
        val step = if (bar == here) playStep else -1
        roll.showStep(if (view == SeqView.LEAD) step else -1)
        if (view == SeqView.PAD) {
            val sounding = if (mode == PlayMode.PATTERN) plan else throughPlan
            pads.light(notesAt(playBar).grid, playStep, sounding.chordAt(playBar, playStep))
        }
        for (row in cells) {
            for (s in row.indices) {
                row[s].classList.toggle("playing", s == step)
            }
        }
        chordSlots.forEachIndexed { slot, cell -> cell.classList.toggle("playing", step >= 0 && slot == chordSlotOf(step)) }
    }

    /** 鳴っている小節を開く。曲の通しでは、パターンも一緒に替わる。 */
    private fun showSounding() {
        val sounding = soundingPattern()
        if (sounding != selected) {
            selected = sounding
            plan = PlaybackPlan.single(SongStore.song, selected)
            redrawTabs()
            showBar(playingAt()!!.patternBar)
        } else {
            val here = playingAt()!!.patternBar
            if (bar != here) showBar(here)
        }
    }

    /** 鳴っていれば止める。 */
    fun stop() {
        if (playing) stopPlayback()
    }

    private fun stopPlayback() {
        playing = false
        SoundMonitor.hush()
        ending?.let { window.clearTimeout(it) }
        ending = null
        // 鳴っていないと叩いた位置が決まらないので、録音も一緒に終わる（本家と同じ）。
        stopRecording()
        chokes.clear()
        redrawTransport()
        val t = transport
        if (t != null) {
            val id = scheduleId
            if (id != null) t.clear(id)
            t.stop()
            graph?.fm?.stop(STOP_FADE_SECONDS)
            for (out in listOf(chordOut, bassOut, leadOut)) out.gain.setTargetAtTime(0.0, ctx.currentTime, STOP_FADE_SECONDS)
        }
        for (row in cells) {
            for (cell in row) cell.classList.remove("playing")
        }
        for (cell in chordSlots + barTabs + tabs) cell.classList.remove("playing")
        redrawBars()
        roll.showStep(-1)
        pads.light(null, 0, null)
    }
}
