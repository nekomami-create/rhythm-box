package com.example.rhythmbox.core

/** 打ち込みの行には書かれていない、伴奏に足す 1 音。[steps] は伸ばす長さ。 */
class AddedNote(val midi: Int, val velocity: Float, val steps: Int)

/**
 * コードの弾き方に合わせて、ひとりでに付く伴奏の音。音色は [ToneSynth.addedTimbre]。
 * - EDM: 強く弾いた和音の上で、はじく音の分散和音が回る（[EdmBand.arpeggio]）。
 * - 打ち込み: 弱く・強く弾いた和音の上で、光る音の分散和音が回る。
 * - J-POP: 強く弾いた和音に、ピアノが重なる。
 */
object Accompaniment {
    /** 光る音の、和音の音を弾く順。3 つずつのまとまりが 16 分とずれて、きらきらと動く。 */
    private val SPARKS = intArrayOf(0, 2, 4, 1, 3, 5, 2, 4, 1, 3, 5, 4, 2, 3, 1, 4)

    /**
     * 光る音の強さ。[EdmVoice] は、1 を超えた分を光る音の大きさとして読み、100 倍した数が偶数なら右、
     * 奇数なら左から鳴らす。拍の頭は強く、1 つおきに左右へ飛ばす。
     */
    private const val BRIGHT = 1.5f
    private const val RIGHT = 1.36f
    private const val LEFT = 1.37f

    /** いちばん高い光る音。 */
    private const val CEILING = 96
    private const val PIANO = 0.62f
    private const val PIANO_STEPS = 8

    /** [pattern]（1 小節）の [step] で足す音。[voicing] は、そのとき鳴っている和音。 */
    fun added(set: SoundSet, pattern: Pattern, step: Int, voicing: List<Int>): List<AddedNote> = when {
        voicing.isEmpty() -> emptyList()
        set == SoundSet.EDM -> EdmBand.arpeggio(pattern, step, voicing)?.let { listOf(AddedNote(it, 1f, 1)) }.orEmpty()
        set == SoundSet.DIGITAL -> spark(pattern, step, voicing)
        set == SoundSet.POP -> if (pattern.isOn(ROW_CHORD, step) && pattern.levelAt(ROW_CHORD, step) == Pattern.Level.ACCENT) {
            // 押さえて切る音はまたいで、次に和音が鳴るまで伸ばす。
            val next = (step + 1 until STEPS_PER_BAR).firstOrNull {
                pattern.isOn(ROW_CHORD, it) && pattern.levelAt(ROW_CHORD, it) != Pattern.Level.GHOST
            } ?: STEPS_PER_BAR
            voicing.map { AddedNote(it, PIANO, (next - step).coerceAtMost(PIANO_STEPS)) }
        } else {
            emptyList()
        }
        else -> emptyList()
    }

    private fun spark(pattern: Pattern, step: Int, voicing: List<Int>): List<AddedNote> {
        val hit = (step downTo 0).firstOrNull { pattern.isOn(ROW_CHORD, it) } ?: return emptyList()
        if (pattern.levelAt(ROW_CHORD, hit) == Pattern.Level.NORMAL) return emptyList()
        val low = voicing.sorted().take(3).map { it + 12 }
        val notes = low + low.map { it + 12 }
        var midi = notes[SPARKS[step] % notes.size]
        while (midi > CEILING) midi -= 12
        return listOf(AddedNote(midi, if (step % 4 == 0) BRIGHT else if (step % 2 == 0) RIGHT else LEFT, 1))
    }
}
