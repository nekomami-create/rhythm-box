package com.example.rhythmbox.web

import kotlinx.browser.document
import org.w3c.dom.CanvasRenderingContext2D
import org.w3c.dom.HTMLCanvasElement
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * 鑑賞モードの、たぬきがおいもを食べる場面。遠くにおいもが落ちて、走っていって、拍に合わせて食べる。
 *
 * 何がいつ起きるかは、始まり（[start] ステップ目）からのステップ数だけで決まる。
 * 場所の単位もステップで、「今」の位置から右が正。
 *
 * 歩く速さは地面が流れる速さなので、食べているあいだは、地面と一緒に後ろへ流れていく。
 * そのぶん前へ出たところで追いつくように、走る前は後ろに下がっているときを選ぶ（[begins]）。
 */
class PotatoSnack(val start: Int, private val stroll: (Double) -> Double, private val strollPace: (Double) -> Double) {
    /** 何口食べたか。1 口ごとに [AppreciationPicture] がかけらを散らす。 */
    var bitten = 0

    private val runFrom = stroll(start + NOTICE)
    private val runPace = strollPace(start + NOTICE)
    private val backTo = stroll(start + END)
    private val backPace = strollPace(start + END)

    /** [at] でたぬきが「今」から何ステップ前へ出ているか。 */
    fun ahead(at: Double): Double {
        val r = at - start
        return when {
            r < NOTICE -> stroll(at)
            r < CATCH -> glide((r - NOTICE) / (CATCH - NOTICE), runFrom, runPace * (CATCH - NOTICE), REACH, -0.6 * (CATCH - NOTICE))
            r < LEAVE -> REACH - (r - CATCH)
            else -> glide((r - LEAVE) / (END - LEAVE), LEFT, -0.3 * (END - LEAVE), backTo, backPace * (END - LEAVE))
        }
    }

    /** 走っているか歩いて戻るあいだの、足の運び。どちらでもなければ null。 */
    fun walk(at: Double, stride: Double): LightTanuki.Walk? {
        val r = at - start
        // 地面を進んだぶんだけ足を回すので、速いほど足も速い。
        return when {
            r < NOTICE || r >= END -> null
            r < CATCH -> LightTanuki.Walk((at + ahead(at) - runFrom) / BEAT, stride, hurry = bump((r - NOTICE) / (CATCH - NOTICE)))
            r < LEAVE -> null
            else -> LightTanuki.Walk((at + ahead(at) - backTo) / BEAT, stride, hurry = 0.35 * bump((r - LEAVE) / (END - LEAVE)))
        }
    }

    fun running(at: Double) = at - start in NOTICE + 2..CATCH - 1

    fun standing(at: Double) = at - start in CATCH..LEAVE

    /** たぬきのしぐさ。 */
    fun manner(at: Double): LightTanuki.Manner {
        val r = at - start
        // 落ちてくるのを見上げてから、追いかける。
        if (r < CATCH) return LightTanuki.Manner(lookUp = smooth(r / 2) * (1 - smooth((r - FALL + 2) / 4)))
        // かじる拍の少し前に口を開けて頭を下げ、かじったら、もぐもぐする。
        val beat = (r / BEAT).mod(1.0)
        val last = CATCH + BITES * BEAT
        val down = smooth(r - CATCH + 1)
        val biting = if (r < last) smooth((beat - 0.55) / 0.45) + (if (r > CATCH + BEAT) 1 - smooth(beat / 0.3) else 0.0) else 1 - smooth((r - last) / 1.2)
        val munching = r > CATCH + BEAT && r < last + MUNCH
        val chew = if (munching) 0.28 * (0.5 - 0.5 * cos(beat * 3 * 2 * PI)) else 0.0
        val up = smooth((r - last) / 2)
        return LightTanuki.Manner(
            bow = down * (0.62 + 0.38 * biting.coerceIn(0.0, 1.0)) * (1 - up),
            mouth = maxOf(if (r < last) 0.9 * smooth((beat - 0.5) / 0.3) * (1 - smooth((beat - 0.94) / 0.06)) else 0.0, chew),
            delighted = munching && (beat < 0.5 || r >= last) || r in last..LEAVE + 2 * BEAT,
        )
    }

    /** [at] までに食べ終えた口数。 */
    fun bites(at: Double): Int = floor((at - start - CATCH) / BEAT).toInt().coerceIn(0, BITES)

    /** いま見えているおいも。無ければ null。[height] は地面からの高さ（たぬきの座標）。 */
    class Seen(val offset: Double, val height: Double, val turn: Double, val eaten: Double)

    fun potato(at: Double, sky: Double): Seen? {
        val r = at - start
        return when {
            r < 0 -> null
            r < FALL -> Seen(FAR, (sky - REST) * (1 - (r / FALL).pow(2)) + REST, 5 * (1 - r / FALL), 0.0)
            r < SETTLE -> {
                // 2 回はねながら、前へ転がる。
                val t = (r - FALL) / (SETTLE - FALL)
                val hop = if (t < 0.62) 24 * arch(t / 0.62) else 8 * arch((t - 0.62) / 0.38)
                Seen(FAR, REST + hop, -2 * PI * smooth(t), 0.0)
            }
            r < CATCH -> Seen(FAR - (r - SETTLE), REST, 0.0, 0.0)
            r < CATCH + BITES * BEAT -> {
                // かじったぶん、口元へ引き寄せる。
                val eaten = bites(at)
                val pulled = if (eaten == 0) 0.0 else eaten - 1 + smooth((r / BEAT).mod(1.0) * 2)
                Seen(ahead(at) + (MOUTH + LENGTH / 2 - pulled * LENGTH / BITES) * UNIT, REST, 0.0, eaten.toDouble())
            }
            else -> null
        }
    }

    companion object {
        private const val BEAT = 4.0

        /** 落ち始めてから、走り出す・地面に着く・止まる・追いつく・歩き出す・いつもの歩きに戻るまで（ステップ）。 */
        private const val NOTICE = 7.0
        private const val FALL = 8.0
        private const val SETTLE = 16.0
        private const val CATCH = 20.0
        private const val LEAVE = 36.5
        private const val END = 78.0
        const val LENGTH_STEPS = 78

        const val BITES = 4
        private const val MUNCH = 7.0

        /** おいもが落ちる場所。画面の右端に近い。 */
        private const val FAR = 15.5

        /** 食べているときの、たぬきの足元から見た口の位置と、おいもの長さ（たぬきの座標）。 */
        const val MOUTH = 36.0
        const val LENGTH = 30.0
        private const val REST = 7.5

        /** たぬきの座標 1 の長さ（ステップ）。 */
        const val UNIT = 0.095

        private const val REACH = FAR - (CATCH - SETTLE) - (MOUTH + LENGTH / 2) * UNIT
        private const val LEFT = REACH - (LEAVE - CATCH)

        /** たぬきが後ろへ下がりきるころに落ち始める。3 往復（24 小節）に 1 回。 */
        fun begins(step: Int) = (step - 88).mod(384) < 2

        private fun smooth(t: Double) = t.coerceIn(0.0, 1.0).let { it * it * (3 - 2 * it) }
        private fun arch(t: Double) = 4 * t * (1 - t)
        private fun bump(t: Double) = smooth(t * 4) * smooth((1 - t) * 4)

        /** [from] から [to] へ、出だしと終わりの勢いを合わせてつなぐ。 */
        private fun glide(t: Double, from: Double, speed: Double, to: Double, lastSpeed: Double): Double {
            val u = t * t
            val v = u * t
            return (2 * v - 3 * u + 1) * from + (v - 2 * u + t) * speed + (3 * u - 2 * v) * to + (v - u) * lastSpeed
        }

        // --- おいもの絵 ---------------------------------------------------------

        /** 食べた口数ごとの絵。たぬきと同じく、光の粒を敷き詰める。 */
        private val pictures by lazy { List(BITES) { picture(it) } }

        private fun inside(x: Double, y: Double): Double {
            // 両端が細い。少し反っている。
            val half = 7.6 * (1 - (abs(x) / (LENGTH / 2)).pow(2.0)).coerceAtLeast(0.0).pow(0.8)
            return half - abs(y + 0.5 - 0.005 * x * x)
        }

        private fun picture(eaten: Int): HTMLCanvasElement {
            val made = document.createElement("canvas") as HTMLCanvasElement
            made.width = ((LENGTH + 2 * EDGE) * DETAIL).toInt()
            made.height = ((TALL + 2 * EDGE) * DETAIL).toInt()
            val pen = made.getContext("2d") as CanvasRenderingContext2D
            pen.scale(DETAIL, DETAIL)
            pen.translate(LENGTH / 2 + EDGE, TALL / 2 + EDGE)
            val cut = -LENGTH / 2 + LENGTH * eaten / BITES
            val dice = Random(31)
            // 下地をそろえてから、粒を重ねる。
            for (layer in 0..1) {
                var y = -TALL / 2
                var row = 0
                while (y <= TALL / 2) {
                    var x = -LENGTH / 2 + if (row % 2 == 0) 0.0 else GAP / 2
                    while (x <= LENGTH / 2) {
                        val shake = dice.nextDouble() - 0.5
                        val depth = inside(x, y)
                        // 歯形のぶん、切り口を波打たせる。
                        val open = x - cut - 1.3 * abs(sin(y * 0.75))
                        if (depth > 0 && (eaten == 0 || open > 0)) {
                            pen.fillStyle = when {
                                eaten > 0 && open < 5 && depth > 1.3 -> if (open < 2) "#fff3b8" else "#ffd65c"
                                y < -1.5 && depth in 1.2..3.6 -> "#c9688c"
                                y > 2.5 && depth < 3 -> "#7d2f55"
                                else -> "#a3426b"
                            }
                            pen.globalAlpha = if (layer == 0) 0.75 else 1.0
                            val size = if (layer == 0) GAP * 0.62 else GAP * (0.34 + 0.2 * shake)
                            pen.beginPath()
                            pen.arc(x + shake * layer * 0.7, y - shake * layer * 0.5, size, 0.0, 2 * PI)
                            pen.fill()
                        }
                        x += GAP
                    }
                    y += GAP * 0.87
                    row++
                }
            }
            return made
        }

        /** 真ん中を ([x], [y]) にして描く。[unit] はたぬきの座標 1 あたりの画素。 */
        fun paint(ctx: CanvasRenderingContext2D, seen: Seen, x: Double, y: Double, unit: Double, lean: Double) {
            val picture = pictures[seen.eaten.toInt().coerceAtMost(BITES - 1)]
            ctx.save()
            ctx.translate(x, y)
            ctx.rotate(seen.turn + lean)
            ctx.scale(unit, unit)
            ctx.drawImage(picture, -LENGTH / 2 - EDGE, -TALL / 2 - EDGE, LENGTH + 2 * EDGE, TALL + 2 * EDGE)
            ctx.restore()
        }

        private const val TALL = 18.0
        private const val EDGE = 2.0
        private const val GAP = 1.7
        private const val DETAIL = 5.0
    }
}
