package com.example.rhythmbox.web

import kotlinx.browser.window
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement

/**
 * ブラウザの「戻る」で、不意にページを離れないようにする。
 *
 * ページの控えを履歴にもう 1 つ積んでおき、「戻る」が押されたら（控えが外れるだけで、
 * ページは開いたまま）、離れてよいかを尋ねる。ブラウザが用意している確認（beforeunload）は、
 * iPhone では出ず、再読み込みでも出てしまうので使わない。
 *
 * 触られる前に積んだ控えは、ブラウザが「戻る」で飛ばすことがある。最初に触られたときに積む。
 */
object LeaveGuard {
    private val dialog by lazy { byId<HTMLElement>("leave-dialog") }
    private val isOpen: Boolean get() = dialog.hasAttribute("open")

    /** 控えの上にいるか。再読み込みしても残る。 */
    private val armed: Boolean get() = window.history.state.asDynamic()?.guard == true

    /** 前のページが無い（新しいタブで開いた）。「戻る」でタブが閉じる。 */
    private var firstPage = false

    fun init() {
        for (type in listOf("click", "pointerup", "keydown")) window.addEventListener(type, { arm() }, true)
        window.addEventListener("popstate", { if (!armed && !isOpen) ask() })
        window.addEventListener("pageshow", { if (isOpen) close() })
        byId<HTMLButtonElement>("leave-stay").onclick = {
            close()
            arm()
        }
        byId<HTMLButtonElement>("leave-go").onclick = {
            close()
            window.history.back()
            // 前のページが無ければ、プログラムからは閉じられない。もう一度「戻る」を押してもらう。
            if (firstPage) showNote()
            Unit
        }
    }

    private fun arm() {
        if (armed || isOpen) return
        val activation = window.navigator.asDynamic().userActivation
        if (activation != null && activation.isActive != true) return
        firstPage = window.history.length == 1 || (firstPage && window.history.length == 2)
        window.history.pushState(js("({ guard: true })"), "")
        byId<HTMLElement>("leave-note").classList.add("hidden")
    }

    private fun ask() {
        byId<HTMLElement>("leave-about").textContent =
            if (SongStore.saveNow()) "作った曲は、自動で保存してあります。次に開いたときに、続きから作れます。"
            else "曲を保存できていません。閉じると、最後に保存したあとの変更が消えます。"
        dialog.asDynamic().showModal()
    }

    private fun close() {
        dialog.asDynamic().close()
    }

    private fun showNote() {
        val note = byId<HTMLElement>("leave-note")
        note.classList.remove("hidden")
        window.setTimeout({ note.classList.add("hidden") }, NOTE_MS)
    }

    private const val NOTE_MS = 5000
}
