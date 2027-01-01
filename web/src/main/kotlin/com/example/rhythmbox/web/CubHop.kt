package com.example.rhythmbox.web

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * 鑑賞モードの、ごくたまにしか見られない場面。こだぬきが左から走ってきて旋律の帯に飛び乗り、
 * 音が鳴るのと同時に次の帯へ着地しながら渡っていく。最後は地面に下りて、右へ走り去る。
 *
 * 帯は「今」の位置で鳴るので、こだぬきは「今」に留まったまま、足元の帯だけが流れていく。
 * 先の旋律は少しずつしか分からないので、乗る帯は近づいたものから決める（[look]）。
 */
internal class CubHop(val start: Int, bpm: Int) {
    /** 乗る場所。[midi] が null なら地面。 */
    private class Perch(val from: Double, var until: Double, val midi: Int?)

    private val perches = mutableListOf(Perch(start.toDouble(), FAR_AHEAD, null))

    /** 細かい音を全部踏むとせわしないので、これだけ離れた音に乗る（ステップ）。 */
    private val spacing = ceil(LEAST_SECONDS * bpm / 15)

    /** 渡り終えて、走り出したステップ。 */
    private var leftAt: Double? = null

    /** [at] から [LOOK] ステップ先までに鳴る [notes] のうち、乗る帯を決める。 */
    fun look(at: Double, notes: List<SeenNote>) {
        for (note in notes) {
            val last = perches.last()
            val step = note.step.toDouble()
            if (step < start + RUN + LEAP || step > start + HOPS || step < at + LEAP) continue
            if (step - last.from < spacing) continue
            if (last.midi == null) last.until = max(last.from, step - LEAP)
            // 長い休みのあいだは、いったん地面へ下りる。
            else if (step - last.until > REST) perches += Perch(last.until + LEAP, step - LEAP, null)
            perches += Perch(step, step + max(note.length, 0.5), note.midi)
        }
        val last = perches.last()
        if (last.midi != null && at >= last.until) perches += Perch(last.until + LEAP, FAR_AHEAD, null)
        if (leftAt == null && at > start + HOPS && perches.last().midi == null && at >= perches.last().from) leftAt = at
    }

    /** いる所。[from] から [to] へ [turn]（0〜1）だけ跳んだ途中。null は地面で、立っているあいだは [from] と [to] が同じ。 */
    class Spot(val from: Int?, val to: Int?, val turn: Double, val steps: Double) {
        val flying get() = steps > 0
    }

    fun spot(at: Double): Spot {
        val index = perches.indexOfLast { it.from <= at }.coerceAtLeast(0)
        val here = perches[index]
        val next = perches.getOrNull(index + 1) ?: return Spot(here.midi, here.midi, 0.0, 0.0)
        val leave = max(here.from + 0.3, min(here.until, next.from - QUICKEST))
        if (at < leave) return Spot(here.midi, here.midi, 0.0, 0.0)
        return Spot(here.midi, next.midi, ((at - leave) / (next.from - leave)).coerceIn(0.0, 1.0), next.from - leave)
    }

    /** [at] でこだぬきが「今」から何ステップ前へ出ているか。 */
    fun ahead(at: Double): Double {
        val left = leftAt
        val r = at - start
        return when {
            left != null -> glide(min(1.0, (at - left) / LEAVING), 0.0, 0.0, OUT, 2.2 * LEAVING)
            r < RUN -> glide(r / RUN, -OUT, 1.6 * RUN, 0.0, 0.0)
            else -> 0.0
        }
    }

    fun over(at: Double) = at < start || leftAt?.let { at - it > LEAVING } == true || at - start > LONGEST

    /** 足の運び。跳んでいるあいだは、前後に伸ばす。 */
    fun walk(at: Double, stride: Double): LightTanuki.Walk =
        if (spot(at).flying) LightTanuki.Walk(0.0, stride * 0.8, hurry = 1.0)
        else LightTanuki.Walk((at + ahead(at)) / 2, stride / 2 / CubVisit.SIZE, hurry = 0.3)

    /** こだぬきのしぐさ。帯の上では、ずっと笑っている。 */
    fun manner(at: Double): LightTanuki.Manner =
        LightTanuki.Manner(mouth = if (spot(at).flying) 0.9 else 0.5, delighted = at - start > RUN)

    /** たぬきは、走っていくまで見上げている。 */
    fun watching(at: Double): LightTanuki.Manner? =
        if (at - start < RUN || leftAt != null) null else LightTanuki.Manner(lookUp = 0.9, mouth = 0.4, delighted = ((at - start) / 16).toInt() % 2 == 1)

    companion object {
        /** 何ステップ先の旋律まで見て決めるか。 */
        const val LOOK = 14

        /** 始まりから、走ってくるまで・最後に乗る音まで・どんなに長くても終わるまで（ステップ）。 */
        private const val RUN = 18.0
        private const val HOPS = 82.0
        private const val LONGEST = 150.0
        private const val LEAVING = 22.0
        private const val OUT = 23.0

        /** 地面と帯のあいだを跳ぶ長さと、帯から帯への、いちばん短い跳び。 */
        private const val LEAP = 4.0
        private const val QUICKEST = 2.0
        private const val REST = 10.0
        private const val LEAST_SECONDS = 0.28
        private const val FAR_AHEAD = 1e9

        /** ノリのいい曲か。 */
        fun suits(bpm: Int) = bpm >= 118

        /** こだぬきが遊びに来るのを休む回（[CubVisit.begins]）の、そのまた [CHANCE] の割合で始まる。 */
        fun mayBegin(step: Int) = (step - 216).mod(1536) in 768..769
        const val CHANCE = 0.5
    }
}
