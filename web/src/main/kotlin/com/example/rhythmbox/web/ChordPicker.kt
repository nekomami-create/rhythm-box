package com.example.rhythmbox.web

import com.example.rhythmbox.core.Chord
import com.example.rhythmbox.core.ChordQuality
import com.example.rhythmbox.core.ChordSuggestion
import kotlinx.browser.document
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.events.Event

/** コードを選ぶダイアログ（Android 版の ChordPickerDialog に相当）。 */
object ChordPicker {
    private var chord = Chord()
    private var suggestions: List<ChordSuggestion> = emptyList()
    private var onPreview: (Chord) -> Unit = {}
    private var onPick: (Chord) -> Unit = {}
    private var onRemove: () -> Unit = {}

    fun init() {
        val dialog = byId<HTMLElement>("chord-dialog")
        byId<HTMLButtonElement>("chord-ok").onclick = {
            close()
            onPick(chord)
        }
        byId<HTMLButtonElement>("chord-remove").onclick = {
            close()
            onRemove()
        }
        byId<HTMLButtonElement>("chord-cancel").onclick = { close() }
        // 中身は子要素が覆っているので、dialog 自身へのクリックは枠の外（背景）だけ。
        dialog.addEventListener("click", { e: Event -> if (e.target == dialog) close() })
    }

    /** [removable] は、その枠にすでにコードが置いてあるか。 */
    fun open(
        title: String,
        suggestionTitle: String,
        current: Chord,
        removable: Boolean,
        suggestions: List<ChordSuggestion>,
        onPreview: (Chord) -> Unit,
        onPick: (Chord) -> Unit,
        onRemove: () -> Unit,
    ) {
        chord = current
        this.suggestions = suggestions
        this.onPreview = onPreview
        this.onPick = onPick
        this.onRemove = onRemove
        byId<HTMLElement>("chord-title").textContent = title
        byId<HTMLElement>("chord-suggest-title").textContent = suggestionTitle
        byId<HTMLElement>("chord-remove").classList.toggle("hidden", !removable)
        render()
        byId<HTMLElement>("chord-dialog").asDynamic().showModal()
    }

    private fun close() {
        byId<HTMLElement>("chord-dialog").asDynamic().close()
    }

    private fun choose(next: Chord) {
        chord = next
        render()
        onPreview(next)
    }

    private fun render() {
        byId<HTMLElement>("chord-name").textContent = chord.name
        fill(
            "chord-suggestions",
            suggestions.map { Triple("${it.chord.name}  ${it.degree}", it.chord == chord, it.chord) },
        )
        fill(
            "chord-roots",
            Chord.ROOT_NAMES.mapIndexed { root, name ->
                Triple(name, root == chord.root.mod(12), chord.copy(root = root))
            },
        )
        fill(
            "chord-qualities",
            ChordQuality.entries.map {
                Triple(it.suffix.ifEmpty { "maj" }, it == chord.quality, chord.copy(quality = it))
            },
        )
        // ルート以外の構成音は、そのままベースに置いて自然に響く。
        val basses = chord.quality.intervals.drop(1).map { (chord.root + it).mod(12) }.distinct().take(3)
        fill(
            "chord-basses",
            listOf(Triple("なし", chord.bass == null, chord.copy(bass = null))) +
                basses.map { Triple(Chord.ROOT_NAMES[it], chord.bass == it, chord.copy(bass = it)) },
        )
    }

    /** [options] は、表示名・選択中か・押したときのコード。 */
    private fun fill(id: String, options: List<Triple<String, Boolean, Chord>>) {
        val box = byId<HTMLElement>(id)
        box.innerHTML = ""
        for ((label, picked, next) in options) {
            val button = document.createElement("button") as HTMLButtonElement
            button.type = "button"
            button.className = "chord-chip" + (if (picked) " active" else "")
            button.textContent = label
            button.setAttribute("aria-pressed", picked.toString())
            button.addEventListener("click", { choose(next) })
            box.appendChild(button)
        }
    }
}
