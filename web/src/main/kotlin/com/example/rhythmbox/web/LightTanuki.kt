package com.example.rhythmbox.web

import kotlinx.browser.document
import org.w3c.dom.CanvasRenderingContext2D
import org.w3c.dom.HTMLCanvasElement
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * 光の粒でできた、たぬきのような生き物。ホームと鑑賞モードに出る。
 *
 * 体の形は部位（[Part]）ごとの図形で決め、その中に粒を敷き詰めておく。
 * 粒を 1 つずつ描くと重いので、漂いながらまたたくようすを [TWINKLES] コマぶん
 * 先に描いておき、毎回は部位ごとに 1 枚ずつ置くだけにする。
 *
 * 顔は正面と横顔の 2 枚を持ち、ときどき進むほうを向く。[scattered] のあいだは、
 * 体が光の粒にほどけて漂う。
 *
 * [cub] はこだぬき。頭が大きく、しっぽが短い。小さくするのは、描く側の unit で決める。
 *
 * 座標は足元の真ん中が原点で、右向き・上がプラス。体の長さはおよそ 80。
 */
class LightTanuki(private val calm: Boolean, private val cub: Boolean = false) {
    /** 粒の間隔。こだぬきは小さく描くので、粗くして粒を見せる。 */
    private val gap = if (cub) 3.4 else 2.4

    private enum class Part { FAR_LEGS, TAIL, BODY, NEAR_LEGS, HEAD, PROFILE }

    private class Grain(val x: Double, val y: Double, val size: Double, val color: String, val phase: Double)

    /** 部位ひとつぶんの絵。 */
    private class Shape(
        val part: Part,
        val across: Span,
        val up: Span,
        val twinkles: List<HTMLCanvasElement>,
        /** ほどけたときに飛ばす粒。 */
        val motes: List<Grain>,
    )

    private class Span(val from: Double, val to: Double) {
        val length get() = to - from
    }

    /** 部位を置く先。点 (x, y) を (a x + c y + e, b x + d y + f) へ移す。 */
    private class Pose(val a: Double, val b: Double, val c: Double, val d: Double, val e: Double, val f: Double) {
        fun resized(size: Double) = Pose(a * size, b * size, c * size, d * size, e, f)
    }

    private val shapes: List<Shape> = Random(20).let { dice ->
        listOf(
            shape(Part.FAR_LEGS, dice, Span(-7.0, 9.0), Span(0.0, LEG)) { x, y -> if (inLeg(x, y)) FAR else null },
            shape(Part.TAIL, dice, Span(-42.0, 6.0), Span(-13.0, 15.0)) { x, y ->
                // 根元が細く、先がふくらんだ、太いしっぽ。
                if (!oval(x, y, -20.0, 1.0, 20.0, 11.5) && !oval(x, y, -8.0, 0.0, 12.0, 7.5)) null
                else if (x < -29 + 2 * sin(y)) DARK else if (y < -4) FUR else BACK
            },
            shape(Part.BODY, dice, Span(-32.0, 28.0), Span(4.0, 50.0)) { x, y ->
                when {
                    !oval(x, y, -3.0, 27.0, 28.0, 20.5) -> null
                    oval(x, y, 3.0, 12.0, 22.0, 10.5) -> CREAM
                    y > 38 - 0.2 * abs(x) -> BACK
                    else -> FUR
                }
            },
            shape(Part.NEAR_LEGS, dice, Span(-7.0, 9.0), Span(0.0, LEG)) { x, y -> if (inLeg(x, y)) DARK else null },
            shape(Part.HEAD, dice, Span(-26.0, 26.0), Span(-20.0, 23.0)) { x, y -> faceAt(x, y) },
            shape(Part.PROFILE, dice, Span(-24.0, 30.0), Span(-20.0, 23.0)) { x, y -> profileAt(x, y) },
        )
    }

    /** [colorAt] が色を返す所に、粒を敷き詰める。 */
    private fun shape(part: Part, dice: Random, across: Span, up: Span, colorAt: (Double, Double) -> String?): Shape {
        val grains = mutableListOf<Grain>()
        var y = up.from
        var row = 0
        while (y <= up.to) {
            var x = across.from + (if (row % 2 == 0) 0.0 else gap / 2)
            while (x <= across.to) {
                val color = colorAt(x, y)
                if (color != null) {
                    grains += Grain(
                        x + (dice.nextDouble() - 0.5) * gap * 0.6,
                        y + (dice.nextDouble() - 0.5) * gap * 0.6,
                        gap * (0.24 + 0.26 * dice.nextDouble()),
                        color,
                        dice.nextDouble() * 2 * PI,
                    )
                }
                x += gap
            }
            y += gap * 0.87
            row++
        }
        return Shape(part, across, up, List(TWINKLES) { twinkle(grains, across, up, it * 2 * PI / TWINKLES) }, grains.filterIndexed { index, _ -> index % MOTE_EVERY == 0 })
    }

    /** [turn]（1 周で元に戻る）のときの粒のようす。 */
    private fun twinkle(grains: List<Grain>, across: Span, up: Span, turn: Double): HTMLCanvasElement {
        val pen = pen(across, up)
        // 粒のすき間からのぞく、淡い下地。
        pen.globalAlpha = 0.5
        for (grain in grains) {
            pen.fillStyle = grain.color
            circle(pen, grain.x, grain.y, gap * 0.62)
        }
        for (grain in grains) {
            pen.fillStyle = grain.color
            pen.globalAlpha = 0.84 + 0.16 * sin(turn + grain.phase * 5)
            val size = grain.size * (1 + 0.3 * sin(turn + grain.phase * 3))
            circle(pen, grain.x + 0.35 * sin(turn + grain.phase), grain.y + 0.35 * cos(turn + grain.phase), size)
        }
        return pen.canvas
    }

    /** 部位の座標のまま描ける、部位ひとつぶんの紙。 */
    private fun pen(across: Span, up: Span): CanvasRenderingContext2D {
        val paper = document.createElement("canvas") as HTMLCanvasElement
        paper.width = ((across.length + 2 * EDGE) * PAPER_DETAIL).toInt()
        paper.height = ((up.length + 2 * EDGE) * PAPER_DETAIL).toInt()
        val pen = paper.getContext("2d") as CanvasRenderingContext2D
        pen.scale(PAPER_DETAIL, PAPER_DETAIL)
        pen.translate(EDGE - across.from, EDGE - up.from)
        return pen
    }

    /** 脚。付け根が上で、足先だけ前へふくらむ。 */
    private fun inLeg(x: Double, y: Double) = abs(x) < 5.4 || oval(x, y, 1.8, 2.8, 7.0, 3.6)

    /**
     * 顔の模様。黒い所は、目のまわりから外側の斜め下へ広がり、口の横を通って、あごの下で左右がつながる。
     * 鼻すじではつなげず、目の上にも広げない（どちらもアライグマに見える）。
     */
    private fun faceAt(x: Double, y: Double): String? {
        val side = abs(x - FACE)
        // 小さくて丸い耳。
        val ear = oval(abs(x), y, 14.0, 14.5, 5.8, 5.8)
        if (!ear && !oval(x, y, 0.0, 1.0, 20.5, 16.5) && !oval(x, y, 0.0, -4.5, 24.5, 11.5) && !oval(x, y, FACE, -12.0, 12.0, 6.5)) return null
        return when {
            oval(x, y, FACE, -4.2, 3.0, 2.2) -> NOSE
            oval(x, y, FACE, -8.0, 7.5, 5.5) -> CREAM
            oval(side, y + (side - EYE) * 0.45, EYE + 1.0, EYE_Y - 0.6, 5.2, 4.0) -> MASK
            oval(side, y, 11.0, -6.5, 5.4, 6.5) -> MASK
            y < -12 && side < 13 -> MASK
            // 耳の中と、ほおの毛。
            oval(abs(x), y, 14.0, 15.0, 3.3, 3.5) -> DARK
            side > 12 && y < 3 -> CREAM
            y > 9 -> BACK
            else -> FUR
        }
    }

    /** 横顔の模様。右を向く。正面と同じく、黒い所は目のまわりから後ろの斜め下へ下がり、あごの下へ回る。 */
    private fun profileAt(x: Double, y: Double): String? {
        val nearEar = oval(x, y, -5.5, 15.0, 6.2, 6.2)
        val farEar = oval(x, y, 7.5, 15.0, 4.6, 5.0)
        val head = oval(x, y, 0.0, 1.0, 19.0, 16.5) || oval(x, y, -3.0, -5.0, 20.0, 11.0) || oval(x, y, 4.0, -11.5, 12.0, 6.5)
        val muzzle = oval(x, y, 15.5, -5.8, 11.5, 7.2)
        if (!head && !muzzle && !nearEar && !farEar) return null
        return when {
            oval(x, y, 25.0, -2.6, 2.9, 2.5) -> NOSE
            oval(x, y, 17.5, -7.0, 9.8, 6.2) -> CREAM
            oval(x, y + (PROFILE_EYE - x) * 0.4, PROFILE_EYE - 0.5, EYE_Y - 0.6, 5.8, 4.3) -> MASK
            oval(x, y, 1.5, -7.0, 6.2, 6.4) -> MASK
            y < -12 && x > -7 -> MASK
            oval(x, y, -5.2, 15.4, 3.5, 3.7) -> DARK
            farEar && !head && !nearEar -> BACK
            x < -7 && y < 3 -> CREAM
            y > 9 -> BACK
            else -> FUR
        }
    }

    private fun oval(x: Double, y: Double, cx: Double, cy: Double, rx: Double, ry: Double): Boolean {
        val dx = (x - cx) / rx
        val dy = (y - cy) / ry
        return dx * dx + dy * dy <= 1
    }

    /** 歩き方。[phase] は 1 で 1 周、[stride] は足が地面に付いているあいだに進む長さ。[hurry] が 1 なら走る。 */
    class Walk(val phase: Double, val stride: Double, val hurry: Double = 0.0)

    /**
     * 決まったしぐさ（0〜1）。前を向いて、[lookUp] で見上げ、[bow] で足元へ頭を下げる。
     * [mouth] は口の開き。[delighted] のあいだは、目を細めて笑う。
     */
    class Manner(val lookUp: Double = 0.0, val bow: Double = 0.0, val mouth: Double = 0.0, val delighted: Boolean = false)

    /** これがあるあいだは、気ままなしぐさを休む。 */
    var manner: Manner? = null

    /**
     * ([x], [y]) を足元にして描く。[unit] は座標 1 あたりの画素。
     * [walk] が null なら立ち止まっている。[facing] は 1 が右向き、-1 が左向き。[floor] は、足元から前（向いているほう）へずれた所の地面の高さ。
     */
    fun draw(
        ctx: CanvasRenderingContext2D,
        x: Double,
        y: Double,
        unit: Double,
        clock: Double,
        walk: Walk?,
        facing: Double = 1.0,
        floor: (Double) -> Double = { 0.0 },
    ) {
        val time = if (calm) 0.0 else clock
        if (!calm) feel(time, walk != null)
        ctx.save()
        ctx.translate(x, y)
        ctx.scale(unit * facing, -unit)

        ctx.asDynamic().globalCompositeOperation = "lighter"
        ctx.globalAlpha = 0.34 + 0.3 * loose
        ctx.drawImage(halo, -62.0, -18.0, 124.0, 104.0)
        ctx.globalAlpha = 1.0
        ctx.asDynamic().globalCompositeOperation = "source-over"

        val swing = if (walk == null) 0.0 else sin(walk.phase * 2 * PI)
        val hurry = walk?.hurry ?: 0.0
        val lift = if (walk == null) 0.6 * sin(time * 2.0) else (1.8 + 2.4 * hurry) * abs(swing)
        // 細かいでこぼこは脚で受けて、体はならした高さと傾きに乗せる。
        val front = (floor(HIP_FRONT) + floor(HIP_FRONT + 12)) / 2
        val rear = (floor(HIP_BACK) + floor(HIP_BACK - 12)) / 2
        val middle = (front + rear) / 2
        val slope = atan((front - rear) / (HIP_FRONT - HIP_BACK + 12)).coerceIn(-0.22, 0.22)
        val bow = manner?.bow ?: 0.0
        val nod = tilt + 0.26 * (manner?.lookUp ?: 0.0) - 0.5 * bow + if (walk == null) 0.05 * sin(time * 0.9) * (1 - bow) else 0.05 * swing
        // 体を傾けたとき、(x, y) が動く先。
        fun tilted(x: Double, y: Double, turn: Double = 0.0): Pose {
            val c = cos(turn + slope)
            val s = sin(turn + slope)
            return Pose(c, s, -s, c, x * cos(slope) - y * sin(slope), middle + x * sin(slope) + y * cos(slope))
        }
        fun leg(hip: Double, offset: Double): Pose = legPose(hip, offset, walk, tilted(hip, LEG + lift).f, middle, floor)

        for (shape in shapes) when (shape.part) {
            Part.FAR_LEGS -> {
                paint(ctx, shape, leg(HIP_FRONT + 5, 0.5), time)
                paint(ctx, shape, leg(HIP_BACK + 6, 0.0), time)
            }
            Part.NEAR_LEGS -> {
                paint(ctx, shape, leg(HIP_FRONT, 0.0), time)
                paint(ctx, shape, leg(HIP_BACK, 0.5), time)
            }
            Part.TAIL -> paint(ctx, shape, tilted(-24.0, 27.0 + lift, -0.45 + 0.16 * sin(time * 1.7) + 0.12 * swing).resized(if (cub) 0.78 else 1.0), time)
            Part.BODY -> paint(ctx, shape, tilted(0.0, lift), time)
            // 向きを変える途中は、顔の幅を縮めて、いちばん細いところで入れ替える。
            Part.HEAD, Part.PROFILE -> if ((shape.part == Part.PROFILE) == (aside > 0.5)) {
                val narrow = 0.72 + 0.28 * abs(1 - 2 * aside)
                val pose = tilted(NECK_X + 4 * bow + 3 * hurry, NECK_Y + lift * 1.3 - 12 * bow - 2 * hurry + (if (cub) 2.5 else 0.0), nod).resized(if (cub) 1.24 else 1.0)
                    .let { Pose(it.a * narrow, it.b * narrow, it.c, it.d, it.e, it.f) }
                paint(ctx, shape, pose, time)
                expression(ctx, pose, time, shape.part == Part.PROFILE)
            }
        }
        trail(ctx, time, middle, walk != null)
        ctx.restore()
    }

    /** 脚は、付け根が体に、足先が地面に付くように、まっすぐ伸び縮みさせる。 */
    private fun legPose(hip: Double, offset: Double, walk: Walk?, top: Double, middle: Double, floor: (Double) -> Double): Pose {
        var reach = 0.0
        var raised = 0.0
        if (walk != null) {
            val phase = (walk.phase + offset).mod(1.0)
            if (phase < 0.5) {
                // 地面に付いているあいだは、地面と同じ速さで後ろへ。
                reach = walk.stride * (0.5 - phase * 2)
            } else {
                val t = (phase - 0.5) * 2
                reach = walk.stride * (t * t * (3 - 2 * t) - 0.5)
                raised = (5 + 3 * walk.hurry) * sin(PI * t)
            }
        }
        val foot = floor(hip + reach).coerceIn(middle - 9, middle + 6) + raised
        return Pose(1.0, 0.0, -reach / LEG, (top - foot) / LEG, hip + reach, foot)
    }

    private fun paint(ctx: CanvasRenderingContext2D, shape: Shape, pose: Pose, time: Double) {
        if (loose > 0) drift(ctx, shape, pose, time)
        // ほどけるときは、先に粒が見えてから体が消える。
        val solid = (1 - loose * 2.2).coerceIn(0.0, 1.0)
        if (solid <= 0) return
        val picture = shape.twinkles[(time * TWINKLES / TWINKLE_SECONDS).toInt() % TWINKLES]
        ctx.save()
        ctx.globalAlpha = solid
        ctx.transform(pose.a, pose.b, pose.c, pose.d, pose.e, pose.f)
        // 紙の大きさは画素に丸めてあるので、そこから戻す。
        ctx.drawImage(
            picture, shape.across.from - EDGE, shape.up.from - EDGE,
            picture.width / PAPER_DETAIL, picture.height / PAPER_DETAIL,
        )
        ctx.restore()
    }

    /** ほどけた粒。体の中の自分の場所から離れて、まわりをゆっくり回る。 */
    private fun drift(ctx: CanvasRenderingContext2D, shape: Shape, pose: Pose, time: Double) {
        val away = loose * loose * (3 - 2 * loose)
        ctx.asDynamic().globalCompositeOperation = "lighter"
        ctx.globalAlpha = (loose * 4).coerceAtMost(1.0) * 0.9
        for ((index, mote) in shape.motes.withIndex()) {
            val x = pose.a * mote.x + pose.c * mote.y + pose.e
            val y = pose.b * mote.x + pose.d * mote.y + pose.f
            val turn = mote.phase + time * (0.7 + 0.25 * (index % 4)) + away * 2.4
            val reach = 24 + 11.0 * (index % 5)
            val toX = cos(turn) * reach * 1.25
            val toY = 36 + sin(turn) * reach * 0.72 + 5 * sin(time * 2.1 + mote.phase * 3)
            ctx.fillStyle = if (index % 3 == 0) CREAM else GLINT
            circle(ctx, x + (toX - x) * away, y + (toY - y) * away, 0.75 + 0.55 * sin(time * 5 + mote.phase * 7) * away + 0.35 * away)
        }
        ctx.asDynamic().globalCompositeOperation = "source-over"
        ctx.globalAlpha = 1.0
    }

    // --- 表情 ---------------------------------------------------------------
    // しぐさの間合いは、3D の「ホンドタヌキ」に合わせてある。まばたきは不規則で、たまに 2 回続く。
    // 笑うと、目が ⌒ に閉じて口が開く。

    private val whim = Random(if (cub) 11 else 5)
    private var seen = 0.0
    private var blinkFrom = 1.5
    private var moodUntil = 3.0
    private var smiling = false
    private var smiledLast = false
    private var tiltGoal = 0.0

    /** 首のかしげ具合と、笑顔の度合い（0〜1）。目当ての値へなめらかに近づく。 */
    private var tilt = 0.0
    private var smile = 0.0

    /** 横を向いている度合い（0 が正面、1 が横顔）と、次に向きを変える時刻。 */
    private var aside = 0.0
    private var lookingAside = false
    private var lookUntil = 5.0

    /** 光の粒にほどけているか。変えると、少しずつほどけたり集まったりする。 */
    var scattered = false

    /** ほどけ具合（0 が元の姿、1 がばらばら）。ほどけ始めたら、いちど最後までほどける。 */
    private var loose = 0.0
    private var loosening = false

    /** すぐに元の姿へ戻す。 */
    fun gather() {
        scattered = false
        loosening = false
        loose = 0.0
    }

    private fun feel(time: Double, walking: Boolean) {
        val passed = (time - seen).coerceIn(0.0, 0.1)
        seen = time
        if (scattered) loosening = true else if (loose >= 1) loosening = false
        loose = (loose + passed / (if (loosening) LOOSEN_SECONDS else -GATHER_SECONDS)).coerceIn(0.0, 1.0)
        val asked = manner
        if (asked != null) {
            lookingAside = true
            lookUntil = time + 1.5
            smiling = asked.delighted
            tiltGoal = 0.0
            moodUntil = time + 1.0
        }
        if (time > lookUntil) {
            lookingAside = !lookingAside
            lookUntil = time + if (lookingAside) whim.nextDouble(3.5, 7.0) else whim.nextDouble(5.0, 10.0)
        }
        aside = (aside + passed / (if (lookingAside) TURN_SECONDS else -TURN_SECONDS)).coerceIn(0.0, 1.0)
        if (time > blinkFrom + BLINK) {
            blinkFrom = time + if (whim.nextDouble() < 0.2) 0.08 else whim.nextDouble(1.8, 5.0)
        }
        if (time > moodUntil) {
            // ふつうの顔をはさんで、笑顔と首かしげを交互に。
            val plain = smiling || tiltGoal != 0.0
            val happy = !plain && !smiledLast
            if (!plain) smiledLast = happy
            smiling = happy
            tiltGoal = when {
                plain || walking -> 0.0
                happy -> 0.14
                else -> if (whim.nextBoolean()) 0.24 else -0.18
            }
            moodUntil = time + if (plain) whim.nextDouble(3.0, 6.0) else whim.nextDouble(1.8, 2.8)
        }
        val near = 1 - exp(-passed * 9)
        tilt += (tiltGoal - tilt) * near
        smile += ((if (smiling) 1.0 else 0.0) - smile) * near
    }

    /** まぶたの開き具合。0.08 秒で閉じ、少しおいて 0.12 秒で開く。 */
    private fun lids(time: Double): Double {
        val t = time - blinkFrom
        return when {
            t < 0 || t > BLINK -> 1.0
            t < 0.08 -> 1 - t / 0.08
            t < 0.12 -> 0.0
            else -> (t - 0.12) / 0.12
        }
    }

    private fun expression(ctx: CanvasRenderingContext2D, pose: Pose, time: Double, profile: Boolean) {
        val solid = (1 - loose * 2.2).coerceIn(0.0, 1.0)
        if (solid <= 0) return
        ctx.save()
        ctx.transform(pose.a, pose.b, pose.c, pose.d, pose.e, pose.f)
        ctx.globalAlpha = solid
        // 横顔では、目は手前の 1 つだけ。口は鼻先の下へ寄る。
        if (!profile) ctx.translate(FACE, 0.0)
        ctx.asDynamic().lineCap = "round"
        val open = min(lids(time), 1 - smile * 1.6).coerceAtLeast(0.0)
        for (eye in if (profile) listOf(PROFILE_EYE) else listOf(-EYE, EYE)) {
            ctx.save()
            ctx.translate(eye, EYE_Y)
            if (open > 0.15) {
                ctx.scale(1.0, open)
                ctx.fillStyle = EYES
                circle(ctx, 0.0, 0.0, 3.4)
                ctx.fillStyle = "#fffdf4"
                circle(ctx, 1.0, 1.2, 1.25)
            } else {
                // 閉じた目。笑っているときは ⌒、まばたきではほぼまっすぐ。
                val arch = 0.6 + 3.2 * smile
                ctx.strokeStyle = EYES
                ctx.lineWidth = 1.7
                ctx.beginPath()
                ctx.moveTo(-3.6, -arch / 2)
                ctx.quadraticCurveTo(0.0, arch * 1.5, 3.6, -arch / 2)
                ctx.stroke()
            }
            ctx.restore()
        }
        if (profile) ctx.translate(PROFILE_MOUTH, -1.6)
        // 口。ふだんは小さく結び、笑うと三日月に開いて舌が見える。
        val gape = manner?.mouth ?: smile
        val wide = (3.2 + 1.8 * gape) * (if (profile) 0.8 else 1.0)
        val corner = -8.6 + 1.2 * gape
        if (gape > 0.1) {
            ctx.fillStyle = "#4a1418"
            ctx.beginPath()
            ctx.moveTo(-wide, corner)
            ctx.quadraticCurveTo(0.0, corner - 1.6, wide, corner)
            ctx.quadraticCurveTo(0.0, corner - 1.6 - 7.5 * gape, -wide, corner)
            ctx.fill()
            ctx.fillStyle = "#e0787c"
            circle(ctx, 0.0, corner - 1.0 - 2.6 * gape, 1.3 * gape)
        }
        ctx.strokeStyle = NOSE
        ctx.lineWidth = 0.9
        ctx.beginPath()
        ctx.moveTo(-wide, corner)
        ctx.quadraticCurveTo(-wide / 2, corner - 1.8, 0.0, corner - 0.6)
        ctx.quadraticCurveTo(wide / 2, corner - 1.8, wide, corner)
        ctx.stroke()
        ctx.restore()
    }

    private fun circle(ctx: CanvasRenderingContext2D, x: Double, y: Double, radius: Double) {
        ctx.beginPath()
        ctx.arc(x, y, radius, 0.0, 2 * PI)
        ctx.fill()
    }

    /** しっぽからこぼれる光。歩いていると後ろへ長く流れる。 */
    private fun trail(ctx: CanvasRenderingContext2D, time: Double, middle: Double, walking: Boolean) {
        if (calm) return
        ctx.fillStyle = CREAM
        for (index in 0 until TRAIL) {
            val dice = index * 0.618
            val t = (time * 0.33 + dice).mod(1.0)
            val far = if (walking) 58 else 20
            ctx.globalAlpha = (1 - t) * 0.8
            circle(
                ctx,
                -46 - far * t + 3 * sin(time + index),
                middle + 36 + 14 * sin(index * 2.4) * (0.4 + t) + (if (walking) 4 else 22) * t,
                1.3 * (1 - t) + 0.4,
            )
        }
        ctx.globalAlpha = 1.0
    }

    /** 体のまわりの、にじんだ光。 */
    private val halo: HTMLCanvasElement by lazy {
        val made = document.createElement("canvas") as HTMLCanvasElement
        made.width = 96
        made.height = 96
        val pen = made.getContext("2d") as CanvasRenderingContext2D
        val light = pen.createRadialGradient(48.0, 48.0, 0.0, 48.0, 48.0, 48.0)
        light.addColorStop(0.0, "rgba(255,190,110,0.9)")
        light.addColorStop(0.45, "rgba(255,160,90,0.32)")
        light.addColorStop(1.0, "rgba(255,140,80,0)")
        pen.fillStyle = light
        pen.fillRect(0.0, 0.0, 96.0, 96.0)
        made
    }

    companion object {
        /** まわりの光まで含めた、絵の幅と高さ。 */
        const val WIDTH = 132.0
        const val HEIGHT = 88.0

        /** 部位の絵の、まわりの余白と細かさ。 */
        private const val EDGE = 3.0
        private const val PAPER_DETAIL = 4.0

        /** 粒のまたたきのコマ数と、1 周の長さ（秒）。 */
        private const val TWINKLES = 8
        private const val TWINKLE_SECONDS = 1.6

        private const val HIP_FRONT = 12.0
        private const val HIP_BACK = -20.0
        private const val LEG = 15.0
        private const val NECK_X = 21.0
        private const val NECK_Y = 43.0

        /** 顔の中心と目の、頭の真ん中からのずれ。少し前を向いて見える。 */
        private const val FACE = 3.5
        private const val EYE = 7.0
        private const val EYE_Y = 2.0

        /** 横顔の、目と口の位置。 */
        private const val PROFILE_EYE = 9.0
        private const val PROFILE_MOUTH = 18.5

        /** 顔の向きを変える時間、光にほどける時間、集まる時間（秒）。 */
        private const val TURN_SECONDS = 0.34
        private const val LOOSEN_SECONDS = 0.9
        private const val GATHER_SECONDS = 1.1

        /** 敷き詰めた粒の、いくつおきに飛ばすか。 */
        private const val MOTE_EVERY = 5
        private const val GLINT = "#ffc477"

        /** まばたき 1 回の長さ（秒）。 */
        private const val BLINK = 0.24
        private const val TRAIL = 14

        private const val FUR = "#eeb06c"
        private const val BACK = "#cf8846"
        private const val CREAM = "#ffedc9"
        private const val MASK = "#54301f"
        private const val DARK = "#744634"
        private const val FAR = "#5f3b2d"
        private const val NOSE = "#2a171a"
        private const val EYES = "#1b1016"
    }
}
