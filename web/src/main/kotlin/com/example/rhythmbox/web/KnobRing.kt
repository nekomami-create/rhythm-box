package com.example.rhythmbox.web

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin
import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.HTMLElement

/**
 * つまみに触れているあいだ、まわりに出す大きな円。円の上をなぞると、指のある所がつまみの位置になる。
 *
 * 指が円に乗るまでは、何も変えない。真ん中は指で隠れないので、名前と数字を出す。
 * [turn] は、少しずつ呼ぶ。離れた所に指を置いても、音が飛ばずに、すばやく追いつく。
 */
internal class KnobRing(
    middle: Double,
    private val y: Double,
    private val radius: Double,
    label: String,
    start: Float,
    private val value: () -> Float,
    private val turn: (Float) -> Unit,
) {
    /** 画面の端のつまみでは、円が切れないよう、少し内側へ寄せる。 */
    private val x = middle.coerceIn(radius + MARGIN, window.innerWidth - radius - MARGIN)

    private val box = document.createElement("div") as HTMLElement

    /** 指のある向き。真上が 0 で、右回りに増える。円に乗っていなければ null。 */
    private var angle: Double? = null
    private var target: Float? = null
    private var held = true

    /** 最初に触れた所が、もう円に近い。大きく動かすまでは、なぞり始めたとみなさない。 */
    private var outsideFrom: Pair<Double, Double>? = null

    init {
        val half = radius + MARGIN
        box.className = "knob-ring"
        box.style.cssText = "left:${x - half}px;top:${y - half}px;width:${half * 2}px;height:${half * 2}px"
        val arc = "M${at(-SWEEP, radius)}A$radius $radius 0 1 1 ${at(SWEEP, radius)}"
        box.innerHTML = """<svg viewBox="${-half} ${-half} ${half * 2} ${half * 2}" aria-hidden="true"><circle class="ring-back" r="${half - 1}"/><path class="ring-track" d="$arc"/><path class="ring-arc" d="$arc" pathLength="100"/><path class="ring-start" d="M${at(degrees(start), radius - 15)}L${at(degrees(start), radius - 10)}"/><circle class="ring-dot" cy="${-radius}" r="13"/></svg><p><b></b><span></span></p>"""
        box.querySelector("b")!!.textContent = label
        document.body!!.appendChild(box)
        draw()
        window.requestAnimationFrame(::follow)
    }

    /** 指が ([px], [py]) に触れた。 */
    fun touch(px: Double, py: Double) {
        if (hypot(px - x, py - y) >= radius * INSIDE) outsideFrom = px to py
    }

    /** 指が ([px], [py]) へ動いた。 */
    fun move(px: Double, py: Double) {
        val dx = px - x
        val dy = py - y
        if (hypot(dx, dy) < radius * INSIDE) {
            angle = null
            outsideFrom = null
            return
        }
        outsideFrom?.let { (fx, fy) -> if (hypot(px - fx, py - fy) < CLEAR_PX) return }
        outsideFrom = null
        val finger = atan2(dx, -dy) * 180 / PI
        // 下の切れ目をまたいでも、反対の端へは飛ばさない。ほとんど 1 周したら、指の所へ移る。
        val turned = angle?.let { it + ((finger - it) % 360 + 540) % 360 - 180 }
        val next = if (turned == null || turned > ONCE_ROUND || turned < -ONCE_ROUND) finger else turned
        angle = next
        target = ((next + SWEEP) / (SWEEP * 2)).toFloat().coerceIn(0f, 1f)
        box.classList.add("caught")
    }

    /** 指を離した。 */
    fun release() {
        if (!held) return
        held = false
        target?.let(turn)
        box.classList.add("gone")
        window.setTimeout({ box.remove() }, FADE_MS)
    }

    private fun follow(@Suppress("UNUSED_PARAMETER") now: Double) {
        if (!held) return
        window.requestAnimationFrame(::follow)
        val wanted = target ?: return
        val from = value()
        if (wanted != from) turn(if (abs(wanted - from) <= FASTEST) wanted else from + FASTEST * sign(wanted - from))
        draw()
    }

    private fun draw() {
        val now = value()
        box.querySelector(".ring-arc")!!.setAttribute("stroke-dasharray", if (now < 0.004f) "0 200" else "${now * 100} 200")
        box.querySelector(".ring-dot")!!.setAttribute("transform", "rotate(${degrees(now)})")
        box.querySelector("span")!!.textContent = (now * 100).roundToInt().toString()
    }

    private fun degrees(value: Float): Double = -SWEEP + value * SWEEP * 2

    private fun at(degrees: Double, distance: Double): String {
        val turn = degrees * PI / 180
        return "${sin(turn) * distance} ${-cos(turn) * distance}"
    }

    companion object {
        /** 真上から端までの角度。 */
        private const val SWEEP = 135.0
        private const val ONCE_ROUND = 270.0

        /** 円の内側の、指を置いても変わらない範囲。 */
        private const val INSIDE = 0.5
        private const val CLEAR_PX = 18.0
        private const val MARGIN = 16.0

        /** 1 コマで動かす、いちばん大きな幅。 */
        private const val FASTEST = 0.07f
        private const val FADE_MS = 160

        /** 円の大きさ。[edge] は、いちばん端のつまみの中心から、画面の端まで。 */
        fun radiusFor(edge: Double): Double = (edge - MARGIN).coerceIn(62.0, 92.0)
    }
}
