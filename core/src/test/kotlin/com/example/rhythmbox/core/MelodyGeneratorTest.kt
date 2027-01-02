package com.example.rhythmbox.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class MelodyGeneratorTest {

    private val cMajor = MusicKey(0, minor = false)
    private val c = Chord(0, ChordQuality.MAJOR)
    private val am = Chord(9, ChordQuality.MINOR)
    /** C と構成音がまったく重ならない和音（切り替わりの確認を紛れなくするため）。 */
    private val fSharp = Chord(6, ChordQuality.MAJOR)

    private fun notesOf(lead: List<Int>) = lead.filter { Pattern.isNote(it) }

    @Test
    fun `melodies stay inside the piano roll`() {
        repeat(30) { seed ->
            val lead = MelodyGenerator.generate(c, cMajor, Random(seed))
            assertEquals(STEPS_PER_BAR, lead.size)
            notesOf(lead).forEach {
                assertTrue("$it が音域の外", it in MelodyGenerator.LOWEST_MIDI..MelodyGenerator.HIGHEST_MIDI)
            }
        }
    }

    @Test
    fun `every note belongs to the key`() {
        val scale = setOf(0, 2, 4, 5, 7, 9, 11) // C メジャー
        repeat(30) { seed ->
            val lead = MelodyGenerator.generate(c, cMajor, Random(seed))
            notesOf(lead).forEach {
                assertTrue("${midiName(it)} は調の外", it.mod(12) in scale)
            }
        }
    }

    @Test
    fun `notes on the beat land on chord tones`() {
        repeat(30) { seed ->
            val chord = if (seed % 2 == 0) c else am
            val tones = chord.voicing().map { it.mod(12) }.toSet()
            val lead = MelodyGenerator.generate(chord, cMajor, Random(seed))
            lead.forEachIndexed { step, midi ->
                if (Pattern.isNote(midi) && step % 4 == 0) {
                    assertTrue(
                        "${midiName(midi)} は ${chord.name} の構成音ではない",
                        midi.mod(12) in tones,
                    )
                }
            }
        }
    }

    @Test
    fun `the last note resolves onto a chord tone`() {
        repeat(30) { seed ->
            val lead = MelodyGenerator.generate(am, cMajor, Random(seed))
            val last = notesOf(lead).last()
            assertTrue(midiName(last), last.mod(12) in am.voicing().map { it.mod(12) }.toSet())
        }
    }

    @Test
    fun `the line moves in singable steps`() {
        repeat(30) { seed ->
            val notes = notesOf(MelodyGenerator.generate(c, cMajor, Random(seed)))
            notes.zipWithNext().forEach { (from, to) ->
                assertTrue("$from → $to は跳びすぎ", abs(to - from) <= 12)
            }
        }
    }

    @Test
    fun `there is always something to hear, but not a wall of notes`() {
        repeat(30) { seed ->
            val count = notesOf(MelodyGenerator.generate(c, cMajor, Random(seed))).size
            assertTrue("音が少なすぎる: $count", count >= 2)
            assertTrue("音が多すぎる: $count", count <= STEPS_PER_BAR)
        }
    }

    @Test
    fun `the same seed always gives the same melody`() {
        assertEquals(
            MelodyGenerator.generate(c, cMajor, Random(7)),
            MelodyGenerator.generate(c, cMajor, Random(7)),
        )
    }

    @Test
    fun `different seeds give different melodies`() {
        val melodies = (0 until 12).map { MelodyGenerator.generate(c, cMajor, Random(it)) }
        assertTrue(melodies.distinct().size >= 8)
    }

    @Test
    fun `a new bar continues from where the last one ended`() {
        repeat(20) { seed ->
            val first = MelodyGenerator.generate(c, cMajor, Random(seed))
            val tail = notesOf(first).last()
            val second = MelodyGenerator.generate(am, cMajor, Random(seed + 100), previous = first)
            val head = notesOf(second).first()
            assertTrue("$tail → $head で飛びすぎ", abs(head - tail) <= 12)
        }
    }

    @Test
    fun `minor keys use the minor scale`() {
        val aMinor = MusicKey(9, minor = true)
        val scale = setOf(9, 11, 0, 2, 4, 5, 7) // A ナチュラルマイナー
        repeat(20) { seed ->
            val lead = MelodyGenerator.generate(am, aMinor, Random(seed))
            notesOf(lead).forEach { assertTrue(midiName(it), it.mod(12) in scale) }
        }
    }

    @Test
    fun `density changes how many notes come out`() {
        fun average(density: MelodyDensity) = (0 until 60)
            .map { notesOf(MelodyGenerator.generate(c, cMajor, Random(it), density = density)).size }
            .average()

        val sparse = average(MelodyDensity.SPARSE)
        val normal = average(MelodyDensity.NORMAL)
        val busy = average(MelodyDensity.BUSY)
        assertTrue("疎=$sparse 普通=$normal 密=$busy", sparse < normal)
        assertTrue("疎=$sparse 普通=$normal 密=$busy", normal < busy)
    }

    @Test
    fun `vocaloid density favors repeated syllables and wide leaps inside the range`() {
        fun stats(density: MelodyDensity): Pair<Int, Int> {
            var repeats = 0
            var leaps = 0
            repeat(60) { seed ->
                val notes = notesOf(MelodyGenerator.generate(c, cMajor, Random(seed), density = density))
                assertTrue(notes.all { it in MelodyGenerator.LOWEST_MIDI..MelodyGenerator.HIGHEST_MIDI })
                notes.zipWithNext { a, b ->
                    val d = abs(b - a)
                    if (d == 0) repeats++
                    if (d >= 5) leaps++
                }
            }
            return repeats to leaps
        }
        val (normRep, normLeap) = stats(MelodyDensity.NORMAL)
        val (vocRep, vocLeap) = stats(MelodyDensity.VOCALOID)
        assertTrue("repeats voc=$vocRep norm=$normRep", vocRep > normRep)
        assertTrue("leaps voc=$vocLeap norm=$normLeap", vocLeap > normLeap)
    }

    @Test
    fun `every density still keeps the melody in key and on chord tones`() {
        val scale = setOf(0, 2, 4, 5, 7, 9, 11)
        val tones = c.voicing().map { it.mod(12) }.toSet()
        for (density in MelodyDensity.entries) {
            repeat(20) { seed ->
                val lead = MelodyGenerator.generate(c, cMajor, Random(seed), density = density)
                lead.forEachIndexed { step, midi ->
                    if (!Pattern.isNote(midi)) return@forEachIndexed
                    assertTrue("$density ${midiName(midi)}", midi.mod(12) in scale)
                    if (step % 4 == 0) assertTrue("$density ${midiName(midi)}", midi.mod(12) in tones)
                }
            }
        }
    }

    // --- 小節の途中で和音が変わるとき（鑑賞モードの先取り） ------------------

    @Test
    fun `strong beats at or after a mid-bar chord change land on the new chord's tones`() {
        val newTones = fSharp.voicing().map { it.mod(12) }.toSet()
        val change = MelodyGenerator.ChordChange(fSharp, atStep = 8)
        repeat(80) { seed ->
            val lead = MelodyGenerator.generate(c, cMajor, Random(seed), chordChanges = listOf(change))
            lead.forEachIndexed { step, midi ->
                if (Pattern.isNote(midi) && step % 4 == 0 && step >= 8) {
                    assertTrue(
                        "seed=$seed step=$step ${midiName(midi)} は ${fSharp.name} の構成音ではない",
                        midi.mod(12) in newTones,
                    )
                }
            }
        }
    }

    @Test
    fun `strong beats before a mid-bar chord change still land on the original chord's tones`() {
        val oldTones = c.voicing().map { it.mod(12) }.toSet()
        val change = MelodyGenerator.ChordChange(fSharp, atStep = 8)
        repeat(80) { seed ->
            val lead = MelodyGenerator.generate(c, cMajor, Random(seed), chordChanges = listOf(change))
            lead.forEachIndexed { step, midi ->
                if (Pattern.isNote(midi) && step % 4 == 0 && step < 8) {
                    assertTrue(
                        "seed=$seed step=$step ${midiName(midi)} は ${c.name} の構成音ではない",
                        midi.mod(12) in oldTones,
                    )
                }
            }
        }
    }

    @Test
    fun `a note is never held across a mid-bar chord change`() {
        // 切り替わりをまたいで伸ばすと、前の和音のために選んだ音が
        // 後ろの和音の上で鳴り続けてぶつかってしまう。
        val change = MelodyGenerator.ChordChange(fSharp, atStep = 8)
        repeat(80) { seed ->
            val lead = MelodyGenerator.generate(c, cMajor, Random(seed), chordChanges = listOf(change))
            assertTrue("seed=$seed", lead[8] != Pattern.TIE)
        }
    }

    @Test
    fun `without a chord change, nothing about the melody changes`() {
        repeat(30) { seed ->
            assertEquals(
                MelodyGenerator.generate(c, cMajor, Random(seed)),
                MelodyGenerator.generate(c, cMajor, Random(seed), chordChanges = emptyList()),
            )
        }
    }

    @Test
    fun `generated melodies hold notes instead of cutting every beat`() {
        var tied = 0
        repeat(50) { seed ->
            val bar = MelodyGenerator.generate(c, cMajor, Random(seed))
            // タイの前には必ず音かタイがある（宙に浮いた印は作らない）。
            bar.forEachIndexed { step, value ->
                if (value == Pattern.TIE) {
                    assertTrue("seed=$seed step=$step", step > 0)
                    assertTrue("seed=$seed step=$step", bar[step - 1] != Pattern.REST)
                }
            }
            if (bar.any { it == Pattern.TIE }) tied++
        }
        assertTrue("tied=$tied", tied > 0)
    }
}
