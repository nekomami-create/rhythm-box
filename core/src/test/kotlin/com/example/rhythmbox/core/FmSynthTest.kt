package com.example.rhythmbox.core

import kotlin.math.abs
import kotlin.math.sqrt
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FmSynthTest {
    private val rate = 44_100

    private fun tone(sound: FmSound, knobs: FmKnobs = sound.knobs, midi: Int = 60, gate: Double = 0.5, tail: Double = 0.0): FloatArray {
        val base = ToneSynth.timbre(Instrument.LEAD, ToneSynth.LeadVoice.FM_BELL)
        return PlaybackEngine.renderSingleTone(
            Instrument.LEAD, midi, (gate * rate).toLong(), (tail * rate).toInt(), rate,
            base.copy(wave = ToneSynth.Waveform.Fm(sound, knobs)),
        )
    }

    private fun rms(samples: FloatArray, from: Double, to: Double): Double {
        val a = (from * rate).toInt() * CHANNELS
        val b = (to * rate).toInt() * CHANNELS
        return sqrt((a until b).sumOf { samples[it].toDouble() * samples[it] } / (b - a))
    }

    /** となりのサンプルとの差の大きさ。音が明るいほど大きい。 */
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

    @Test
    fun `どのつまみをどこまで回しても、音は壊れず、離せば消える`() {
        for (sound in FmSound.entries) for (corner in 0 until 64) for (midi in listOf(28, 60, 96)) {
            val knobs = FmKnob.entries.fold(FmKnobs()) { acc, knob -> acc.with(knob, (corner shr knob.ordinal and 1).toFloat()) }
            val out = tone(sound, knobs, midi, gate = 0.12, tail = 0.05)
            assertTrue("$sound $knobs", out.all { it.isFinite() && abs(it) < 1f })
        }
        for (sound in FmSound.entries) {
            val out = tone(sound, gate = 0.3, tail = 8.0)
            assertTrue("$sound が鳴らない", rms(out, 0.0, 0.3) > 0.01)
            assertEquals("$sound が消えない", 0.0, rms(out, 8.0, 8.2), 0.0)
        }
    }

    @Test
    fun `明るさは音を明るくし、アタックは立ち上がりを遅くし、余韻は長くする`() {
        for (sound in FmSound.entries) {
            fun with(knob: FmKnob, value: Float) = tone(sound, sound.knobs.with(knob, value), midi = 48, gate = 1.0)
            assertTrue("$sound 明るさ", edge(with(FmKnob.BRIGHT, 1f)) > edge(with(FmKnob.BRIGHT, 0f)) * 1.3)
            fun opening(value: Float) = with(FmKnob.ATTACK, value).let { rms(it, 0.0, 0.05) / rms(it, 0.6, 0.7) }
            assertTrue("$sound アタック", opening(1f) < opening(0f) / 2)
            fun ending(value: Float) = with(FmKnob.RING, value).let { rms(it, 0.8, 1.0) / rms(it, 0.05, 0.1) }
            assertTrue("$sound 余韻", ending(1f) > ending(0f) * 1.3)
        }
    }

    /** 鳴っている高さの成分の強さ（dB）を、0.02 秒ごとに測ったもの。 */
    private fun core(samples: FloatArray, midi: Int): List<Double> {
        val turn = 2 * Math.PI * ToneSynth.frequency(midi) / rate
        val window = (rate * 0.1).toInt()
        return (0..samples.size / CHANNELS - window step rate / 50).map { start ->
            var a = 0.0
            var b = 0.0
            for (i in 0 until window) {
                val weight = 0.5 - 0.5 * kotlin.math.cos(2 * Math.PI * i / window)
                a += samples[(start + i) * CHANNELS] * weight * kotlin.math.cos(turn * (start + i))
                b += samples[(start + i) * CHANNELS] * weight * kotlin.math.sin(turn * (start + i))
            }
            10 * kotlin.math.log10(a * a + b * b + 1e-12)
        }
    }

    @Test
    fun `伸ばしているあいだに、音の芯が抜けてうねらない`() {
        for ((sound, notes) in listOf(
            FmSound.EPIANO to listOf(48, 55, 64, 76), FmSound.BASS to listOf(33, 36, 40, 45), FmSound.BRASS to listOf(60, 67, 76),
        )) for (midi in notes) {
            val strength = core(tone(sound, midi = midi, gate = 2.2), midi)
            // いったん弱まってから、どれだけ盛り返したか。
            var lowest = strength.first()
            val swell = strength.maxOf { now -> lowest = minOf(lowest, now); now - lowest }
            assertTrue("$sound $midi が ${swell} dB うねる", swell < 6.0)
        }
    }

    @Test
    fun `金属感と荒さとゆれも、音を変える`() {
        for (sound in FmSound.entries) for (knob in listOf(FmKnob.METAL, FmKnob.ROUGH, FmKnob.WOBBLE)) {
            val low = tone(sound, sound.knobs.with(knob, 0f))
            val high = tone(sound, sound.knobs.with(knob, 1f))
            val apart = low.indices.sumOf { (low[it] - high[it]).toDouble().let { d -> d * d } }
            assertTrue("$sound ${knob.label}", apart > low.sumOf { it.toDouble() * it } * 0.05)
        }
    }

    @Test
    fun `音の伸びは、FM 音源でも余韻を変える`() {
        val base = ToneSynth.timbre(Instrument.CHORD, set = SoundSet.FM)
        fun ending(hold: Float): Double {
            val timbre = with(ToneSynth) { base.withHold(hold) }
            val out = PlaybackEngine.renderSingleTone(Instrument.CHORD, 60, rate.toLong(), 0, rate, timbre)
            return rms(out, 0.9, 1.0)
        }
        assertTrue(ending(0f) < ending(0.5f) && ending(0.5f) < ending(1f))
    }

    @Test
    fun `高速アルペジオは、FM 音源でも高さを回す`() {
        val plain = FmVoice()
        val rolled = FmVoice()
        val shape = FmShape().apply { set(FmKnobs()) }
        val a = FloatArray(rate / 2 * CHANNELS)
        val b = FloatArray(a.size)
        plain.start(FmSound.EPIANO, 60, 1f, rate, rate)
        rolled.start(FmSound.EPIANO, 60, 1f, rate, rate, arpeggio = intArrayOf(0, 12, 24))
        plain.render(a, 0, rate / 2, shape, 1f, 1f)
        rolled.render(b, 0, rate / 2, shape, 1f, 1f)
        fun crossings(x: FloatArray) = (CHANNELS until x.size step CHANNELS).count { x[it] >= 0 && x[it - CHANNELS] < 0 }
        assertTrue(crossings(b) > crossings(a) * 1.8)
    }

    @Test
    fun `小分けに描いても、まとめて描いても同じ音`() {
        val shape = FmShape().apply { set(FmSound.BRASS.knobs) }
        fun render(block: Int): FloatArray {
            val out = FloatArray(9_000 * CHANNELS)
            val voice = FmVoice()
            voice.start(FmSound.BRASS, 57, 0.8f, 5_000, rate, clock = 1.7)
            for (from in 0 until 9_000 step block) voice.render(out, from, minOf(block, 9_000 - from), shape, 1f, 0.5f)
            return out
        }
        assertArrayEquals(render(9_000), render(128), 0f)
        assertArrayEquals(render(9_000), render(77), 0f)
    }

    @Test
    fun `新しい曲は FM 音源で、音を書いていない昔の曲は標準のまま`() {
        assertEquals(SoundSet.FM, Song.newSong("a", "b").soundSet)
        assertEquals(ToneSynth.LeadVoice.FM_EPIANO, Song.newSong("a", "b").leadVoice)
        val old = SongCodec.decodeSong("""{"songs":[{"id":"a","name":"b"}],"currentId":"a"}""")!!
        assertEquals(SoundSet.NORMAL, old.soundSet)
        assertEquals(ToneSynth.LeadVoice.SQUARE, old.leadVoice)
        assertTrue(old.fm.isEmpty())
    }

    @Test
    fun `つまみの位置は曲と一緒に残り、壊れた値は直る`() {
        val knobs = FmSound.BASS.knobs.with(FmKnob.ROUGH, 0.9f)
        val song = Song.newSong("a", "b").copy(fm = mapOf(FmSound.BASS to knobs))
        val back = SongCodec.decodeSong(SongCodec.encodeSong(song))!!
        assertEquals(knobs, back.fm.of(FmSound.BASS))
        assertEquals(FmSound.BELL.knobs, back.fm.of(FmSound.BELL))
        val broken = SongCodec.decodeSong(SongCodec.encodeSong(song.copy(fm = mapOf(FmSound.BELL to FmKnobs(bright = 7f, ring = -2f)))))
        assertNotNull(broken)
        assertEquals(1f, broken!!.fm.of(FmSound.BELL).bright)
        assertEquals(0f, broken.fm.of(FmSound.BELL).ring)
    }

    @Test
    fun `曲のつまみは、書き出しの音に効く`() {
        val song = Song.newSong("a", "b").copy(
            arrangement = listOf(ArrangementStep(0, 1)),
            tracks = List(TRACK_COUNT) { TrackSetting(muted = it < DRUM_COUNT) },
        )
        val drums = DrumSynth.renderAll(rate)
        fun render(song: Song) = OfflineRenderer.render(song, PlaybackPlan.arrangement(song), drums, rate)
        val turned = song.copy(fm = mapOf(FmSound.EPIANO to FmSound.EPIANO.knobs.with(FmKnob.BRIGHT, 1f)))
        assertTrue(edge(render(turned)) > edge(render(song)))
        assertArrayEquals(render(song), render(song), 0f)
    }

    @Test
    fun `ジャンルを当てると、FM 音源の曲はリードもジャンルに合う`() {
        val song = Song.newSong("a", "b")
        assertEquals(ToneSynth.LeadVoice.VOCAL_SYNTH, SongEditor.withGenreSound(song, Genre.VOCALOID.recipe()).leadVoice)
        assertEquals(ToneSynth.LeadVoice.FM_BRASS, SongEditor.withGenreSound(song, GameScene.DANMAKU.recipe()).leadVoice)
        for (genre in Genre.entries) assertNotEquals("${genre.label}のメロディはベルにしない", ToneSynth.LeadVoice.FM_BELL, genre.recipe().fmLead)
        assertEquals(ToneSynth.LeadVoice.FM_EPIANO, SongEditor.withGenreSound(song, Genre.BALLAD.recipe()).leadVoice)
        val own = song.copy(leadVoice = ToneSynth.LeadVoice.FLUTE)
        assertEquals(own, SongEditor.withGenreSound(own, Genre.VOCALOID.recipe().copy(band = null)))
        for (genre in Genre.entries) assertEquals(genre.chip, genre.recipe().soundSet == SoundSet.CHIP)
    }
}
