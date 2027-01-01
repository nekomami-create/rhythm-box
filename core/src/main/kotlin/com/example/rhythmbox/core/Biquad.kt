package com.example.rhythmbox.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/** 音の高さごとに、大きさを変えるフィルタ（双二次）。アンプと生ドラムの音づくりに使う。 */
internal class Biquad {
    private var b0 = 1.0
    private var b1 = 0.0
    private var b2 = 0.0
    private var a1 = 0.0
    private var a2 = 0.0
    private var x1 = 0.0
    private var x2 = 0.0
    private var y1 = 0.0
    private var y2 = 0.0

    fun clear() {
        x1 = 0.0
        x2 = 0.0
        y1 = 0.0
        y2 = 0.0
    }

    fun next(x: Double): Double {
        val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
        x2 = x1
        x1 = x
        y2 = y1
        y1 = y
        return y
    }

    /** [hz] より上を残す。 */
    fun highPass(hz: Double, q: Double, rate: Double): Biquad = design(hz, q, rate) { c, alpha ->
        set((1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + alpha, -2 * c, 1 - alpha)
    }

    /** [hz] より下を残す。 */
    fun lowPass(hz: Double, q: Double, rate: Double): Biquad = design(hz, q, rate) { c, alpha ->
        set((1 - c) / 2, 1 - c, (1 - c) / 2, 1 + alpha, -2 * c, 1 - alpha)
    }

    /** [hz] のまわりだけを残す。 */
    fun bandPass(hz: Double, q: Double, rate: Double): Biquad = design(hz, q, rate) { c, alpha ->
        set(alpha, 0.0, -alpha, 1 + alpha, -2 * c, 1 - alpha)
    }

    /** [hz] のまわりを [db] だけ持ち上げる（負なら下げる）。 */
    fun peak(hz: Double, q: Double, db: Double, rate: Double): Biquad = design(hz, q, rate) { c, alpha ->
        val a = 10.0.pow(db / 40)
        set(1 + alpha * a, -2 * c, 1 - alpha * a, 1 + alpha / a, -2 * c, 1 - alpha / a)
    }

    private inline fun design(hz: Double, q: Double, rate: Double, make: (Double, Double) -> Unit): Biquad {
        val w = 2 * PI * hz.coerceAtMost(rate * 0.45) / rate
        make(cos(w), sin(w) / (2 * q))
        return this
    }

    private fun set(b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) {
        this.b0 = b0 / a0
        this.b1 = b1 / a0
        this.b2 = b2 / a0
        this.a1 = a1 / a0
        this.a2 = a2 / a0
    }
}
