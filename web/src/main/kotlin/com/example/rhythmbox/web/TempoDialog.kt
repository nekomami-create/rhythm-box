package com.example.rhythmbox.web

import com.example.rhythmbox.core.Song
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.events.Event

/**
 * 「テンポ」。速さとハネを変える。鑑賞モードの画面では、流れている音の速さだけ
 * （本家の鑑賞モードのつまみと同じ。別の曲調に変えると、その曲調の速さに戻る）。
 */
object TempoDialog {
    private lateinit var dialog: HTMLElement
    private lateinit var number: HTMLInputElement
    private lateinit var slider: HTMLInputElement

    private val listening: Boolean get() = currentScreen == "appreciate"
    private val bpm: Int get() = (if (listening) AppreciationScreen.bpm else null) ?: SongStore.song.bpm

    fun init() {
        dialog = byId("tempo-dialog")
        number = byId("seq-bpm")
        slider = byId("tempo-slider")
        byId<HTMLButtonElement>("tool-tempo").onclick = { open() }
        byId<HTMLButtonElement>("tempo-close").onclick = { dialog.asDynamic().close() }
        // 中身は子要素が覆っているので、dialog 自身へのクリックは枠の外（背景）だけ。
        dialog.addEventListener("click", { e: Event -> if (e.target == dialog) dialog.asDynamic().close() })
        byId<HTMLButtonElement>("tempo-less").onclick = { put(bpm - 1) }
        byId<HTMLButtonElement>("tempo-more").onclick = { put(bpm + 1) }
        number.addEventListener("change", { put(number.value.toIntOrNull() ?: bpm) })
        slider.addEventListener("input", {
            number.value = slider.value
            if (listening) AppreciationScreen.setBpm(slider.value.toInt(), done = false)
        })
        slider.addEventListener("change", { put(slider.value.toInt()) })
    }

    private fun open() {
        byId<HTMLElement>("tempo-title").textContent = if (listening) "テンポ（鑑賞モード）" else "テンポ"
        byId<HTMLElement>("tempo-swing").classList.toggle("hidden", listening)
        byId<HTMLElement>("tempo-note").textContent =
            if (listening) "いま流れている曲調のあいだ、この速さで続きます。別の曲調に変えると、その曲調の速さになります。"
            else "ハネを上げると、裏の 16 分音符が後ろにずれて、跳ねるノリになります。"
        refresh()
        dialog.asDynamic().showModal()
    }

    private fun put(value: Int) {
        val next = value.coerceIn(Song.MIN_BPM, Song.MAX_BPM)
        if (listening) {
            AppreciationScreen.setBpm(next, done = true)
        } else {
            SongStore.update { it.copy(bpm = next) }
            SequencerScreen.showSong()
        }
        refresh()
    }

    /** 表示を、いまの速さに合わせる。 */
    fun refresh() {
        number.value = bpm.toString()
        slider.value = bpm.toString()
    }
}
