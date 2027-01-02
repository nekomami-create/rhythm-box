package com.example.rhythmbox.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/**
 * 画面から切り出した、曲を書き換える操作の確認。
 *
 * これまで ViewModel の中で「今どのパターンを開いているか」を見ながら
 * 書き換えていたので、再生を通さないと確かめられなかった。
 */
class SongEditorTest {

    private fun song() = Song(id = "s", name = "曲")

    private fun rowsOf(pattern: Pattern, bar: Int) =
        (0 until STEP_ROW_COUNT).map { pattern.at(bar).rowAt(it) }

    // --- 書き換える相手を決める ---------------------------------------------

    @Test
    fun `only the patterns with something in them are rewritten`() {
        // 既定の曲は A と B に中身が入っていて、C 以降は空。
        assertEquals(listOf(0, 1), SongEditor.usedPatterns(song(), fallback = 5))
    }

    @Test
    fun `an empty song falls back to the pattern being looked at`() {
        val empty = song().let { base ->
            base.patterns.indices.fold(base) { acc, i -> acc.withPattern(i, Pattern.empty("x")) }
        }
        assertEquals(listOf(3), SongEditor.usedPatterns(empty, fallback = 3))
    }

    // --- 鳴っている小節の和音を差し替える -------------------------------------

    /** A を 2 回と B を 1 回。B は曲の頭には出てこない。 */
    private fun arranged() = song().copy(
        arrangement = listOf(
            ArrangementStep(0, 2, listOf(Chord(0), Chord(5))),
            ArrangementStep(1, 2, listOf(Chord(7), Chord(9))),
            ArrangementStep(0, 2, listOf(Chord(0), Chord(5))),
        ),
    ).let { it.withPattern(0, it.pattern(0).withBarCount(2)).withPattern(1, it.pattern(1).withBarCount(2)) }

    private fun heard(song: Song, pattern: Int) = PlaybackPlan.single(song, pattern).bars.map { it.chord }

    @Test
    fun `a chord played over a looping pattern goes to that pattern`() {
        // 曲の頭から数えていたので、B に録ると A の和音が書き換わっていた。
        val before = arranged()
        val after = SongEditor.withPatternBarChord(before, patternIndex = 1, patternBar = 1, chord = Chord(2))
        assertEquals(listOf(Chord(7), Chord(2)), heard(after, 1))
        assertEquals(heard(before, 0), heard(after, 0))
        assertEquals(before.arrangement[0], after.arrangement[0])
        assertEquals(before.arrangement[2], after.arrangement[2])
    }

    @Test
    fun `only the block that is heard changes`() {
        val before = arranged()
        val after = SongEditor.withPatternBarChord(before, 0, 1, Chord(2))
        assertEquals(listOf(Chord(0), Chord(2)), after.arrangement[0].chords)
        assertEquals(before.arrangement.drop(1), after.arrangement.drop(1))
    }

    @Test
    fun `a bar beyond the block keeps the chords in between`() {
        val long = arranged().let { it.withPattern(1, it.pattern(1).withBarCount(4)) }
        val after = SongEditor.withPatternBarChord(long, 1, 3, Chord(2))
        assertEquals(listOf(Chord(7), Chord(9), Chord(9), Chord(2)), heard(after, 1))
    }

    @Test
    fun `a pattern outside the arrangement changes its own chord`() {
        val before = arranged()
        val after = SongEditor.withPatternBarChord(before, 4, 0, Chord(2))
        assertEquals(listOf(Chord(2)), heard(after, 4))
        assertEquals(before.arrangement, after.arrangement)
    }

    @Test
    fun `a chord played over the whole song goes to the bar counted from the top`() {
        val before = arranged()
        for (bar in 0 until 6) {
            val after = SongEditor.withArrangementChord(before, bar, Chord(2))
            val expected = PlaybackPlan.arrangement(before).bars.map { it.chord }.toMutableList().also { it[bar] = Chord(2) }
            assertEquals(expected, PlaybackPlan.arrangement(after).bars.map { it.chord })
        }
    }

    // --- 曲構成を組み替える ---------------------------------------------------

    private fun order(song: Song) = song.arrangement.map { it.patternIndex }

    @Test
    fun `blocks move by one and take their chords along`() {
        val before = arranged()
        val after = SongEditor.withBlockMoved(before, 1, -1)
        assertEquals(listOf(before.arrangement[1], before.arrangement[0], before.arrangement[2]), after.arrangement)
        assertEquals(before, SongEditor.withBlockMoved(before, 0, -1))
        assertEquals(before, SongEditor.withBlockMoved(before, 2, 1))
        assertEquals(before, SongEditor.withBlockMoved(before, 9, -1))
    }

    @Test
    fun `an added block is as long as its pattern`() {
        val after = SongEditor.withBlockAdded(arranged(), 1)
        assertEquals(listOf(0, 1, 0, 1), order(after))
        assertEquals(ArrangementStep(1, 2, List(2) { after.patternChord(1) }), after.arrangement.last())
        assertEquals(listOf(0, 0), order(SongEditor.withoutBlock(arranged(), 1)))
    }

    @Test
    fun `changing the length or the pattern keeps the chords`() {
        val longer = SongEditor.withBlockRepeat(arranged(), 1, 4)
        assertEquals(listOf(Chord(7), Chord(9), Chord(9), Chord(9)), longer.arrangement[1].chords)
        assertEquals(listOf(Chord(7)), SongEditor.withBlockRepeat(arranged(), 1, 0).arrangement[1].chords)
        assertEquals(PlaybackPlan.MAX_REPEAT, SongEditor.withBlockRepeat(arranged(), 1, 999).arrangement[1].repeat)
        val other = SongEditor.withBlockPattern(arranged(), 1, 3)
        assertEquals(arranged().arrangement[1].copy(patternIndex = 3), other.arrangement[1])
        val chord = SongEditor.withBlockChord(arranged(), 2, 1, Chord(4))
        assertEquals(listOf(Chord(0), Chord(4)), chord.arrangement[2].chords)
        assertEquals(arranged().arrangement.take(2), chord.arrangement.take(2))
    }

    @Test
    fun `the neighbours of a bar are the bars before and after it in the song`() {
        assertEquals(null to Chord(5), SongEditor.chordsAround(arranged(), 0, 0))
        assertEquals(Chord(5) to Chord(9), SongEditor.chordsAround(arranged(), 1, 0))
        assertEquals(Chord(0) to null, SongEditor.chordsAround(arranged(), 2, 1))
        assertEquals(null to null, SongEditor.chordsAround(arranged(), 9, 0))
    }

    @Test
    fun `a new ending leaves the bars before it alone`() {
        val key = MusicKey(0)
        for (bars in listOf(2, 4)) {
            val after = SongEditor.withCadence(arranged(), bars, key, Random(1))
            val chords = PlaybackPlan.arrangement(after).bars.map { it.chord }
            assertEquals(PlaybackPlan.arrangement(arranged()).bars.map { it.chord }.dropLast(bars), chords.dropLast(bars))
            assertEquals(key.diatonicChords().first().root, chords.last().root)
            assertEquals(order(arranged()), order(after))
        }
        val empty = arranged().copy(arrangement = emptyList())
        assertEquals(empty, SongEditor.withCadence(empty, 2, key, Random(1)))
    }

    @Test
    fun `a story fills every bar and keeps the first chord`() {
        val after = SongEditor.withStory(arranged(), MusicKey(0), Random(3))
        assertEquals(arranged().arrangement.map { it.repeat }, after.arrangement.map { it.chords.size })
        assertEquals(Chord(0), after.arrangement.first().chords.first())
        assertNotEquals(arranged().arrangement, after.arrangement)
    }

    @Test
    fun `the chords of a song come from its arrangement when it has one`() {
        val arranged = song().copy(
            arrangement = listOf(ArrangementStep(0, 2, listOf(Chord(5), Chord(7)))),
        )
        assertEquals(listOf("F", "G"), SongEditor.chords(arranged).map { it.name })
        // 曲構成がまだ無ければ、パターンの試聴コードを見る。
        assertEquals(song().patternChords, SongEditor.chords(song()))
    }

    // --- リズムを引き直す ---------------------------------------------------

    @Test
    fun `rewriting one bar leaves the other bars alone`() {
        val base = song().let { it.withPattern(0, it.pattern(0).withBarCount(4)) }
        val next = SongEditor.withGeneratedRhythm(
            song = base,
            targets = listOf(0),
            bar = 2,
            style = RhythmStyle.FOUR_ON_FLOOR,
            random = Random(1),
        )
        val before = base.pattern(0)
        val after = next.pattern(0)

        assertEquals(rowsOf(before, 0), rowsOf(after, 0))
        assertEquals(rowsOf(before, 1), rowsOf(after, 1))
        assertEquals(rowsOf(before, 3), rowsOf(after, 3))
        assertNotEquals(rowsOf(before, 2), rowsOf(after, 2))
    }

    @Test
    fun `rewriting a whole pattern puts the same groove in every bar`() {
        // 小節ごとに違うノリを引くとまとまりが無くなるので、揃えて置く。
        val base = song().let { it.withPattern(0, it.pattern(0).withBarCount(3)) }
        val next = SongEditor.withGeneratedRhythm(
            song = base,
            targets = listOf(0),
            bar = null,
            style = RhythmStyle.EIGHT_BEAT,
            random = Random(2),
        )
        val pattern = next.pattern(0)
        assertEquals(rowsOf(pattern, 0), rowsOf(pattern, 1))
        assertEquals(rowsOf(pattern, 0), rowsOf(pattern, 2))
    }

    @Test
    fun `rewriting several patterns draws a fresh groove for each`() {
        val next = SongEditor.withGeneratedRhythm(
            song = song(),
            targets = listOf(0, 1),
            bar = null,
            style = null, // おまかせ。パターンごとに型から引き直す
            random = Random(3),
        )
        assertNotEquals(rowsOf(next.pattern(0), 0), rowsOf(next.pattern(1), 0))
    }

    @Test
    fun `patterns that were not named are untouched`() {
        val next = SongEditor.withGeneratedRhythm(
            song = song(),
            targets = listOf(0),
            bar = null,
            style = RhythmStyle.LATIN,
            random = Random(4),
        )
        assertEquals(song().pattern(1), next.pattern(1))
        // 名前と旋律は残る。書き換えるのは打ち込みだけ。
        assertEquals(song().pattern(0).name, next.pattern(0).name)
        assertEquals(song().pattern(0).leadBars, next.pattern(0).leadBars)
    }

    @Test
    fun `a groove is laid into every bar of a long pattern`() {
        val long = Pattern.empty("A").withBarCount(5)
        val groove = Pattern.of("g", "x...x...x...x...")
        val filled = SongEditor.withGrooveEverywhere(long, groove)

        for (bar in 0 until 5) {
            assertEquals("$bar 小節目", groove.rowAt(0), filled.at(bar).rowAt(0))
        }
    }

    // --- チップ音源への切り替え ---------------------------------------------

    @Test
    fun `a chip recipe switches the sound and the drums, but not the playing style`() {
        // どれか 1 つだけでは「ゲーム音楽っぽさ」にならない。
        // 弾き方（アルペジオ等）は強制しない。刺さりやすい音なので、
        // 選びたい人が自分で選ぶ道具に留める。
        val next = SongEditor.withGenreSound(song(), GameScene.BOSS.recipe())

        assertEquals(SoundSet.CHIP, next.soundSet)
        assertEquals(DrumKit.CHIP, next.drumKit)
        assertEquals(song().chordStyle, next.chordStyle)
        assertEquals(GameScene.BOSS.recipe().leadVoice, next.leadVoice)
    }

    @Test
    fun `a recipe that is not chip leaves the sound alone`() {
        assertEquals(song(), SongEditor.withGenreSound(song(), Genre.BALLAD.recipe().copy(band = null)))
    }

    // --- 場面の決め方 -------------------------------------------------------

    @Test
    fun `a chosen scene wins over the genre`() {
        val recipe = SongEditor.recipeFor(Genre.GAME, GameScene.TOWN, Random(5))
        assertEquals(GameScene.TOWN.recipe(), recipe)
    }

    @Test
    fun `a genre with scenes always ends up on one of them`() {
        // 「おまかせ」でゲーム音楽が出たときも、どれかの場面にはなる。
        val scenes = GameScene.entries.map { it.recipe() }.toSet()
        repeat(20) { seed ->
            assertTrue(SongEditor.recipeFor(Genre.GAME, null, Random(seed)) in scenes)
        }
    }

    @Test
    fun `a genre without scenes uses its own contents`() {
        assertEquals(Genre.ROCK.recipe(), SongEditor.recipeFor(Genre.ROCK, null, Random(6)))
    }

    // --- ジャンルを当てはめる ---

    private fun only(
        tempo: Boolean = false, chords: Boolean = false, rhythm: Boolean = false, melody: Boolean = false, sound: Boolean = false,
    ) = GenreOptions(tempo, chords, rhythm, melody, sound)

    private val genreSong = Song.newSong("g", "g", 1L).let { song ->
        song.withPattern(0, song.pattern(0).withBarCount(4).withChordAt(1, 0, Chord(6)))
            .copy(arrangement = listOf(ArrangementStep(0, 4), ArrangementStep(1, 4)))
    }

    @Test
    fun `a genre rewrites only what was asked for`() {
        for (genre in Genre.entries) for (seed in 0..4) {
            fun apply(options: GenreOptions) = Random(seed).let { random ->
                SongEditor.withGenre(genreSong, 0, SongEditor.recipeFor(genre, null, random), options, MusicKey(2), random)
            }
            assertEquals(genreSong, apply(only()))
            val tempo = apply(only(tempo = true))
            assertEquals(genreSong, tempo.copy(bpm = genreSong.bpm))
            val rhythm = apply(only(rhythm = true))
            assertEquals(genreSong, rhythm.withPattern(0, genreSong.pattern(0)))
            assertEquals(genreSong.pattern(0).chords, rhythm.pattern(0).chords)
            assertTrue((0 until 4).all { rhythm.pattern(0).at(it).rowAt(0) == rhythm.pattern(0).at(0).rowAt(0) })
            val melody = apply(only(melody = true))
            assertEquals(genreSong, melody.withPattern(0, genreSong.pattern(0)))
            assertEquals(4, melody.pattern(0).leadBars.size)
            val sound = apply(only(sound = true))
            assertEquals(genreSong, sound.copy(soundSet = genreSong.soundSet, drumKit = genreSong.drumKit, leadVoice = genreSong.leadVoice))
        }
    }

    @Test
    fun `the progression of a genre is what the whole song plays`() {
        for (genre in Genre.entries) for (seed in 0..9) {
            val random = Random(seed)
            val recipe = SongEditor.recipeFor(genre, null, random).copy(guestChance = 0.0)
            val song = SongEditor.withGenre(genreSong, 0, recipe, only(chords = true), MusicKey(2), random)
            val plan = PlaybackPlan.arrangement(song)
            val heard = List(plan.barCount) { plan.chordAt(it) }
            assertTrue("$genre", recipe.progressions.any { it.fill(it.keyFor(MusicKey(2)), 8) == heard })
            // 曲の調と同じ音を使う。五音音階の型は、和音のもとになる 7 音の音階で比べる。
            val made = song.key!!
            assertEquals(MusicKey(2).scalePitches(), made.copy(scale = made.scale.chordSource).scalePitches())
            // 置くのは、小節の途中で変わる進行のときの、途中のコードだけ。
            assertTrue((0 until 4).all { bar -> song.pattern(0).gridAt(bar).chords.none { it.step == 0 } })
        }
    }

    @Test
    fun `a genre makes an arrangement when there is none`() {
        val song = SongEditor.withGenre(
            genreSong.copy(arrangement = emptyList()), 2, Genre.JPOP.recipe(), GenreOptions(), MusicKey(0), Random(1),
        )
        assertEquals(listOf(2), song.arrangement.map { it.patternIndex })
        assertTrue(song.totalBars() in 1..8)
        assertEquals(song.arrangement[0].chords[0], song.patternChord(2))
    }

    @Test
    fun `a melody without the progression keeps to the song's own key`() {
        val major = setOf(0, 2, 4, 5, 7, 9, 11)
        val plain = Song.newSong("g", "g", 1L).copy(arrangement = listOf(ArrangementStep(0, 4, List(4) { Chord(0) })))
        for (seed in 0..19) {
            val song = SongEditor.withGenre(plain, 0, Genre.HARD_ROCK.recipe(), only(melody = true), MusicKey(0, Scale.MAJOR), Random(seed))
            val notes = song.pattern(0).leadBars.flatten().filter { Pattern.isNote(it) }
            assertTrue("$notes", notes.isNotEmpty() && notes.all { it.mod(12) in major })
        }
    }
}
