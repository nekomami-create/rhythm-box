package com.example.rhythmbox.core

/**
 * 行の数より音の数が多いドラムのキット（[LiveKit]・[EdmKit]）。
 * 波形は左右交互。作るのに時間がかかるものは、[making] で少しずつ作る。
 */
interface StageKit {
    /** 音の数。 */
    val size: Int

    /** 同じ音が並ばないよう、1 打ごとに高さをわずかに揺らすか。 */
    val human: Boolean

    /** [bar] 小節目の [step] で、[voice] を [level] の強さで叩くときの音の番号。 */
    fun soundAt(voice: Int, level: Pattern.Level, bar: Int, step: Int): Int

    /** [voice] を [level] の強さで叩くときの大きさ。 */
    fun gainOf(voice: Int, level: Pattern.Level): Float

    /** [index] の音を出す行（音量とミュートは、行ごとのものを使う）。 */
    fun rowOf(index: Int): Int

    /** 行の名前とは違う音が鳴るときの名前。 */
    fun nameOf(voice: Int, level: Pattern.Level): String?

    /** MIDI に書き出すときの、行とは違う音の番号。null なら行どおり、負なら書き出さない。 */
    fun midiOf(voice: Int, level: Pattern.Level): Int?

    /** [index] の音を、短い仕事に分けて作る。途中は null を、最後にできた音を返す。 */
    fun making(index: Int, sampleRate: Int): Sequence<FloatArray?>

    /** 全部の音。最後に作ったものは取っておく。 */
    fun samples(sampleRate: Int): List<FloatArray>
}

/** [StageKit] なら、そのキット。 */
val DrumKit.stage: StageKit?
    get() = when (this) {
        DrumKit.LIVE -> LiveKit
        DrumKit.EDM -> EdmKit
        else -> null
    }
