package com.example.rhythmbox.web

import kotlinx.browser.document
import org.w3c.dom.CanvasRenderingContext2D
import org.w3c.dom.HTMLCanvasElement
import kotlin.js.Date
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/** 画面に混ぜて使う色。0〜255 の赤・緑・青で持つ。 */
class Tint(private val r: Double, private val g: Double, private val b: Double) {
    /** [other] へ [amount]（0〜1）だけ寄せた色。 */
    fun toward(other: Tint, amount: Double) =
        Tint(r + (other.r - r) * amount, g + (other.g - g) * amount, b + (other.b - b) * amount)

    fun css(alpha: Double = 1.0) = "rgba(${r.toInt()},${g.toInt()},${b.toInt()},$alpha)"

    companion object {
        fun of(hue: Double, saturation: Double, light: Double): Tint {
            val s = saturation / 100
            val l = light / 100
            val a = s * minOf(l, 1 - l)
            fun part(n: Int): Double {
                val k = (n + hue.mod(360.0) / 30) % 12
                return 255 * (l - a * maxOf(-1.0, minOf(k - 3, 9 - k, 1.0)))
            }
            return Tint(part(0), part(8), part(4))
        }
    }
}

/**
 * 鑑賞モードの景色の、時刻と天気。
 *
 * 曲が起承転結を 1 周するたびに [advance] で次へ進み、数秒かけて溶けるように移る。
 * 始まりは、いまの時刻に合わせる。どの天気でも、音に合わせて動くものは同じように見える。
 */
class AppreciationWeather(private val calm: Boolean) {
    /** [day] と [dusk] の残りが夜。[cover] は雲の多さ。 */
    private enum class Scenery(val day: Double, val dusk: Double, val cover: Double, val rain: Double) {
        FAIR(1.0, 0.0, 0.32, 0.0),
        CLOUDY(1.0, 0.0, 0.9, 0.0),
        RAINY(0.8, 0.0, 1.0, 1.0),
        CLEARED(1.0, 0.0, 0.45, 0.0),
        SUNSET(0.0, 1.0, 0.36, 0.0),
        NIGHT(0.0, 0.0, 0.08, 0.0),
    }

    private class Cloud(val x: Double, val y: Double, val size: Double, val speed: Double, val need: Double, val shape: Int)

    private val dice = Random(11)
    private var scenery = when (Date().getHours()) {
        in 6..15 -> Scenery.FAIR
        in 16..18 -> Scenery.SUNSET
        else -> Scenery.NIGHT
    }

    var day = scenery.day
        private set
    var dusk = scenery.dusk
        private set
    private var cover = scenery.cover
    var rain = scenery.rain
        private set

    val night: Double get() = (1 - day - dusk).coerceIn(0.0, 1.0)

    /** 曇り具合。晴れの日にも雲は少し浮かぶので、多くなってからを数える。 */
    val overcast: Double get() = ((cover - 0.5) / 0.4).coerceIn(0.0, 1.0)

    /** 空の明るさ。明るいほど、光るものには縁取りが要る。 */
    val bright: Double get() = day + dusk * 0.7

    /** 鳥が次に飛び始める時刻。 */
    private var flockFrom = 2.0

    fun advance() {
        scenery = Scenery.entries[(scenery.ordinal + 1) % Scenery.entries.size]
    }

    fun follow(dt: Double) {
        val near = 1 - exp(-dt * 0.55)
        day += (scenery.day - day) * near
        dusk += (scenery.dusk - dusk) * near
        cover += (scenery.cover - cover) * near
        rain += (scenery.rain - rain) * near
    }

    /** 夜・昼・夕方の色を、いまの時刻に合わせて混ぜる。曇ると [grey] に寄る。 */
    fun blend(atNight: Tint, atDay: Tint, atDusk: Tint, grey: Tint, dulling: Double): Tint =
        atNight.toward(atDay, day / (day + night).coerceAtLeast(0.001)).toward(atDusk, dusk)
            .toward(grey.toward(BLACK, 0.55 * night + 0.22 * rain), overcast * dulling)

    // --- 雲 -----------------------------------------------------------------

    private val clouds = List(9) { index ->
        Cloud(
            (index * 0.618 + 0.12 * dice.nextDouble()) % 1.0, 0.05 + 0.36 * dice.nextDouble(), 0.8 + 0.7 * dice.nextDouble(),
            0.6 + 0.8 * dice.nextDouble(), index / 9.0 * 0.9, index % SHAPES,
        )
    }

    /** 明るい雲と、雨を含んだ暗い雲。 */
    private val puffs by lazy { List(2) { dark -> List(SHAPES) { puff(Random(31 + it), dark == 1) } } }

    private fun puff(dice: Random, dark: Boolean): HTMLCanvasElement {
        val paper = document.createElement("canvas") as HTMLCanvasElement
        paper.width = 240
        paper.height = 110
        val pen = paper.getContext("2d") as CanvasRenderingContext2D
        val (red, green, blue) = if (dark) Triple(118, 128, 148) else Triple(255, 255, 255)
        // 大きさの違う丸を、下の縁をそろえて重ねる。
        val lumps = listOf(-78.0 to 17.0, -50.0 to 27.0, -18.0 to 38.0, 20.0 to 33.0, 50.0 to 25.0, 78.0 to 16.0)
        for ((along, size) in lumps) repeat(3) {
            val radius = size * (0.85 + 0.35 * dice.nextDouble())
            val x = 120 + along + (dice.nextDouble() - 0.5) * 20
            val y = 84 - radius * (0.75 + 0.2 * dice.nextDouble())
            val soft = pen.createRadialGradient(x, y, 0.0, x, y, radius)
            soft.addColorStop(0.0, "rgba($red,$green,$blue,0.55)")
            soft.addColorStop(0.5, "rgba($red,$green,$blue,0.4)")
            soft.addColorStop(1.0, "rgba($red,$green,$blue,0)")
            pen.fillStyle = soft
            pen.fillRect(x - radius, y - radius, radius * 2, radius * 2)
        }
        return paper
    }

    fun paintClouds(ctx: CanvasRenderingContext2D, width: Double, height: Double, at: Double, clock: Double) {
        val time = if (calm) 0.0 else clock
        val dark = (overcast * 0.55 + rain * 0.35 + night * 0.5).coerceIn(0.0, 1.0)
        val strength = 0.9 - 0.45 * night
        for (cloud in clouds) {
            val shown = ((cover - cloud.need) / 0.14).coerceIn(0.0, 1.0) * strength
            if (shown < 0.02) continue
            val w = (width * 0.16 + 110) * cloud.size
            val h = w * 110 / 240
            val x = (cloud.x * (width + w) - at * 0.5 * cloud.speed - time * 2.2 * cloud.speed).mod(width + w) - w
            val y = cloud.y * height - h * 0.3
            ctx.globalAlpha = shown * (1 - dark)
            ctx.drawImage(puffs[0][cloud.shape], x, y, w, h)
            ctx.globalAlpha = shown * dark
            ctx.drawImage(puffs[1][cloud.shape], x, y, w, h)
        }
        ctx.globalAlpha = 1.0
    }

    // --- 雨 -----------------------------------------------------------------

    private val drops = List(90) { Triple(dice.nextDouble(), dice.nextDouble(), 0.85 + 0.4 * dice.nextDouble()) }

    fun paintRain(ctx: CanvasRenderingContext2D, width: Double, height: Double, clock: Double) {
        if (rain < 0.03) return
        val time = if (calm) 0.0 else clock
        ctx.strokeStyle = "rgba(205,225,255,${0.42 * rain})"
        ctx.lineWidth = 1.1
        ctx.beginPath()
        for ((x, y, speed) in drops) {
            val fall = (y + time * speed * 1.15).mod(1.0)
            val left = (x * width * 1.15 - fall * height * 0.2).mod(width * 1.15)
            ctx.moveTo(left, fall * height)
            ctx.lineTo(left - 3.2, fall * height + 16 * speed)
        }
        ctx.stroke()
    }

    // --- 鳥 -----------------------------------------------------------------

    /** 晴れているあいだ、ときどき群れが横切る。羽ばたきは拍（[beat]）に合わせる。 */
    fun paintBirds(ctx: CanvasRenderingContext2D, width: Double, height: Double, beat: Double, clock: Double) {
        val clear = ((day + dusk) * (1 - overcast) * (1 - rain) - 0.25).coerceAtLeast(0.0) / 0.75
        if (clear <= 0.02) {
            flockFrom = clock + 1.5
            return
        }
        if (clock > flockFrom + FLOCK_SECONDS) flockFrom = clock + FLOCK_REST_SECONDS
        val t = if (calm) 0.45 else (clock - flockFrom) / FLOCK_SECONDS
        if (t < 0) return
        val head = -70 + (width + 230) * t
        val base = height * (0.27 - 0.05 * sin(t * PI) + 0.012 * sin(clock * 0.9))
        ctx.strokeStyle = Tint.of(222.0, 45.0, 17.0).css(0.85 * clear)
        ctx.lineWidth = 2.0
        ctx.asDynamic().lineCap = "round"
        ctx.beginPath()
        for (index in 0 until FLOCK) {
            // くの字に並ぶ。
            val rank = (index + 1) / 2
            val x = head - rank * 23.0 - (index % 2) * 5
            val y = base + (if (index % 2 == 0) 1 else -1) * rank * 10.0 + 2 * sin(clock * 1.3 + index * 2)
            val wing = 8.5 - rank * 0.6
            val lift = if (calm) 3.0 else 4.6 * sin((beat * 2 + index * 0.17) * 2 * PI) + 1.2
            ctx.moveTo(x - wing, y - lift)
            ctx.quadraticCurveTo(x - wing * 0.4, y - lift * 0.55 - 2.6, x, y)
            ctx.quadraticCurveTo(x + wing * 0.4, y - lift * 0.55 - 2.6, x + wing, y - lift)
        }
        ctx.stroke()
    }

    private companion object {
        const val SHAPES = 3
        const val FLOCK = 5

        /** 群れが画面を横切る時間と、次の群れまでの間（秒）。 */
        const val FLOCK_SECONDS = 15.0
        const val FLOCK_REST_SECONDS = 7.0
        val BLACK = Tint(6.0, 9.0, 18.0)
    }
}
