package com.example.rhythmbox.core

/** ひとりでに付く伴奏の音の種類。 */
enum class AddedKind { PLUCK, EPIANO, PAD, STRINGS, CHORUS, CHOIR }

/** 打ち込みの行には書かれていない、伴奏に足す 1 音。[steps] は伸ばす長さ。[offsets] は和音の残り（[midi] からの半音）。 */
class AddedNote(val midi: Int, val velocity: Float, val steps: Int, val kind: AddedKind, val offsets: IntArray? = null)

/**
 * コードの弾き方に合わせて、ひとりでに付く伴奏の音。音色は [ToneSynth.addedTimbre]。
 * - EDM: 強く弾いた和音の上で、はじく音の分散和音が回る（[EdmBand.arpeggio]）。
 * - 打ち込み: 弱く・強く弾いた和音の上で、光る音の分散和音が回る。
 * - J-POP: 強く弾いた和音に、ピアノが重なる。
 * - シティポップ: 強く弾いた和音にエレピが重なり、コードの変わり目では後ろで薄いシンセが伸びる。
 * - ボカロ: 強く弾いた和音の上で、高音のピアノがシンコペーションで跳ね、末尾を 16 分で駆け上がる。
 * - 弾幕: 強く弾いた和音の上で、高速のピアノが 16 分で上下する。
 * - バラード: 強く弾いた和音に、ストリングスが重なって広がる。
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
    private const val CITY_EPIANO = 0.68f
    internal const val CITY_PAD = 0.03f
    internal const val CITY_CHORUS = 0.36f
    private val DANMAKU_RUN = intArrayOf(0, 1, 2, 3, 4, 3, 2, 1, 2, 3, 4, 5, 4, 3, 2, 1)
    private val VOCALOID_STABS = setOf(0, 3, 6, 8, 11)
    private const val VOCALOID_STAB_STRONG = 0.66f
    private const val VOCALOID_STAB_OFFBEAT = 0.54f
    private const val VOCALOID_PICKUP = 0.58f
    private const val VOCALOID_CEILING = 93
    internal const val BALLAD_STRINGS = 1.0f
    internal const val BALLAD_CHOIR = 0.38f

    /** [pattern]（1 小節）の [step] で足す音。[voicing] は、そのとき鳴っている和音。 */
    fun added(set: SoundSet, pattern: Pattern, step: Int, voicing: List<Int>): List<AddedNote> = when {
        voicing.isEmpty() -> emptyList()
        set == SoundSet.EDM -> EdmBand.arpeggio(pattern, step, voicing)?.let { listOf(AddedNote(it, 1f, 1, AddedKind.PLUCK)) }.orEmpty()
        set == SoundSet.DIGITAL -> spark(pattern, step, voicing)
        set == SoundSet.POP -> if (pattern.isOn(ROW_CHORD, step) && pattern.levelAt(ROW_CHORD, step) == Pattern.Level.ACCENT) {
            // 押さえて切る音はまたいで、次に和音が鳴るまで伸ばす。
            val next = (step + 1 until STEPS_PER_BAR).firstOrNull {
                pattern.isOn(ROW_CHORD, it) && pattern.levelAt(ROW_CHORD, it) != Pattern.Level.GHOST
            } ?: STEPS_PER_BAR
            voicing.map { AddedNote(it, PIANO, (next - step).coerceAtMost(PIANO_STEPS), AddedKind.EPIANO) }
        } else {
            emptyList()
        }
        set == SoundSet.CITY -> city(pattern, step, voicing)
        set == SoundSet.VOCALOID -> vocaloid(pattern, step, voicing)
        set == SoundSet.DANMAKU -> danmaku(pattern, step, voicing)
        set == SoundSet.BALLAD -> ballad(pattern, step, voicing)
        else -> emptyList()
    }

    private fun vocaloid(pattern: Pattern, step: Int, voicing: List<Int>): List<AddedNote> {
        val hit = (step downTo 0).firstOrNull { pattern.isOn(ROW_CHORD, it) } ?: return emptyList()
        if (pattern.levelAt(ROW_CHORD, hit) != Pattern.Level.ACCENT) return emptyList()
        val shift = if (voicing.min() < 60) 12 else 0
        val base = voicing.sorted().map { it + shift }
        val top = (base[0] + 12).coerceAtMost(VOCALOID_CEILING)
        val chord = (base.take(2) + top).distinct().sorted()
        return when (step) {
            in VOCALOID_STABS -> {
                val velocity = if (step % 4 == 0) VOCALOID_STAB_STRONG else VOCALOID_STAB_OFFBEAT
                chord.map { AddedNote(it, velocity, 2, AddedKind.EPIANO) }
            }
            14 -> listOf(AddedNote(chord.getOrElse(chord.lastIndex - 1) { top }, VOCALOID_PICKUP, 1, AddedKind.EPIANO))
            15 -> listOf(AddedNote(top, VOCALOID_PICKUP, 1, AddedKind.EPIANO))
            else -> emptyList()
        }
    }

    private fun danmaku(pattern: Pattern, step: Int, voicing: List<Int>): List<AddedNote> {
        val hit = (step downTo 0).firstOrNull { pattern.isOn(ROW_CHORD, it) } ?: return emptyList()
        if (pattern.levelAt(ROW_CHORD, hit) != Pattern.Level.ACCENT) return emptyList()
        val shift = if (voicing.min() < 60) 12 else 0
        val base = voicing.sorted().map { it + shift }
        val ladder = base + base.map { (it + 12).coerceAtMost(VOCALOID_CEILING) }
        val midi = ladder[DANMAKU_RUN[step] % ladder.size]
        val velocity = if (step % 4 == 0) 0.72f else 0.50f
        return listOf(AddedNote(midi, velocity, 1, AddedKind.EPIANO))
    }

    private fun ballad(pattern: Pattern, step: Int, voicing: List<Int>): List<AddedNote> {
        if (!pattern.isOn(ROW_CHORD, step) || pattern.levelAt(ROW_CHORD, step) != Pattern.Level.ACCENT) return emptyList()
        val changes = pattern.changeSteps
        val nextEnd = (step + 1 until STEPS_PER_BAR).firstOrNull {
            (changes shr it and 1) == 1 || (pattern.isOn(ROW_CHORD, it) && pattern.levelAt(ROW_CHORD, it) == Pattern.Level.ACCENT)
        } ?: STEPS_PER_BAR
        val sorted = voicing.sorted()
        val offsets = IntArray(sorted.size) { sorted[it] - sorted[0] }
        val steps = (nextEnd - step).coerceAtLeast(1)
        return listOf(
            AddedNote(sorted[0], BALLAD_STRINGS, steps, AddedKind.STRINGS, offsets),
            AddedNote(sorted[0], BALLAD_CHOIR, steps, AddedKind.CHOIR, offsets),
        )
    }

    private fun city(pattern: Pattern, step: Int, voicing: List<Int>): List<AddedNote> {
        if (!pattern.isOn(ROW_CHORD, step) || pattern.levelAt(ROW_CHORD, step) != Pattern.Level.ACCENT) return emptyList()
        val next = (step + 1 until STEPS_PER_BAR).firstOrNull {
            pattern.isOn(ROW_CHORD, it) && pattern.levelAt(ROW_CHORD, it) != Pattern.Level.GHOST
        } ?: STEPS_PER_BAR
        val epianoSteps = (next - step).coerceAtMost(PIANO_STEPS)
        val out = voicing.map { AddedNote(it, CITY_EPIANO, epianoSteps, AddedKind.EPIANO) }.toMutableList()
        val changes = pattern.changeSteps
        if ((changes shr step and 1) == 1) {
            val nextChange = (step + 1 until STEPS_PER_BAR).firstOrNull { (changes shr it and 1) == 1 } ?: STEPS_PER_BAR
            val sorted = voicing.sorted()
            val offsets = IntArray(sorted.size) { sorted[it] - sorted[0] }
            val padSteps = (nextChange - step).coerceAtLeast(1)
            out += AddedNote(sorted[0], CITY_PAD, padSteps, AddedKind.PAD, offsets)
            out += AddedNote(sorted[0], CITY_CHORUS, padSteps, AddedKind.CHORUS, offsets)
        }
        return out
    }

    private fun spark(pattern: Pattern, step: Int, voicing: List<Int>): List<AddedNote> {
        val hit = (step downTo 0).firstOrNull { pattern.isOn(ROW_CHORD, it) } ?: return emptyList()
        if (pattern.levelAt(ROW_CHORD, hit) == Pattern.Level.NORMAL) return emptyList()
        val low = voicing.sorted().take(3).map { it + 12 }
        val notes = low + low.map { it + 12 }
        var midi = notes[SPARKS[step] % notes.size]
        while (midi > CEILING) midi -= 12
        return listOf(AddedNote(midi, if (step % 4 == 0) BRIGHT else if (step % 2 == 0) RIGHT else LEFT, 1, AddedKind.PLUCK))
    }
}
