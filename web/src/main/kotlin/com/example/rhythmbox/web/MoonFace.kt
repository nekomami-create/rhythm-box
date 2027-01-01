package com.example.rhythmbox.web

import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.CanvasRenderingContext2D
import org.w3c.dom.HTMLCanvasElement
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * 鑑賞モードの夜空に出す、月の顔。
 *
 * 写真は使わず、球の表面に高さ（クレーターのくぼみ・縁・中央の山）と明るさ（暗い海・明るい筋）を置き、
 * 左上から光を当てて描く。海の並びは、月のうさぎのように、言われればたぬきに見えるくらいにしてある。
 * 重いので、最初に 1 度だけ描いて使い回す。鳴っている音を途切れさせないよう、少しずつ描く（[prepare]）。
 */
internal object MoonFace {
    /** 1 辺の画素数。月はこの中いっぱいの円。 */
    private const val SIZE = 256
    private const val RADIUS = SIZE / 2 - 1.0

    /** 暗い海。中心と、横・縦の大きさ、濃さ、傾き。座標は月の半径が 1。 */
    private class Sea(val x: Double, val y: Double, val wide: Double, val tall: Double, val dark: Double, val tilt: Double = 0.0)

    private val SEAS = listOf(
        // 左を向いたたぬき：頭、耳、鼻先、胴、しっぽ、足。
        Sea(-0.38, -0.18, 0.22, 0.18, 1.0, 0.1), Sea(-0.52, -0.37, 0.065, 0.085, 0.9, -0.3), Sea(-0.25, -0.38, 0.065, 0.085, 0.85, 0.3),
        Sea(-0.60, -0.09, 0.11, 0.08, 0.85, 0.2), Sea(0.02, 0.05, 0.37, 0.27, 1.0, 0.1), Sea(0.45, -0.10, 0.28, 0.17, 1.0, -0.55),
        Sea(-0.20, 0.31, 0.09, 0.11, 0.9), Sea(0.22, 0.33, 0.10, 0.11, 0.9),
        // 形とは関係のない海。
        Sea(0.64, -0.52, 0.09, 0.08, 0.8), Sea(-0.05, -0.62, 0.26, 0.05, 0.45, 0.1), Sea(-0.60, 0.38, 0.10, 0.08, 0.55, 0.3),
    )

    /** 新しいクレーターから伸びる、明るい筋。中心と、長さ・本数・濃さ。 */
    private class Rays(val x: Double, val y: Double, val length: Double, val count: Int, val strength: Double)

    private val RAYS = listOf(Rays(-0.10, 0.72, 1.1, 11, 0.26), Rays(-0.74, 0.02, 0.32, 8, 0.18), Rays(-0.34, -0.62, 0.25, 7, 0.12))

    private class Crater(val x: Double, val y: Double, val radius: Double, val depth: Double, val large: Boolean)

    private val LARGE = listOf(
        Crater(-0.10, 0.72, 0.095, 1.0, true), Crater(-0.34, -0.62, 0.07, 0.8, true), Crater(-0.74, 0.02, 0.05, 0.9, true),
        Crater(0.16, 0.62, 0.09, 0.8, true), Crater(0.42, 0.66, 0.08, 0.8, true), Crater(-0.38, 0.66, 0.07, 0.8, true),
        Crater(0.72, 0.36, 0.07, 0.8, true), Crater(0.30, -0.72, 0.07, 0.8, true), Crater(-0.05, -0.80, 0.06, 0.7, true),
        Crater(-0.78, 0.24, 0.05, 0.8, true),
    )
    private const val SMALL_CRATERS = 260

    /** 描き終えた月。まだなら null。 */
    var canvas: HTMLCanvasElement? = null
        private set

    /** 月を描き始める。終わったら [onReady] を呼ぶ。 */
    fun prepare(onReady: () -> Unit) {
        val height = DoubleArray(SIZE * SIZE)
        val light = DoubleArray(SIZE * SIZE)
        val sea = DoubleArray(SIZE * SIZE)
        val warp = DoubleArray(SIZE * SIZE)
        val made = document.createElement("canvas") as HTMLCanvasElement
        made.width = SIZE
        made.height = SIZE
        val work = ArrayDeque<() -> Unit>()
        for (row in 0 until SIZE) work.addLast { ground(row, height, light, sea, warp) }
        for (crater in LARGE + smallCraters()) work.addLast { dig(crater, height, light, sea, warp) }
        for (row in 0 until SIZE step SHADED_ROWS) work.addLast { shade(made, row, height, light) }
        fun next() {
            val until = window.performance.now() + SLICE_MILLIS
            while (work.isNotEmpty() && window.performance.now() < until) work.removeFirst().invoke()
            if (work.isNotEmpty()) {
                window.setTimeout(::next, REST_MILLIS)
                return
            }
            canvas = made
            onReady()
        }
        next()
    }

    /** 一度に続ける長さと、合間（ミリ秒）。 */
    private const val SLICE_MILLIS = 5.0
    private const val REST_MILLIS = 12
    private const val SHADED_ROWS = 8

    /** クレーターを置く前の、1 行ぶんの地面。 */
    private fun ground(row: Int, height: DoubleArray, light: DoubleArray, sea: DoubleArray, warp: DoubleArray) {
        val y = place(row)
        for (column in 0 until SIZE) {
            val x = place(column)
            if (hypot(x, y) > 1.02) continue
            val at = row * SIZE + column
            // 岸をいびつに、濃さをまだらにする。
            sea[at] = seaAt(x + (cloud(x * 3 + 5, y * 3 + 1) - 0.5) * 0.25, y + (cloud(x * 3 - 3, y * 3 + 9) - 0.5) * 0.25) *
                (0.62 + 0.76 * cloud(x * 5 + 20, y * 5 + 30))
            warp[at] = 1 + (cloud(x * 16 + 7, y * 16 + 3) - 0.5) * 0.45
            height[at] = (cloud(x * 9, y * 9) - 0.5) * 0.016 * (1 - 0.7 * sea[at])
            light[at] = 0.80 - 0.33 * sea[at] + RAYS.sumOf { raysAt(it, x, y) } + (cloud(x * 6 + 40, y * 6) - 0.5) * 0.20 + (cloud(x * 22, y * 22) - 0.5) * 0.10
        }
    }

    private fun place(pixel: Int): Double = (pixel + 0.5 - SIZE / 2) / RADIUS

    private fun seaAt(x: Double, y: Double): Double = SEAS.maxOf { sea ->
        val dx = x - sea.x
        val dy = y - sea.y
        val c = cos(sea.tilt)
        val s = sin(sea.tilt)
        sea.dark * smooth((1.12 - hypot((dx * c + dy * s) / sea.wide, (dy * c - dx * s) / sea.tall)) / 0.38)
    }

    private fun raysAt(rays: Rays, x: Double, y: Double): Double {
        val far = hypot(x - rays.x, y - rays.y)
        val center = 0.7 * exp(-(far / 0.13).pow(2))
        if (far > rays.length) return rays.strength * center
        val turn = atan2(y - rays.y, x - rays.x)
        val line = max(0.0, cos(turn * rays.count + 2.2 * sin(turn * 3))).pow(7) * (0.45 + 0.7 * cloud(x * 14, y * 14))
        return rays.strength * (center + line * (1 - far / rays.length) * ((far - 0.03) / 0.06).coerceIn(0.0, 1.0))
    }

    private fun smallCraters(): List<Crater> {
        val random = Random(7)
        return List(SMALL_CRATERS) {
            // 小さいものほど多い。
            val radius = min(0.013 / sqrt(random.nextDouble(0.02, 1.0)), 0.07)
            val far = sqrt(random.nextDouble()) * 0.965
            val turn = random.nextDouble() * 2 * PI
            Crater(far * cos(turn), far * sin(turn), radius, random.nextDouble(0.5, 1.0), false)
        }
    }

    /** くぼみと、盛り上がった縁と、大きいものには中央の山を付ける。 */
    private fun dig(crater: Crater, height: DoubleArray, light: DoubleArray, sea: DoubleArray, warp: DoubleArray) {
        val depth = crater.depth
        val radius = crater.radius
        val z = facing(crater.x, crater.y)
        val reach = radius * 3
        fun pixels(center: Double): IntRange {
            val low = ((center - reach) * RADIUS + SIZE / 2).toInt()
            return low.coerceAtLeast(0)..(low + (2 * reach * RADIUS).toInt() + 1).coerceAtMost(SIZE - 1)
        }
        for (row in pixels(crater.y)) for (column in pixels(crater.x)) {
            val at = row * SIZE + column
            val x = place(column)
            val y = place(row)
            // 球の上の距離なので、縁に近いクレーターは細長く見える。
            val dx = x - crater.x
            val dy = y - crater.y
            val dz = facing(x, y) - z
            val t = sqrt(dx * dx + dy * dy + dz * dz) / radius * warp[at]
            if (t > 3) continue
            val rim = 0.36 * if (t < 1) exp(-((t - 1) / 0.20).pow(2)) else exp(-(t - 1) / 0.28)
            val peak = if (crater.large && radius > 0.07) 0.35 * exp(-(t / 0.16).pow(2)) else 0.0
            val soft = if (crater.large) 1.0 else 1 - 0.55 * sea[at]
            height[at] += depth * radius * 0.36 * (rim + peak - smooth((1 - t) / 0.62)) * soft
            light[at] += (0.07 * exp(-((t - 1) / 0.2).pow(2)) - if (t < 0.8) 0.05 else 0.0) * depth * soft
        }
    }

    /** 高さの傾きから光の当たり方を決めて、[top] 行めから [SHADED_ROWS] 行を絵にする。 */
    private fun shade(canvas: HTMLCanvasElement, top: Int, height: DoubleArray, light: DoubleArray) {
        val pen = canvas.getContext("2d") as CanvasRenderingContext2D
        val image = pen.createImageData(SIZE.toDouble(), SHADED_ROWS.toDouble())
        val out = image.data.asDynamic()
        fun slope(from: Int, to: Int) = (height[to] - height[from]) * RADIUS / 2
        for (line in 0 until SHADED_ROWS) for (column in 0 until SIZE) {
            val row = top + line
            val at = row * SIZE + column
            val x = place(column)
            val y = place(row)
            val nx = x - slope(row * SIZE + max(0, column - 1), row * SIZE + min(SIZE - 1, column + 1))
            val ny = y - slope(max(0, row - 1) * SIZE + column, min(SIZE - 1, row + 1) * SIZE + column)
            val nz = facing(x, y)
            val lit = (nx * LIGHT_X + ny * LIGHT_Y + nz * LIGHT_Z) / sqrt(nx * nx + ny * ny + nz * nz + 1e-9)
            val value = (light[at] * (0.24 + 0.92 * lit.coerceAtLeast(0.0).pow(0.8)) * 1.06).coerceIn(0.0, 1.0) * 255
            val dot = (line * SIZE + column) * 4
            out[dot] = value
            out[dot + 1] = value * 0.985
            out[dot + 2] = value * 0.95
            out[dot + 3] = ((1 - hypot(x, y)) * RADIUS + 0.5).coerceIn(0.0, 1.0) * 255
        }
        pen.putImageData(image, 0.0, top.toDouble())
    }

    /** 光の来る向き（左上の手前）。長さは 1。 */
    private const val LIGHT_X = -0.476
    private const val LIGHT_Y = -0.438
    private const val LIGHT_Z = 0.762

    private fun facing(x: Double, y: Double): Double = sqrt(max(0.0, 1 - x * x - y * y))

    private fun smooth(value: Double): Double = value.coerceIn(0.0, 1.0).let { it * it * (3 - 2 * it) }

    /** なめらかなむら（0〜1）。細かさの違う 4 枚を重ねる。 */
    private fun cloud(x: Double, y: Double): Double {
        var sum = 0.0
        var size = 1.0
        for (layer in 0 until 4) {
            sum += patch(x * size + layer * 17, y * size - layer * 9) / size
            size *= 2
        }
        return sum / 1.875
    }

    private fun patch(x: Double, y: Double): Double {
        val left = floor(x)
        val top = floor(y)
        val u = smooth(x - left)
        val v = smooth(y - top)
        val upper = grain(left, top) * (1 - u) + grain(left + 1, top) * u
        val lower = grain(left, top + 1) * (1 - u) + grain(left + 1, top + 1) * u
        return upper * (1 - v) + lower * v
    }

    private fun grain(x: Double, y: Double): Double = (abs(sin(x * 127.1 + y * 311.7)) * 43758.5453) % 1.0
}
