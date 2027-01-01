package com.example.rhythmbox.web

import com.example.rhythmbox.core.Appreciation
import com.example.rhythmbox.core.Song
import kotlinx.browser.document
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.events.Event

/**
 * 鑑賞モードの「曲を保存」。聴いていいと思ったところを、編集できる曲として残す。
 * 開いているあいだも曲は流れ続けるので、どこを保存するかは、ボタンを押したときに決めておく。
 */
object KeepDialog {
    /** 選べる長さ（小節）。 */
    private val LENGTHS = listOf(4, 8, 16)
    private const val USUAL = 8

    private lateinit var dialog: HTMLElement
    private val buttons = mutableListOf<Pair<Int, HTMLButtonElement>>()
    private var heard: Heard? = null
    private var bars = USUAL
    private var kept: Song? = null

    fun init() {
        dialog = byId("keep-dialog")
        byId<HTMLButtonElement>("appr-keep").onclick = { open() }
        byId<HTMLButtonElement>("keep-close").onclick = { dialog.asDynamic().close() }
        dialog.addEventListener("click", { e: Event -> if (e.target == dialog) dialog.asDynamic().close() })
        val row = byId<HTMLElement>("keep-lengths")
        for (length in LENGTHS) {
            val button = document.createElement("button") as HTMLButtonElement
            button.type = "button"
            button.className = "seq-tab"
            button.textContent = "$length 小節"
            button.onclick = {
                bars = length
                redraw()
            }
            row.appendChild(button)
            buttons += length to button
        }
        byId<HTMLButtonElement>("keep-save").onclick = { save() }
        byId<HTMLButtonElement>("keep-open").onclick = { openKept() }
    }

    private fun open() {
        val now = AppreciationScreen.heard() ?: return
        heard = now
        kept = null
        bars = LENGTHS.last { it <= maxOf(LENGTHS.first(), minOf(USUAL, now.bars)) }
        byId<HTMLElement>("keep-status").textContent = ""
        redraw()
        dialog.asDynamic().showModal()
    }

    private fun redraw() {
        val now = heard ?: return
        for ((length, button) in buttons) {
            button.disabled = length > now.bars || kept != null
            button.setAttribute("aria-pressed", (length == bars).toString())
        }
        val tooLong = LENGTHS.filter { it > now.bars }
        byId<HTMLElement>("keep-note").textContent =
            "「曲を保存」を押したときに流れていた「${now.status.label}」の、直前の $bars 小節を保存します。メロディの切れ目に合わせて、${Appreciation.BLOCK} 小節ごとに区切ります。" +
                if (tooLong.isEmpty()) "" else "曲が始まったばかりなので、${tooLong.joinToString("と ") { "$it 小節" }}は、まだ選べません。"
        byId<HTMLElement>("keep-save").classList.toggle("hidden", kept != null)
        byId<HTMLElement>("keep-open").classList.toggle("hidden", kept == null)
    }

    private fun save() {
        val song = AppreciationScreen.songOf(heard ?: return, bars)
        val status = byId<HTMLElement>("keep-status")
        val made = SongStore.keep(song)
        if (made == null) {
            status.textContent = "保存できませんでした。ブラウザの保存容量がいっぱいか、保存が禁止されています。"
            return
        }
        kept = made
        status.textContent = "「${made.name}」という名前で保存しました。画面のいちばん上の曲名を押すと、いつでも開けます。"
        redraw()
    }

    /** 保存した曲を、曲構成の画面で開く。 */
    private fun openKept() {
        val made = kept ?: return
        dialog.asDynamic().close()
        AppreciationScreen.stop()
        SongStore.select(made.id)
        showScreen("song")
    }
}
