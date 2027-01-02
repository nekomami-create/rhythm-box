package com.example.rhythmbox.core

import kotlin.random.Random

/**
 * ジャンルを 1 つ選んで、曲をまるごと組み立てる（オート作曲）。
 *
 * 4 小節を 1 ブロックとして、ブロックごとにパターンを割り当てる。
 * ドラム・コード・ベースは 4 小節同じものを繰り返すが、旋律だけは小節ごとに作る。
 * 下のコードが変わるのに旋律が同じままだと、和音から外れるうえに単調になるため。
 *
 * ブロックの並びは、思いつきの使い回しではなく「曲としてのまとまり」
 * （Aメロ→Bメロ→サビ→Aメロ→Cメロ→まとめ）を意識して割り付ける
 * （[sections] 参照）。幕が足りないくらい短い曲は今までどおりの単純な並びに
 * 落ちる。
 */
object SongBuilder {

    /** 1 ブロックの小節数。 */
    const val BLOCK = 4

    /** 作れる小節数の下限と上限。 */
    const val MIN_BARS = 4
    const val MAX_BARS = 64

    /**
     * 使うパターンの数の上限。
     * A〜D までにとどめて、E 以降は手で書く用に空けておく。
     */
    const val MAX_PATTERNS = 4

    /** 前半に使うパターン。 */
    const val FIRST_PATTERN = 0

    /** 後半に使うパターン。 */
    const val SECOND_PATTERN = 1

    /** 選べる小節数（4, 8, 12 … 64）。 */
    val BAR_CHOICES: List<Int> = (MIN_BARS..MAX_BARS step BLOCK).toList()

    /** 曲としての役割（幕）。 */
    enum class Section(val label: String) {
        A_MELODY("Aメロ"),
        B_MELODY("Bメロ"),
        CHORUS("サビ"),
        C_MELODY("Cメロ"),
        OUTRO("まとめ"),
    }

    /** [section] を [blocks] ブロック（[BLOCK] 小節単位）ぶん、パターン [patternIndex] で鳴らす、という 1 幕。 */
    data class SectionSlot(val section: Section, val patternIndex: Int, val blocks: Int)

    /**
     * 曲としての「型」。どの型も 6 幕で、重みの合計は 16（＝64 小節ぶん、[MAX_BARS] を [BLOCK] で割った数）。
     * パターン番号は [MAX_PATTERNS]（0〜3）に収め、E 以降は手で書く用に空けておく。
     */
    enum class Form(internal val template: List<SectionSlot>) {
        /** 基本型: Aメロ → Bメロ → サビ → Aメロ → Cメロ → まとめ。 */
        STANDARD(
            listOf(
                SectionSlot(Section.A_MELODY, patternIndex = 0, blocks = 3),
                SectionSlot(Section.B_MELODY, patternIndex = 1, blocks = 2),
                SectionSlot(Section.CHORUS, patternIndex = 2, blocks = 3),
                SectionSlot(Section.A_MELODY, patternIndex = 0, blocks = 3),
                SectionSlot(Section.C_MELODY, patternIndex = 3, blocks = 3),
                SectionSlot(Section.OUTRO, patternIndex = 2, blocks = 2),
            ),
        ),
        /** 頭サビ型: サビ → Aメロ → Bメロ → サビ → Cメロ → まとめ。 */
        CHORUS_FIRST(
            listOf(
                SectionSlot(Section.CHORUS, patternIndex = 2, blocks = 2),
                SectionSlot(Section.A_MELODY, patternIndex = 0, blocks = 3),
                SectionSlot(Section.B_MELODY, patternIndex = 1, blocks = 2),
                SectionSlot(Section.CHORUS, patternIndex = 2, blocks = 3),
                SectionSlot(Section.C_MELODY, patternIndex = 3, blocks = 3),
                SectionSlot(Section.OUTRO, patternIndex = 2, blocks = 3),
            ),
        ),
        /** じっくり型: Aメロ → Bメロ → Aメロ → Bメロ → サビ → まとめ。 */
        DOUBLE_VERSE(
            listOf(
                SectionSlot(Section.A_MELODY, patternIndex = 0, blocks = 3),
                SectionSlot(Section.B_MELODY, patternIndex = 1, blocks = 2),
                SectionSlot(Section.A_MELODY, patternIndex = 0, blocks = 2),
                SectionSlot(Section.B_MELODY, patternIndex = 1, blocks = 2),
                SectionSlot(Section.CHORUS, patternIndex = 2, blocks = 4),
                SectionSlot(Section.OUTRO, patternIndex = 3, blocks = 3),
            ),
        ),
    }

    /** EDM の型。静かなところと溜めは短く、盛り上がりを長くする。サビは 1 回め、まとめは 2 回めの盛り上がり。 */
    private val EDM_TEMPLATE = listOf(
        SectionSlot(Section.A_MELODY, patternIndex = 0, blocks = 2),
        SectionSlot(Section.B_MELODY, patternIndex = 1, blocks = 1),
        SectionSlot(Section.CHORUS, patternIndex = 2, blocks = 4),
        SectionSlot(Section.A_MELODY, patternIndex = 0, blocks = 2),
        SectionSlot(Section.B_MELODY, patternIndex = 1, blocks = 1),
        SectionSlot(Section.CHORUS, patternIndex = 2, blocks = 2),
        SectionSlot(Section.OUTRO, patternIndex = 3, blocks = 4),
    )

    /** 全部の幕は入らない長さの EDM で、使う幕（1 ブロックずつ）。短くても、盛り上がりは必ず入れる。 */
    private val SHORT_EDM = listOf(listOf(2), listOf(1, 2), listOf(0, 1, 2), listOf(0, 1, 2, 6), listOf(0, 1, 2, 2, 6), listOf(0, 1, 2, 2, 6, 6))

    private fun pickForm(soundSet: SoundSet, random: Random): Form {
        val roll = random.nextDouble()
        return if (soundSet == SoundSet.BALLAD || soundSet == SoundSet.DIGITAL) {
            if (roll < 0.65) Form.STANDARD else Form.DOUBLE_VERSE
        } else {
            when {
                roll < 0.50 -> Form.STANDARD
                roll < 0.75 -> Form.CHORUS_FIRST
                else -> Form.DOUBLE_VERSE
            }
        }
    }

    /**
     * [bars] 小節を、[form]（既定は [Form.STANDARD]）の重みに合わせて幕ごとのブロック数に配分する。
     *
     * 幕を全部組めるだけのブロック数（型にある幕の数）に満たない短い曲は、
     * 後ろ（まとめ側）の幕から間引いて 1 ブロックずつ当てる
     * （曲としてのまとまりを持たせるには短すぎるので、今までどおりの
     * 素直な並びに落とす）。
     */
    fun sections(bars: Int, edm: Boolean = false, form: Form = Form.STANDARD): List<SectionSlot> {
        val totalBlocks = normalizeBars(bars) / BLOCK
        val template = if (edm) EDM_TEMPLATE else form.template
        if (totalBlocks < template.size) {
            val short = if (edm) SHORT_EDM[totalBlocks - 1].map(template::get) else template.take(totalBlocks)
            return short.map { it.copy(blocks = 1) }
        }
        val totalWeight = template.sumOf { it.blocks }
        val raw = template.map { it.blocks.toDouble() * totalBlocks / totalWeight }
        val counts = raw.map { it.toInt().coerceAtLeast(1) }.toMutableList()
        // 端数は、切り捨てた量が大きい幕から順に 1 ブロックずつ足していく（最大剰余法）。
        var remainder = totalBlocks - counts.sum()
        val byFraction = raw.indices.sortedByDescending { raw[it] - counts[it] }
        var i = 0
        while (remainder > 0) {
            counts[byFraction[i % byFraction.size]]++
            remainder--
            i++
        }
        return template.mapIndexed { index, slot -> slot.copy(blocks = counts[index]) }
    }

    /** [bars] 小節ぶんに敷き詰めたときの、ブロックごとに使うパターンの番号（[sections] を展開したもの）。 */
    fun patternLayout(bars: Int): List<Int> =
        sections(bars).flatMap { slot -> List(slot.blocks) { slot.patternIndex } }

    /** 4 小節単位に丸めて、扱える範囲に収める。 */
    fun normalizeBars(bars: Int): Int =
        (bars / BLOCK * BLOCK).coerceIn(MIN_BARS, MAX_BARS)

    fun build(
        base: Song,
        recipe: GenreRecipe,
        key: MusicKey,
        bars: Int = 8,
        random: Random = Random.Default,
        /** 旋律も作るか。 */
        withMelody: Boolean = true,
        /** 曲の並び方。null ならジャンルに合わせておまかせで選ぶ。 */
        form: Form? = null,
    ): Song {
        val total = normalizeBars(bars)
        // 専用の弾き方は、その音で鳴らす曲にだけ付ける。
        val fits = recipe.fits(base.soundSet)
        val edm = fits && base.soundSet == SoundSet.EDM
        // 12 小節のブルースのような長い型は、幕を作らず、曲の終わりまで繰り返す。
        // たまに、幕のどれか 1 つだけ、ほかのジャンルの型を借りる。
        var guest = recipe.guest(random)
        val first = guest?.takeIf { random.nextBoolean() }?.also { guest = null } ?: recipe.pickProgression(random)
        // 幕を全部組めるだけの長さがある曲だけ、幕ごとに進行そのものを選び直し、曲の型も替える。
        // 短い曲は今までどおり 1 本の進行を頭から敷くだけにする。
        // EDM は、溜めた進行のまま盛り上がりへ落とすので、選び直さない。
        val structured = !edm && !first.long && total / BLOCK >= Form.STANDARD.template.size
        val chosenForm = if (structured) (form ?: pickForm(if (fits) base.soundSet else SoundSet.FM, random)) else Form.STANDARD
        val slots = sections(total, edm, chosenForm)
        val layout =
            if (first.long) List(total / BLOCK) { it % (first.degrees.size / BLOCK) }
            else slots.flatMap { slot -> List(slot.blocks) { slot.patternIndex } }

        // パターン番号ごとの、その幕で敷く 1 ブロック（[BLOCK] 小節）ぶんの和音。
        // 幕の最初の出番だけで決め、同じパターン番号が後から出てきても
        // 使い回す（[getOrPut]）ので、あとで何度使い回してもコードが食い違わない。
        //
        // 旋律を作る前に済ませるのも大事で、あとから足すと旋律が元のコードの
        // 3 度を歌ってしまい、預けたはずの音とぶつかる。
        val chordsByPattern = LinkedHashMap<Int, List<Chord>>()
        val changesByPattern = HashMap<Int, List<List<MelodyGenerator.ChordChange>>>()
        val keyByPattern = HashMap<Int, MusicKey>()
        fun lay(patternIndex: Int, dressed: Harmony.Dressed, offset: Int, melodyKey: MusicKey) {
            if (patternIndex in chordsByPattern) return
            val size = dressed.chords.size
            chordsByPattern[patternIndex] = List(BLOCK) { dressed.chords[(offset + it).mod(size)] }
            changesByPattern[patternIndex] = List(BLOCK) { dressed.changes[(offset + it).mod(size)] }
            keyByPattern[patternIndex] = melodyKey
        }
        if (first.long) {
            val dressed = Harmony.dress(first, key, recipe.seventhChance, random)
            for (patternIndex in layout.distinct()) lay(patternIndex, dressed, patternIndex * BLOCK, first.keyFor(key))
        } else if (structured) {
            // 幕ごとに進行をまるごと選び直す。曲のどこを切っても同じ数本の
            // 進行を使い回すだけだと曲の中での「幅」が出ないので、パターン
            // （＝幕の役割）が初めて出てくるたびに別の進行を引き、出だしの
            // 位置もその進行の中から決める。行き先を待っている和音で始めたり
            // 終わったりすると、幕の変わり目が不自然に聞こえるので、そこは避ける。
            for (slot in slots) {
                if (slot.patternIndex in chordsByPattern) continue
                val progression =
                    if (chordsByPattern.isEmpty()) first
                    else guest?.also { guest = null } ?: recipe.progressions.filterNot { it.long }.random(random)
                val home = if (slot.section == Section.CHORUS) key.lifted(recipe.lift) else key
                val melodyKey = progression.keyFor(home)
                val dressed = Harmony.dress(progression, home, recipe.seventhChance, random)
                lay(slot.patternIndex, dressed, Harmony.startsOf(dressed.chords, melodyKey, BLOCK, dressed.changes).random(random), melodyKey)
            }
            // I7 のように次の行き先が決まっている和音で終わる幕は、次の幕がそこから
            // 始まらないなら、ふつうの和音に戻す。
            layout.forEachIndexed { block, patternIndex ->
                val next = layout.getOrNull(block + 1)
                if (next == patternIndex) return@forEachIndexed
                val here = chordsByPattern.getValue(patternIndex)
                val target = next?.let { chordsByPattern.getValue(it).first().root }
                if (target != (here.last().root + 5).mod(12)) {
                    chordsByPattern[patternIndex] =
                        here.dropLast(1) + Harmony.settled(here.last(), keyByPattern.getValue(patternIndex))
                }
            }
        } else {
            // 曲としてのまとまりを持たせるには短すぎる曲は、進行を 1 本だけ選び、
            // 頭から流れのまま敷く（今までどおりの振る舞い）。
            val dressed = Harmony.dress(first, key, recipe.seventhChance, random)
            var barCursor = 0
            for (slot in slots) {
                lay(slot.patternIndex, dressed, barCursor, first.keyFor(key))
                barCursor += slot.blocks * BLOCK
            }
        }
        // 裏コード。最後の小節に置けるのは、どこで鳴っても次が同じ和音で始まるときだけ。
        if (!first.long) for ((patternIndex, own) in chordsByPattern) {
            val after = layout.indices.filter { layout[it] == patternIndex }
                .map { block -> layout.getOrNull(block + 1)?.let { chordsByPattern.getValue(it).first() } }
                .distinct().singleOrNull()
            val others = Harmony.substitutes(own, after, keyByPattern.getValue(patternIndex), recipe.substituteChance, random)
            changesByPattern[patternIndex] =
                changesByPattern.getValue(patternIndex).mapIndexed { bar, moves -> moves.ifEmpty { listOfNotNull(others[bar]) } }
        }
        val chords = layout.flatMap { patternIndex -> chordsByPattern.getValue(patternIndex) }
        val style = recipe.pickRhythm(random)

        var song = base.copy(bpm = recipe.pickBpm(random), bassStyle = recipe.bassStyle)

        // 同じパターンが何ブロックかに出てくる。最初に出てくるブロックの
        // コードに合わせて作れば、以降のブロックでもコードの並びは同じになる。
        val firstBlockOf = layout.withIndex()
            .groupBy({ it.value }, { it.index })
            .mapValues { it.value.first() }

        var previousLead: List<Int>? = null
        firstBlockOf.entries.sortedBy { it.value }.forEach { (patternIndex, blockIndex) ->
            val changes = changesByPattern.getValue(patternIndex)
            val blockChords = chords.subList(blockIndex * BLOCK, blockIndex * BLOCK + BLOCK)
            val generated = PatternGenerator.generate(style, random, song.pattern(patternIndex).name)
            // ブロックと同じ長さのパターンにして、最後の 1 小節だけ崩す。
            // 4 小節が寸分たがわず同じだと「ループ」に聞こえて「曲」にならない。
            var pattern = song.pattern(patternIndex)
                // 前に置いたコードは曲構成より優先して鳴る。残すと、作った進行も旋律も合わなくなる。
                .withoutChords()
                .withRhythmOf(generated)
                .withBarCount(BLOCK)
                .withRhythmAt(BLOCK - 1, PatternGenerator.fill(generated, random))
            changes.forEachIndexed { bar, moves -> pattern = pattern.withChangesAt(bar, moves) }
            val section = slots.first { it.patternIndex == patternIndex }.section
            if (fits) pattern = recipe.arranged(pattern, section, random)
            if (withMelody) {
                // ブロックのコード 1 つにつき 1 小節ぶんの旋律を作る。
                val leads = MelodyGenerator.generateBars(
                    chords = blockChords,
                    key = keyByPattern.getValue(patternIndex),
                    random = random,
                    density = recipe.melodyDensity,
                    previous = previousLead,
                    chordChanges = changes,
                )
                pattern = pattern.withLeads(leads)
                if (fits) pattern = recipe.sung(pattern, section)
                previousLead = leads.lastOrNull()
            }
            song = song.withPattern(patternIndex, pattern)
            // パターン単体で鳴らしたときも、そのブロックの頭の響きになるように。
            song = song.withPatternChord(patternIndex, blockChords.first())
        }

        return song.copy(
            arrangement = layout.mapIndexed { blockIndex, patternIndex ->
                ArrangementStep(
                    patternIndex = patternIndex,
                    repeat = BLOCK,
                    chords = chords.subList(blockIndex * BLOCK, blockIndex * BLOCK + BLOCK),
                )
            },
        )
    }
}
