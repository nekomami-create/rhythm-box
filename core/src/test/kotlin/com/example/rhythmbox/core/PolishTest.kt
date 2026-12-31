package com.example.rhythmbox.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

class PolishTest {
    private val rate = 44_100

    /** 中央で鳴る [hz] の音を仕上げて、落ち着いたあとの（中央, 左右の差）の大きさを dB で返す。 */
    private fun levels(hz: Double): Pair<Double, Double> {
        val out = FloatArray(rate * CHANNELS) { (0.5 * sin(2 * PI * hz * (it / CHANNELS) / rate)).toFloat() }
        Polish(rate).process(out, 0, rate)
        fun level(pick: (Float, Float) -> Float): Double {
            val sum = (rate / 2 until rate).sumOf { pick(out[it * 2], out[it * 2 + 1]).toDouble().let { v -> v * v } }
            return 20 * log10(sqrt(sum / (rate / 2)) / (0.5 / sqrt(2.0)) + 1e-9)
        }
        return level { l, r -> (l + r) / 2 } to level { l, r -> (l - r) / 2 }
    }

    @Test
    fun `brings out the outline and holds back the very low end`() {
        assertTrue(levels(2400.0).first > 3.5)
        assertTrue(levels(50.0).first in -3.5..-1.0)
        assertTrue(levels(330.0).first in -2.5..-0.5)
    }

    @Test
    fun `low notes stay in the middle and the rest spreads`() {
        assertTrue(levels(60.0).second < -40)
        for (hz in listOf(600.0, 1500.0, 4000.0)) assertTrue("$hz", levels(hz).let { (mid, side) -> side - mid in -9.5..-6.0 })
    }

    @Test
    fun `adding left and right gives back the sound without spreading`() {
        val out = FloatArray(8000).also { it[0] = 1f; it[1] = 1f }
        Polish(rate).process(out, 0, 4000)
        // ばらけた響きは 1.7 ms より後に出る。足せば打ち消し合い、差にだけ残る。
        val late = 150 until 4000
        assertTrue(late.maxOf { abs(out[it * 2] - out[it * 2 + 1]) } > 0.1f)
        assertTrue(late.maxOf { abs(out[it * 2] + out[it * 2 + 1]) } < 0.02f)
    }

    @Test
    fun `a sound on one side does not leak to the other`() {
        val out = FloatArray(8000) { if (it % 2 == 0) sin(it * 0.05f) else 0f }
        Polish(rate).process(out, 0, 4000)
        for (i in 0 until 4000) assertEquals(0f, out[i * 2 + 1], 0f)
    }

    @Test
    fun `the response dies away within the recorded length`() {
        for (r in listOf(44_100, 48_000)) {
            val out = FloatArray(r * CHANNELS).also { it[0] = 1f; it[1] = 1f }
            Polish(r).process(out, 0, r)
            assertTrue((Polish.RESPONSE_SECONDS * r).toInt().let { end -> (end * CHANNELS until out.size).all { abs(out[it]) < 1e-4f } })
        }
    }

    @Test
    fun `the block size does not change the sound`() {
        val whole = FloatArray(4000) { sin(it * 0.07f) }
        val parts = whole.copyOf()
        Polish(rate).process(whole, 0, 2000)
        val polish = Polish(rate)
        var at = 0
        while (at < 2000) minOf(144, 2000 - at).let { polish.process(parts, at, it); at += it }
        assertArrayEquals(whole, parts, 0f)
    }

    @Test
    fun `chip sounds are left alone`() {
        assertTrue(SoundSet.NORMAL.polished)
        assertFalse(SoundSet.CHIP.polished)
    }
}
