package com.example.rhythmbox.core

import kotlin.random.Random

/**
 * EDM の編曲。[PatternGenerator] が作ったリズムを、場面ごとの弾き方に置き換える。
 *
 * 静かに始まり（[Stage.BREAK]）、刻みと連打でだんだん溜めて（[Stage.BUILD]）、キックと分厚い和音で
 * 一気に落とす（[Stage.DROP]）。2 回めの盛り上がり（[Stage.PEAK]）では、細かい分散和音が上で回る。
 *
 * 弱い音（[Pattern.Level.GHOST]）は、EDM の音では「静かに弾く」合図になる。
 */
object EdmBand {
    private enum class Stage { BREAK, BUILD, DROP, PEAK }

    /** 盛り上がりの、和音とベースとメロディがそろって弾くリズム（1・3 小節目と、2・4 小節目）。 */
    private val HOOKS = listOf(listOf(0, 3, 6, 8, 11, 14), listOf(0, 3, 6, 10, 12, 14))
    private val BEATS = mask(0, 4, 8, 12)
    private val BACK = mask(4, 12)
    private val OFFS = mask(2, 6, 10, 14)
    private const val ALL = 0xFFFF
    private const val EIGHTHS = 0x5555

    /** 溜めの最後の 1 拍は、何も鳴らさない。直後のひと落としが大きく聞こえる。 */
    private const val GAP = 12

    /** 溜めの連打の間隔。小節ごとに倍の細かさになる。 */
    private val ROLLS = listOf(8, 4, 2, 1)

    /** 分散和音の、和音の音を弾く順。 */
    private val TURNS = intArrayOf(0, 1, 2, 3, 2, 1)

    /** 強さがこれより小さければ、静かな弾き方。 */
    internal const val SOFT_BELOW = 0.7f

    /** 静かな弾き方のうち、これより小さければ伸ばす和音、大きければ開いていく刻み。 */
    internal const val RISE_FROM = 0.25f
    private const val PAD_FROM = 0.05f
    private const val PAD_SPAN = 0.15f
    private const val RISE_SPAN = 0.35f

    private fun mask(vararg steps: Int): Int = steps.fold(0) { bits, step -> bits or (1 shl step) }

    private fun mask(steps: List<Int>): Int = mask(*steps.toIntArray())

    private fun stageOf(section: SongBuilder.Section): Stage = when (section) {
        SongBuilder.Section.A_MELODY -> Stage.BREAK
        SongBuilder.Section.B_MELODY -> Stage.BUILD
        SongBuilder.Section.CHORUS -> Stage.DROP
        SongBuilder.Section.C_MELODY, SongBuilder.Section.OUTRO -> Stage.PEAK
    }

    /** [pattern] の全小節のリズムを、[section] の弾き方にする。コードの進み方は変えない。 */
    fun arrange(pattern: Pattern, section: SongBuilder.Section): Pattern {
        val stage = stageOf(section)
        return (0 until pattern.barCount).fold(pattern) { whole, bar ->
            val now = whole.at(bar)
            val at = bar % SongBuilder.BLOCK
            val last = at == SongBuilder.BLOCK - 1 && pattern.barCount > 1
            val clean = (0 until STEP_ROW_COUNT).fold(now) { next, row -> next.withRow(row, 0) }
            val changes = now.chords.fold(1) { bits, placed -> bits or (1 shl placed.step) }
            val next = when (stage) {
                Stage.BREAK -> clean.put(ROW_CHORD, changes, Pattern.Level.GHOST)
                    .put(Voice.CLOSED_HAT.ordinal, OFFS)
                    .put(Voice.CLAP.ordinal, if (at >= 2) BACK else 0, Pattern.Level.GHOST)
                    .put(Voice.TOM.ordinal, if (last) mask(8) else 0, Pattern.Level.GHOST)
                Stage.BUILD -> {
                    val until = if (last) (1 shl GAP) - 1 else ALL
                    val roll = (0 until STEPS_PER_BAR step ROLLS[at]).toList()
                    clean.put(ROW_CHORD, EIGHTHS and until, Pattern.Level.GHOST)
                        .put(Voice.SNARE.ordinal, mask(roll) and until, Pattern.Level.GHOST)
                        .put(Voice.KICK.ordinal, if (at < 2) BEATS else 0)
                        .put(Voice.TOM.ordinal, mask(0, 8), Pattern.Level.ACCENT)
                }
                Stage.DROP, Stage.PEAK -> {
                    val hook = mask(HOOKS[at % HOOKS.size])
                    val crash = if (at == 0) 1 else 0
                    clean.put(ROW_CHORD, hook, if (stage == Stage.PEAK) Pattern.Level.ACCENT else Pattern.Level.NORMAL)
                        .put(ROW_BASS, hook)
                        .put(Voice.KICK.ordinal, BEATS)
                        .put(Voice.CLAP.ordinal, BACK)
                        .withRow(Voice.OPEN_HAT.ordinal, OFFS or crash).withLevels(Voice.OPEN_HAT.ordinal, crash, 0)
                        .withRow(Voice.CLOSED_HAT.ordinal, ALL and OFFS.inv()).withLevels(Voice.CLOSED_HAT.ordinal, 0, ALL and EIGHTHS.inv())
                        .put(Voice.SNARE.ordinal, if (last) mask(13, 14, 15) else 0, Pattern.Level.GHOST)
                }
            }
            whole.withGrid(bar, next.gridAt(0))
        }
    }

    private fun Pattern.put(row: Int, steps: Int, level: Pattern.Level = Pattern.Level.NORMAL): Pattern =
        withRow(row, steps).withLevels(
            row, if (level == Pattern.Level.ACCENT) steps else 0, if (level == Pattern.Level.GHOST) steps else 0,
        )

    /**
     * [pattern] のメロディを、[section] の弾き方にする。静かなところでは、はじく音で弾き、
     * 盛り上がりでは、同じ節を和音と同じリズムに刻む。
     */
    fun sing(pattern: Pattern, section: SongBuilder.Section): Pattern {
        val stage = stageOf(section)
        val bars = pattern.leadBars
        if (bars.none { bar -> bar.any(Pattern::isNote) }) return pattern
        if (stage == Stage.BREAK || stage == Stage.BUILD) {
            val lifted = bars.mapIndexed { at, bar ->
                List(STEPS_PER_BAR) { step ->
                    val note = bar.getOrElse(step) { Pattern.REST }
                    if (stage == Stage.BUILD && at == SongBuilder.BLOCK - 1 && step >= GAP) Pattern.REST else lifted(note)
                }
            }
            val next = pattern.withLeads(lifted)
            val ghosts = lifted.map { bar -> mask(bar.indices.filter { Pattern.isNote(bar[it]) }) }
            return next.copy(leadAccents = emptyList(), leadGhosts = ghosts)
        }
        // 休みのあいだも、前の音が続いているものとして刻む。
        var held = bars.flatten().first(Pattern::isNote)
        val line = bars.map { bar ->
            List(STEPS_PER_BAR) { step ->
                bar.getOrElse(step) { Pattern.REST }.takeIf(Pattern::isNote)?.let { held = it }
                held
            }
        }
        val chopped = line.mapIndexed { at, bar ->
            val hook = HOOKS[at % HOOKS.size]
            List(STEPS_PER_BAR) { if (it in hook) lifted(bar[it]) else Pattern.TIE }
        }
        return pattern.withLeads(chopped).copy(leadAccents = emptyList(), leadGhosts = emptyList())
    }

    /** 和音に埋もれないよう、低い音は 1 オクターブ上げる。 */
    private fun lifted(midi: Int): Int =
        if (Pattern.isNote(midi) && midi + 12 <= MelodyGenerator.HIGHEST_MIDI + 1 && midi < LIFTED_BELOW) midi + 12 else midi

    private const val LIFTED_BELOW = 73

    /** 曲を終わらせる 2 小節。4 つ打ちで押し切り、最後に全員で 1 度だけ鳴らす。 */
    fun finish(going: Pattern, held: Pattern): Pair<Pattern, Pattern> {
        val changes = going.chords.fold(BEATS) { bits, placed -> bits or (1 shl placed.step) }
        val first = (0 until STEP_ROW_COUNT).fold(going) { next, row -> next.withRow(row, 0) }
            .put(ROW_CHORD, changes).put(ROW_BASS, changes)
            .put(Voice.KICK.ordinal, BEATS).put(Voice.CLAP.ordinal, BACK).put(Voice.OPEN_HAT.ordinal, OFFS)
        return first to held.put(Voice.OPEN_HAT.ordinal, 1, Pattern.Level.ACCENT)
    }

    /**
     * EDM の音に渡す強さ。弱い音は大きさではなく、4 小節のどこにいるか（＝どれだけ音が開いているか）を表す。
     * [busy] は、和音を刻んでいる小節か。
     */
    fun strength(level: Pattern.Level, bar: Int, step: Int, busy: Boolean): Float {
        if (level != Pattern.Level.GHOST) return 1f
        val at = (bar.mod(SongBuilder.BLOCK) * STEPS_PER_BAR + step) / (SongBuilder.BLOCK * STEPS_PER_BAR).toFloat()
        return if (busy) RISE_FROM + RISE_SPAN * at else PAD_FROM + PAD_SPAN * at
    }

    /** [strength] に入っている、4 小節の中の位置（0〜1）。 */
    internal fun riseOf(velocity: Float): Double =
        (if (velocity < RISE_FROM) (velocity - PAD_FROM) / PAD_SPAN else (velocity - RISE_FROM) / RISE_SPAN).toDouble().coerceIn(0.0, 1.0)

    /** [pattern]（1 小節）で、和音を刻んでいるか。伸ばしているだけなら false。 */
    fun busy(pattern: Pattern): Boolean = pattern.rowAt(ROW_CHORD).countOneBits() > 4

    /**
     * 強く弾いた和音の上で回る、分散和音の [step] での音。無ければ null。
     * [voicing] は、そのとき鳴っている和音。
     */
    fun arpeggio(pattern: Pattern, step: Int, voicing: List<Int>): Int? {
        val hit = (step downTo 0).firstOrNull { pattern.isOn(ROW_CHORD, it) } ?: return null
        if (pattern.levelAt(ROW_CHORD, hit) != Pattern.Level.ACCENT || voicing.isEmpty()) return null
        val notes = voicing.sorted().let { it + (it[0] + 12) }
        return notes[TURNS[step % TURNS.size] % notes.size] + 12
    }
}
