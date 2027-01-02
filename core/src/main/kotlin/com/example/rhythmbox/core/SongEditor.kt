package com.example.rhythmbox.core

import kotlin.random.Random

/** ジャンルを当てはめるときに、どこまで書き換えるか（[SongEditor.withGenre]）。 */
data class GenreOptions(
    val tempo: Boolean = true,
    val chords: Boolean = true,
    val rhythm: Boolean = true,
    /** 書いたメロディが不意に消えないよう、既定では触らない。 */
    val melody: Boolean = false,
    /** 音色。チップ音源のジャンルでだけ意味がある。 */
    val sound: Boolean = true,
)

/**
 * 曲を書き換える操作のうち、画面の状態に依存しないもの。
 *
 * これまで ViewModel の中で「今どのパターンを開いているか」を見ながら
 * 書き換えていたため、音楽としての判断（どの小節に何を置くか）が
 * 画面の都合と混ざっていて、再生を通さないと確かめられなかった。
 *
 * ここに置いたものは曲と引数だけで答えが決まるので、そのまま測れる。
 * Android の API も使っていないので、iOS へ移すときもこのまま動く。
 */
object SongEditor {

    /**
     * 中身のあるパターンの番号。1 つも無ければ [fallback]（ふつうは今開いているもの）。
     * 「全パターン」に書き換えるとき、空のパターンまで埋めないための線引き。
     * チェーン再生で回すのも、この並び。
     */
    fun usedPatterns(song: Song, fallback: Int): List<Int> =
        song.patterns.indices.filter { !song.pattern(it).isEmpty() }.ifEmpty { listOf(fallback) }

    /** チェーン再生の並びの "A→B→C" のような表示。長くなりすぎたら省略する。 */
    fun chainLabel(song: Song, chain: List<Int>): String =
        if (chain.size <= 5) {
            chain.joinToString("→") { song.pattern(it).name }
        } else {
            chain.take(4).joinToString("→") { song.pattern(it).name } + "→…"
        }

    /**
     * 曲に出てくるコード。曲構成があればそこから、無ければパターンの試聴コードから。
     * 調を推定するときの材料になる。
     */
    fun chords(song: Song): List<Chord> =
        PlaybackPlan.arrangementBars(song).map { it.chord }.ifEmpty { song.patternChords }

    /**
     * パターン [patternIndex] だけを鳴らしたとき（[PlaybackPlan.single]）に、[patternBar] 小節目で
     * 鳴る和音を差し替えた曲。
     *
     * その和音は曲構成の中で最初にこのパターンを使うブロックから来るので、そこを書き換える。
     * 使っていなければ、パターンの和音（全小節で共通）が相手になる。
     */
    fun withPatternBarChord(song: Song, patternIndex: Int, patternBar: Int, chord: Chord): Song {
        val fallback = song.patternChord(patternIndex)
        val heard = song.arrangement.firstOrNull { it.patternIndex == patternIndex }
            ?: return song.withPatternChord(patternIndex, chord)
        val arrangement = song.arrangement.map { step ->
            if (step !== heard) return@map step
            // ブロックより長いパターンでも小節ごとに変えられるよう、足りないぶんを埋めておく。
            val size = maxOf(step.repeat, step.chords.size, song.pattern(patternIndex).barCount)
            step.copy(chords = List(size) { if (it == patternBar) chord else step.chordAt(it, fallback) })
        }
        return song.copy(arrangement = arrangement)
    }

    /** 曲を通しで鳴らしたとき（[PlaybackPlan.arrangement]）の、[barIndex] 小節目の和音を差し替えた曲。 */
    fun withArrangementChord(song: Song, barIndex: Int, chord: Chord): Song {
        // 曲構成はブロックの並びなので、頭から小節を数えて該当のブロックを探す。
        var first = 0
        val arrangement = song.arrangement.map { step ->
            val inBlock = barIndex - first
            first += step.repeat.coerceIn(0, PlaybackPlan.MAX_REPEAT)
            if (inBlock >= 0 && barIndex < first) {
                step.withChord(inBlock, chord, song.patternChord(step.patternIndex))
            } else {
                step
            }
        }
        return song.copy(arrangement = arrangement)
    }

    // --- 曲構成（ブロックの並び） ---------------------------------------------

    /**
     * パターン [patternIndex] のブロックを最後に足す。
     *
     * 2 小節以上のパターンは、まず最後まで鳴る長さで置く。
     * 1 小節ぶんだけ置くと、書いた後半が曲では鳴らないことになる。
     */
    fun withBlockAdded(song: Song, patternIndex: Int): Song {
        val bars = song.pattern(patternIndex).barCount
        val chords = List(bars) { song.patternChord(patternIndex) }
        return song.copy(arrangement = song.arrangement + ArrangementStep(patternIndex, bars, chords))
    }

    /** [index] 番目のブロックを鳴らす小節数を変える。増えたぶんは直前のコードを引き継ぐ。 */
    fun withBlockRepeat(song: Song, index: Int, repeat: Int): Song = withBlock(song, index) {
        it.copy(repeat = repeat.coerceIn(1, PlaybackPlan.MAX_REPEAT)).withChordSlots(song.patternChord(it.patternIndex))
    }

    /** [index] 番目のブロックで鳴らすパターンを替える。小節数とコードはそのまま。 */
    fun withBlockPattern(song: Song, index: Int, patternIndex: Int): Song =
        withBlock(song, index) { it.copy(patternIndex = patternIndex) }

    /** [index] 番目のブロックの、[barInBlock] 小節目のコードを変える。 */
    fun withBlockChord(song: Song, index: Int, barInBlock: Int, chord: Chord): Song =
        withBlock(song, index) { it.withChord(barInBlock, chord, song.patternChord(it.patternIndex)) }

    /** [index] 番目のブロックを [offset] だけ後ろ（負なら前）へ動かす。はみ出すなら何もしない。 */
    fun withBlockMoved(song: Song, index: Int, offset: Int): Song {
        val next = song.arrangement.toMutableList()
        val target = index + offset
        if (index !in next.indices || target !in next.indices) return song
        next.add(target, next.removeAt(index))
        return song.copy(arrangement = next)
    }

    fun withoutBlock(song: Song, index: Int): Song =
        song.copy(arrangement = song.arrangement.filterIndexed { at, _ -> at != index })

    private fun withBlock(song: Song, index: Int, change: (ArrangementStep) -> ArrangementStep): Song =
        song.copy(arrangement = song.arrangement.mapIndexed { at, step -> if (at == index) change(step) else step })

    /** [index] 番目のブロックの [barInBlock] 小節目から見た、曲の中での前後の小節のコード。 */
    fun chordsAround(song: Song, index: Int, barInBlock: Int): Pair<Chord?, Chord?> {
        if (index !in song.arrangement.indices) return null to null
        val at = song.arrangement.take(index).sumOf { it.repeat } + barInBlock
        val bars = PlaybackPlan.arrangement(song).bars
        return bars.getOrNull(at - 1)?.chord to bars.getOrNull(at + 1)?.chord
    }

    /** 曲構成のコードを、起承転結の流れで埋める。出だしのコードは残す。 */
    fun withStory(song: Song, key: MusicKey, random: Random): Song {
        val start = song.arrangement.firstOrNull()?.chords?.firstOrNull()
        return withChordsPerBar(song, ChordSuggester.generateStory(song.totalBars(), key, start, random))
    }

    /** 最後の [bars] 小節を終止形（結）に差し替える。それより前の小節はそのまま残す。 */
    fun withCadence(song: Song, bars: Int, key: MusicKey, random: Random): Song {
        val current = PlaybackPlan.arrangement(song).bars.map { it.chord }
        if (current.isEmpty()) return song
        val kept = current.dropLast(bars.coerceIn(1, current.size))
        return withChordsPerBar(
            song,
            kept + ChordSuggester.cadence(current.size - kept.size, key, previous = kept.lastOrNull(), random = random),
        )
    }

    /** 小節ごとのコード列を、曲構成のブロックに割り振る。 */
    private fun withChordsPerBar(song: Song, chords: List<Chord>): Song {
        var index = 0
        return song.copy(
            arrangement = song.arrangement.map { step ->
                step.copy(chords = List(step.repeat) { chords.getOrElse(index++) { Chord() } })
            },
        )
    }

    /** リズムを 1 つ引く。[style] が null ならスタイルもおまかせ。 */
    fun drawRhythm(style: RhythmStyle?, name: String, random: Random): Pattern =
        if (style == null) {
            PatternGenerator.generateAny(random, name)
        } else {
            PatternGenerator.generate(style, random, name)
        }

    /**
     * パターンの全小節に [groove] を置く。
     * 1 小節目にだけ書くと、長いパターンの後半が古いまま残る。
     */
    fun withGrooveEverywhere(pattern: Pattern, groove: Pattern): Pattern =
        (0 until pattern.barCount).fold(pattern) { acc, bar -> acc.withRhythmAt(bar, groove) }

    /**
     * リズムを引き直した曲。
     *
     * [targets] のパターンを書き換える。[bar] を渡すとその小節だけ、
     * null なら全小節に同じノリを置く。小節ごとに違うノリを引くと
     * まとまりが無くなるので、変化を付けるのは小節単位の引き直しに任せている。
     *
     * スタイルはパターンごとに引き直す（おまかせなら全部違う型になる）。
     */
    fun withGeneratedRhythm(
        song: Song,
        targets: List<Int>,
        bar: Int?,
        style: RhythmStyle?,
        random: Random,
    ): Song = targets.fold(song) { acc, index ->
        val current = acc.pattern(index)
        val groove = drawRhythm(style, current.name, random)
        val next = if (bar == null) {
            withGrooveEverywhere(current, groove)
        } else {
            current.withRhythmAt(bar, groove)
        }
        acc.withPattern(index, next)
    }

    /**
     * 音色を [recipe] のジャンルに合わせた曲。
     *
     * チップ音源で鳴らす中身なら、音色とドラムをまとめて切り替える。
     * どれか 1 つだけでは「ゲーム音楽っぽさ」にならない。
     * FM 音源か弦で鳴らしている曲は、リードをジャンルに合う FM の音にする。
     *
     * 弾き方（[Song.chordStyle]）は触らない。高速アルペジオは耳に刺さりやすく、
     * 常に付いてくると鑑賞モードのような長時間再生ではしつこいので、
     * 選びたい人が明示的に選ぶ道具（ChordStyle のピッカー）に留める。
     */
    fun withGenreSound(song: Song, recipe: GenreRecipe): Song = when {
        recipe.chip -> song.copy(
            soundSet = SoundSet.CHIP,
            drumKit = DrumKit.CHIP,
            leadVoice = recipe.leadVoice,
        )
        // 専用の音があるジャンルは、ドラムも合わせて替える。ほかのジャンルにしたら、ふつうの音に戻す。
        recipe.band != null -> song.copy(soundSet = recipe.soundSet, drumKit = recipe.drumKit, leadVoice = recipe.leadFor(recipe.soundSet))
        song.soundSet.guitar || song.soundSet.synth || song.soundSet == SoundSet.POP || song.soundSet == SoundSet.CITY || song.soundSet == SoundSet.BALLAD -> song.copy(
            soundSet = Song.DEFAULT_SOUND,
            drumKit = if (song.drumKit.stage != null) DrumKit.NORMAL else song.drumKit,
            leadVoice = if (song.leadVoice.wave.let { it is ToneSynth.Waveform.Guitar || it is ToneSynth.Waveform.Edm || it is ToneSynth.Waveform.Fm || it is ToneSynth.Waveform.Vocal }) recipe.fmLead else song.leadVoice,
        )
        song.soundSet.withFmLead && song.leadVoice.wave is ToneSynth.Waveform.Fm -> song.copy(leadVoice = recipe.fmLead)
        else -> song
    }

    /**
     * [patternIndex] を開いている曲に、ジャンルの中身を当てはめる。
     *
     * テンポ・コード進行・リズム・旋律をまとめて決めるので、ドラムの型だけを
     * 変えるより「そのジャンルらしく」なる。どれを書き換えるかは [options]。
     * コード進行は曲構成に敷き、リズムと旋律は [patternIndex] にだけ書く。
     */
    fun withGenre(
        song: Song,
        patternIndex: Int,
        recipe: GenreRecipe,
        options: GenreOptions,
        key: MusicKey,
        random: Random,
    ): Song {
        var next = song
        if (options.tempo) next = next.copy(bpm = recipe.pickBpm(random))
        if (options.sound) next = withGenreSound(next, recipe)
        var melodyKey = key
        if (options.chords) {
            // 進行の型が音階を決めているなら、そちらに合わせて解決する。
            // 使う音は曲の調と同じままで、中心の音だけが変わる。
            val progression = recipe.guest(random) ?: recipe.pickProgression(random)
            melodyKey = progression.keyFor(key)
            // 曲構成がまだ無いときは、進行の長さぶんの構成を作ってから埋める。
            val arrangement = next.arrangement.ifEmpty {
                listOf(ArrangementStep(patternIndex, progression.degrees.size))
            }
            val chords = progression.fill(melodyKey, arrangement.sumOf { it.repeat })
            // 使った音階を曲の調として残す。残さないとコードから推定し直され、
            // 次に旋律を作るときに違う音階で書かれてしまう。
            next = withChordsPerBar(next.copy(key = melodyKey, arrangement = arrangement), chords)
            // 前に置いたコードは曲構成より優先して鳴る。残すと、当てはめた進行が聞こえない。
            for (index in arrangement.map { it.patternIndex }.distinct() + patternIndex) {
                next = next.withPattern(index, next.pattern(index).withoutChords())
            }
            next = withPassingChords(next, progression, melodyKey)
            // 曲構成に無いパターンを単体で鳴らしたときも、進行の頭の響きになるように。
            chords.firstOrNull()?.let { next = next.withPatternChord(patternIndex, it) }
        }
        if (options.rhythm) {
            val current = next.pattern(patternIndex)
            val groove = PatternGenerator.generate(recipe.pickRhythm(random), random, current.name)
            val filled = withGrooveEverywhere(current, groove)
            val played = if (recipe.fits(next.soundSet)) recipe.arranged(filled, sectionOf(recipe), random) else filled
            next = next.withPattern(patternIndex, played)
        }
        if (options.melody) {
            // 小節ごとに、そこで実際に鳴る和音へ合わせる。
            val plan = PlaybackPlan.single(next, patternIndex)
            val leads = MelodyGenerator.generateBars(
                chords = List(plan.barCount) { plan.chordAt(it) },
                key = melodyKey,
                random = random,
                density = recipe.melodyDensity,
                chordChanges = List(plan.barCount) { plan.changesIn(it) },
            )
            // 前の旋律に付けた強弱が新しい音に残らないよう、消してから書く。
            val written = next.pattern(patternIndex).withLeads(emptyList()).withLeads(leads)
            next = next.withPattern(patternIndex, if (recipe.fits(next.soundSet)) recipe.sung(written, sectionOf(recipe)) else written)
        }
        return next
    }

    /** パターン 1 つだけを作るときの弾き方。場面で大きく変わるジャンルは、いちばんそれらしい、盛り上がりのところにする。 */
    private fun sectionOf(recipe: GenreRecipe): SongBuilder.Section =
        if (recipe.band == null || recipe.band == SoundSet.GUITAR || recipe.band == SoundSet.HEAVY) SongBuilder.Section.A_MELODY else SongBuilder.Section.CHORUS

    /**
     * [progression] の、小節の途中で変わる和音を置いた曲。
     *
     * 途中の和音はパターンに書くので、同じ小節が進行のいろいろな場所で繰り返される
     * 短いパターンには置けない。置くのは、いつも進行の同じ場所で鳴る小節だけ。
     */
    private fun withPassingChords(song: Song, progression: ProgressionTemplate, key: MusicKey): Song {
        if (progression.passing.isEmpty()) return song
        val changes = progression.changes(key)
        return PlaybackPlan.arrangement(song).bars.withIndex()
            .groupBy(
                { (_, bar) -> bar.patternIndex to bar.patternBar.mod(song.pattern(bar.patternIndex).barCount) },
                { it.index % changes.size },
            )
            .filterValues { it.distinct().size == 1 }
            .entries.fold(song) { acc, (place, at) ->
                val (index, bar) = place
                // コードを置いた小節は、その小節に置いたコードだけで鳴る。
                acc.withPattern(index, acc.pattern(index).withChangesAt(bar, changes[at.first()]))
            }
    }

    /**
     * 当てはめる中身。場面を持つジャンルは、選ばれていなければ 1 つ引く。
     * 「おまかせ」でゲーム音楽が出たときも、どれかの場面にはなる。
     */
    fun recipeFor(genre: Genre, scene: GameScene?, random: Random): GenreRecipe = when {
        scene != null -> scene.recipe()
        genre.scenes.isNotEmpty() -> genre.scenes.random(random).recipe()
        else -> genre.recipe()
    }
}
