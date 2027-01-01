package com.example.rhythmbox.web

import kotlin.math.PI
import kotlin.math.sin

/**
 * 鑑賞モードの、こだぬきが遊びに来る場面。たぬきが振り返って左へ消え、こだぬきを連れて戻る。
 * しばらく一緒に歩くと、こだぬきはたぬきを追い越して、右へ走っていく。
 *
 * [PotatoSnack] と同じく、何がいつ起きるかは始まり（[start] ステップ目）からのステップ数だけで決まる。
 * 場所の単位もステップで、「今」の位置から右が正。
 */
class CubVisit(val start: Int, private val stroll: (Double) -> Double, private val strollPace: (Double) -> Double) {
    private val from = stroll(start.toDouble())
    private val fromPace = strollPace(start.toDouble())
    private val backTo = stroll(start + JOIN)
    private val backPace = strollPace(start + JOIN)
    private val turnAt = from - 0.6 * TURN

    /** [at] でたぬきが「今」から何ステップ前へ出ているか。 */
    fun ahead(at: Double): Double {
        val r = at - start
        return when {
            r < 0 -> stroll(at)
            // 立ち止まると、地面と一緒に後ろへ流れる。
            r < TURN -> glide(r / TURN, from, fromPace * TURN, turnAt, -TURN)
            r < GONE -> glide((r - TURN) / (GONE - TURN), turnAt, -(GONE - TURN), AWAY, -2.6 * (GONE - TURN))
            r < RETURN -> AWAY
            r < JOIN -> glide((r - RETURN) / (JOIN - RETURN), AWAY, 1.3 * (JOIN - RETURN), backTo, backPace * (JOIN - RETURN))
            else -> stroll(at)
        }
    }

    /** たぬきの向き。1 が右、-1 が左。振り返るあいだは幅が縮む。 */
    fun facing(at: Double): Double {
        val r = at - start
        if (r !in TURN - 0.5..RETURN) return 1.0
        val turned = 1 - 2 * smooth((r - TURN + 0.5))
        return if (turned < 0) turned.coerceAtMost(-NARROW) else turned.coerceAtLeast(NARROW)
    }

    /** いつもと違う歩き方をしているあいだの、足の運び。地面を進んだぶんだけ足を回す。 */
    fun walk(at: Double, stride: Double): LightTanuki.Walk? {
        val r = at - start
        return when {
            r < 0 || r >= JOIN -> null
            r < TURN -> LightTanuki.Walk((at + ahead(at) - from) / BEAT, stride * (1 - r / TURN))
            r < RETURN -> LightTanuki.Walk(-(at + ahead(at)) / BEAT, stride * smooth((r - TURN) / 3), hurry = 0.3)
            else -> LightTanuki.Walk((at + ahead(at) - backTo) / BEAT, stride, hurry = 0.3 * (1 - smooth((r - RETURN) / (JOIN - RETURN))))
        }
    }

    /** たぬきのしぐさ。行く先を向き、走っていくこだぬきを笑って見送る。 */
    fun manner(at: Double): LightTanuki.Manner? {
        val r = at - start
        return when {
            r < JOIN - 12 -> LightTanuki.Manner()
            r in LEAVE + 4..LEAVE + 16 -> LightTanuki.Manner(lookUp = 0.3, mouth = 0.7 * bump((r - LEAVE - 4) / 12), delighted = true)
            else -> null
        }
    }

    /** こだぬきの場所。出ていなければ null。 */
    fun cub(at: Double): Double? {
        val r = at - start
        return when {
            r < RETURN || r >= END -> null
            r < LEAVE -> behind(at)
            else -> {
                val leave = start + LEAVE
                val pace = behind(leave + 0.5) - behind(leave - 0.5)
                glide((r - LEAVE) / (END - LEAVE), behind(leave), pace * (END - LEAVE), OUT, 2.0 * (END - LEAVE))
            }
        }
    }

    /** ついて歩く場所。少し離れたり、追いついたりする。 */
    private fun behind(at: Double) = ahead(at) - BEHIND + 0.9 * sin((at - start) * 2 * PI / 22)

    /** 足が短いので、たぬきの倍の速さで足を運ぶ。[stride] は、たぬきの大きさで見た歩幅。 */
    fun cubWalk(at: Double, stride: Double): LightTanuki.Walk =
        LightTanuki.Walk((at + (cub(at) ?: 0.0)) * 2 / BEAT, stride / 2 / SIZE, hurry = if (leaving(at)) 0.8 else 0.25)

    fun cubManner(at: Double): LightTanuki.Manner? =
        if (leaving(at)) LightTanuki.Manner(mouth = 0.8, delighted = (at - start - LEAVE) < 14) else null

    fun leaving(at: Double) = at - start >= LEAVE

    companion object {
        private const val BEAT = 4.0

        /** 始まりから、振り返る・左へ消える・連れて現れる・いつもの歩きに戻る・こだぬきが走り出す・右へ消えるまで（ステップ）。 */
        private const val TURN = 4.0
        private const val GONE = 14.0
        private const val RETURN = 26.0
        private const val JOIN = 72.0
        private const val LEAVE = 112.0
        private const val END = 140.0
        const val LENGTH_STEPS = 140

        /** 画面の外（左と右）。画面は「今」から左右に 18 ステップまで見える。 */
        private const val AWAY = -28.0
        private const val OUT = 23.0

        private const val BEHIND = 7.6
        private const val NARROW = 0.5

        /** たぬきに対する、こだぬきの大きさ。 */
        const val SIZE = 0.54

        /**
         * たぬきが後ろへ下がりきるころに始まる。おいもの合間（24 小節に 1 回）のうち、4 回に 1 回は休むので、
         * ならすと 32 小節に 1 回。
         */
        fun begins(step: Int) = (step - 216).mod(384) < 2 && (step - 216).floorDiv(384).mod(4) != 2
    }
}
