package com.example.rhythmbox.web

import com.example.rhythmbox.core.Bar
import com.example.rhythmbox.core.Bassline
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
import com.example.rhythmbox.core.Voicing
import com.example.rhythmbox.core.chordSlotOf
import com.example.rhythmbox.core.chordStepOf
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
 * 「パターン」画面（Android 版の Sequencer 画面に相当）。段階的に機能を
 * 増やしている途中で、今はドラム・コード・ベースの打ち込みグリッド、
 * 再生、ランダム生成、強弱・ミュート、パターン A〜H の切り替え、帯での
 * コード配置、ミキサー、曲の保存が使える（第 8 段）。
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
 * 決まった長さ（1 小節）のループなので、鑑賞モードのような先読みは不要。
 * 鳴らす音（[ToneNote]）は、打ち込みや設定を変えたときに**再生中の
 * コールバックの外**で用意しておき（[prepareNotes]）、ステップごとの
 * コールバックは用意済みのものを鳴らすだけに専念させる。
 */
object SequencerScreen {
    private const val LONG_PRESS_MS = 450

    /** 試聴の長さ（秒）。 */
    private const val PREVIEW_SECONDS = 0.6

    /** 試聴を予約する先（秒）。今すぐにすると、準備のあいだに頭が欠けることがある。 */
    private const val PREVIEW_DELAY_SECONDS = 0.02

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
    private val patternChords: List<Chord> get() = SongStore.song.patternChords
    private var selected = 0

    /** 選んでいるパターン。 */
    private var pattern: Pattern
        get() = patterns[selected]
        set(value) = SongStore.update { it.withPattern(selected, value) }

    /** 選んでいるパターンの和音。 */
    private var chord: Chord
        get() = patternChords[selected]
        set(value) = SongStore.update { it.withPatternChord(selected, value) }

    private val bpm: Int get() = SongStore.song.bpm

    private var ctx: dynamic = null
    private var transport: dynamic = null
    private var scheduleId: dynamic = null
    private var graph: MixerGraph? = null
    private var tones: TonePlayer? = null

    /** 変換済みのドラム。もう一方のキットは、選ばれてから少しずつ用意する。 */
    private val drumKits = mutableMapOf<DrumKit, List<dynamic>>()
    private val tonal = MutableList(Song.PATTERN_COUNT) { TonalNotes(emptyMap(), emptyMap()) }

    /** 止め合う組ごとに、最後に鳴らしたドラム。 */
    private val ringingDrums = mutableMapOf<Voice, dynamic>()

    /** 今回の再生の和音とベースが通る所。停止したらここを絞る。 */
    private var chordOut: dynamic = null
    private var bassOut: dynamic = null
    private var playing = false
    private var absoluteStep = 0

    private val rowViews = mutableMapOf<Int, Pair<HTMLElement, HTMLButtonElement>>()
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
            // 行の番号は、ミキサーのトラック番号と同じ並び（コードとベースはドラムの後ろ）。
            muteButton.addEventListener("click", { MixerDialog.toggleMute(row) })
            rowViews[row] = rowDiv to muteButton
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

        fun onChordChange() {
            chord = Chord(root = chordRootSelect.value.toInt(), quality = ChordQuality.valueOf(chordQualitySelect.value))
            redrawChords()
            prepareNotes()
        }
        chordRootSelect.addEventListener("change", { onChordChange() })
        chordQualitySelect.addEventListener("change", { onChordChange() })
        MixerDialog.init(
            onLevels = {
                redrawMutes()
                graph?.apply(MixerDialog.song)
            },
            onSound = {
                prepareAllNotes()
                if (ctx != null) prepareKit(MixerDialog.song.drumKit)
            },
        )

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
            showSong()
        }
        SongStore.onChangedElsewhere = { showSong() }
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
        byId<HTMLSelectElement>("seq-chord-root").value = chord.root.toString()
        byId<HTMLSelectElement>("seq-chord-quality").value = chord.quality.name
        redrawGrid()
        redrawTabs()
        redrawChords()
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
        prepareNotes()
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
        prepareNotes()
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

    /**
     * ドラムを 1 発鳴らす。本家と同じく、打点の位置で高さをわずかに揺らし、
     * 同じ音色の前の音は止める（ハイハットはクローズドとオープンで止め合う）。
     */
    private fun playDrum(buffer: dynamic, voice: Voice, step: Int, time: Double, destination: dynamic) {
        val source = ctx.createBufferSource()
        source.buffer = buffer
        source.playbackRate.value = PlaybackEngine.drumRateAt(0, step, voice.ordinal)
        val gainNode = ctx.createGain()
        gainNode.gain.value = pattern.levelAt(voice.ordinal, step).gain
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

    /** 1 パターンぶんの、ステップごとに鳴らすコードとベースの音。 */
    private class TonalNotes(val chord: Map<Int, List<ToneNote>>, val bass: Map<Int, ToneNote>)

    /** 選んでいるパターンの CHD/BAS を用意し直す。まだ音を出せない間は何もしない。 */
    private fun prepareNotes() {
        if (ctx != null) tonal[selected] = notesOf(selected)
    }

    /**
     * 全パターンぶんを用意し直す（再生開始時と、全パターンに効く設定の変更時）。
     * 先に用意しておくことで、再生中の A〜H 切り替えでは計算が走らない。
     */
    private fun prepareAllNotes() {
        if (ctx == null) return
        for (index in patterns.indices) tonal[index] = notesOf(index)
    }

    /** 「伸び」を反映した音色。 */
    private fun timbreOf(instrument: Instrument): ToneSynth.Timbre {
        val mix = MixerDialog.song
        return with(ToneSynth) { timbre(instrument, set = mix.soundSet).withHold(mix.track(instrument.trackIndex).hold) }
    }

    /** 何を鳴らすかは [PlaybackEngine] の fireStep と同じ決め方。 */
    private fun notesOf(index: Int): TonalNotes {
        val mix = MixerDialog.song
        val player = tones!!
        val pattern = patterns[index]
        val plan = planOf(index)
        val chordTimbre = timbreOf(Instrument.CHORD)
        val bassTimbre = timbreOf(Instrument.BASS)
        val chordNotes = mutableMapOf<Int, List<ToneNote>>()
        val bassNotes = mutableMapOf<Int, ToneNote>()
        for (step in 0 until STEPS_PER_BAR) {
            if (pattern.isOn(ROW_CHORD, step)) {
                val gate = PlaybackEngine.holdFrames(
                    pattern.nextHit(ROW_CHORD, step) - step, chordTimbre.maxGateSteps, bpm, sampleRate,
                )
                val velocity = pattern.levelAt(ROW_CHORD, step).gain
                val voicing = voicingAt(plan, step)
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
                    chord = plan.chordAt(0, step),
                    next = plan.nextChordAt(0, step),
                    hitIndex = pattern.hitIndex(ROW_BASS, step),
                    last = nextHit >= plan.nextChangeStepAt(0, step),
                    style = mix.bassStyle,
                )
                val gate = PlaybackEngine.holdFrames(nextHit - step, bassTimbre.maxGateSteps, bpm, sampleRate)
                bassNotes[step] =
                    player.note(Instrument.BASS, midi, bassTimbre, gate, pattern.levelAt(ROW_BASS, step).gain)
            }
        }
        return TonalNotes(chordNotes, bassNotes)
    }

    /** 「積み方」を反映した和音の音。高速アルペジオには低いルートを足さない（本家と同じ）。 */
    private fun voicingAt(plan: PlaybackPlan, step: Int): List<Int> {
        val mix = MixerDialog.song
        val chord = plan.chordAt(0, step)
        val notes = if (mix.chordVoicing.smooth) plan.voicingAt(0, step) else chord.voicing()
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
            }
            block()
        })
    }

    private fun startPlayback() {
        playing = true
        byId<HTMLElement>("seq-toggle").textContent = "停止"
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
            t.bpm.value = bpm
            absoluteStep = 0

            scheduleId = t.scheduleRepeat({ time: Double ->
                val step = absoluteStep % STEPS_PER_BAR
                // パターンは毎ステップ最新の状態を読む。ここでは何も計算せず、
                // 用意済みのものを鳴らすだけ。
                if (MixerDialog.song.drumKit in drumKits) kit = MixerDialog.song.drumKit
                val drums = drumKits.getValue(kit)
                for (voice in Voice.entries) {
                    if (pattern.isOn(voice.ordinal, step)) {
                        playDrum(drums[voice.ordinal], voice, step, time, mixer.input(voice.ordinal))
                    }
                }
                tonal[selected].chord[step]?.forEach { player.play(it, time, chordOut) }
                tonal[selected].bass[step]?.let { player.play(it, time, bassOut) }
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
        byId<HTMLElement>("seq-toggle").textContent = "再生"
        val t = transport
        if (t != null) {
            val id = scheduleId
            if (id != null) t.clear(id)
            t.stop()
            for (out in listOf(chordOut, bassOut)) out.gain.setTargetAtTime(0.0, ctx.currentTime, STOP_FADE_SECONDS)
        }
        for (row in cells) {
            for (cell in row) cell.classList.remove("playing")
        }
        for (cell in chordSlots) cell.classList.remove("playing")
    }
}
