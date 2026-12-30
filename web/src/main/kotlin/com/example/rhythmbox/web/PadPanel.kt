package com.example.rhythmbox.web

import com.example.rhythmbox.core.Chord
import com.example.rhythmbox.core.ChordPads
import com.example.rhythmbox.core.ChordSuggester
import com.example.rhythmbox.core.Instrument
import com.example.rhythmbox.core.MusicKey
import com.example.rhythmbox.core.Pattern
import com.example.rhythmbox.core.ROW_BASS
import com.example.rhythmbox.core.ROW_CHORD
import com.example.rhythmbox.core.Scale
import com.example.rhythmbox.core.Song
import com.example.rhythmbox.core.SongEditor
import com.example.rhythmbox.core.Voice
import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLSelectElement
import org.w3c.dom.events.Event
import org.w3c.dom.pointerevents.PointerEvent

/**
 * 叩いて鳴らすパッド（Android 版の PadScreen に相当）。ドラム 8 音色 + コード + ベースか、
 * 調のコードを並べる。鳴らすのも録るのも [Host] の仕事で、ここは並べて光らせるだけ。
 */
internal class PadPanel(private val host: Host) {
    interface Host {
        /** グリッドの [row] のパッドを叩いた。 */
        fun hitRow(row: Int, event: Event)

        fun hitChord(chord: Chord, event: Event)

        /** 指を離した。 */
        fun released()

        /** コードパッドの [index] 番目の和音を選び直す。 */
        fun assign(index: Int)

        /** パッドの設定を変える。[undoable] なら「戻す」で取り消せるようにする。 */
        fun changeSong(undoable: Boolean, change: (Song) -> Song)

        fun modeChanged()
    }

    private class Pad(val view: HTMLButtonElement, val row: Int?, val chord: Chord?)

    /** コードを並べているか。切ならドラム。 */
    var chordMode = false
        private set

    /** 叩いた音を強く録るか。 */
    var accent = false
        private set
    var metronome = false
        private set

    /** いま並んでいる和音。 */
    var chords: List<Chord> = emptyList()
        private set

    private var pads: List<Pad> = emptyList()

    /** 並べ直しが要るかを見るための、前に並べたときの中身。 */
    private var shown: List<Any> = emptyList()
    private var key = MusicKey(0)

    init {
        for ((id, value) in listOf("pad-drum" to false, "pad-chord" to true)) {
            byId<HTMLButtonElement>(id).onclick = {
                chordMode = value
                host.modeChanged()
            }
        }
        toggle("pad-accent") { accent = !accent; accent }
        toggle("pad-metronome") { metronome = !metronome; metronome }
        byId<HTMLButtonElement>("pad-standalone").onclick = {
            host.changeSong(false) { it.copy(chordPadStandalone = !it.chordPadStandalone) }
        }
        byId<HTMLButtonElement>("pad-sevenths").onclick = {
            host.changeSong(false) { it.copy(chordPadSevenths = !it.chordPadSevenths) }
        }
        byId<HTMLButtonElement>("pad-reset").onclick = {
            host.changeSong(true) { it.copy(chordPads = emptyList()) }
        }

        val root = byId<HTMLSelectElement>("pad-key-root")
        val scale = byId<HTMLSelectElement>("pad-key-scale")
        scale.setOptions(Scale.entries.map { it.name to it.label })
        root.addEventListener("change", {
            val picked = root.value.toIntOrNull()?.let { MusicKey(it, Scale.valueOf(scale.value)) }
            host.changeSong(false) { it.copy(key = picked) }
        })
        scale.addEventListener("change", {
            val picked = MusicKey(key.tonic.mod(12), Scale.valueOf(scale.value))
            host.changeSong(false) { it.copy(key = picked) }
        })
    }

    private fun toggle(id: String, flip: () -> Boolean) {
        val button = byId<HTMLButtonElement>(id)
        button.onclick = { button.setAttribute("aria-pressed", flip().toString()) }
    }

    /** [song] の内容に合わせて並べ直す。 */
    fun draw(song: Song, key: MusicKey, recording: Boolean) {
        this.key = key
        val alone = song.chordPadStandalone
        chords = when {
            !alone -> ChordPads.resolve(song.chordPads, key)
            song.chordPadSevenths -> ChordPads.withSevenths(ChordPads.primary(key))
            else -> ChordPads.primary(key)
        }
        for ((id, on) in listOf(
            "pad-drum" to !chordMode,
            "pad-chord" to chordMode,
            "pad-standalone" to alone,
            "pad-sevenths" to song.chordPadSevenths,
            "pad-record" to recording,
        )) byId<HTMLElement>(id).setAttribute("aria-pressed", on.toString())
        byId<HTMLElement>("pad-record").textContent = if (recording) "録音中" else "録音"
        byId<HTMLElement>("pad-chord-tools").classList.toggle("hidden", !chordMode)
        byId<HTMLElement>("pad-sevenths").classList.toggle("hidden", !alone)
        byId<HTMLElement>("pad-reset").classList.toggle("hidden", alone)
        byId<HTMLButtonElement>("pad-reset").disabled = song.chordPads.isEmpty()
        byId<HTMLElement>("pad-clear").textContent = if (chordMode) "コードを消す" else "打ち込みを消す"
        drawKey(song)

        val message = byId<HTMLElement>("pad-message")
        message.classList.toggle("recording", recording)
        message.textContent = when {
            recording && chordMode -> "弾いたコードが、いま鳴っている所に入ります。"
            recording -> "叩いた音が、近いステップに寄せて入ります。"
            chordMode && alone -> "この調の主和音です。"
            chordMode -> "長押し（右クリック）で和音を選び直せます。"
            else -> "叩くと鳴ります。「録音」で打ち込みに入ります。"
        }

        val grid = byId<HTMLElement>("pad-grid")
        val content: List<Any> = if (chordMode) listOf(chords, key, alone) else listOf("drums")
        if (content == shown) return
        shown = content
        grid.innerHTML = ""
        pads = if (chordMode) chordPads(alone) else rowPads()
        for (pad in pads) grid.appendChild(pad.view)
    }

    private fun drawKey(song: Song) {
        val root = byId<HTMLSelectElement>("pad-key-root")
        val auto = ChordSuggester.detectKey(SongEditor.chords(song))
        root.setOptions(
            listOf("" to "自動 ${auto.name}") + Chord.ROOT_NAMES.mapIndexed { index, name -> index.toString() to name },
            selectedValue = song.key?.tonic?.mod(12)?.toString() ?: "",
        )
        byId<HTMLSelectElement>("pad-key-scale").value = key.scale.name
    }

    private fun rowPads(): List<Pad> {
        val rows = Voice.entries.map { Triple(it.ordinal, it.shortLabel, it.label) } +
            Triple(ROW_CHORD, Instrument.CHORD.shortLabel, "コード") +
            Triple(ROW_BASS, Instrument.BASS.shortLabel, "ベース")
        return rows.map { (row, label, caption) ->
            val view = padView(label, caption, { host.hitRow(row, it) }, onHold = null)
            if (row >= ROW_CHORD) view.classList.add("melodic")
            // 9 個のあとに 1 つ余る。幅いっぱいに置いて押しやすくする（本家と同じ）。
            if (row == ROW_BASS) view.classList.add("wide")
            Pad(view, row, chord = null)
        }
    }

    private fun chordPads(alone: Boolean): List<Pad> {
        val degrees = key.degreeLabels()
        val diatonic = key.diatonicChords()
        return chords.mapIndexed { index, chord ->
            // 7 つだけのときは度数の順そのもの。12 個のほうは 7th や自分で選んだ和音も並ぶので、根音で探す。
            val degree = if (alone) index else diatonic.indexOfFirst { it.root == chord.root }
            val hold = if (alone) null else ({ host.assign(index) })
            val view = padView(chord.name, degrees.getOrElse(degree) { "" }, { host.hitChord(chord, it) }, hold)
            view.classList.add("melodic")
            Pad(view, row = null, chord = chord)
        }
    }

    /** 鳴っているステップのパッドを光らせる。[grid] が null なら全部消す。 */
    fun light(grid: Pattern?, step: Int, sounding: Chord?) {
        for (pad in pads) {
            val on = grid != null &&
                if (pad.row != null) grid.isOn(pad.row, step) else grid.isOn(ROW_CHORD, step) && pad.chord == sounding
            pad.view.classList.toggle("playing", on)
        }
    }

    /**
     * 叩いた瞬間に鳴らしたいので、離したときに来る click ではなく pointerdown で拾う。
     * 選び直しは、ほかの画面の長押しと同じ操作（タッチは長押し、マウスは右クリック）。
     */
    private fun padView(label: String, caption: String, onHit: (Event) -> Unit, onHold: (() -> Unit)?): HTMLButtonElement {
        val view = document.createElement("button") as HTMLButtonElement
        view.type = "button"
        view.className = "pad-button"
        view.appendChild(document.createElement("b").also { it.textContent = label })
        view.appendChild(document.createElement("small").also { it.textContent = caption })

        var holdTimer: Int? = null
        var flashTimer: Int? = null
        var touch = false
        fun hit(event: Event) {
            onHit(event)
            flashTimer?.let { window.clearTimeout(it) }
            view.classList.add("hit")
            flashTimer = window.setTimeout({ view.classList.remove("hit") }, FLASH_MS)
        }
        view.addEventListener("pointerdown", { e: Event ->
            val pointer = e as PointerEvent
            touch = pointer.pointerType != "mouse"
            if (pointer.button.toInt() == 0) {
                hit(e)
                if (touch && onHold != null) {
                    holdTimer?.let { window.clearTimeout(it) }
                    holdTimer = window.setTimeout(onHold, HOLD_MS)
                }
            }
        })
        for (type in listOf("pointerup", "pointercancel", "pointerleave")) {
            view.addEventListener(type, {
                holdTimer?.let { window.clearTimeout(it) }
                holdTimer = null
                if (type == "pointerup") host.released()
            })
        }
        view.addEventListener("contextmenu", { e: Event ->
            e.preventDefault()
            if (!touch) onHold?.invoke()
        })
        // detail が 0 の click は、指やマウスではなくキーボードなどから来たもの。
        view.addEventListener("click", { e: Event -> if (e.asDynamic().detail == 0) hit(e) })
        return view
    }

    private companion object {
        const val FLASH_MS = 120
        const val HOLD_MS = 450
    }
}
