package com.example.rhythmbox.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StringSynthTest {
    private val rate = 44_100

    private fun tone(
        sound: StringSound, knobs: StringKnobs = sound.knobs, midi: Int = 52, gate: Double = 0.5, tail: Double = 0.0,
        stretch: Double = 1.0, vibrato: Float = 0f,
    ): FloatArray {
        val base = with(ToneSynth) { timbre(Instrument.LEAD, ToneSynth.LeadVoice.STRING_GUITAR).withVibrato(vibrato) }
        return PlaybackEngine.renderSingleTone(
            Instrument.LEAD, midi, (gate * rate).toLong(), (tail * rate).toInt(), rate,
            base.copy(wave = ToneSynth.Waveform.Strings(sound, knobs, stretch)),
        )
    }

    private fun rms(samples: FloatArray, from: Double, to: Double): Double {
        val a = (from * rate).toInt() * CHANNELS
        val b = (to * rate).toInt() * CHANNELS
        return sqrt((a until b).sumOf { samples[it].toDouble() * samples[it] } / (b - a))
    }

    private fun edge(samples: FloatArray): Double {
        var change = 0.0
        var power = 1e-12
        for (i in CHANNELS until samples.size step CHANNELS) {
            val d = (samples[i] - samples[i - CHANNELS]).toDouble()
            change += d * d
            power += samples[i].toDouble() * samples[i]
        }
        return sqrt(change / power)
    }

    /** [hz] の成分の強さ。 */
    private fun part(samples: FloatArray, hz: Double): Double {
        val count = samples.size / CHANNELS
        var x = 0.0
        var y = 0.0
        for (i in 0 until count) {
            val v = samples[i * CHANNELS] * (0.5 - 0.5 * cos(2 * PI * i / count))
            x += v * cos(2 * PI * hz * i / rate)
            y += v * sin(2 * PI * hz * i / rate)
        }
        return sqrt(x * x + y * y)
    }

    @Test
    fun `どのつまみをどこまで回しても、音は壊れず、離せば消える`() {
        for (sound in StringSound.entries) for (corner in 0 until 64) for (midi in listOf(24, 60, 108)) {
            val knobs = StringKnob.entries.fold(StringKnobs()) { acc, knob -> acc.with(knob, (corner shr knob.ordinal and 1).toFloat()) }
            val out = tone(sound, knobs, midi, gate = 0.12, tail = 0.05)
            assertTrue("$sound $knobs $midi", out.all { it.isFinite() && abs(it) < 1.5f })
        }
        for (sound in StringSound.entries) {
            val out = tone(sound, gate = 0.3, tail = 8.0)
            assertTrue("$sound が鳴らない", rms(out, 0.0, 0.3) > 0.01)
            assertEquals("$sound が消えない", 0.0, rms(out, 8.0, 8.2), 0.0)
        }
    }

    @Test
    fun `どの高さでも、どれだけ硬くしても、音程が合う`() {
        for (sound in StringSound.entries) for (midi in listOf(28, 52, 76, 100)) for (stiff in listOf(0f, 1f)) {
            val out = tone(sound, sound.knobs.copy(stiff = stiff), midi, gate = 1.0)
            val hz = ToneSynth.frequency(midi)
            val best = (-20..20).maxByOrNull { part(out, hz * 2.0.pow(it / 1200.0)) }!!
            assertTrue("$sound $midi $stiff: $best セント", abs(best) <= 2)
        }
    }

    @Test
    fun `つまみは、名前どおりに音を変える`() {
        for (sound in StringSound.entries) {
            fun with(knob: StringKnob, value: Float) = tone(sound, sound.knobs.with(knob, value), gate = 1.0)
            assertTrue("$sound 弾く硬さ", edge(with(StringKnob.PICK, 1f)) > edge(with(StringKnob.PICK, 0f)) * 1.3)
            assertTrue("$sound 弦の新しさ", edge(with(StringKnob.FRESH, 1f)) > edge(with(StringKnob.FRESH, 0f)) * 1.05)
            assertTrue("$sound 弾く場所", edge(with(StringKnob.PLACE, 0f)) > edge(with(StringKnob.PLACE, 1f)) * 1.1)
            fun left(value: Float) = with(StringKnob.RING, value).let { rms(it, 0.6, 0.7) / rms(it, 0.0, 0.05) }
            assertTrue("$sound 余韻", left(1f) > left(0f) * 5)
            for (knob in listOf(StringKnob.STIFF, StringKnob.BODY)) {
                val low = with(knob, 0f)
                val high = with(knob, 1f)
                assertTrue("$sound $knob", low.indices.maxOf { abs(low[it] - high[it]) } > 0.01f)
            }
        }
    }

    @Test
    fun `真ん中を弾くと、2 倍の高さの音が消える`() {
        val sound = StringSound.GUITAR
        fun second(place: Float) = tone(sound, sound.knobs.copy(place = place), gate = 1.0).let {
            part(it, ToneSynth.frequency(52) * 2) / part(it, ToneSynth.frequency(52))
        }
        assertTrue("${second(1f)} ${second(0.5f)}", second(1f) < second(0.5f) / 5)
    }

    @Test
    fun `和音は、低い弦から順にはじく`() {
        fun start(order: Int): Int {
            val voice = StringVoice()
            val shape = StringShape().apply { set(StringSound.GUITAR, StringSound.GUITAR.knobs, rate) }
            voice.start(StringSound.GUITAR, 52, 1f, rate, rate, order = order)
            val out = FloatArray(rate / 2 * CHANNELS)
            voice.render(out, 0, rate / 2, shape, 1f, 1f)
            return out.indexOfFirst { it != 0f } / CHANNELS
        }
        assertEquals(0, start(0))
        assertEquals((3 * 0.011 * rate).toInt(), start(3))
    }

    @Test
    fun `区切り方を変えても、同じ音になる`() {
        fun render(block: Int): FloatArray {
            val voice = StringVoice()
            val shape = StringShape().apply { set(StringSound.KOTO, StringSound.KOTO.knobs, rate) }
            voice.start(StringSound.KOTO, 57, 0.8f, 5_000, rate, order = 1)
            val out = FloatArray(12_000 * CHANNELS)
            var at = 0
            while (at < 12_000) {
                val count = minOf(block, 12_000 - at)
                voice.render(out, at, count, shape, 1f, 1f)
                at += count
            }
            return out
        }
        assertArrayEquals(render(128), render(77), 0f)
    }

    @Test
    fun `音の伸びと揺れが効く`() {
        fun left(stretch: Double) = tone(StringSound.GUITAR, gate = 1.0, stretch = stretch).let { rms(it, 0.7, 0.9) }
        assertTrue(left(4.0) > left(1.0) * 1.5)
        assertTrue(left(0.25) < left(1.0) / 2)
        val still = tone(StringSound.GUITAR, gate = 1.0)
        val moved = tone(StringSound.GUITAR, gate = 1.0, vibrato = 1f)
        assertTrue(still.indices.maxOf { abs(still[it] - moved[it]) } > 0.02f)
        assertTrue("揺らしても雑音が増えない", edge(moved) < edge(still) * 1.2)
    }

    @Test
    fun `弦の曲は、ギターとベースと FM のメロディで鳴る`() {
        val song = Song.newSong("a", "b").withSounds(SoundSet.STRINGS)
        assertEquals(ToneSynth.LeadVoice.FM_EPIANO, song.leadVoice)
        fun wave(instrument: Instrument) = ToneSynth.timbre(instrument, song.leadVoice, song.soundSet, song.fm, song.strings).wave
        assertEquals(StringSound.GUITAR, (wave(Instrument.CHORD) as ToneSynth.Waveform.Strings).sound)
        assertEquals(StringSound.BASS, (wave(Instrument.BASS) as ToneSynth.Waveform.Strings).sound)
        assertEquals(ToneSynth.LeadVoice.VOCAL_SYNTH, SongEditor.withGenreSound(song, Genre.VOCALOID.recipe()).leadVoice)
        assertEquals(ToneSynth.LeadVoice.FM_BRASS, SongEditor.withGenreSound(song, GameScene.DANMAKU.recipe()).leadVoice)
        val koto = song.copy(leadVoice = ToneSynth.LeadVoice.STRING_KOTO)
        assertEquals(koto, SongEditor.withGenreSound(koto, Genre.VOCALOID.recipe().copy(band = null)))
        assertEquals(SoundSet.CHIP, SongEditor.withGenreSound(song, GameScene.BOSS.recipe()).soundSet)
        assertEquals(SoundSet.FM, Song.newSong("a", "b").soundSet)
    }

    @Test
    fun `つまみは曲に保存され、壊れた値は直る`() {
        val knobs = StringSound.BASS.knobs.with(StringKnob.PLACE, 0.1f)
        val song = Song.newSong("a", "b").copy(soundSet = SoundSet.STRINGS, strings = mapOf(StringSound.BASS to knobs))
        val back = SongCodec.decodeSong(SongCodec.encodeSong(song))!!
        assertEquals(SoundSet.STRINGS, back.soundSet)
        assertEquals(knobs, back.strings.of(StringSound.BASS))
        assertEquals(StringSound.HARP.knobs, back.strings.of(StringSound.HARP))
        val broken = SongCodec.decodeSong(SongCodec.encodeSong(song.copy(strings = mapOf(StringSound.KOTO to StringKnobs(place = 7f, body = -2f)))))
        assertNotNull(broken)
        assertEquals(1f, broken!!.strings.of(StringSound.KOTO).place)
        assertEquals(0f, broken.strings.of(StringSound.KOTO).body)
        assertTrue(SongCodec.decodeSong("""{"songs":[{"id":"old","name":"昔の曲"}],"currentId":"old"}""")!!.strings.isEmpty())
    }

    @Test
    fun `書き出した曲でも、つまみが効く`() {
        val song = Song.newSong("a", "b").withSounds(SoundSet.STRINGS).copy(
            arrangement = listOf(ArrangementStep(0, 1)),
            tracks = List(TRACK_COUNT) { TrackSetting(muted = it < DRUM_COUNT) },
        )
        val drums = DrumSynth.renderAll(rate)
        fun render(song: Song) = OfflineRenderer.render(song, PlaybackPlan.arrangement(song), drums, rate)
        val plain = render(song)
        val turned = render(song.copy(strings = mapOf(StringSound.GUITAR to StringSound.GUITAR.knobs.with(StringKnob.PLACE, 0f))))
        assertTrue(plain.maxOf { abs(it) } > 0.05f)
        assertArrayEquals(plain, render(song), 0f)
        assertTrue(plain.indices.maxOf { abs(plain[it] - turned[it]) } > 0.01f)
    }
}
