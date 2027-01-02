package com.example.rhythmbox.core

import kotlin.math.abs
import kotlin.random.Random

/**
 * リード（単音の旋律）をその場で作る。
 *
 * 音を完全にランダムに選ぶと旋律にならないので、次の 3 つで縛っている。
 *  - 使う音は調の音階の中だけ。拍の頭ではコードの構成音に着地する
 *  - 直前の音から近い音ほど選ばれやすい（跳躍は時々だけ）
 *  - リズムは決まった型から 1 つ選び、そこから少しだけ音を抜く
 */
object MelodyGenerator {

    /** 使う音域（C4 〜 C6）。ピアノロールの表示範囲と合わせてある。 */
    const val LOWEST_MIDI = 60
    const val HIGHEST_MIDI = 84

    /** リズムの型。x が音を置く位置。詰め込み具合ごとに分けてある。 */
    private val RHYTHMS = mapOf(
        MelodyDensity.SPARSE to listOf(
            "x.......x.......",
            "x...............",
            "x.......x...x...",
            "x...x...........",
        ),
        MelodyDensity.NORMAL to listOf(
            "x...x...x...x...",
            "x.......x.......",
            "x...x.x...x.x...",
            "x...x...x.x.x...",
            "x..x..x...x..x..",
        ),
        MelodyDensity.BUSY to listOf(
            "x.x.x.x.x.x.x.x.",
            "x.x...x.x.x...x.",
            "x..x.x..x..x.x..",
            "x.x.x.x.x...x.x.",
            "x.xx..x.x.xx..x.",
        ),
        MelodyDensity.VOCALOID to listOf(
            "xxxx..x.xxxx..x.",
            "x.xxx.x.x.xxx...",
            "x..xx.xx..x.x.x.",
            "xx.xxx.x..xxx...",
            "x.x.xxxx.x..x...",
        ),
    )

    /**
     * 小節の途中で和音が切り替わること。[atStep] から先は、拍の頭の音を
     * [chord] の構成音に合わせて選ぶ（[generate] 参照）。
     */
    data class ChordChange(val chord: Chord, val atStep: Int)

    fun generate(
        chord: Chord,
        key: MusicKey,
        random: Random = Random.Default,
        /** 直前の旋律。最後の音を受けて滑らかに繋げる。 */
        previous: List<Int>? = null,
        /** 音の詰め込み具合。ジャンルによって変える。 */
        density: MelodyDensity = MelodyDensity.NORMAL,
        /**
         * 小節の途中で和音が変わる場合は、変わる順にここへ渡す。無ければ小節じゅう
         * [chord] のまま。呼び出し側（コード/ベースの打ち込み）と食い違うと
         * 拍の頭で「合わせたはずの構成音」が別の和音とぶつかって聞こえる。
         */
        chordChanges: List<ChordChange> = emptyList(),
    ): List<Int> {
        val changeSteps = chordChanges.map { it.atStep }
        val positions = withLandings(pickPositions(density, random), changeSteps)

        // 切り替わりのステップ以降は、後から鳴っている和音のほうに合わせる
        // （そちらが実際に鳴っているため）。
        fun chordAt(step: Int): Chord = chordChanges.lastOrNull { it.atStep <= step }?.chord ?: chord

        val lead = MutableList(STEPS_PER_BAR) { Pattern.REST }
        // 出だしは前の小節の最後の音の近くから。無ければ真ん中あたり（ボカロは少し高め）。
        var current = previous?.lastOrNull { Pattern.isNote(it) }
            ?: if (density == MelodyDensity.VOCALOID) VOCALOID_START_MIDI else START_MIDI
        var sameCount = 0

        positions.forEachIndexed { index, step ->
            val strongBeat = step % 4 == 0 || step in changeSteps
            val last = index == positions.lastIndex
            // 拍の頭と終わりの音はコードの構成音に置いて、響きを外さないようにする。
            val sounding = chordAt(step)
            val pool = if (strongBeat || last) tonesOf(sounding) else passingTones(key, sounding)
            val next = pickPitch(pool, current, sameCount, density, random)
            sameCount = if (next == current) sameCount + 1 else 0
            current = next
            lead[step] = next
        }
        holdLongNotes(lead, positions, changeSteps)
        return lead
    }

    private fun tonesOf(chord: Chord): Set<Int> = chord.voicing().map { it.mod(12) }.toSet()

    /**
     * 拍の裏で使ってよい音。ふつうは音階の音そのまま。
     *
     * 和音が調の外の音を借りているあいだは、借りた音に置き換わったもとの音を外す
     * （ハ長調の E7 なら、G# が鳴っているので G は使わない）。
     */
    private fun passingTones(key: MusicKey, chord: Chord): Set<Int> {
        val scale = pitchClasses(key)
        val tones = tonesOf(chord)
        val own = MusicKey(key.tonic, key.scale.chordSource).scalePitches()
        // ♭VI や ♭VII のように、同じ主音の短調からルートごと借りた和音の上では、旋律も短調の音で動く。
        if (chord.root.mod(12) !in own) {
            val minor = MusicKey(key.tonic, Scale.NATURAL_MINOR).scalePitches()
            if (minor.containsAll(tones)) return minor
            // 裏コード（D♭7 → C）の上でぶつからないのは、和音の音と、もとの V の根音だけ。
            if (chord.quality == ChordQuality.SEVENTH) return tones + (chord.root + 6).mod(12)
            // ♯IVdim のように半音でつなぐ和音では、ルートの両隣がどちらもぶつかる。
            return scale - setOf((chord.root + 11).mod(12), (chord.root + 1).mod(12)) + tones
        }
        val replaced = chord.quality.intervals.mapNotNull { interval ->
            if ((chord.root + interval).mod(12) in own) return@mapNotNull null
            when (interval) {
                3, 6, 10 -> chord.root + interval + 1
                4, 7, 8, 11 -> chord.root + interval - 1
                else -> null
            }?.mod(12)
        }
        if (replaced.isEmpty()) return scale
        return scale - (replaced.toSet() - tones) + tones
    }

    /**
     * 和音が変わったあとまで前の音が残るところに、音を足す。
     * タイの無い音も 1 拍は鳴るので、直前の音が次の和音の上に残ってしまう。
     */
    private fun withLandings(positions: List<Int>, changeSteps: List<Int>): List<Int> {
        val added = changeSteps.filter { change ->
            val before = positions.lastOrNull { it <= change } ?: return@filter false
            before != change && change - before < HOLD_MIN_STEPS
        }
        return if (added.isEmpty()) positions else (positions + added).distinct().sorted()
    }

    /**
     * 次の音まで 1 拍以上あく音をタイで伸ばす。
     *
     * 伸ばさないと 1 拍で切れてしまい、間の広い旋律がぶつ切りに聞こえる。
     * 1 拍未満の空きはそのまま残して、歯切れの良さを保つ。
     *
     * [changeSteps] より前で鳴り始めた音は、そこをまたいでは伸ばさない。
     * 伸ばしたままだと、選んだときには無かった別の和音の上で鳴り続けて
     * ぶつかって聞こえる。
     */
    private fun holdLongNotes(lead: MutableList<Int>, positions: List<Int>, changeSteps: List<Int>) {
        positions.forEachIndexed { index, step ->
            val until = positions.getOrElse(index + 1) { STEPS_PER_BAR }
            val limit = minOf(until, changeSteps.firstOrNull { it > step } ?: until)
            if (limit - step < HOLD_MIN_STEPS) return@forEachIndexed
            for (tie in (step + 1) until limit) lead[tie] = Pattern.TIE
        }
    }

    /**
     * [chords] の並びに沿って、1 小節ずつ旋律を作る。
     *
     * 同じ旋律を繰り返すと、下のコードが変わったときに合わなくなる。
     * 小節ごとにそのコードの構成音へ着地させ、前の小節の最後の音から
     * 続きを書き始めることで、通して聴いたときに 1 本の線になるようにしている。
     */
    fun generateBars(
        chords: List<Chord>,
        key: MusicKey,
        random: Random = Random.Default,
        density: MelodyDensity = MelodyDensity.NORMAL,
        previous: List<Int>? = null,
        /** [chords] と同じ並びの、小節ごとの [ChordChange]（無ければ渡さない）。 */
        chordChanges: List<List<ChordChange>>? = null,
    ): List<List<Int>> {
        var last = previous
        return chords.mapIndexed { index, chord ->
            val bar = generate(chord, key, random, last, density, chordChanges?.getOrNull(index).orEmpty())
            last = bar
            bar
        }
    }

    /** リズムの型を 1 つ選び、拍の頭以外を少しだけ抜いて変化を付ける。 */
    private fun pickPositions(density: MelodyDensity, random: Random): List<Int> {
        val rhythm = RHYTHMS.getValue(density).random(random)
        val positions = rhythm.mapIndexedNotNull { step, c -> step.takeIf { c == 'x' } }
        val thinned = positions.filter { it == 0 || it % 4 == 0 || random.nextDouble() > REST_CHANCE }
        return thinned.ifEmpty { listOf(0) }
    }

    /**
     * [pool]（使ってよい音名）の中から、[current] に近い音を選ぶ。
     * 距離が離れるほど選ばれにくく、同じ音が続きすぎたらずらす。
     */
    private fun pickPitch(pool: Set<Int>, current: Int, sameCount: Int, density: MelodyDensity, random: Random): Int {
        val candidates = (LOWEST_MIDI..HIGHEST_MIDI).filter { it.mod(12) in pool }
        if (candidates.isEmpty()) return current
        val weights = candidates.map { midi ->
            val distance = abs(midi - current)
            if (density == MelodyDensity.VOCALOID) {
                val base = when {
                    distance == 0 && sameCount < 3 -> 0.90
                    distance == 0 -> 0.15
                    distance <= 2 -> 0.85
                    distance <= 4 -> 0.65
                    distance <= 7 -> 0.55
                    distance <= 12 -> 0.42
                    else -> 0.0
                }
                if (midi >= 67) base * 1.35 else base
            } else {
                when {
                    distance == 0 && sameCount >= 1 -> 0.05 // 同じ音の連打を避ける
                    distance == 0 -> 0.5
                    distance <= 2 -> 1.0 // 隣り合う音（順次進行）が旋律の基本
                    distance <= 4 -> 0.55
                    distance <= 7 -> 0.25
                    distance <= 12 -> 0.06
                    else -> 0.0 // 1 オクターブを超える跳躍はしない
                }
            }
        }
        val total = weights.sum()
        if (total <= 0.0) return candidates.minByOrNull { abs(it - current) } ?: current
        var target = random.nextDouble() * total
        for (index in candidates.indices) {
            target -= weights[index]
            if (target <= 0.0) return candidates[index]
        }
        return candidates.last()
    }

    /** その調の音階（音名の集合）。 */
    private fun pitchClasses(key: MusicKey): Set<Int> = key.scalePitches()

    /** 出だしの目安（C5）。 */
    private const val START_MIDI = 72
    private const val VOCALOID_START_MIDI = 74

    /** 拍の頭以外の音を抜く確率。 */
    private const val REST_CHANCE = 0.25

    /** これ以上あくならタイで伸ばす（1 拍）。 */
    private const val HOLD_MIN_STEPS = 4
}
