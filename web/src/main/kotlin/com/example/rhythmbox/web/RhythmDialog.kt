package com.example.rhythmbox.web

import com.example.rhythmbox.core.RhythmStyle
import kotlinx.browser.document
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLSelectElement
import org.w3c.dom.events.Event

/** パターン画面の「ランダム」で開く、リズムの一覧。押すとすぐに作る（Android 版のメニューに相当）。 */
object RhythmDialog {
    private lateinit var dialog: HTMLElement

    fun init() {
        dialog = byId("rhythm-dialog")
        val list = byId<HTMLElement>("rhythm-styles")
        list.appendChild(choice("おまかせ", "下の ${RhythmStyle.entries.size} 種類から、自動で 1 つ選ぶ", null))
        for (style in RhythmStyle.entries) list.appendChild(choice(style.label, Words.about(style), style))
        byId<HTMLButtonElement>("seq-randomize").onclick = { open() }
        byId<HTMLButtonElement>("rhythm-cancel").onclick = { close() }
        // 中身は子要素が覆っているので、dialog 自身へのクリックは枠の外（背景）だけ。
        dialog.addEventListener("click", { e: Event -> if (e.target == dialog) close() })
    }

    private fun open() {
        // 選んでいるあいだに、再生が次の小節やパターンへ進んでも、作り直す所は変えない。
        val pattern = SongStore.song.pattern(SequencerScreen.holdPattern())
        byId<HTMLElement>("rhythm-hint").textContent =
            "パターン ${pattern.name} のドラム・コード・ベースを、選んだリズムで作り直します。メロディは変わりません。"
        // 1 小節のパターンでは、どちらを選んでも同じになる。
        byId<HTMLElement>("rhythm-scope-field").classList.toggle("hidden", pattern.barCount == 1)
        dialog.asDynamic().showModal()
    }

    private fun choice(name: String, about: String, style: RhythmStyle?): HTMLElement {
        val button = document.createElement("button") as HTMLButtonElement
        button.type = "button"
        val title = document.createElement("b")
        title.textContent = name
        val note = document.createElement("small")
        note.textContent = about
        button.append(title, note)
        button.onclick = {
            close()
            SequencerScreen.generateRhythm(style, byId<HTMLSelectElement>("seq-rhythm-scope").value == "bar")
        }
        return button
    }

    private fun close() {
        dialog.asDynamic().close()
    }
}
