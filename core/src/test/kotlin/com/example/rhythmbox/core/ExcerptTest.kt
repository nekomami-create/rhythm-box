package com.example.rhythmbox.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ExcerptTest {
    private val base = Song(id = "x", name = "x", bpm = 97)

    private fun stream(genre: Genre, seed: Int, blocks: Int) =
        Appreciation.Stream(genre, null, random = Random(seed)).also { repeat(blocks - 1) { _ -> it.grow() } }

    @Test
    fun `どのジャンルでも、聴いた小節と同じ音の曲になる`() {
        for (genre in Genre.entries) for (seed in 0 until 5) for ((first, blocks) in listOf(0 to 1, 2 to 2, 1 to 4)) {
            val heard = stream(genre, seed, 6).plan()
            val song = Excerpt.of(base, heard, first, blocks)
            val saved = PlaybackPlan.arrangement(song)
            assertEquals(blocks * Appreciation.BLOCK, saved.barCount)
            for (bar in 0 until saved.barCount) {
                val from = first * Appreciation.BLOCK + bar
                for (step in 0 until STEPS_PER_BAR) {
                    val where = "$genre $seed $bar:$step"
                    assertEquals(where, heard.chordAt(from, step), saved.chordAt(bar, step))
                    for (row in 0 until STEP_ROW_COUNT) assertEquals(where, heard.patternAt(from).isOn(row, step), saved.patternAt(bar).isOn(row, step))
                    assertEquals(
                        where,
                        heard.patternAt(from).leadAt(heard.patternBarAt(from), step),
                        saved.patternAt(bar).leadAt(saved.patternBarAt(bar), step),
                    )
                }
            }
        }
    }

    @Test
    fun `パターンだけを鳴らしても同じ和音になり、使わないパターンは空にする`() {
        val song = Excerpt.of(base, stream(Genre.ROCK, 3, 4).plan(), 1, 2)
        assertEquals("ABCDEFGH", song.patterns.joinToString("") { it.name })
        for (slot in 0..1) {
            val alone = PlaybackPlan.single(song, slot)
            assertEquals(Appreciation.BLOCK, alone.barCount)
            for (bar in 0 until alone.barCount) assertEquals(song.arrangement[slot].chords[bar], alone.barAt(bar).chord)
        }
        for (slot in 2 until Song.PATTERN_COUNT) assertTrue(song.pattern(slot).rows.all { it == 0 })
        assertTrue(song.patterns.all { it.accents.isEmpty() && it.ghosts.isEmpty() && it.extraBars.all { bar -> bar.accents.isEmpty() && bar.ghosts.isEmpty() } })
    }

    @Test
    fun `保存して読み直しても変わらない`() {
        for (genre in Genre.entries) {
            val song = Excerpt.of(base.withSounds(SoundSet.FM), stream(genre, 1, 4).plan(), 0, 4)
            assertEquals(genre.name, song, SongCodec.decode(SongCodec.encodeSong(song))!!.songs.single())
        }
    }
}
