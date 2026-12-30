package com.example.rhythmbox.web

import com.example.rhythmbox.core.Chord
import com.example.rhythmbox.core.MelodyGenerator
import com.example.rhythmbox.core.MusicKey
import com.example.rhythmbox.core.NoteRole
import com.example.rhythmbox.core.Pattern
import com.example.rhythmbox.core.PlaybackPlan
import com.example.rhythmbox.core.STEPS_PER_BAR
import com.example.rhythmbox.core.chordDegreeLabel
import com.example.rhythmbox.core.midiName
import com.example.rhythmbox.core.noteRole
import kotlinx.browser.document
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement

/**
 * リードのピアノロール（Android 版の LeadScreen の譜面に相当）。縦が音の高さ、
 * 横が 16 ステップ。描くだけで、書き換えは [SequencerScreen] が受け持つ。
 *
 * マスの色は、その位置で鳴る和音との関係を表す。本家は小節の頭の和音だけで
 * 塗るが、ここでは小節の途中で和音が変われば、そこから色も変わる。
 */
internal class LeadRoll(
    bind: (cell: HTMLElement, onTap: () -> Unit, onLongPress: () -> Unit) -> Unit,
    onTap: (step: Int, midi: Int) -> Unit,
    onHold: (step: Int) -> Unit,
    onKey: (midi: Int) -> Unit,
) {
    private val box = byId<HTMLElement>("lead-roll")
    private val pitches = (MelodyGenerator.HIGHEST_MIDI downTo MelodyGenerator.LOWEST_MIDI).toList()
    private val keys = mutableListOf<HTMLButtonElement>()
    private val cells = mutableListOf<List<HTMLElement>>()

    /** 今の各マスのクラス。再生中に小節が変わっても、変わったマスだけを触る。 */
    private val drawn = Array(pitches.size) { Array(STEPS_PER_BAR) { "" } }
    private var playingStep = -1

    init {
        for (midi in pitches) {
            val row = document.createElement("div") as HTMLElement
            row.className = "seq-row"
            val key = document.createElement("button") as HTMLButtonElement
            key.type = "button"
            key.setAttribute("aria-label", "${midiName(midi)} を試聴")
            key.appendChild(document.createElement("span").also { it.textContent = midiName(midi) })
            key.appendChild(document.createElement("small"))
            key.addEventListener("click", { onKey(midi) })
            row.appendChild(key)
            keys += key
            cells += List(STEPS_PER_BAR) { step ->
                val cell = document.createElement("div") as HTMLElement
                bind(cell, { onTap(step, midi) }, { onHold(step) })
                row.appendChild(cell)
                cell
            }
            box.appendChild(row)
        }
    }

    /** [plan] の [bar] 小節目を描く。 */
    fun draw(plan: PlaybackPlan, bar: Int, key: MusicKey) {
        val pattern = plan.patternAt(bar)
        val leadBar = plan.patternBarAt(bar)
        // 立場はオクターブによらないので、和音ごとに 12 音ぶんだけ調べる。
        val roles = mutableMapOf<Chord, List<NoteRole>>()
        val roleAt = List(STEPS_PER_BAR) { step ->
            val chord = plan.chordAt(bar, step)
            roles.getOrPut(chord) { List(12) { noteRole(it, chord, key) } }
        }
        val heads = List(STEPS_PER_BAR) { pattern.leadAt(leadBar, it) }
        val sounding = List(STEPS_PER_BAR) { pattern.soundingLead(leadBar, it) }
        val levels = List(STEPS_PER_BAR) { pattern.leadLevelAt(leadBar, it) }
        val first = plan.chordAt(bar)
        pitches.forEachIndexed { row, midi ->
            keys[row].className = "roll-key" + roleClass(roleAt[0][midi.mod(12)])
            keys[row].lastElementChild!!.textContent = chordDegreeLabel(midi, first) ?: ""
            for (step in 0 until STEPS_PER_BAR) {
                val head = heads[step] == midi
                val classes = "roll-cell" + (if (step % 4 == 0) " beat" else "") + roleClass(roleAt[step][midi.mod(12)]) + when {
                    head && levels[step] == Pattern.Level.ACCENT -> " head accent"
                    head && levels[step] == Pattern.Level.GHOST -> " head ghost"
                    head -> " head"
                    sounding[step] == midi -> " held"
                    else -> ""
                }
                if (drawn[row][step] == classes) continue
                drawn[row][step] = classes
                cells[row][step].className = classes + (if (step == playingStep) " playing" else "")
            }
        }
    }

    /** 鳴っている列を光らせる。[step] が負なら消す。 */
    fun showStep(step: Int) {
        if (step == playingStep) return
        for (row in cells) {
            if (playingStep >= 0) row[playingStep].classList.remove("playing")
            if (step >= 0) row[step].classList.add("playing")
        }
        playingStep = step
    }

    /** スマホでは全部の高さが入りきらないので、[bar] 小節目の音が見える所まで送る。 */
    fun scrollToNotes(plan: PlaybackPlan, bar: Int) {
        val notes = plan.patternAt(bar).let { pattern ->
            (0 until STEPS_PER_BAR).map { pattern.leadAt(plan.patternBarAt(bar), it) }.filter(Pattern::isNote)
        }
        val centre = if (notes.isEmpty()) START_MIDI else (notes.min() + notes.max()) / 2
        val height = box.scrollHeight.toDouble() / pitches.size
        box.scrollTop = (pitches.first() - centre + 0.5) * height - box.clientHeight / 2.0
    }

    private fun roleClass(role: NoteRole): String = when (role) {
        NoteRole.CHORD_TONE -> " chord"
        NoteRole.SCALE_TONE -> ""
        NoteRole.OUTSIDE -> " outside"
    }

    private companion object {
        /** 音が無いときに真ん中へ出す高さ（C5）。 */
        const val START_MIDI = 72
    }
}
