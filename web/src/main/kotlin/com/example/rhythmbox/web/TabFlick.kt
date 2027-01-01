package com.example.rhythmbox.web

import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.Element
import org.w3c.dom.HTMLElement
import org.w3c.dom.pointerevents.PointerEvent
import org.w3c.dom.pointerevents.PointerEventInit
import kotlin.math.abs

/**
 * 画面を指で左右に動かすと、隣のタブへ移る。
 *
 * 横に動かし始めたら画面が指についてきて、離したときに、十分に動いているか、
 * 払う勢いがあれば移る。足りなければ元へ戻る。縦の動きはブラウザに任せる（style.css の touch-action）。
 *
 * 指で回す・弾く・叩く部品と、横に送れる列の上からは始まらない。
 */
object TabFlick {
    private class Drag(val target: Element, val x: Double, val y: Double, val time: Double) {
        /** 横に動かしていると決まった。 */
        var sideways = false
        var dx = 0.0
        /** 最近の速さ（px / ミリ秒）。右向きが正。 */
        var speed = 0.0
        var lastTime = time
    }

    private var drag: Drag? = null
    private val main by lazy { document.querySelector("main") as HTMLElement }

    fun init() {
        val passive = js("({ passive: true })")
        fun on(type: String, handler: (dynamic) -> Unit) = document.asDynamic().addEventListener(type, handler, passive)
        on("touchstart") { e ->
            release()
            val touch = e.touches[0]
            val target = e.target.unsafeCast<Element>()
            if (e.touches.length == 1 && canStart(target, touch.clientX as Double)) {
                drag = Drag(target, touch.clientX as Double, touch.clientY as Double, e.timeStamp as Double)
            }
        }
        on("touchmove") { e -> drag?.let { follow(it, e.touches[0], e.timeStamp as Double) } }
        on("touchcancel") { release() }
        on("touchend") { e ->
            val done = drag
            release()
            if (done != null && done.sideways) {
                // 離す前に指を止めていたら、勢いは無い。
                val speed = if ((e.timeStamp as Double) - done.lastTime > STILL_MS) 0.0 else done.speed
                val toward = if (abs(speed) >= FLICK_SPEED) speed else if (abs(done.dx) >= FAR_PX) done.dx else 0.0
                // 動かした向きと逆に払ったときは、取りやめ。
                if (toward * done.dx > 0) move(if (toward < 0) 1 else -1)
            }
        }
        val view = window.asDynamic().visualViewport
        if (view != null) {
            view.addEventListener("resize", { document.documentElement!!.classList.toggle("zoomed", view.scale as Double > ZOOMED) })
        }
    }

    private fun canStart(target: Element, x: Double): Boolean {
        // 左の端から動かすのは、スマホの「戻る」。
        if (x < EDGE_PX) return false
        // 大きく拡大しているあいだは、見える範囲を動かす操作。
        if (document.documentElement!!.classList.contains("zoomed")) return false
        if (target.closest(HANDS_ON) != null) return false
        return generateSequence(target) { it.parentElement }.none {
            it.scrollWidth > it.clientWidth && window.getComputedStyle(it).overflowX in listOf("auto", "scroll")
        }
    }

    private fun follow(drag: Drag, touch: dynamic, now: Double) {
        val dx = (touch.clientX as Double) - drag.x
        val dy = (touch.clientY as Double) - drag.y
        if (!drag.sideways) {
            if (abs(dx) < SLOP_PX && abs(dy) < SLOP_PX) return
            // 縦に送っているか、譜面の長押しのあと。
            if (abs(dx) <= abs(dy) || now - drag.time > HOLD_MS) {
                this.drag = null
                return
            }
            drag.sideways = true
            main.classList.remove("flick-next", "flick-back")
            main.classList.add("flick-drag")
            // 指は触れたままなので、譜面の長押しを取り消しておく。
            drag.target.dispatchEvent(PointerEvent("pointercancel", PointerEventInit(bubbles = true)))
        }
        val passed = now - drag.lastTime
        if (passed > 0) {
            val latest = (dx - drag.dx) / passed
            drag.speed = if (drag.speed == 0.0) latest else (drag.speed + latest) / 2
            drag.lastTime = now
        }
        drag.dx = dx
        // 隣が無い向きへは、少ししか動かない。
        val shown = if (neighbor(if (dx < 0) 1 else -1) == null) dx * 0.2 else dx
        main.style.setProperty("--flick", "${shown}px")
    }

    /** 指についてきた画面を、元の位置へ戻す。 */
    private fun release() {
        drag = null
        main.classList.remove("flick-drag")
    }

    private fun neighbor(by: Int): String? {
        val tabs = document.querySelectorAll("#nav [data-screen]")
        val names = List(tabs.length) { (tabs.item(it) as Element).getAttribute("data-screen")!! }
        return names.getOrNull(names.indexOf(currentScreen) + by)
    }

    private fun move(by: Int) {
        showScreen(neighbor(by) ?: return)
        // 動かした向きに、画面が入ってくるように見せる。
        main.offsetWidth
        main.classList.add(if (by > 0) "flick-next" else "flick-back")
    }

    /** 指で直に動かす部品。 */
    private const val HANDS_ON = "dialog, input, select, textarea, .pad-button, .synth-dial, .synth-keys"
    private const val EDGE_PX = 20.0
    private const val SLOP_PX = 10.0

    /** ゆっくり動かしても、離したら移る長さ。 */
    private const val FAR_PX = 70.0

    /** 短くても移る、払う速さ（px / ミリ秒）。 */
    private const val FLICK_SPEED = 0.25
    private const val STILL_MS = 100.0
    private const val ZOOMED = 1.2

    /** 譜面の長押し（450 ミリ秒）より短くする。 */
    private const val HOLD_MS = 400.0
}
