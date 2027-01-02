package com.example.rhythmbox.core

import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 「打ち込み」（[DigitalBand]）と「J-POP」（[PopBand]）。 */
class BandTest {
    private val rate = 44_100
    private val key = MusicKey(0, Scale.MAJOR)

    private fun song(genre: Genre, seed: Int = 1, bars: Int = 64) =
        genre.recipe().let { SongBuilder.build(SongEditor.withGenreSound(Song.newSong("s", "t", 0L), it), it, key, bars, Random(seed)) }

    private fun Pattern.count(bar: Int, row: Int, level: Pattern.Level? = null) =
        at(bar).let { now -> (0 until STEPS_PER_BAR).count { now.isOn(row, it) && (level == null || now.levelAt(row, it) == level) } }

    private fun added(song: Song, pattern: Pattern, bar: Int) =
        (0 until STEPS_PER_BAR).map { Accompaniment.added(song.soundSet, pattern.at(bar), it, listOf(60, 64, 67)) }

    private fun energy(x: FloatArray, channel: Int) = sqrt((channel until x.size step CHANNELS).sumOf { x[it].toDouble() * x[it] })

    @Test
    fun `どちらのジャンルも、専用の音になる`() {
        val digital = song(Genre.DIGITAL)
        assertEquals(Triple(SoundSet.DIGITAL, DrumKit.EDM, ToneSynth.LeadVoice.EDM_LEAD), Triple(digital.soundSet, digital.drumKit, digital.leadVoice))
        val pop = song(Genre.JPOP)
        assertEquals(Triple(SoundSet.POP, DrumKit.LIVE, ToneSynth.LeadVoice.FM_EPIANO), Triple(pop.soundSet, pop.drumKit, pop.leadVoice))
        for (old in listOf(digital, pop)) {
            val next = SongEditor.withGenreSound(old, Genre.CITY_POP.recipe())
            assertEquals(Triple(SoundSet.FM, DrumKit.NORMAL, Genre.CITY_POP.recipe().fmLead), Triple(next.soundSet, next.drumKit, next.leadVoice))
        }
        for (old in listOf(digital, pop)) assertEquals(old, SongCodec.decodeSong(SongCodec.encodeSong(old)))
    }

    @Test
    fun `打ち込みは、光る音が A メロとサビで回り、B メロで止まる`() {
        for (seed in 0 until 20) {
            val made = song(Genre.DIGITAL, seed)
            fun sparks(pattern: Int) = (0 until SongBuilder.BLOCK).sumOf { bar -> added(made, made.pattern(pattern), bar).sumOf { it.size } }
            assertEquals(List(4) { if (it == 1) 0 else 64 }, List(4, ::sparks))
            // 左右に 1 つおき。強さの小数第 2 位が、偶数なら右、奇数なら左。
            val sides = added(made, made.pattern(2), 0).map { Math.round(it.single().velocity * 100) % 2 }
            assertEquals(List(STEPS_PER_BAR) { it % 2 }, sides)
            assertTrue(added(made, made.pattern(2), 0).all { it.single().midi in 72..96 })
            // ベースはサビで細かくなり、1 オクターブ跳ねる。
            assertTrue(made.pattern(2).count(0, ROW_BASS) >= 12 && made.pattern(2).count(0, ROW_BASS, Pattern.Level.ACCENT) >= 4)
            assertTrue(made.pattern(0).count(0, ROW_BASS) <= 8)
            // サビの手前で、全員が一瞬止まる。
            assertTrue((0 until STEP_ROW_COUNT).all { row -> (14..15).none { made.pattern(1).at(3).isOn(row, it) } })
        }
    }

    @Test
    fun `打ち込みのサビは、調が短 3 度上がり、次の幕で戻る`() {
        for (seed in 0 until 12) {
            val stream = Appreciation.Stream(Genre.DIGITAL, key, random = Random(seed))
            val home = stream.status.key
            repeat(4) { stream.grow() }
            val scale = home.lifted(3).diatonicChords().map { it.root }
            val own = stream.plan().changes.filter { it.bar / Appreciation.BLOCK == 2 }
            assertTrue("$seed", own.count { it.chord.root in scale } * 2 > own.size)
        }
        assertEquals(MusicKey(1, Scale.NATURAL_MINOR), MusicKey(10, Scale.NATURAL_MINOR).lifted(3))
        assertEquals(listOf(Genre.DIGITAL), Genre.entries.filter { it.recipe().lift != 0 })
    }

    @Test
    fun `J-POP は A メロで音を減らし、サビの手前で止まり、サビは 4 つ打ちになる`() {
        for (seed in 0 until 20) {
            val made = song(Genre.JPOP, seed)
            fun notes(pattern: Int) = (0 until STEP_ROW_COUNT).sumOf { made.pattern(pattern).count(1, it) }
            assertTrue(notes(0) * 1.5 < notes(2))
            assertTrue((0 until STEP_ROW_COUNT).all { row -> (12..15).none { made.pattern(1).at(3).isOn(row, it) } })
            for (bar in 0 until SongBuilder.BLOCK) {
                assertTrue(listOf(0, 4, 8, 12).all { made.pattern(2).at(bar).isOn(Voice.KICK.ordinal, it) })
                assertTrue(made.pattern(2).count(bar, ROW_CHORD, Pattern.Level.GHOST) >= 2)
                assertTrue(made.pattern(2).count(bar, ROW_CHORD, Pattern.Level.ACCENT) >= 1)
            }
            // ピアノは、強く弾いたところにだけ、和音ごと重なる。
            val sizes = added(made, made.pattern(2), 0).map { it.size }
            assertEquals(List(STEPS_PER_BAR) { if (made.pattern(2).at(0).run { isOn(ROW_CHORD, it) && levelAt(ROW_CHORD, it) == Pattern.Level.ACCENT }) 3 else 0 }, sizes)
        }
    }

    @Test
    fun `コードの変わり目は、必ず鳴らす`() {
        for (genre in listOf(Genre.DIGITAL, Genre.JPOP)) for (seed in 0 until 30) {
            val plan = Appreciation.Stream(genre, null, random = Random(seed)).also { stream -> repeat(8) { stream.grow() } }.plan()
            val silent = plan.changes.filterNot { plan.patternAt(it.bar).isOn(ROW_CHORD, it.step) }
            // 止まっているところで変わるコードだけは、鳴らない。
            assertTrue("$genre $seed $silent", silent.all { it.bar % 16 == 7 && it.step >= 12 })
            for (change in plan.changes - silent.toSet()) {
                assertTrue("$genre $seed", plan.patternAt(change.bar).levelAt(ROW_CHORD, change.step) != Pattern.Level.GHOST || genre == Genre.DIGITAL)
            }
        }
    }

    @Test
    fun `強く弾いたベースは 1 オクターブ跳ね、ほかの音源では大きくなる`() {
        assertEquals(12 to 1f, Bassline.hit(SoundSet.DIGITAL, Pattern.Level.ACCENT))
        assertEquals(12, Bassline.hit(SoundSet.POP, Pattern.Level.ACCENT).first)
        assertEquals(0 to Pattern.Level.ACCENT.gain, Bassline.hit(SoundSet.FM, Pattern.Level.ACCENT))
        fun crossings(midi: Int): Int {
            val out = FloatArray(rate / 2 * CHANNELS)
            EdmVoice().apply { start(EdmSound.BASS, midi, 1f, rate / 2, rate) }.render(out, 0, rate / 2, 1f, 1f)
            return (1 until rate / 2).count { out[it * 2 - 2] < 0 && out[it * 2] >= 0 }
        }
        assertTrue(crossings(57) > crossings(45) * 1.6)
    }

    @Test
    fun `標準のドラムは、少しずつ作っても同じ音になる`() {
        for (kit in listOf(DrumKit.NORMAL, DrumKit.CHIP)) for (voice in Voice.entries) {
            val steps = DrumSynth.making(voice, rate, kit).toList()
            assertTrue("$kit $voice", DrumSynth.render(voice, rate, kit).contentEquals(steps.last()))
            assertTrue("$kit $voice", steps.dropLast(1).all { it == null })
            if (kit == DrumKit.NORMAL && voice == Voice.OPEN_HAT) assertTrue(steps.size > 10)
        }
    }

    @Test
    fun `光る音は、左右どちらかに寄って鳴り、すぐ消える`() {
        fun ring(velocity: Float): FloatArray {
            val out = FloatArray(rate * 3 * CHANNELS)
            val voice = EdmVoice().apply { start(EdmSound.PLUCK, 84, velocity, rate / 10, rate) }
            voice.render(out, 0, rate * 3, 1f, 1f)
            assertTrue(!voice.sounding)
            assertTrue(out.all { it.isFinite() && abs(it) < 0.6f })
            return out
        }
        val right = ring(1.36f)
        val left = ring(1.37f)
        assertTrue(energy(right, 1) > energy(right, 0) * 2)
        assertTrue(energy(left, 0) > energy(left, 1) * 2)
    }

    @Test
    fun `押さえて切るコードは短く、ほかの音源では変わらない`() {
        assertTrue(PlaybackEngine.chordFrames(SoundSet.POP, Pattern.Level.GHOST, 9000, rate) < 2000)
        assertEquals(9000L, PlaybackEngine.chordFrames(SoundSet.POP, Pattern.Level.NORMAL, 9000, rate))
        assertEquals(9000L, PlaybackEngine.chordFrames(SoundSet.STRINGS, Pattern.Level.GHOST, 9000, rate))
    }

    @Test
    fun `書き出した曲は、音が割れず、MIDI にもできる`() {
        val drums = DrumSynth.renderAll(rate)
        for (genre in listOf(Genre.DIGITAL, Genre.JPOP)) {
            val made = song(genre, bars = 12)
            val x = OfflineRenderer.render(made, PlaybackPlan.arrangement(made), drums, rate)
            assertTrue(x.all { it.isFinite() && abs(it) <= 1f })
            assertTrue(MidiExporter.export(made, PlaybackPlan.arrangement(made)).size > 1000)
        }
    }

    // --- 鑑賞モードの置き方 -----------------------------------------------------

    @Test
    fun `鑑賞モードは、低い音と拍の芯を真ん中に残して、ほかを左右に散らす`() {
        val pans = Appreciation.PANS
        assertEquals(TRACK_COUNT, pans.size)
        for (track in listOf(Voice.KICK.ordinal, Voice.SNARE.ordinal, Instrument.BASS.trackIndex)) assertEquals(0f, pans[track])
        assertEquals(TRACK_COUNT - 3, pans.count { it != 0f })
        assertNotEquals(pans[Instrument.CHORD.trackIndex] > 0, pans[Instrument.LEAD.trackIndex] > 0)
        val drums = DrumSynth.renderAll(rate)
        for (genre in Genre.entries) {
            val made = genre.recipe().let { SongBuilder.build(SongEditor.withGenreSound(Song.newSong("s", "t", 0L), it), it, key, 24, Random(3)) }
            val spread = made.copy(tracks = made.tracks.mapIndexed { i, t -> t.copy(pan = pans[i]) })
            val x = OfflineRenderer.render(spread, PlaybackPlan.arrangement(spread), drums, rate)
            // 片側だけが重くならない。
            assertTrue("$genre ${energy(x, 0) / energy(x, 1)}", energy(x, 0) / energy(x, 1) in 0.8..1.25)
        }
    }
}
