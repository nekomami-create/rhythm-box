package com.example.rhythmbox.core

import kotlin.random.Random

/**
 * 出来上がったコードの並びに味付けをする。
 * 進行の型（[ProgressionTemplate]）が骨で、こちらが肉。
 */
object Harmony {

    /** 解ける場所を見つけたとき、実際に sus4 にする確率。 */
    const val SUS4_CHANCE = 0.4

    /** V（属和音）の位置。ここだけ 7th の付け方が違う。 */
    private const val DOMINANT_DEGREE = 4

    /**
     * 度数ごとの「7th を足して良さそうな度合い」。[enrichSevenths] の確率に掛ける。
     *
     * V は 7th を足すと導音と第 7 音が同時に鳴って、主和音へ落ちる力が強くなる。
     * いちばん足す価値がある。逆に I は IM7 にすると終わった感じが薄れて浮くので、
     * 半分に落としてある。終止に使う和音を毎回 M7 にすると曲が着地しなくなる。
     */
    private val DEGREE_WEIGHT = doubleArrayOf(0.5, 1.0, 0.7, 1.0, 1.2, 1.0, 1.0)

    /**
     * 三和音のいくつかを 7th にする。
     *
     * 元の性格は変えない。長三和音は M7、短三和音は m7、減三和音は m7-5。
     * ただし V だけはドミナント 7th（短 7 度）にする。ここを M7 にすると
     * 属和音の緊張が消えて、進行が前へ進まなくなる。度数ごとの違いは
     * ここだけなので、V を見分けられれば残りは機械的に決まる。
     *
     * すでに色の付いた和音（7th、sus、9th など）には触らない。
     * 進行の型が「ここはこの響きで」と決めたものを上書きしないため。
     */
    fun enrichSevenths(
        chords: List<Chord>,
        key: MusicKey,
        chance: Double,
        random: Random,
    ): List<Chord> {
        if (chance <= 0.0) return chords
        val diatonic = key.diatonicChords()
        val scale = notesOf(key)
        return chords.map { chord ->
            // 調の中の何番目か。調の外の和音（セカンダリードミナントなど）は
            // 見つからないので触らない。あれはもう 7th になっている。
            val degree = diatonic.indexOfFirst { it.root == chord.root && it.quality == chord.quality }
            if (degree < 0) return@map chord
            var seventh = seventhFor(degree, chord.quality) ?: return@map chord
            // 短調の ♭VII のように、M7 の音が音階に無い和音がある。無い音を足すと
            // そこだけ濁るので、音階にあるほうの 7 度にする。
            if (seventh == ChordQuality.MAJOR_SEVENTH && (chord.root + 11).mod(12) !in scale) {
                seventh = ChordQuality.SEVENTH
            }
            val weight = DEGREE_WEIGHT.getOrElse(degree) { 1.0 }
            if (random.nextDouble() >= (chance * weight).coerceAtMost(1.0)) return@map chord
            chord.copy(quality = seventh)
        }
    }

    /** 進行 1 周ぶんを味付けしたもの。[changes] は、小節ごとの、途中で変わる和音。 */
    class Dressed(val chords: List<Chord>, val changes: List<List<MelodyGenerator.ChordChange>>)

    /** [progression] を [key] で解決して、7th と sus4 を散らす。 */
    fun dress(progression: ProgressionTemplate, key: MusicKey, seventhChance: Double, random: Random): Dressed {
        val changes = progression.changes(key)
        // 7th の色付けが先。あとから掛けると、sus4 にして 3 度を預けた和音に
        // また 3 度が戻ってくる（7th は 3 度の上に積む音なので）。
        val coloured = enrichSevenths(progression.chords(key), progression.keyFor(key), seventhChance, random)
        // ブルースは 3 度と 7 度のぶつかりが味なので、3 度を預けない。
        val hung = if (progression.long) coloured else sprinkleSus4(coloured, random)
        // sus4 は次の小節の頭で解ける。途中で別の和音へ移る小節では解けない。
        return Dressed(hung.mapIndexed { bar, chord -> if (changes[bar].isEmpty()) chord else coloured[bar] }, changes)
    }

    /** [key] の和音を作るもとの音階の音。 */
    private fun notesOf(key: MusicKey): Set<Int> = MusicKey(key.tonic, key.scale.chordSource).scalePitches()

    /**
     * 調の外の音を借りている和音か（III7 や iv など）。行き先が決まっていて、
     * 次へ進まないうちに切ると、宙に浮いて聞こえる。短調の V7 は、終わりに使える
     * ふつうの和音なので数えない。
     */
    fun borrowed(chord: Chord, key: MusicKey): Boolean =
        (chord.root - key.tonic).mod(12) != 7 && chord.quality.intervals.any { (chord.root + it).mod(12) !in notesOf(key) }

    /**
     * ドミナント [chord] が 5 度下の [next] へ解けるときの裏コード。そうでなければ null。
     *
     * 増 4 度離れた 7th は 3 度と 7 度が入れ替わるだけで、同じ緊張を持っている。
     * ハ長調の G7 → C なら D♭7 → C になり、ベースが半音で滑り降りる。
     */
    fun substitute(chord: Chord, next: Chord, key: MusicKey): Chord? {
        if (chord.bass != null || next.bass != null || (chord.root + 5).mod(12) != next.root.mod(12)) return null
        // I → IV も 5 度下がるが、主和音はドミナントではない。
        val dominant = when (chord.quality) {
            ChordQuality.SEVENTH, ChordQuality.NINTH -> true
            ChordQuality.MAJOR -> (chord.root - key.tonic).mod(12) == 7 || borrowed(chord, key)
            else -> false
        }
        return if (dominant) Chord((chord.root + 6).mod(12), ChordQuality.SEVENTH) else null
    }

    /**
     * [chords] のドミナントの後半を、[chance] の割合で裏コードに替えるところ。
     * 前半はもとの和音を残すので、進行の形は変わらない。[after] は最後の小節の次に来る和音。
     */
    fun substitutes(chords: List<Chord>, after: Chord?, key: MusicKey, chance: Double, random: Random): List<MelodyGenerator.ChordChange?> =
        chords.mapIndexed { bar, chord ->
            val next = chords.getOrNull(bar + 1) ?: after
            val other = next?.let { substitute(chord, it, key) }
            if (other == null || chance <= 0.0 || random.nextDouble() >= chance) null
            else MelodyGenerator.ChordChange(other, STEPS_PER_BAR / 2)
        }

    /** 続きを待っている和音か。まとまりの頭や終わりには置かない。 */
    private fun hanging(chord: Chord, key: MusicKey): Boolean = borrowed(chord, key) || chord.quality in setOf(
        ChordQuality.SUS4, ChordQuality.SEVENTH_SUS4, ChordQuality.DIMINISHED, ChordQuality.HALF_DIMINISHED, ChordQuality.DIMINISHED_SEVENTH,
    )

    /**
     * [cycle] から [length] 小節を切り出すとき、始まりも終わりも不自然にならない始め方。
     * [changes] は小節の途中で変わる和音。あれば、終わりはその最後の和音で見る。
     */
    fun startsOf(
        cycle: List<Chord>,
        key: MusicKey,
        length: Int,
        changes: List<List<MelodyGenerator.ChordChange>> = emptyList(),
    ): List<Int> =
        cycle.indices.filter { start ->
            val end = (start + length - 1).mod(cycle.size)
            !hanging(cycle[start], key) && !hanging(changes.getOrNull(end)?.lastOrNull()?.chord ?: cycle[end], key)
        }.ifEmpty { listOf(0) }

    /**
     * 借りた和音 [chord] を、[key] にもとからある和音へ戻す。
     * ♭VII や ♯IV のようにルートごと借りているものは、同じくドミナントへ向かう IV にする。
     */
    fun settled(chord: Chord, key: MusicKey): Chord {
        if (!borrowed(chord, key)) return chord
        val diatonic = key.diatonicChords()
        return diatonic.firstOrNull { it.root == chord.root } ?: diatonic[3]
    }

    /** その度数・その三和音に足すべき 7th。三和音でなければ null。 */
    fun seventhFor(degree: Int, quality: ChordQuality): ChordQuality? = when (quality) {
        ChordQuality.MAJOR ->
            if (degree == DOMINANT_DEGREE) ChordQuality.SEVENTH else ChordQuality.MAJOR_SEVENTH
        ChordQuality.MINOR -> ChordQuality.MINOR_SEVENTH
        ChordQuality.DIMINISHED -> ChordQuality.HALF_DIMINISHED
        else -> null
    }

    /**
     * ところどころを sus4 にする。
     *
     * 置くのは「次の小節が同じコードのところ」だけ。sus4 は 3 度を 4 度に
     * 預けた宙吊りの響きで、**解けてはじめて sus4 に聞こえる**。次が別の
     * コードだと預けた音が行き先を失って、ただの違うコードになってしまう。
     * 同じコードが 2 小節続くところに置けば、次の小節で自然に解ける。
     *
     * 進行の型には同じコードが 2 小節続く箇所がよくある（丸サ進行の vi7、
     * ツーファイブワンの I など）ので、置き場所には困らない。
     */
    fun sprinkleSus4(
        chords: List<Chord>,
        random: Random,
        chance: Double = SUS4_CHANCE,
    ): List<Chord> {
        if (chords.size < 2) return chords
        val result = chords.toMutableList()
        var previousChanged = false
        // 先頭は置き換えない。パターン単体で試聴したときの響きになるので、
        // そこが宙吊りだと調が分からないまま始まってしまう。
        for (index in 1 until chords.size - 1) {
            if (previousChanged) {
                previousChanged = false
                continue
            }
            if (chords[index] != chords[index + 1]) continue
            val suspended = suspendedOf(chords[index].quality) ?: continue
            if (random.nextDouble() >= chance) continue
            result[index] = chords[index].copy(quality = suspended)
            previousChanged = true
        }
        return result
    }

    /**
     * その和音の sus4 版。3 度を持たない和音（すでに sus、減/ 増、9th など）は
     * そのままにする。sus は 3 度を預ける技なので、預ける 3 度が無いと意味がない。
     */
    fun suspendedOf(quality: ChordQuality): ChordQuality? = when (quality) {
        // 長短どちらの 3 度も 4 度に置き換わるので、行き先は同じ。
        ChordQuality.MAJOR, ChordQuality.MINOR -> ChordQuality.SUS4
        ChordQuality.SEVENTH, ChordQuality.MINOR_SEVENTH -> ChordQuality.SEVENTH_SUS4
        else -> null
    }
}
