package com.example.rhythmbox.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** たまに、ほかのジャンルの進行を借りること。 */
class GuestTest {

    @Test
    fun `a guest comes now and then, from outside the genre, and never a long one`() {
        for (genre in Genre.entries) {
            val recipe = genre.recipe()
            val random = Random(1)
            val guests = List(4000) { recipe.guest(random) }.filterNotNull()
            assertEquals(genre.label, GenreRecipe.GUEST_CHANCE, guests.size / 4000.0, 0.03)
            assertTrue(genre.label, guests.none { it in recipe.progressions || it.long })
            assertTrue("${genre.label} いろいろな型が来る", guests.distinct().size > 20)
        }
    }

    @Test
    fun `listening mode borrows at most one of its two progressions`() {
        for (genre in Genre.entries - Genre.GAME) {
            var borrowed = 0
            for (seed in 0 until 400) {
                val stream = Appreciation.Stream(genre, MusicKey(0), random = Random(seed))
                val used = mutableSetOf<ProgressionTemplate>()
                do {
                    stream.grow()
                    used += stream.status.progression
                } while (stream.status.blocksIntoEra < 4)
                val outside = used.count { it !in genre.progressions }
                assertTrue("${genre.label} $seed $outside", outside <= 1)
                if (outside == 1) borrowed++
            }
            assertTrue("${genre.label} $borrowed", borrowed in 25..95)
        }
    }

    @Test
    fun `a song without a guest keeps to its own genre`() {
        val own = Genre.ROCK.recipe()
        assertFalse(own.progressions.isEmpty())
        repeat(200) { assertTrue(own.pickProgression(Random(it)) in own.progressions) }
    }
}
