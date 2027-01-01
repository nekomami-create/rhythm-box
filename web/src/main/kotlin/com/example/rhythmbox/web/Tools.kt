package com.example.rhythmbox.web

import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement

/**
 * どの画面からも使える道具（サブモジュール）の帯。
 *
 * 画面は 2 種類に分けてある。上のタブで行き来する「場所」（曲構成・鑑賞モード・パターン・
 * パッド・リード）と、下の帯にいつもある「道具」。道具は開いている曲に効くので、どの場所で
 * 開いても同じものが出る。鑑賞モードには曲が無いので、流れている音に効くものだけを出す。
 *
 * ボタンを押したときの中身は、それぞれの画面（[MixerDialog] など）が持つ。
 */
object Tools {
    private val editing = listOf("song", "pattern", "pad", "lead", "fm", "strings")

    fun init() {
        byId<HTMLButtonElement>("seq-undo").onclick = { SequencerScreen.undo() }
        redraw()
    }

    /** 開いている画面に合わせる。 */
    fun redraw() {
        val listening = currentScreen == "appreciate"
        val song = currentScreen in editing || (currentScreen == "home" && HomeScreen.madeHere)
        val bar = byId<HTMLElement>("tools")
        bar.classList.toggle("hidden", !song && !listening)
        val buttons = bar.children
        for (i in 0 until buttons.length) {
            val button = buttons.item(i) as HTMLElement
            val always = button.id in listOf("seq-mixer", "tool-sound", "tool-tempo", "tool-guide")
            // 戻すと編集の画面へ移るので、入口では出さない。
            button.classList.toggle("hidden", !always && listening || button.id == "seq-undo" && currentScreen == "home")
        }
        byId<HTMLButtonElement>("tool-tempo").disabled = listening && AppreciationScreen.bpm == null
        showUndo()
    }

    fun showUndo() {
        byId<HTMLButtonElement>("seq-undo").disabled = !SequencerScreen.canUndo
    }
}
