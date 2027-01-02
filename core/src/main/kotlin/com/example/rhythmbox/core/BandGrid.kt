package com.example.rhythmbox.core

// 編曲（[RockBand]・[EdmBand]・[DigitalBand]・[PopBand]・[CityBand]・[VocaloidBand]・[BalladBand]）が、打ち込みの行を書くための道具。

internal const val ALL_STEPS = 0xFFFF
internal const val EIGHTHS = 0x5555

internal fun mask(vararg steps: Int): Int = steps.fold(0) { bits, step -> bits or (1 shl step) }

internal fun mask(steps: List<Int>): Int = mask(*steps.toIntArray())

internal val BEATS = mask(0, 4, 8, 12)
internal val BACKBEATS = mask(4, 12)
internal val OFFBEATS = mask(2, 6, 10, 14)

/** [row] を、[steps] だけが [level] の強さで鳴るようにする。 */
internal fun Pattern.put(row: Int, steps: Int, level: Pattern.Level = Pattern.Level.NORMAL): Pattern = withRow(row, steps).withLevels(
    row, if (level == Pattern.Level.ACCENT) steps else 0, if (level == Pattern.Level.GHOST) steps else 0,
)

/** [row] を、強さを混ぜて鳴らす。同じところに重なったら、弱いほうを消す。 */
internal fun Pattern.mix(row: Int, normal: Int = 0, strong: Int = 0, weak: Int = 0): Pattern =
    withRow(row, normal or strong or weak).withLevels(row, strong, weak and (normal or strong).inv())

/** 全部の行を空にしたもの。コードの進み方は残す。 */
internal fun Pattern.cleared(): Pattern = (0 until STEP_ROW_COUNT).fold(this) { next, row -> next.put(row, 0) }

/** 小節の頭と、途中でコードが変わるところ。 */
internal val Pattern.changeSteps: Int get() = chords.fold(1) { bits, placed -> bits or (1 shl placed.step) }

/** 全部の小節を、[write] で書き替える。[write] には、小節と、4 小節の中の位置と、最後の小節かどうかを渡す。 */
internal fun Pattern.eachBar(write: (now: Pattern, at: Int, last: Boolean) -> Pattern): Pattern =
    (0 until barCount).fold(this) { whole, bar ->
        val at = bar % SongBuilder.BLOCK
        whole.withGrid(bar, write(whole.at(bar), at, at == SongBuilder.BLOCK - 1 && barCount > 1).gridAt(0))
    }
