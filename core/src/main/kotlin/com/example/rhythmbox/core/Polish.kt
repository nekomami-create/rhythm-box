package com.example.rhythmbox.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 仕上げ。ミックス全体の音域のつり合いを整えて、左右に広げる。
 *
 * どの音も中央で鳴るので、そのままだと左右がまったく同じになる。音域を測ると、
 * いちばん低いところが強く、楽器の輪郭が出る 1〜4 kHz が引っ込んでいた。
 *
 * 広がりは、音をばらけさせたものを、左では足し、右では引いて作る
 * （ローリドセンの方法）。中央の音は、左右を足すと打ち消し合って元に戻るので、
 * スピーカーが 1 つの端末でも痩せない。左右は混ぜないので、片側に振り切った音が
 * 反対へ漏れることもない。低い音は広げず、土台を真ん中に残す。
 *
 * 掛け算と遅延だけで、大きさによって効き方が変わらない（線形）。Web 版は、この
 * 性質を使って応答を録り、畳み込みで同じ音にしている。
 *
 * 音声スレッドからだけ触る。[process] は何も確保しない。
 */
class Polish(sampleRate: Int) {

    private val left = tone(sampleRate)
    private val right = tone(sampleRate)

    private val spreadLeft = Spread(sampleRate)
    private val spreadRight = Spread(sampleRate)

    /** 溜まっている音を捨てる。 */
    fun clear() {
        for (filter in left) filter.clear()
        for (filter in right) filter.clear()
        spreadLeft.clear()
        spreadRight.clear()
    }

    /** [out] の [offset] フレームから [count] フレームぶんを仕上げる。 */
    fun process(out: FloatArray, offset: Int, count: Int) {
        for (k in 0 until count) {
            val at = (offset + k) * CHANNELS
            var l = out[at] * TRIM
            var r = out[at + 1] * TRIM
            for (i in left.indices) {
                l = left[i].process(l)
                r = right[i].process(r)
            }
            out[at] = l + spreadLeft.process(l) * WIDTH
            out[at + 1] = r - spreadRight.process(r) * WIDTH
        }
    }

    private fun tone(rate: Int) = listOf(
        // 聞こえないほど低い揺れを捨てて、そのぶん抑えが無駄に働かないようにする。
        Biquad.highpass(rate, 28.0, 0.707),
        Biquad.lowShelf(rate, 75.0, -2.0),
        Biquad.bell(rate, 330.0, 0.8, -2.0),
        Biquad.bell(rate, 2400.0, 0.55, 4.5),
        Biquad.highShelf(rate, 9000.0, 1.0),
    )

    /** 低いところを抜いて、ばらけさせる。 */
    private class Spread(sampleRate: Int) {
        private val upper = List(2) { Biquad.highpass(sampleRate, WIDE_FROM_HZ, 0.707) }
        private val scatter = SCATTER_SECONDS.map { Scatter((it * sampleRate).toInt().coerceAtLeast(1)) }

        fun process(input: Float): Float {
            var x = input
            for (i in upper.indices) x = upper[i].process(x)
            for (i in scatter.indices) x = scatter[i].process(x)
            return x
        }

        fun clear() {
            for (filter in upper) filter.clear()
            for (stage in scatter) stage.clear()
        }
    }

    /** 大きさは変えずに、音域ごとに届く時刻だけをずらす。 */
    private class Scatter(size: Int) {
        private val buffer = FloatArray(size)
        private var index = 0

        fun process(input: Float): Float {
            val held = buffer[index]
            val kept = settle(input + held * SCATTER_FEEDBACK)
            buffer[index] = kept
            if (++index >= buffer.size) index = 0
            return held - kept * SCATTER_FEEDBACK
        }

        fun clear() {
            buffer.fill(0f)
            index = 0
        }
    }

    /** 2 次のフィルタ。係数は RBJ の Audio EQ Cookbook の式。 */
    private class Biquad(b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) {
        private val b0 = (b0 / a0).toFloat()
        private val b1 = (b1 / a0).toFloat()
        private val b2 = (b2 / a0).toFloat()
        private val a1 = (a1 / a0).toFloat()
        private val a2 = (a2 / a0).toFloat()
        private var z1 = 0f
        private var z2 = 0f

        fun process(x: Float): Float {
            val y = b0 * x + z1
            z1 = settle(b1 * x - a1 * y + z2)
            z2 = settle(b2 * x - a2 * y)
            return y
        }

        fun clear() {
            z1 = 0f
            z2 = 0f
        }

        companion object {
            private inline fun of(rate: Int, hz: Double, q: Double, make: (c: Double, alpha: Double) -> Biquad): Biquad {
                val w = 2 * PI * hz / rate
                return make(cos(w), sin(w) / (2 * q))
            }

            fun highpass(rate: Int, hz: Double, q: Double) = of(rate, hz, q) { c, alpha ->
                Biquad((1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + alpha, -2 * c, 1 - alpha)
            }

            fun bell(rate: Int, hz: Double, q: Double, db: Double) = of(rate, hz, q) { c, alpha ->
                val a = 10.0.pow(db / 40)
                Biquad(1 + alpha * a, -2 * c, 1 - alpha * a, 1 + alpha / a, -2 * c, 1 - alpha / a)
            }

            fun lowShelf(rate: Int, hz: Double, db: Double) = shelf(rate, hz, db, 1)

            fun highShelf(rate: Int, hz: Double, db: Double) = shelf(rate, hz, db, -1)

            /** [side] が 1 なら低いほう、-1 なら高いほうを持ち上げる。 */
            private fun shelf(rate: Int, hz: Double, db: Double, side: Int) = of(rate, hz, 0.707) { c0, alpha ->
                val a = 10.0.pow(db / 40)
                val c = c0 * side
                val root = 2 * sqrt(a) * alpha
                Biquad(
                    a * ((a + 1) - (a - 1) * c + root), side * 2 * a * ((a - 1) - (a + 1) * c), a * ((a + 1) - (a - 1) * c - root),
                    (a + 1) + (a - 1) * c + root, side * -2 * ((a - 1) + (a + 1) * c), (a + 1) + (a - 1) * c - root,
                )
            }
        }
    }

    companion object {
        /** 掛ける前後で、聴いた大きさが変わらないようにする倍率。 */
        private const val TRIM = 0.97f

        /** 広げる強さ。大きくすると真ん中がぼやける。 */
        private const val WIDTH = 0.42f

        /** ここより低い音は広げない。 */
        private const val WIDE_FROM_HZ = 220.0

        /** ばらけさせる長さ（秒）。長いと打楽器が二度打ちに聞こえる。 */
        private val SCATTER_SECONDS = listOf(0.0053, 0.0031, 0.0017)
        private const val SCATTER_FEEDBACK = 0.5f

        /** 応答が消えるまでの長さ（秒）。Web 版が録る長さ。 */
        const val RESPONSE_SECONDS = 0.12

        /** 消えかけの値を 0 にする。残しておくと、とても小さい数の計算で急に重くなる。 */
        private fun settle(x: Float): Float = if (abs(x) < 1e-15f) 0f else x
    }
}
