package com.example.rhythmbox.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** 作った曲の進行に、外れて聞こえるところが無いこと。 */
class NaturalProgressionTest {

    private fun tones(chord: Chord) = chord.quality.intervals.map { (chord.root + it).mod(12) }

    /**
     * 調の外の音が 2 つ以上ある和音は、別の調へ飛んで聞こえる。
     * ただし ♭VI は、♭VII を通って長調の I へ開けるための助走として、♭VII の手前だけ認める。
     */
    private fun assertStays(where: String, key: MusicKey, chords: List<Chord>, count: Int = chords.size) {
        val scale = MusicKey(key.tonic, key.scale.chordSource).scalePitches()
        val home = (key.tonic + key.scale.relativeMajorOffset).mod(12)
        chords.take(count).forEachIndexed { index, chord ->
            val next = chords.drop(index + 1).firstOrNull { it != chord }
            val runUp = (chord == Chord((home + 8).mod(12), ChordQuality.MAJOR) && next == Chord((home + 10).mod(12), ChordQuality.MAJOR)) ||
                (chord == Chord((key.tonic + 8).mod(12), ChordQuality.MAJOR) && next == Chord((key.tonic + 10).mod(12), ChordQuality.MAJOR))
            // 裏コードは調の外の音を持つ。もとのドミナントから入って、半音下へ解けるときだけ。
            val before = chords.take(index).lastOrNull { it != chord }
            val substitute = before != null && next != null && chord.quality == ChordQuality.SEVENTH &&
                (before.root + 6).mod(12) == chord.root && (next.root + 1).mod(12) == chord.root
            // わざと外へ出る型。それぞれ、決まった行き先へ進むときだけ認める。
            val backdoor = chord == Chord((home + 10).mod(12), ChordQuality.SEVENTH) && next?.root == home
            val twoFive = before != null && next != null && chord.quality == ChordQuality.SEVENTH &&
                before == Chord((chord.root + 7).mod(12), ChordQuality.HALF_DIMINISHED) && (next.root + 7).mod(12) == chord.root
            val rawRock = next != null && chord.quality == ChordQuality.MAJOR &&
                (chord.root == (home + 3).mod(12) && next.root == (home + 5).mod(12) || chord.root == (home + 8).mod(12) && next.root == home)
            val outside = tones(chord).filter { it !in scale }
            assertTrue("$where: ${key.name} に ${chord.name}", outside.size <= 1 || runUp || substitute || backdoor || twoFive || rawRock)
            if (chord.quality == ChordQuality.MAJOR_SEVENTH) {
                assertTrue("$where: ${chord.name} の M7 が調の外", (chord.root + 11).mod(12) in scale)
            }
        }
    }

    /** 曲の中の、サビのパターンの番号。 */
    private val CHORUS = 2

    private fun Chord.down(semitones: Int) = copy(root = (root - semitones).mod(12), bass = bass?.let { (it - semitones).mod(12) })

    @Test
    fun `slash chords at the head of a bar and shifted passing chords are spelled as written`() {
        val major = MusicKey(0, Scale.MAJOR)
        val minor = MusicKey(9, Scale.NATURAL_MINOR)
        val expected = mapOf(
            ProgressionTemplate.LYDIAN_FLOAT to "F | G/F | F | G/F",
            ProgressionTemplate.WALK_DOWN to "C G/B | Am C/G | F C/E | Dm7 G",
            ProgressionTemplate.RAW_ROCK to "C | D# | F | G#",
            ProgressionTemplate.NEAPOLITAN to "Am | Dm | A# | E7",
            ProgressionTemplate.BACKDOOR to "FM7 | A#7 | CM7 | Am7",
            ProgressionTemplate.FALLING_TWO_FIVES to "FM7 | F#m7-5 B7 | Em7 A7 | Dm7 G7",
            ProgressionTemplate.RETRO to "C | C#dim | Dm7 | G7",
            ProgressionTemplate.CHINESE_FESTIVAL to "C | Dsus2 | Am7 | Gsus2",
            ProgressionTemplate.CHINESE_LANDSCAPE to "Am7 | Fadd9 | Gsus4 G | Em7",
            ProgressionTemplate.NM_INTRO to "E E/F# E/G# | Am Em/G | FM7 D/F# | E/G#",
            ProgressionTemplate.NM_A to "Am G | F G#dim | Am | Dm7 Ddim7 | Am | F G | Dm E7 | Am",
            ProgressionTemplate.NM_BREAK to "Am | Am/G | F | D/E E | Am Am/G | Dm7 | E7 | Am G",
            ProgressionTemplate.NM_STRINGS to "F | Em | Dm7 | C | F | G | Dm Ddim7 | Am",
        )
        for ((template, chords) in expected) for (key in listOf(major, minor)) assertEquals(template.name, chords, spelled(template, key))
    }

    @Test
    fun `a built song never jumps to another key`() {
        for (genre in Genre.entries) for (seed in 0 until 40) {
            val key = MusicKey(seed % 12, if (seed % 2 == 0) Scale.MAJOR else Scale.NATURAL_MINOR)
            val random = Random(seed)
            val recipe = SongEditor.recipeFor(genre, null, random)
            val song = SongBuilder.build(Song.newSong("s", "x", 0L), recipe, key, 32, random)
            val plan = PlaybackPlan.arrangement(song)
            // サビだけ調を上げるジャンルは、上げたぶんを戻して見る。
            val chords = plan.changes.map { if (plan.bars[it.bar].patternIndex == CHORUS) it.chord.down(recipe.lift) else it.chord }
            assertStays("$genre $seed", key, chords)
        }
    }

    @Test
    fun `listening mode stays in its key except in the turn`() {
        for (genre in Genre.entries) for (seed in 0 until 30) {
            val stream = Appreciation.Stream(genre, null, random = Random(seed))
            val key = stream.status.key
            val statuses = mutableListOf(stream.status)
            repeat(15) { stream.grow(); statuses += stream.status }
            // 最後の 1 つは、続きをまだ作っていないので行き先を見られない。
            val kept = stream.plan().changes.filter {
                statuses[it.bar / Appreciation.BLOCK].section != SongBuilder.Section.CHORUS
            }
            assertStays("$genre $seed", key, kept.map { it.chord }, kept.size - 1)
        }
    }

    @Test
    fun `diminished chords only appear where they lead to the dominant`() {
        for (scale in listOf(Scale.MAJOR, Scale.NATURAL_MINOR, Scale.DORIAN, Scale.MIXOLYDIAN, Scale.PHRYGIAN)) {
            for (seed in 0 until 200) {
                val key = MusicKey(seed % 12, scale)
                val story = ChordSuggester.generateStory(16, key, random = Random(seed))
                story.zipWithNext { chord, next ->
                    if (chord.quality == ChordQuality.DIMINISHED) {
                        assertEquals("$scale $seed ${chord.name} のあと", (key.tonic + 7).mod(12), next.root)
                        assertEquals(ChordQuality.MAJOR, next.quality)
                    }
                }
                assertTrue(story.last().quality != ChordQuality.DIMINISHED)
            }
        }
    }

    @Test
    fun `a section never starts or ends on a chord that is still waiting`() {
        val key = MusicKey(0)
        for (template in Genre.entries.flatMap { it.progressions }.distinct()) {
            val own = template.keyFor(key)
            val chords = template.chords(key)
            for (start in Harmony.startsOf(chords, own, SongBuilder.BLOCK)) {
                if (Harmony.startsOf(chords, own, SongBuilder.BLOCK) == listOf(0)) continue
                assertFalse(template.name, Harmony.borrowed(chords[start], own))
                assertFalse(template.name, Harmony.borrowed(chords[(start + SongBuilder.BLOCK - 1) % chords.size], own))
            }
        }
    }

    @Test
    fun `the bass follows a diminished fifth`() {
        val half = Chord(11, ChordQuality.HALF_DIMINISHED)
        assertEquals(5, Bassline.noteAt(half, half, 1, false, BassStyle.FIFTH).mod(12))
    }

    @Test
    fun `the melody avoids the note a borrowed chord replaces`() {
        // ハ長調の E7 では G# が鳴る。G を歌うと濁る。
        for (seed in 0 until 60) {
            val lead = MelodyGenerator.generate(Chord(4, ChordQuality.SEVENTH), MusicKey(0), Random(seed), density = MelodyDensity.BUSY)
            assertTrue("seed=$seed", lead.none { Pattern.isNote(it) && it.mod(12) == 7 })
        }
    }

    // --- 小節の途中で変わる進行 ---------------------------------------------

    private fun labels(template: ProgressionTemplate, key: MusicKey) =
        ChordProgressions.templates(key).first { it.name == template.name }.let { seed -> seed.chords.indices.map(seed::label) }

    @Test
    fun `named progressions read as they are played`() {
        assertEquals(listOf("Am G", "F", "G", "C"), labels(ProgressionTemplate.GET_WILD, MusicKey(0)))
        assertEquals(
            listOf("Dm C", "A# Am", "Gm Am A# C", "Dm"),
            labels(ProgressionTemplate.YUKI_INTRO, MusicKey(2, Scale.NATURAL_MINOR)),
        )
        assertEquals(listOf("C# D#", "Fm", "C# D#", "G#"), labels(ProgressionTemplate.YUKI_CHORUS, MusicKey(5, Scale.NATURAL_MINOR)))
    }

    @Test
    fun `chords that change every beat are struck, and the bass lands on each root`() {
        val key = MusicKey(2, Scale.NATURAL_MINOR)
        val seed = ChordProgressions.templates(key).first { it.name == ProgressionTemplate.YUKI_INTRO.name }
        val pattern = ChordProgressions.place(Pattern.of("A", "x...x...x...x...").withBarCount(4), seed, 0)
        val plan = PlaybackPlan(listOf(pattern), List(4) { Bar(0, Chord(), it) })
        for ((step, root) in listOf(4 to 9, 8 to 10, 12 to 0)) {
            assertEquals(root, plan.chordAt(2, step).root)
            assertTrue(plan.patternAt(2).isOn(ROW_CHORD, step))
            assertTrue(plan.patternAt(2).isOn(ROW_BASS, step))
            assertEquals("変わった拍はルートから", 0, plan.bassHitIndex(2, step))
            for (style in BassStyle.entries) {
                assertEquals(
                    root,
                    Bassline.noteAt(plan.chordAt(2, step), plan.nextChordAt(2, step), 0, true, style).mod(12),
                )
            }
        }
    }

    @Test
    fun `the melody of a built song follows chords that change every beat`() {
        val recipe = Genre.JPOP.recipe().copy(progressions = listOf(ProgressionTemplate.CLIMB, ProgressionTemplate.YUKI_INTRO))
        for (seed in 0 until 40) {
            val song = SongBuilder.build(Song.newSong("s", "x", 0L), recipe, MusicKey(0), 32, Random(seed))
            val plan = PlaybackPlan.arrangement(song)
            assertTrue(plan.changes.any { it.step == 4 })
            for (bar in 0 until plan.barCount) for (step in 0 until STEPS_PER_BAR step 4) {
                val midi = plan.patternAt(bar).leadAt(plan.patternBarAt(bar), step)
                if (Pattern.isNote(midi)) assertTrue("$seed $bar $step", midi.mod(12) in tones(plan.chordAt(bar, step)))
            }
        }
    }

    @Test
    fun `a genre writes the passing chords only where they always belong`() {
        val recipe = Genre.ROCK.recipe().copy(progressions = listOf(ProgressionTemplate.CLIMB), guestChance = 0.0)
        val chordsOnly = GenreOptions(tempo = false, rhythm = false, chords = true, melody = false, sound = false)
        val blank = Song.newSong("s", "x", 0L)
        // 1 小節のパターンを 4 回繰り返す曲には、途中のコードを書く場所が無い。
        val short = blank.copy(arrangement = listOf(ArrangementStep(0, 4)))
            .let { it.withPattern(0, it.pattern(0).withBarCount(1)) }
        assertFalse(SongEditor.withGenre(short, 0, recipe, chordsOnly, MusicKey(0), Random(1)).pattern(0).hasChords)
        val long = short.withPattern(0, short.pattern(0).withBarCount(4))
        val made = PlaybackPlan.arrangement(SongEditor.withGenre(long, 0, recipe, chordsOnly, MusicKey(0), Random(1)))
        assertEquals(listOf("Dm", "Em", "F", "G"), listOf(0, 4, 8, 12).map { made.chordAt(3, it).name })
    }

    @Test
    fun `the two songs asked for come out with their own chords`() {
        fun names(template: ProgressionTemplate, key: MusicKey) = template.chords(key).joinToString(" ") { it.name }
        assertEquals("F G C E F G Am G", names(ProgressionTemplate.RUSTY_NAIL, MusicKey(9, Scale.NATURAL_MINOR)))
        assertEquals("F G C E F G Am G", names(ProgressionTemplate.RUSTY_NAIL, MusicKey(0, Scale.MAJOR)))
        assertEquals("Cm7 F D Gm", names(ProgressionTemplate.HANA, MusicKey(7, Scale.NATURAL_MINOR)))
    }

    /** 小節ごとの和音の名前。途中で変わる和音も並べる。 */
    private fun spelled(template: ProgressionTemplate, key: MusicKey): String =
        template.chords(key).zip(template.changes(key)) { chord, changes -> (listOf(chord) + changes.map { it.chord }).joinToString(" ") { it.name } }.joinToString(" | ")

    @Test
    fun `the two game songs come out with their own chords`() {
        val eMinor = MusicKey(4, Scale.NATURAL_MINOR)
        assertEquals("Em7 Esus2 | Dsus2/E C/E | Em7 Esus2 | Am/E Em", spelled(ProgressionTemplate.SEYMOUR_LOOP, eMinor))
        assertEquals("Em7 D | C6 C | Am Bm | C D", spelled(ProgressionTemplate.SEYMOUR_BREAK, eMinor))
        // ト長調の曲に当てても、同じ音のホ短調で出る。
        assertEquals("Em7 Esus2 | Dsus2/E C/E | Em7 Esus2 | Am/E Em", spelled(ProgressionTemplate.SEYMOUR_LOOP, MusicKey(7, Scale.MAJOR)))
        val cMinor = MusicKey(0, Scale.NATURAL_MINOR)
        assertEquals("Cm | G# | Fm | G7", spelled(ProgressionTemplate.ANCIENTS_LOOP, cMinor))
        assertEquals("Cm | G7 | D#M7 | C7 | Fm | D# | Dm | G7", spelled(ProgressionTemplate.ANCIENTS_BREAK, cMinor))
    }

    @Test
    fun `a pedal keeps the bass on the tonic through every genre decoration`() {
        for (seed in 0 until 40) {
            val dressed = Harmony.dress(ProgressionTemplate.SEYMOUR_LOOP, MusicKey(4, Scale.NATURAL_MINOR), 1.0, Random(seed))
            for (chord in dressed.chords + dressed.changes.flatten().map { it.chord }) assertEquals(chord.name, 4, chord.bassMidi().mod(12))
        }
    }

    @Test
    fun `the melody follows the minor scale over the chords borrowed from it`() {
        // ハ長調の G#・A# の上で、A や E や B を歌うと半音でぶつかる。
        for (root in listOf(8, 10)) for (seed in 0 until 60) {
            val lead = MelodyGenerator.generate(Chord(root, ChordQuality.MAJOR), MusicKey(0), Random(seed), density = MelodyDensity.BUSY)
            assertTrue("root=$root seed=$seed", lead.none { Pattern.isNote(it) && it.mod(12) in setOf(9, 4, 11) })
        }
    }

    @Test
    fun `the melody keeps clear of both neighbours of a chromatic root`() {
        // ハ長調の F#dim の上で F や G を歌うと濁る。
        for (seed in 0 until 60) {
            val lead = MelodyGenerator.generate(Chord(6, ChordQuality.DIMINISHED), MusicKey(0), Random(seed), density = MelodyDensity.BUSY)
            assertTrue("seed=$seed", lead.none { Pattern.isNote(it) && it.mod(12) in setOf(5, 7) })
        }
    }

    @Test
    fun `chords from outside the scale are spelled out`() {
        fun names(template: ProgressionTemplate) = template.chords(MusicKey(0, Scale.MAJOR)).joinToString(" ") { it.name }
        assertEquals("Dm7 G7 CM7 FM7 Bm7-5 E7 Am Am", names(ProgressionTemplate.AUTUMN_LEAVES))
        assertEquals("G# A# C C", names(ProgressionTemplate.FANFARE))
        assertEquals("F F#dim G Am", names(ProgressionTemplate.CHROMATIC_RISE))
        assertEquals("C E F Fm", names(ProgressionTemplate.MAJOR_TO_MINOR))
        assertEquals("FM7 Em7 Dm7 CM7", names(ProgressionTemplate.STAIRS))
    }

    @Test
    fun `the blues goes round in twelve bars, all the way through a song`() {
        val round = "C7 F7 C7 C7 F7 F7 C7 C7 G7 F7 C7 G7".split(" ")
        val recipe = Genre.ROCK.recipe().copy(progressions = listOf(ProgressionTemplate.BLUES, ProgressionTemplate.KOMURO))
        var sung = 0
        for (seed in 0 until 40) for (bars in listOf(8, 16, 32, 64)) {
            val song = SongBuilder.build(Song.newSong("s", "x", 0L), recipe, MusicKey(0), bars, Random(seed))
            val chords = song.arrangement.flatMap { it.chords }.map { it.name }
            // 途中だけブルースになることはない。
            if (chords.first() == "C7") {
                sung++
                assertEquals("seed=$seed bars=$bars", List(bars) { round[it % 12] }, chords)
            } else assertTrue("seed=$seed bars=$bars", "F7" !in chords)
        }
        assertTrue(sung > 0)
    }

    @Test
    fun `the blues keeps going round while listening, and still comes home`() {
        val round = "C7 F7 C7 C7 F7 F7 C7 C7 G7 F7 C7 G7".split(" ")
        var heard = 0
        for (seed in 0 until 80) {
            val stream = Appreciation.Stream(Genre.ROCK, MusicKey(0), random = Random(seed))
            if (stream.status.progression != ProgressionTemplate.BLUES) {
                repeat(12) { stream.grow(); if (stream.status.blocksIntoEra > 1) assertTrue(stream.status.progression != ProgressionTemplate.BLUES) }
                continue
            }
            heard++
            repeat(11) { stream.grow() }
            val plan = stream.plan()
            assertEquals("seed=$seed", List(48) { round[it % 12] }, List(48) { plan.chordAt(it, 0).name })
        }
        assertTrue(heard > 0)
    }

    @Test
    fun `the cliche climbs by semitones, and the groove rocks between two chords`() {
        assertEquals(listOf("C Caug", "C6 C7", "F Fm", "C G"), labels(ProgressionTemplate.CLICHE, MusicKey(0)))
        assertEquals(listOf("Dm7", "G7", "Dm7", "G7"), labels(ProgressionTemplate.GROOVE, MusicKey(0)))
        assertEquals(listOf("Am7", "D7", "Am7", "D7"), labels(ProgressionTemplate.GROOVE, MusicKey(9, Scale.DORIAN)))
    }

    @Test
    fun `the PS progressions spell out their chords and slash bass`() {
        val bbMajor = MusicKey(10, Scale.MAJOR)
        val gMinor = MusicKey(7, Scale.NATURAL_MINOR)
        for (key in listOf(bbMajor, gMinor)) {
            assertEquals("D# | F6 | Gm | F6 | D# | F | Dm D/F# | Gm F", spelled(ProgressionTemplate.PS_INTRO, key))
            assertEquals("D# | F | Gm | A#M7", spelled(ProgressionTemplate.PS_A, key))
            assertEquals("Cm7 | Dm7 | D# | F | Cm7 | Dm7 | D# F | Dm7", spelled(ProgressionTemplate.PS_B, key))
        }
        val slash = ProgressionTemplate.PS_INTRO.changes(bbMajor)[6].single().chord
        assertEquals("D/F#", slash.name)
        assertEquals(6, Bassline.noteAt(slash, ProgressionTemplate.PS_INTRO.chords(bbMajor)[7], 0, true, BassStyle.ROOT).mod(12))
    }

    @Test
    fun `the LM and SL progressions spell out their chords`() {
        val bMajor = MusicKey(11, Scale.MAJOR)
        val abMajor = MusicKey(8, Scale.MAJOR)
        assertEquals("G#m F# | E B | E B | A#m7-5 D#7", spelled(ProgressionTemplate.LM_A, bMajor))
        assertEquals("C#m7 G#m | F# B | C#m7 E | F# B", spelled(ProgressionTemplate.LM_B, bMajor))
        assertEquals(
            "E B | F# G#m | E B | F# D#7 | E B | A#m7-5 D#7 G#m | C#m G#m | E F# B",
            spelled(ProgressionTemplate.LM_CHORUS, bMajor),
        )
        assertEquals("Fm C# | D# G# | C# G# | D# G#", spelled(ProgressionTemplate.LM_C, abMajor))

        val bMinor = MusicKey(11, Scale.NATURAL_MINOR)
        val aMinor = MusicKey(9, Scale.NATURAL_MINOR)
        assertEquals("Bm A | Bm A | Em | A", spelled(ProgressionTemplate.SL_INTRO, bMinor))
        assertEquals("Am G | Am G | Dm | G", spelled(ProgressionTemplate.SL_INTRO, aMinor))
        assertEquals("Bm | A | Bm | Em | D | A | G | A", spelled(ProgressionTemplate.SL_VERSE, bMinor))
        assertEquals("Am | G | Am | Dm | C | G | F | G", spelled(ProgressionTemplate.SL_VERSE, aMinor))
        assertEquals("Bm7 | GM7 | A | DM7 A", spelled(ProgressionTemplate.SL_LOOP, bMinor))
        assertEquals("Am7 | FM7 | G | CM7 G", spelled(ProgressionTemplate.SL_LOOP, aMinor))
    }
}
