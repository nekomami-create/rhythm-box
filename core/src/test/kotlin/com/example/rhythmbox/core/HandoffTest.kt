package com.example.rhythmbox.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

/** 手でジャンルを替えたときの、DJ 風のつなぎ。 */
class HandoffTest {

    private fun playing(genre: Genre, seed: Int) = Appreciation.Stream(genre, null, random = Random(seed)).status

    @Test
    fun `genres of a similar tempo are usually joined, and far ones never`() {
        val joined = (0 until 400).count { Appreciation.handoff(playing(Genre.DANCE, it), Genre.JPOP, null, Random(it)) != null }
        assertTrue("$joined", joined in 250..330)
        // 62〜80 と 122〜130 では、テンポを寄せきれない。
        repeat(100) { assertNull(Appreciation.handoff(playing(Genre.BALLAD, it), Genre.DANCE, null, Random(it))) }
    }

    @Test
    fun `the next song starts in a nearby key and tempo`() {
        for (seed in 0 until 300) {
            val from = playing(Genre.entries[seed % Genre.entries.size], seed)
            val to = Appreciation.handoff(from, null, null, Random(seed)) ?: continue
            assertTrue("同じジャンルへは移らない", to.genre != from.genre)
            assertTrue(abs(to.bpm - from.bpm) <= Appreciation.DJ_BPM_WINDOW)
            val first = Appreciation.Stream(null, null, random = Random(seed), wander = true, opening = to).status
            assertEquals(to.genre, first.genre)
            assertEquals(to.scene, first.scene)
            assertEquals(to.bpm, first.bpm)
            fun major(key: MusicKey) = (key.tonic + key.scale.relativeMajorOffset).mod(12)
            assertTrue("${from.key} → ${first.key}", (major(first.key) - major(from.key)).mod(12) in setOf(0, 5, 7))
        }
    }

    @Test
    fun `the bridge climbs to the dominant of the next key and then leaves room`() {
        val to = MusicKey(7, Scale.MAJOR)
        val plan = Appreciation.Stream(Genre.ROCK, MusicKey(0), random = Random(1)).bridge(to)
        assertEquals(Appreciation.BLOCK, plan.barCount)
        assertEquals(listOf("Am7", "D7sus4", "D7"), listOf(plan.chordAt(0), plan.chordAt(0, 8), plan.chordAt(1)).map { it.name })
        assertTrue("スネアが刻む", (0 until STEPS_PER_BAR step 2).all { plan.patternAt(0).isOn(Voice.SNARE.ordinal, it) })
        assertTrue("続きは空", (2 until Appreciation.BLOCK).all { plan.patternAt(it).hitCount() == 0 })
    }
}
