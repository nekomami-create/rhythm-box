package com.example.rhythmbox.core

import kotlin.random.Random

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
     */
    fun usedPatterns(song: Song, fallback: Int): List<Int> =
        song.patterns.indices.filter { !song.pattern(it).isEmpty() }.ifEmpty { listOf(fallback) }

    /**
     * 曲に出てくるコード。曲構成があればそこから、無ければパターンの試聴コードから。
     * 調を推定するときの材料になる。
     */
    fun chords(song: Song): List<Chord> =
        PlaybackPlan.arrangement(song).bars.map { it.chord }.ifEmpty { song.patternChords }

    /**
     * パターン [patternIndex] だけを鳴らしたとき（[PlaybackPlan.single]）に、[patternBar] 小節目で
     * 鳴る和音を差し替えた曲。
     *
     * その和音は曲構成の中で最初にこのパターンを使うブロックから来るので、そこを書き換える。
     * 使っていなければ、パターンの和音（全小節で共通）が相手になる。
     *
     * [everywhere] なら、後のブロックで同じパターンが同じ和音を鳴らしている所も揃えて変える。
     */
    fun withPatternBarChord(
        song: Song,
        patternIndex: Int,
        patternBar: Int,
        chord: Chord,
        everywhere: Boolean = false,
    ): Song {
        val fallback = song.patternChord(patternIndex)
        val heard = song.arrangement.firstOrNull { it.patternIndex == patternIndex }
            ?: return song.withPatternChord(patternIndex, chord)
        val before = heard.chordAt(patternBar, fallback)
        val arrangement = song.arrangement.map { step ->
            val same = everywhere && step.patternIndex == patternIndex && step.chordAt(patternBar, fallback) == before
            if (step !== heard && !same) return@map step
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
     * チップ音源で鳴らす中身なら、音色とドラムをまとめて切り替えた曲。
     * どれか 1 つだけでは「ゲーム音楽っぽさ」にならない。
     *
     * 弾き方（[Song.chordStyle]）は触らない。高速アルペジオは耳に刺さりやすく、
     * 常に付いてくると鑑賞モードのような長時間再生ではしつこいので、
     * 選びたい人が明示的に選ぶ道具（ChordStyle のピッカー）に留める。
     */
    fun withChipSound(song: Song, recipe: GenreRecipe): Song =
        if (!recipe.chip) {
            song
        } else {
            song.copy(
                soundSet = SoundSet.CHIP,
                drumKit = DrumKit.CHIP,
                leadVoice = recipe.leadVoice,
            )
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
