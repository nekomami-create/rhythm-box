package com.example.rhythmbox.web

import com.example.rhythmbox.core.Pattern
import kotlinx.browser.document
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.events.Event

/** A〜H から 1 つ選ぶダイアログ（Android 版の PatternPickerDialog に相当）。 */
object PatternPicker {
    private lateinit var dialog: HTMLElement

    fun init() {
        dialog = byId("copy-dialog")
        byId<HTMLButtonElement>("copy-cancel").onclick = { close() }
        // 中身は子要素が覆っているので、dialog 自身へのクリックは枠の外（背景）だけ。
        dialog.addEventListener("click", { e: Event -> if (e.target == dialog) close() })
    }

    /** [disabled] 番目は選べない。中身のあるパターンには枠が付く。 */
    fun open(title: String, hint: String, patterns: List<Pattern>, disabled: Int? = null, onPick: (Int) -> Unit) {
        byId<HTMLElement>("copy-title").textContent = title
        byId<HTMLElement>("copy-hint").textContent = hint
        val targets = byId<HTMLElement>("copy-targets")
        targets.innerHTML = ""
        patterns.forEachIndexed { index, item ->
            val button = document.createElement("button") as HTMLButtonElement
            button.type = "button"
            button.className = "seq-tab" + (if (item.isEmpty()) "" else " filled")
            button.textContent = item.name
            button.disabled = index == disabled
            button.onclick = {
                close()
                onPick(index)
            }
            targets.appendChild(button)
        }
        dialog.asDynamic().showModal()
    }

    private fun close() {
        dialog.asDynamic().close()
    }
}
