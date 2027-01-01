package com.example.rhythmbox.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class SubstituteTest {
    private val cMajor = MusicKey(0, Scale.MAJOR)
    private val aMinor = MusicKey(9, Scale.NATURAL_MINOR)
    private val seventh = ChordQuality.SEVENTH

    @Test fun `G7からCへは、Dフラット7`() {
        assertEquals(Chord(1, seventh), Harmony.substitute(Chord(7, seventh), Chord(0), cMajor))
        assertEquals(Chord(1, seventh), Harmony.substitute(Chord(7), Chord(0, ChordQuality.MAJOR_SEVENTH), cMajor))
        assertEquals(Chord(10, seventh), Harmony.substitute(Chord(4, seventh), Chord(9, ChordQuality.MINOR), aMinor))
        assertEquals(Chord(10, seventh), Harmony.substitute(Chord(4), Chord(9, ChordQuality.MINOR), cMajor))
    }

    @Test fun `解けないところとドミナントでない和音は替えない`() {
        assertNull(Harmony.substitute(Chord(7, seventh), Chord(9, ChordQuality.MINOR), cMajor))
        assertNull(Harmony.substitute(Chord(0), Chord(5), cMajor))
        assertNull(Harmony.substitute(Chord(2, ChordQuality.MINOR_SEVENTH), Chord(7), cMajor))
        assertNull(Harmony.substitute(Chord(7, bass = 0), Chord(0), cMajor))
    }

    @Test fun `3度と7度は、もとの和音と同じ`() {
        for (root in 0..11) {
            val from = Chord(root, seventh)
            val other = Harmony.substitute(from, Chord((root + 5).mod(12)), cMajor)!!
            assertEquals(setOf(4, 10).map { (root + it).mod(12) }.toSet(), setOf(4, 10).map { (other.root + it).mod(12) }.toSet())
        }
    }

    /** [chords] の中の裏コードの数。もとの 7th から増 4 度動いて、半音下へ解けるもの。 */
    private fun count(chords: List<Chord>): Int = chords.windowed(3).count { (from, other, to) ->
        other.quality == seventh && (from.root + 6).mod(12) == other.root.mod(12) && (other.root - to.root).mod(12) == 1
    }

    @Test fun `鑑賞モードでも曲づくりでも、たまに出て、出ないジャンルでは出ない`() {
        for (genre in Genre.entries) {
            var listening = 0
            var songs = 0
            for (seed in 0 until 60) {
                val stream = Appreciation.Stream(genre, null, random = Random(seed))
                repeat(15) { stream.grow() }
                listening += count(stream.plan().changes.map { it.chord })
                val song = SongBuilder.build(Song.newSong("s", "x", 0L), genre.recipe(), MusicKey(seed % 12), 32, Random(seed))
                songs += count(PlaybackPlan.arrangement(song).changes.map { it.chord })
            }
            println("SUB ${genre.label} listening ${listening / 60.0} per 64 bars, songs ${songs / 60.0}")
            if (genre.recipe().substituteChance == 0.0) assertEquals(genre.label, 0, listening + songs)
            else assertTrue("${genre.label} $listening $songs", listening in 30..600 && songs > 0)
        }
    }

    @Test fun `裏コードの上のメロディは、ぶつからない音だけ`() {
        val other = Chord(1, seventh)
        val allowed = setOf(1, 5, 8, 11, 7)
        for (seed in 1..200) {
            val lead = MelodyGenerator.generate(
                Chord(7, seventh), cMajor, Random(seed), density = MelodyDensity.BUSY,
                chordChanges = listOf(MelodyGenerator.ChordChange(other, 8)),
            )
            for (step in 8 until STEPS_PER_BAR) if (Pattern.isNote(lead[step])) assertTrue("$seed $step ${lead[step]}", lead[step].mod(12) in allowed)
        }
    }

    @Test fun `ベースは回り込まずに半音で降りる`() {
        assertEquals(1, Bassline.noteAt(Chord(1, seventh), Chord(0), 1, true, BassStyle.WALK).mod(12))
        assertEquals(11, Bassline.noteAt(Chord(7, seventh), Chord(0), 1, true, BassStyle.WALK).mod(12))
    }
}
