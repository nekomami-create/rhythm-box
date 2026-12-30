package com.example.rhythmbox.web

/** 鳴らすステップの、音が出る時刻（AudioContext の秒）と場所。 */
internal class Onset(val time: Double, val bar: Int, val step: Int)

/**
 * 最近鳴らしたステップの控え。叩いた時刻に近いステップを探すのに使う。
 *
 * 本家は「いま鳴っているステップからの経過」を四捨五入するが、ここでは実際に
 * 音が出る時刻どうしを比べる。裏がハネで遅れていても、小節をまたいでも正しく寄る。
 */
internal class RecentSteps {
    private val steps = ArrayDeque<Onset>()

    fun add(onset: Onset) {
        steps.addLast(onset)
        if (steps.size > KEPT) steps.removeFirst()
    }

    fun clear() = steps.clear()

    /** [time] にいちばん近いステップ。[next] は、まだ鳴らす予約をしていない次のステップ。 */
    fun nearest(time: Double, next: Onset, within: Double): Onset? =
        (steps + next).minByOrNull { kotlin.math.abs(it.time - time) }
            ?.takeIf { steps.isNotEmpty() && kotlin.math.abs(it.time - time) <= within }

    private companion object {
        /** 出力の遅れ（無線のイヤホンなど）が大きくても、叩いた頃のステップが残っている数。 */
        const val KEPT = 16
    }
}

/**
 * 止め合う音の組（同じ楽器どうし、ハイハットの開閉）。新しい音が始まるところで前の音を止める。
 *
 * 打ち込みの音は少し先の時刻で予約するので、パッドの音のほうが後から来て先に鳴る
 * ことがある。その場合は、予約済みの音が始まるところでパッドの音のほうを止める。
 */
internal class ChokeGroup {
    private class Ringing(val start: Double, val end: Double, val silence: (Double) -> Unit)

    private var ringing = emptyList<Ringing>()

    /** [start] から [end] まで鳴る音を加える。[silence] は、渡した時刻でその音を止める。 */
    fun add(start: Double, end: Double, silence: (Double) -> Unit) {
        val (before, later) = ringing.partition { it.start <= start }
        for (sound in before) if (sound.end > start) sound.silence(start)
        later.minOfOrNull { it.start }?.let { if (it < end) silence(it) }
        ringing = later + Ringing(start, end, silence)
    }
}
