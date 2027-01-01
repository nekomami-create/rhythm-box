package com.example.rhythmbox.web

import kotlin.math.exp

/**
 * FM 音源と弦の、どの音色がいま鳴っているか。「音源」の画面が、つまみで変えられる音の
 * ボタンの枠を光らせるのに使う。曲・鑑賞モード・試し弾き・鍵盤のどれで鳴らしても、ここに入る。
 */
internal object SoundingNow {
    /** 音色の通し番号ごとの、最近の音（始まりと終わり。音の時計での秒）。先の予約も入る。 */
    private val notes = HashMap<Int, ArrayDeque<Pair<Double, Double>>>()

    fun add(patch: Int, from: Double, until: Double) {
        val recent = notes.getOrPut(patch) { ArrayDeque() }
        recent.addLast(from to until)
        if (recent.size > KEPT) recent.removeFirst()
    }

    fun hush() = notes.clear()

    /**
     * [now] での [patch] の明るさ（0〜1）。鳴り始めがいちばん明るい。
     * 音と音の間も、曲で使われているあいだは [RESTING] より暗くしない。
     */
    fun glow(patch: Int, now: Double): Double {
        val heard = notes[patch]?.filter { it.first <= now } ?: return 0.0
        if (heard.none { now - it.second < LINGER_SECONDS }) return 0.0
        return maxOf(RESTING, heard.maxOf { (from, until) ->
            val during = HELD + (1 - HELD) * exp(-(minOf(now, until) - from) * 5)
            during * exp(-(now - until).coerceAtLeast(0.0) * 6)
        })
    }

    private const val KEPT = 48

    /** 最後の音が終わってから、枠を消すまでの長さ（秒）。 */
    private const val LINGER_SECONDS = 2.5
    private const val RESTING = 0.35
    private const val HELD = 0.6
}
