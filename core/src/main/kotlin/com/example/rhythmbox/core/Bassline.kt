package com.example.rhythmbox.core

/**
 * ベースがその打点で弾く音を決める。
 *
 * ベースの行は 16 ステップの ON/OFF しか持っていない（音の高さは書けない）。
 * だから高さは、和音・次の和音・その小節で何回目の打点か、から導く。
 * 状態を持たないので、ループしても書き出しても同じところで同じ音が鳴る。
 *
 * 弾く高さはベースの帯（C2 の 1 オクターブ）に収める。5 度を上に取ると
 * 調によっては和音の下側とぶつかるので、同じオクターブの中に折り返す
 * （ルートが C なら G は上、G なら D は下。ベース弾きが実際にやる形になる）。
 */
object Bassline {

    /** 半音番号をベースの帯の音に直す。 */
    private fun pitch(semitone: Int): Int = Chord.BASS_BASE_MIDI + semitone.mod(12)

    /**
     * [chord] の [hitIndex] 回目の打点で弾く音。
     *
     * [next] は次の小節の和音。[last] がその小節の最後の打点なら、
     * [BassStyle.WALK] のときだけ次の和音へ半音下から入る（アプローチ音）。
     * 和音が変わらないときは入れない。行き先が同じ音では「近づいた」ことに
     * ならず、ただ半音下がって戻るだけに聞こえる。
     */
    fun noteAt(
        chord: Chord,
        next: Chord,
        hitIndex: Int,
        last: Boolean,
        style: BassStyle,
    ): Int {
        val root = chord.bass ?: chord.root
        if (style == BassStyle.ROOT) return chord.bassMidi()
        val target = next.bass ?: next.root
        // 1 拍ごとに和音が変わるときは、打点が 1 つしか無い。そこは入り口ではなくルートを弾く。
        if (style == BassStyle.WALK && last && hitIndex > 0 && target.mod(12) != root.mod(12)) {
            // 裏コードは次の和音の半音上にいる。そのまま滑り降りるので、回り込まない。
            val slides = chord.quality == ChordQuality.SEVENTH && (root - target).mod(12) == 1
            return pitch(if (slides) root else target - 1)
        }
        // 頭は必ずルート。そこが和音を決めているので、5 度から始めると
        // 何のコードなのかが分からなくなる。
        return if (hitIndex % 2 == 0) chord.bassMidi() else pitch(root + fifthOf(chord))
    }

    /**
     * [set] の音で、[level] の強さの打点を弾くときに、上げる高さ（半音）と強さ。
     * 打ち込み・J-POP・シティポップでは、強い音は大きさではなく、1 オクターブ上へ跳ねる合図になる。
     */
    fun hit(set: SoundSet, level: Pattern.Level): Pair<Int, Float> {
        if (!set.leaps) return 0 to level.gain
        if (set == SoundSet.CITY) return when (level) {
            Pattern.Level.ACCENT -> 12 to SLAP_POP
            Pattern.Level.GHOST -> 0 to SLAP_GHOST
            Pattern.Level.NORMAL -> 0 to 1f
        }
        // 弦のベースは、ギターとピアノに埋もれないよう、ふつうの音も強めに弾く。
        val full = if (set == SoundSet.POP) STRONG else 1f
        return if (level == Pattern.Level.ACCENT) 12 to full else 0 to level.gain * full
    }

    private const val STRONG = 1.35f
    internal const val SLAP_POP = 1.20f
    internal const val SLAP_GHOST = 0.42f

    /** 和音が減 5 度や増 5 度なら、ベースもそちらを弾く。完全 5 度だと半音でぶつかる。 */
    private fun fifthOf(chord: Chord): Int = when {
        chord.bass != null -> 7
        6 in chord.quality.intervals && 7 !in chord.quality.intervals -> 6
        8 in chord.quality.intervals && 7 !in chord.quality.intervals -> 8
        else -> 7
    }
}
