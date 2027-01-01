package com.example.rhythmbox.core

/** 小節の真ん中。 */
private const val HALF = STEPS_PER_BAR / 2

/**
 * 鑑賞モードで、曲を終わらせる 2 小節の型。1 小節目で主和音へ向かい、2 小節目で着地する。
 *
 * いつも V7 → I だと、ジャンルが替わるたびに同じ終わり方に聞こえる。和音だけでなく、
 * 旋律の向き（下りる・上がる・半音だけ動く）と、ドラムを止めるかどうかも型ごとに変える。
 *
 * @property melody 1 小節目の旋律。最後の主音から半音いくつ離れているか（長調・短調）。
 *   同じ間隔で並べる。null なら、音階を 5 度から 1 段ずつ下りる。
 * @property last 2 小節目で伸ばす旋律の音（長調・短調）。
 * @property still 1 小節目でドラムを叩かず、和音を静かに置く。
 * @property brightens 短調の曲でも、最後だけ長調の和音で終わる。
 */
enum class Cadence(
    private val major: List<Move>,
    private val minor: List<Move> = major,
    val melody: Pair<List<Int>, List<Int>>? = null,
    val last: Pair<Int, Int> = 0 to 0,
    val still: Boolean = false,
    val brightens: Boolean = false,
) {
    /** V7 → I。まっすぐ終わる。 */
    DOMINANT(listOf(Move(0, 7, ChordQuality.SEVENTH))),

    /** ii7 - V7 → I。1 つ手前から助走して終わる。 */
    TWO_FIVE(
        listOf(Move(0, 2, ChordQuality.MINOR_SEVENTH), Move(HALF, 7, ChordQuality.SEVENTH)),
        listOf(Move(0, 2, ChordQuality.HALF_DIMINISHED), Move(HALF, 7, ChordQuality.SEVENTH)),
        melody = listOf(2, 5, 2, -1) to listOf(2, 5, 2, -1),
    ),

    /** IV - V → I。旋律が主音まで上がって終わる。 */
    CLIMBING(
        listOf(Move(0, 5, ChordQuality.MAJOR), Move(HALF, 7, ChordQuality.MAJOR)),
        listOf(Move(0, 5, ChordQuality.MINOR), Move(HALF, 7, ChordQuality.MAJOR)),
        melody = listOf(-7, -5, -3, -1) to listOf(-7, -4, -5, -1),
    ),

    /** IV - iv → I。ドラムが止まり、半音ずつ沈んで終わる。短調では iv から、最後だけ明るくなる。 */
    AMEN(
        listOf(Move(0, 5, ChordQuality.MAJOR), Move(HALF, 5, ChordQuality.MINOR)),
        listOf(Move(0, 5, ChordQuality.MINOR)),
        melody = listOf(9, 8) to listOf(8, 5),
        last = 7 to 4,
        still = true,
        brightens = true,
    ),

    /** ♭VI - ♭VII → I。堂々と上がって終わる。 */
    FANFARE(
        listOf(Move(0, 8, ChordQuality.MAJOR), Move(HALF, 10, ChordQuality.MAJOR)),
        melody = listOf(0, 3, 2, 5) to listOf(0, 3, 2, 5),
        last = 7 to 7,
    ),

    /** V7sus4 - V7 → I。ドラムが止まり、主音から半音だけ揺れて戻る。 */
    SUSPENDED(
        listOf(Move(0, 7, ChordQuality.SEVENTH_SUS4), Move(HALF, 7, ChordQuality.SEVENTH)),
        melody = listOf(0, -1) to listOf(0, -1),
        still = true,
    );

    /** [step] から、主音の [interval] 半音上に積んだ [quality] の和音になる。 */
    class Move(val step: Int, val interval: Int, val quality: ChordQuality)

    /** [key] での 1 小節目の和音。最初の 1 つは必ず小節の頭。 */
    fun approach(key: MusicKey): List<MelodyGenerator.ChordChange> {
        val diatonic = key.diatonicChords()
        // V が減三和音になる音階（フリジアン）では、V に着地させる力が無い。♭II から下りる。
        if (this == DOMINANT && weakFifth(key)) return listOf(MelodyGenerator.ChordChange(diatonic[1], 0))
        return (if (isMinor(key)) minor else major).map {
            MelodyGenerator.ChordChange(Chord((key.tonic + it.interval).mod(12), it.quality), it.step)
        }
    }

    /** [key] での、着地する和音。 */
    fun landing(key: MusicKey): Chord =
        key.diatonicChords()[0].let { if (brightens) it.copy(quality = ChordQuality.MAJOR) else it }

    companion object {
        fun isMinor(key: MusicKey): Boolean = key.diatonicChords()[0].quality == ChordQuality.MINOR

        private fun weakFifth(key: MusicKey): Boolean = key.diatonicChords()[4].quality == ChordQuality.DIMINISHED

        /** [key] で使える型。V へ向かえない音階では、V を通らないものだけ。 */
        fun choicesFor(key: MusicKey): List<Cadence> =
            if (weakFifth(key)) listOf(DOMINANT, AMEN, FANFARE) else entries
    }
}
