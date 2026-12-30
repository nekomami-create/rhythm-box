package com.example.rhythmbox.web

import kotlinx.browser.document
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.events.Event

/** 「キーを変える」（Android 版の TransposeDialog に相当）。曲まるごとのキーを上げ下げする。 */
object TransposeDialog {
    private lateinit var dialog: HTMLElement

    fun init() {
        dialog = byId("transpose-dialog")
        // よく使う動かし幅だけを並べる。半音単位で刻めても迷うだけなので。
        val steps = byId<HTMLElement>("transpose-steps")
        for (shift in (-5..5).filter { it != 0 }) steps.appendChild(button(if (shift > 0) "+$shift" else "−${-shift}", shift))
        val octaves = byId<HTMLElement>("transpose-octaves")
        octaves.appendChild(button("1 オクターブ下", -12))
        octaves.appendChild(button("1 オクターブ上", 12))
        byId<HTMLButtonElement>("song-transpose").onclick = {
            showKey()
            dialog.asDynamic().showModal()
        }
        byId<HTMLButtonElement>("transpose-close").onclick = { close() }
        // 中身は子要素が覆っているので、dialog 自身へのクリックは枠の外（背景）だけ。
        dialog.addEventListener("click", { e: Event -> if (e.target == dialog) close() })
    }

    /** 聴きながら続けて動かせるよう、押しても閉じない。 */
    private fun button(label: String, shift: Int): HTMLButtonElement =
        (document.createElement("button") as HTMLButtonElement).also {
            it.type = "button"
            it.className = "seq-tab"
            it.textContent = label
            it.onclick = {
                SequencerScreen.transpose(shift)
                showKey()
            }
        }

    private fun showKey() {
        byId<HTMLElement>("transpose-key").textContent = "いまのキー: ${keyOf(SongStore.song).name}"
    }

    private fun close() {
        dialog.asDynamic().close()
    }
}
