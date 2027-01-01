package com.example.rhythmbox.web

// 鑑賞モードの生き物の動きをつなぐ式。t は 0〜1。

internal fun smooth(t: Double) = t.coerceIn(0.0, 1.0).let { it * it * (3 - 2 * it) }

/** なめらかに立ち上がり、なめらかに戻る。 */
internal fun bump(t: Double) = smooth(t * 4) * smooth((1 - t) * 4)

/** [from] から [to] へ、出だしと終わりの勢いを合わせてつなぐ。 */
internal fun glide(t: Double, from: Double, speed: Double, to: Double, lastSpeed: Double): Double {
    val u = t * t
    val v = u * t
    return (2 * v - 3 * u + 1) * from + (v - 2 * u + t) * speed + (3 * u - 2 * v) * to + (v - u) * lastSpeed
}
