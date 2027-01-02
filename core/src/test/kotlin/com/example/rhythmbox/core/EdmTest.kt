package com.example.rhythmbox.core

import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EdmTest {
    private val rate = 44_100
    private val triad = intArrayOf(0, 4, 7)

    private fun play(sound: EdmSound, velocity: Float, seconds: Double, hold: Double, knobs: EdmKnobs = sound.knobs): FloatArray {
        val out = FloatArray((seconds * rate).toInt() * CHANNELS)
        val voice = EdmVoice()
        val chord = if (sound == EdmSound.CHORD) triad else null
        voice.start(sound, if (sound == EdmSound.BASS) 33 else 69, velocity, (hold * rate).toInt(), rate, offsets = chord, shape = EdmShape().apply { set(knobs) })
        var at = 0
        while (at < out.size / CHANNELS && voice.sounding) {
            val count = minOf(128, out.size / CHANNELS - at)
            voice.render(out, at, count, 1f, 1f)
            at += count
        }
        return out
    }

    private fun loud(x: FloatArray, from: Double, to: Double): Double {
        val range = (from * rate).toInt() * CHANNELS until (to * rate).toInt() * CHANNELS
        return sqrt(range.sumOf { x[it].toDouble() * x[it] } / range.count())
    }

    /** 隣の標本との差の大きさ。高い音が多いほど大きい。 */
    private fun edge(x: FloatArray, from: Double, to: Double): Double {
        val range = (from * rate).toInt() * CHANNELS until (to * rate).toInt() * CHANNELS
        return sqrt(range.sumOf { val d = (x[it + CHANNELS] - x[it]).toDouble(); d * d } / range.count()) / loud(x, from, to)
    }

    private fun song(seed: Int = 1, bars: Int = 64, from: Song = Song.newSong("s", "t", 0L)) =
        Genre.DANCE.recipe().let { SongBuilder.build(SongEditor.withGenreSound(from, it), it, MusicKey(9, Scale.NATURAL_MINOR), bars, Random(seed)) }

    // --- 音 -------------------------------------------------------------------

    @Test
    fun `つまみをどこへ回しても、鳴って、止まり、大きくなりすぎない`() {
        for (sound in EdmSound.entries) for (bright in listOf(0f, 1f)) for (wide in listOf(0f, 1f)) for (length in listOf(0f, 1f)) for (velocity in listOf(0.1f, 0.5f, 1f)) {
            val name = "$sound $bright $wide $length $velocity"
            // いちばん長くしたときだけ、長く待つ。
            val seconds = if (length == 1f) 8.0 else 2.0
            val x = play(sound, velocity, seconds, 0.3, EdmKnobs(bright, wide, length))
            assertTrue(name, x.all { it.isFinite() && abs(it) < 1.3f })
            assertTrue("$name が鳴らない", loud(x, 0.0, 0.2) > 0.001)
            assertTrue("$name が止まらない", loud(x, seconds - 0.2, seconds) < 0.001)
        }
    }

    @Test
    fun `明るさは音の明るさ、長さは音の長さを変える`() {
        for (sound in EdmSound.entries) {
            val dull = play(sound, 1f, 0.5, 0.3, sound.knobs.with(EdmKnob.BRIGHT, 0.1f))
            val clear = play(sound, 1f, 0.5, 0.3, sound.knobs.with(EdmKnob.BRIGHT, 0.9f))
            assertTrue("$sound", edge(clear, 0.0, 0.2) > edge(dull, 0.0, 0.2) * 1.2)
            val short = play(sound, 1f, 1.0, 0.3, sound.knobs.with(EdmKnob.LENGTH, 0f))
            val long = play(sound, 1f, 1.0, 0.3, sound.knobs.with(EdmKnob.LENGTH, 1f))
            assertTrue("$sound", loud(long, 0.15, 0.6) > loud(short, 0.15, 0.6) * 1.5)
        }
    }

    @Test
    fun `和音は左右に広がり、ベースは真ん中で鳴る`() {
        fun apart(x: FloatArray) = (0 until x.size / 2).maxOf { abs(x[it * 2] - x[it * 2 + 1]) }
        assertTrue(apart(play(EdmSound.CHORD, 1f, 0.4, 0.3)) > 0.03f)
        assertEquals(0f, apart(play(EdmSound.BASS, 1f, 0.4, 0.3)), 0f)
    }

    @Test
    fun `静かに弾く刻みは、4 小節かけて明るくなる`() {
        fun at(bar: Int) = edge(play(EdmSound.CHORD, EdmBand.strength(Pattern.Level.GHOST, bar, 0, true), 0.3, 0.2), 0.0, 0.1)
        val bars = (0..3).map(::at)
        assertEquals(bars.sorted(), bars)
        assertTrue("$bars", bars[3] > bars[0] * 1.5)
    }

    @Test
    fun `キックのたびに引っ込み、次のキックまでに戻る`() {
        val pump = EdmPump(rate)
        pump.advance(1000)
        assertEquals(0f, pump.duck[999], 0f)
        pump.kick(0.5)
        pump.advance((rate * 0.5).toInt())
        assertTrue(pump.duck[(rate * 0.01).toInt()] > 0.85f)
        assertTrue(pump.duck[(rate * 0.15).toInt()] in 0.2f..0.8f)
        assertTrue(pump.duck[(rate * 0.45).toInt()] < 0.01f)
    }

    @Test
    fun `こだまと響きは、いつか消える`() {
        val channel = EdmChannel(rate)
        channel.set(0f, 1f, 1f)
        channel.follow(0.5)
        val pump = EdmPump(rate).apply { advance(512) }
        val dry = FloatArray(512 * CHANNELS) { 0.3f }
        val out = FloatArray(512 * CHANNELS)
        channel.process(dry, out, 0, 512, pump)
        dry.fill(0f)
        var blocks = 0
        while (channel.sounding) {
            channel.process(dry, out, 0, 512, pump)
            assertTrue("止まらない", ++blocks < 40 * rate / 512)
        }
        assertTrue("すぐ消えた", blocks > rate / 512)
    }

    // --- ドラム ---------------------------------------------------------------

    @Test
    fun `ドラムの音は、どれも鳴って、終わりは静か`() {
        val kit = EdmKit.samples(rate)
        assertEquals(EdmKit.size, kit.size)
        for ((index, x) in kit.withIndex()) {
            assertTrue("$index ${x.maxOf { abs(it) }}", x.all { it.isFinite() } && x.maxOf { abs(it) } in 0.002f..1.3f)
            assertTrue("$index の終わりが切れている", x.takeLast(20).all { abs(it) < 0.02f })
            assertTrue(EdmKit.rowOf(index) in 0 until DRUM_COUNT)
        }
        for (voice in 0 until DRUM_COUNT) for (level in Pattern.Level.entries) for (bar in 0..8) for (step in 0 until STEPS_PER_BAR) {
            assertTrue(EdmKit.soundAt(voice, level, bar, step) in 0 until EdmKit.size)
        }
    }

    // --- 弾き方 ---------------------------------------------------------------

    @Test
    fun `静かに始まり、溜めて、盛り上がりで落とす`() {
        for (seed in 1..10) {
            val song = song(seed)
            assertEquals(listOf(SoundSet.EDM, DrumKit.EDM, ToneSynth.LeadVoice.EDM_LEAD), listOf(song.soundSet, song.drumKit, song.leadVoice))
            val plan = PlaybackPlan.arrangement(song)
            val kicks = (0 until plan.barCount).map { bar -> (0 until STEPS_PER_BAR).count { plan.patternAt(bar).isOn(Voice.KICK.ordinal, it) } }
            val first = kicks.indexOfFirst { it == 4 }
            assertTrue("$kicks", first >= 4)
            // 落とす直前の 1 拍は、何も鳴らない。
            val drop = (1 until plan.barCount).first { bar -> plan.patternAt(bar).isOn(ROW_BASS, 0) }
            val before = plan.patternAt(drop - 1)
            for (row in 0 until STEP_ROW_COUNT) for (step in 12 until STEPS_PER_BAR) assertTrue(!before.isOn(row, step))
            for (step in 12 until STEPS_PER_BAR) assertTrue(!Pattern.isNote(before.leadAt(plan.patternBarAt(drop - 1), step)))
            assertEquals("シンバル", EdmKit.nameOf(Voice.OPEN_HAT.ordinal, plan.patternAt(drop).levelAt(Voice.OPEN_HAT.ordinal, 0)))
            assertEquals(4, kicks[drop])
        }
    }

    @Test
    fun `短い曲にも、盛り上がりが入る`() {
        for (bars in 4..24 step 4) {
            val plan = PlaybackPlan.arrangement(song(bars = bars))
            assertEquals(bars, plan.barCount)
            assertTrue("$bars", (0 until bars).any { plan.patternAt(it).isOn(ROW_BASS, 0) && plan.patternAt(it).isOn(Voice.KICK.ordinal, 0) })
        }
    }

    @Test
    fun `パターン 1 つだけ作ると、盛り上がりになる`() {
        val recipe = Genre.DANCE.recipe()
        val made = SongEditor.withGenre(Song.newSong("s", "t", 0L), 0, recipe, GenreOptions(), MusicKey(0, Scale.MAJOR), Random(1))
        assertEquals(SoundSet.EDM, made.soundSet)
        assertTrue(listOf(0, 4, 8, 12).all { made.pattern(0).isOn(Voice.KICK.ordinal, it) })
        assertTrue(made.pattern(0).leadGhosts.all { it == 0 })
        val quiet = SongEditor.withGenre(Song.newSong("s", "t", 0L), 0, recipe, GenreOptions(sound = false), MusicKey(0, Scale.MAJOR), Random(1))
        assertTrue((0 until STEPS_PER_BAR).none { quiet.pattern(0).levelAt(Voice.SNARE.ordinal, it) == Pattern.Level.GHOST && quiet.pattern(0).isOn(Voice.SNARE.ordinal, it) })
    }

    @Test
    fun `ほかのジャンルに替えると、ふつうの音に戻る`() {
        val plain = Genre.BALLAD.recipe().copy(band = null)
        val next = SongEditor.withGenreSound(song(), plain)
        assertEquals(Triple(SoundSet.FM, DrumKit.NORMAL, plain.fmLead), Triple(next.soundSet, next.drumKit, next.leadVoice))
        val rock = SongEditor.withGenreSound(song(), Genre.ROCK.recipe())
        assertEquals(Triple(SoundSet.GUITAR, DrumKit.LIVE, ToneSynth.LeadVoice.ROCK_GUITAR), Triple(rock.soundSet, rock.drumKit, rock.leadVoice))
    }

    @Test
    fun `鑑賞モードも、静か、溜め、盛り上がり、もっと盛り上がりの順に進む`() {
        val stream = Appreciation.Stream(Genre.DANCE, null, random = Random(3))
        val statuses = mutableListOf(stream.status)
        repeat(8) { stream.grow(); statuses += stream.status }
        val plan = stream.plan()
        fun kicks(bar: Int) = (0 until STEPS_PER_BAR).count { plan.patternAt(bar).isOn(Voice.KICK.ordinal, it) }
        for (phrase in 0..1) {
            assertEquals(listOf(0, 4, 4, 4), (0..3).map { kicks((phrase * 4 + it) * Appreciation.BLOCK) })
            val topBlock = phrase * 4 + 3
            val top = plan.patternAt(topBlock * Appreciation.BLOCK)
            if (statuses[topBlock].section == SongBuilder.Section.C_MELODY) {
                assertNotEquals(null, EdmBand.arpeggio(top, 1, listOf(57, 60, 64)))
            } else {
                assertEquals(SongBuilder.Section.CHORUS, statuses[topBlock].section)
                assertEquals(null, EdmBand.arpeggio(top, 1, listOf(57, 60, 64)))
            }
            assertEquals(null, EdmBand.arpeggio(plan.patternAt((phrase * 4 + 2) * Appreciation.BLOCK), 1, listOf(57, 60, 64)))
        }
    }

    // --- 保存と書き出し -------------------------------------------------------

    @Test
    fun `つまみの位置は保存され、壊れた値は範囲に収まる`() {
        val song = song().copy(edm = mapOf(EdmSound.BASS to EdmKnobs(bright = 0.9f, echo = 0.3f)))
        val back = SongCodec.decodeSong(SongCodec.encodeSong(song))!!
        assertEquals(song.edm, back.edm)
        assertEquals(listOf(song.soundSet, song.drumKit, song.leadVoice), listOf(back.soundSet, back.drumKit, back.leadVoice))
        val broken = SongCodec.decodeSong(SongCodec.encodeSong(song.copy(edm = mapOf(EdmSound.LEAD to EdmKnobs(wide = 9f, room = -1f)))))!!
        assertEquals(1f to 0f, broken.edm.of(EdmSound.LEAD).let { it.wide to it.room })
    }

    @Test
    fun `書き出した曲は、つまみの位置どおりに鳴り、うねる`() {
        val song = song(bars = 8)
        val plan = PlaybackPlan.arrangement(song)
        val drums = DrumSynth.renderAll(rate)
        fun render(s: Song) = OfflineRenderer.render(s.copy(tracks = s.tracks.mapIndexed { i, t -> t.copy(muted = i != ROW_CHORD) }), plan, drums, rate)
        val x = render(song)
        assertTrue(x.all { it.isFinite() && abs(it) <= 1f })
        val beat = 60.0 / song.bpm
        val drop = 4 * 4 * beat
        assertTrue(loud(x, drop, drop + 4 * beat) > 0.02)
        val steady = render(song.copy(edm = mapOf(EdmSound.CHORD to EdmSound.CHORD.knobs.copy(pump = 0f))))
        // キックの直後だけ、引っ込む。
        fun ratio(from: Double) = loud(x, from, from + 0.04) / loud(steady, from, from + 0.04)
        assertTrue("${ratio(drop + 0.01)}", ratio(drop + 0.01) < 0.4)
        assertTrue("${ratio(drop + beat * 0.9)}", ratio(drop + beat * 0.9) > 0.85)
    }

    @Test
    fun `MIDI にも、せり上がる風の音を除いて書き出せる`() {
        val song = song(bars = 16)
        val bytes = MidiExporter.export(song, PlaybackPlan.arrangement(song))
        assertEquals("MThd", String(bytes, 0, 4, Charsets.US_ASCII))
        assertTrue(bytes.size > 2000)
    }
}
