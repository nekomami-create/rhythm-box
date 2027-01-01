package com.example.rhythmbox.web

import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.Element
import org.w3c.dom.HTMLElement
import kotlin.math.abs

/**
 * 画面を左右に速く払うと、隣のタブへ移る。
 *
 * 指で回す・弾く・叩く部品と、横に送れる列の上では、払っても移らない。
 * 譜面のマスの長押しと紛れないよう、長押しになる前に離した動きだけを拾う。
 */
object TabFlick {
    private class Start(val x: Double, val y: Double, val time: Double)

    private var start: Start? = null

    fun init() {
        val passive = js("({ passive: true })")
        fun on(type: String, handler: (dynamic) -> Unit) = document.asDynamic().addEventListener(type, handler, passive)
        on("touchstart") { e ->
            val touch = e.touches[0]
            start = if (e.touches.length == 1 && canStart(e.target.unsafeCast<Element>(), touch.clientX as Double)) {
                Start(touch.clientX as Double, touch.clientY as Double, e.timeStamp as Double)
            } else {
                null
            }
        }
        on("touchcancel") { start = null }
        on("touchend") end@{ e ->
            val from = start ?: return@end
            start = null
            val touch = e.changedTouches[0]
            val dx = (touch.clientX as Double) - from.x
            val dy = (touch.clientY as Double) - from.y
            val quick = (e.timeStamp as Double) - from.time < MAX_MS
            if (quick && abs(dx) >= MIN_PX && abs(dx) > abs(dy) * 2) move(if (dx < 0) 1 else -1)
        }
    }

    private fun canStart(target: Element, x: Double): Boolean {
        // 画面の端から払う動きは、スマホの「戻る」。
        if (x < EDGE_PX || x > window.innerWidth - EDGE_PX) return false
        // 拡大しているあいだは、見える範囲を動かす操作。
        val zoom = window.asDynamic().visualViewport?.scale as? Double ?: 1.0
        if (zoom > 1.01) return false
        if (target.closest("main, #nav") == null || target.closest(HANDS_ON) != null) return false
        return generateSequence(target) { it.parentElement }.none {
            it.scrollWidth > it.clientWidth && window.getComputedStyle(it).overflowX in listOf("auto", "scroll")
        }
    }

    private fun move(by: Int) {
        val tabs = document.querySelectorAll("#nav [data-screen]")
        val names = List(tabs.length) { (tabs.item(it) as Element).getAttribute("data-screen")!! }
        val next = names.getOrNull(names.indexOf(currentScreen) + by) ?: return
        showScreen(next)
        // 払った向きに、画面が入ってくるように見せる。
        val main = document.querySelector("main") as HTMLElement
        main.classList.remove("flick-next", "flick-back")
        main.offsetWidth
        main.classList.add(if (by > 0) "flick-next" else "flick-back")
    }

    /** 指で直に動かす部品。 */
    private const val HANDS_ON = "dialog, input, select, textarea, .pad-button, .synth-dial, .synth-keys"
    private const val EDGE_PX = 24.0
    private const val MIN_PX = 50.0

    /** 譜面の長押し（450 ミリ秒）より短くする。 */
    private const val MAX_MS = 400.0
}
