package com.example.rhythmbox.web

import org.w3c.dom.CanvasRenderingContext2D
import kotlin.js.Date
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * 鑑賞モードの夜空に出す、代表的な星座。
 *
 * 星は、本物の位置（赤経・赤緯）と明るさ（等級）から置く。見やすさのため、大きさは星座ごとにそろえ、
 * 空での間隔は詰めてある。星をつなぐ線は引かず、1 等星だけを拍に合わせて光らせる。季節の順に横へ並べ、いまの季節の星座から始めて、ほかの星と一緒にゆっくり流す。
 */
internal class Constellations(private val calm: Boolean) {
    /** 赤経（時）、赤緯（度）、等級。[warm] は赤っぽい星。 */
    private class Star(val hour: Double, val degree: Double, val magnitude: Double, val warm: Boolean = false)

    /** [size] はほかの星座に対する大きさ。 */
    private class Figure(val name: String, val size: Double, vararg stars: Star) {
        /** [turn] は、1 等星なら星座の中で何番めか。ほかの星は負。 */
        class Dot(val x: Double, val y: Double, val radius: Double, val warm: Boolean, val turn: Int)

        /** 真ん中が原点で、長いほうの辺が 1 になるようにそろえた星。南を向いて見上げた向きで、東が左。 */
        val dots: List<Dot>
        val bottom: Double

        /** 1 等星の数。 */
        val bright = stars.count { it.magnitude < FIRST_MAGNITUDE }

        init {
            val first = stars[0].hour
            // 赤経 0 時をまたぐ星座があるので、最初の星からの差で考える。
            val turns = stars.map { ((it.hour - first + 36).mod(24.0) - 12) * PI / 12 }
            val centerTurn = (turns.min() + turns.max()) / 2
            val centerUp = (stars.minOf { it.degree } + stars.maxOf { it.degree }) / 2 * PI / 180
            val flat = stars.mapIndexed { index, star ->
                val up = star.degree * PI / 180
                val turn = turns[index] - centerTurn
                val k = 2 / (1 + sin(centerUp) * sin(up) + cos(centerUp) * cos(up) * cos(turn))
                Pair(-k * cos(up) * sin(turn), -k * (cos(centerUp) * sin(up) - sin(centerUp) * cos(up) * cos(turn)))
            }
            val left = flat.minOf { it.first }
            val right = flat.maxOf { it.first }
            val top = flat.minOf { it.second }
            val low = flat.maxOf { it.second }
            val span = max(right - left, low - top)
            dots = flat.mapIndexed { index, (x, y) ->
                Dot(
                    (x - (left + right) / 2) / span, (y - (top + low) / 2) / span,
                    (2.5 - 0.42 * stars[index].magnitude).coerceAtLeast(0.8), stars[index].warm,
                    if (stars[index].magnitude < FIRST_MAGNITUDE) stars.take(index).count { it.magnitude < FIRST_MAGNITUDE } else -1,
                )
            }
            bottom = (low - top) / 2 / span
        }
    }

    /** いまの季節の星座が、始めに右寄りに見えるようにする。1 月はオリオン座、7 月はさそり座のあたり。 */
    private val firstShown = ((Date().getMonth() * FIGURES.size) / 12.0).toInt()

    /** [dark] は 0〜1 で、星の見え具合。[flow] は流れた長さ（画素）、[beat] は曲の頭からの拍の数で、鳴っていなければ null。 */
    fun paint(ctx: CanvasRenderingContext2D, width: Double, height: Double, flow: Double, clock: Double, dark: Double, beat: Double?) {
        if (dark < 0.03) return
        val base = (min(width, height) * 0.40).coerceIn(110.0, 230.0)
        val apart = base * 1.45
        val band = max(apart * FIGURES.size, width + 2 * apart)
        ctx.save()
        ctx.asDynamic().textAlign = "center"
        ctx.font = "10px system-ui, sans-serif"
        for ((index, figure) in FIGURES.withIndex()) {
            val order = (index - firstShown).mod(FIGURES.size)
            val x = (width * 0.70 + order * apart - flow + base).mod(band) - base
            if (x > width + base) continue
            val y = height * HEIGHTS[order % HEIGHTS.size]
            val size = base * figure.size
            fun px(dot: Figure.Dot) = x + dot.x * size
            fun py(dot: Figure.Dot) = y + dot.y * size
            figure.dots.forEachIndexed { at, dot ->
                if (dot.turn >= 0) {
                    val tilt = ((index * 0.37 + at * 0.43 + 0.19).mod(1.0) - 0.5) * (PI / 2)
                    flare(ctx, px(dot), py(dot), dot, dark, if (beat == null) 0.0 else pulse(beat, dot.turn, figure.bright), tilt)
                    return@forEachIndexed
                }
                val twinkle = if (calm) 0.0 else 0.12 * sin(clock * 1.7 + at * 2.4 + index)
                val color = colorOf(dot)
                // 明るい星は、まわりがにじむ。
                if (dot.radius > 1.5) {
                    ctx.fillStyle = "rgba($color,${0.16 * dark})"
                    circle(ctx, px(dot), py(dot), dot.radius * 2.3)
                }
                ctx.fillStyle = "rgba($color,${(0.88 + twinkle) * dark})"
                circle(ctx, px(dot), py(dot), dot.radius)
            }
            ctx.fillStyle = "rgba(200,218,255,${0.22 * dark})"
            ctx.fillText(figure.name, x, y + figure.bottom * size + 18)
        }
        ctx.restore()
    }

    private fun colorOf(dot: Figure.Dot) = if (dot.warm) "255,196,150" else "236,243,255"

    /** 拍の頭で 1 になり、次の拍へ向けて消えていく。1 等星が 2 つある星座では、拍ごとに交代で光る。 */
    private fun pulse(beat: Double, turn: Int, count: Int): Double {
        val whole = floor(beat)
        return if (beat < 0 || whole.toInt().mod(count) != turn) 0.0 else exp(-3.2 * (beat - whole))
    }

    /** 1 等星。[pulse]（0〜1）が大きいほど、ふくらんで、傾いた十字の光が伸びる。 */
    private fun flare(ctx: CanvasRenderingContext2D, x: Double, y: Double, dot: Figure.Dot, dark: Double, pulse: Double, tilt: Double) {
        val color = colorOf(dot)
        // 動きを減らす設定では、明るさだけを少し変える。
        val swell = if (calm) 0.0 else pulse
        ctx.fillStyle = "rgba($color,${(0.14 + 0.14 * pulse) * dark})"
        circle(ctx, x, y, dot.radius * (2.3 + 2.4 * swell))
        if (swell > 0.05) {
            val reach = dot.radius * (2.0 + 9.0 * swell)
            val thin = dot.radius * 0.42
            val c = cos(tilt)
            val s = sin(tilt)
            ctx.fillStyle = "rgba($color,${0.9 * swell * dark})"
            ctx.beginPath()
            ctx.moveTo(x + reach * s, y - reach * c)
            for ((dx, dy) in listOf(thin to -thin, reach to 0.0, thin to thin, 0.0 to reach, -thin to thin, -reach to 0.0, -thin to -thin)) {
                ctx.lineTo(x + dx * c - dy * s, y + dx * s + dy * c)
            }
            ctx.fill()
        }
        ctx.fillStyle = "rgba($color,${(0.72 + 0.28 * pulse) * dark})"
        circle(ctx, x, y, dot.radius * (1 + 0.45 * swell))
    }

    private fun circle(ctx: CanvasRenderingContext2D, x: Double, y: Double, radius: Double) {
        ctx.beginPath()
        ctx.arc(x, y, radius, 0.0, 2 * PI)
        ctx.fill()
    }

    private companion object {
        /** 1 等星は、1.5 等より明るい星。 */
        const val FIRST_MAGNITUDE = 1.5

        /** 並べる高さ。上の端には文字と窓、下には丘がある。 */
        val HEIGHTS = listOf(0.43, 0.33, 0.47, 0.36)

        /** 冬の終わりから、季節の順。1 月に見ごろの星座を先頭にする。 */
        val FIGURES = listOf(
            Figure(
                "オリオン座", 1.0,
                Star(5.919, 7.41, 0.5, warm = true), Star(5.242, -8.20, 0.1), Star(5.419, 6.35, 1.6), Star(5.533, -0.30, 2.2),
                Star(5.604, -1.20, 1.7), Star(5.679, -1.94, 1.8), Star(5.796, -9.67, 2.1), Star(5.585, 9.93, 3.4),
            ),
            Figure(
                "ふたご座", 0.95,
                Star(7.577, 31.89, 1.6), Star(7.755, 28.03, 1.1, warm = true), Star(6.629, 16.40, 1.9), Star(6.732, 25.13, 3.0),
                Star(6.383, 22.51, 2.9), Star(6.248, 22.51, 3.3), Star(7.335, 21.98, 3.5), Star(7.068, 20.57, 3.8),
                Star(7.741, 24.40, 3.6), Star(6.755, 12.90, 3.4), Star(7.186, 30.25, 4.4), Star(7.301, 16.54, 3.6),
            ),
            Figure(
                "しし座", 1.05,
                Star(10.139, 11.97, 1.4), Star(10.122, 16.76, 3.5), Star(10.333, 19.84, 2.0), Star(10.278, 23.42, 3.4),
                Star(9.879, 26.01, 3.9), Star(9.764, 23.77, 3.0), Star(11.235, 20.52, 2.6), Star(11.237, 15.43, 3.3), Star(11.818, 14.57, 2.1),
            ),
            Figure(
                "北斗七星", 1.1,
                Star(11.062, 61.75, 1.8, warm = true), Star(11.031, 56.38, 2.4), Star(11.897, 53.69, 2.4), Star(12.257, 57.03, 3.3),
                Star(12.900, 55.96, 1.8), Star(13.399, 54.93, 2.2), Star(13.792, 49.31, 1.9),
            ),
            Figure(
                "さそり座", 1.05,
                Star(16.490, -26.43, 1.0, warm = true), Star(16.006, -22.62, 2.3), Star(16.091, -19.81, 2.6), Star(15.981, -26.11, 2.9),
                Star(16.353, -25.59, 2.9), Star(16.598, -28.22, 2.8), Star(16.836, -34.29, 2.3), Star(16.864, -38.05, 3.0),
                Star(16.910, -42.36, 3.6), Star(17.203, -43.24, 3.3), Star(17.622, -43.00, 1.9), Star(17.793, -40.13, 3.0),
                Star(17.708, -39.03, 2.4), Star(17.560, -37.10, 1.6),
            ),
            Figure(
                "いて座", 0.8,
                Star(18.403, -34.38, 1.8), Star(18.350, -29.83, 2.7), Star(18.466, -25.42, 2.8), Star(18.921, -26.30, 2.0),
                Star(18.761, -26.99, 3.2), Star(19.116, -27.67, 3.3), Star(19.043, -29.88, 2.6), Star(18.097, -30.42, 3.0),
            ),
            Figure(
                "こと座", 0.6,
                Star(18.616, 38.78, 0.0), Star(18.746, 37.61, 4.3), Star(18.908, 36.90, 4.3), Star(18.835, 33.36, 3.5), Star(18.982, 32.69, 3.2),
            ),
            Figure(
                "はくちょう座", 1.1,
                Star(20.690, 45.28, 1.3), Star(20.370, 40.26, 2.2), Star(19.512, 27.96, 3.1, warm = true), Star(19.938, 35.08, 3.9),
                Star(20.770, 33.97, 2.5), Star(21.216, 30.23, 3.2), Star(19.750, 45.13, 2.9), Star(19.495, 51.73, 3.8), Star(19.285, 53.37, 3.8),
            ),
            Figure(
                "ペガスス座", 1.1,
                Star(23.079, 15.21, 2.5), Star(23.063, 28.08, 2.4, warm = true), Star(0.221, 15.18, 2.8), Star(0.140, 29.09, 2.1),
                Star(22.691, 10.83, 3.4), Star(22.170, 6.20, 3.5), Star(21.736, 9.88, 2.4, warm = true), Star(22.717, 30.22, 2.9), Star(22.117, 25.35, 3.8),
            ),
            Figure(
                "カシオペヤ座", 0.8,
                Star(0.153, 59.15, 2.3), Star(0.675, 56.54, 2.2, warm = true), Star(0.945, 60.72, 2.5), Star(1.430, 60.24, 2.7), Star(1.907, 63.67, 3.4),
            ),
            Figure(
                "おうし座", 1.0,
                Star(4.599, 16.51, 0.9, warm = true), Star(5.438, 28.61, 1.7), Star(5.627, 21.14, 3.0), Star(4.477, 19.18, 3.5),
                Star(4.330, 15.63, 3.7), Star(4.382, 17.54, 3.8), Star(4.011, 12.49, 3.4), Star(3.791, 24.11, 2.9), Star(4.478, 15.87, 3.4),
            ),
        )
    }
}
