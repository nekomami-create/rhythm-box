package com.example.rhythmbox.core

/**
 * 流しっぱなしの曲（[Appreciation]）の一部を、編集できる 1 曲にする。
 *
 * 4 小節（[Appreciation.BLOCK]）ごとに 1 つのパターンにして、曲構成に順に並べる。
 * 聴いたものと同じに鳴るよう、流しているときには付かない音の強弱は持ち込まない。
 */
object Excerpt {
    /** [plan] の [firstBlock] 番目から [blocks] ブロックぶんを、[base] の音とテンポの曲にする。 */
    fun of(base: Song, plan: PlaybackPlan, firstBlock: Int, blocks: Int): Song {
        val taken = (firstBlock until firstBlock + blocks).take(Song.PATTERN_COUNT)
        val patterns = List(Song.PATTERN_COUNT) { slot ->
            val name = ('A' + slot).toString()
            if (slot < taken.size) plan.sourceAt(taken[slot] * Appreciation.BLOCK).even().copy(name = name) else Pattern.empty(name)
        }
        val arrangement = taken.mapIndexed { slot, block ->
            ArrangementStep(slot, Appreciation.BLOCK, List(Appreciation.BLOCK) { plan.barAt(block * Appreciation.BLOCK + it).chord })
        }
        return base.copy(
            patterns = patterns,
            patternChords = List(Song.PATTERN_COUNT) { arrangement.getOrElse(it) { _ -> arrangement.first() }.chords.first() },
            arrangement = arrangement,
        )
    }

    /** 強弱を付けずに、同じ音を鳴らすパターン。 */
    private fun Pattern.even() = copy(
        accents = emptyList(),
        ghosts = emptyList(),
        extraBars = extraBars.map { it.copy(accents = emptyList(), ghosts = emptyList()) },
        leadAccents = emptyList(),
        leadGhosts = emptyList(),
    )
}
