package com.example.rhythmbox.core

import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.sqrt
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** ロックの音（歪んだギターと生ドラム）と、弾き方。 */
class RockTest {
    private val rate = 44_100
    private val shape = FmShape().also { it.set(FmSound.BASS.knobs) }

    private fun play(
        sound: GuitarSound, midi: Int, seconds: Double, velocity: Float = 1f, offsets: IntArray? = null, hold: Double = seconds,
    ): FloatArray {
        val out = FloatArray((seconds * rate).toInt() * CHANNELS)
        val voice = GuitarVoice()
        voice.start(sound, midi, velocity, (hold * rate).toInt(), rate, offsets = offsets)
        voice.render(out, 0, out.size / CHANNELS, shape, 1f, 1f)
        return out
    }

    private fun loud(x: FloatArray, from: Double, until: Double): Double {
        val range = (from * rate).toInt() * CHANNELS until (until * rate).toInt() * CHANNELS
        return sqrt(range.sumOf { x[it].toDouble() * x[it] } / range.count())
    }

    /** 同じ形が繰り返す長さから、音の高さを測る。 */
    private fun pitch(x: FloatArray, near: Double): Double {
        val at = rate / 4
        val frames = 8_000
        fun match(lag: Int) = (0 until frames).sumOf { x[(at + it) * 2].toDouble() * x[(at + it + lag) * 2] }
        // 何周期か先まで比べて、細かく測る。
        val turns = 8
        val centre = rate / near * turns
        val best = ((centre * 0.985).toInt()..(centre * 1.015).toInt()).maxBy(::match)
        val (a, b, c) = Triple(match(best - 1), match(best), match(best + 1))
        return rate * turns / (best + (a - c) / (2 * (a - 2 * b + c)))
    }

    private val power = intArrayOf(0, 7, 12)

    @Test
    fun `ギターの音の高さは、楽譜どおり`() {
        for (midi in listOf(52, 64, 76, 88)) {
            val wanted = ToneSynth.frequency(midi)
            val cents = 1200 * log2(pitch(play(GuitarSound.LEAD, midi, 1.0), wanted) / wanted)
            assertTrue("$midi が $cents セントずれている", abs(cents) < 6)
        }
    }

    @Test
    fun `弱く弾くと、弦を押さえた短い音になる`() {
        val open = play(GuitarSound.POWER, 45, 0.6, 1f, power)
        val muted = play(GuitarSound.POWER, 45, 0.6, Pattern.Level.GHOST.gain, power)
        assertTrue(loud(muted, 0.0, 0.05) > loud(open, 0.0, 0.05) * 0.4)
        assertTrue(loud(muted, 0.4, 0.55) < loud(open, 0.4, 0.55) * 0.1)
    }

    @Test
    fun `伴奏は左右に分かれ、メロディは真ん中で鳴る`() {
        fun apart(x: FloatArray) = (0 until x.size / 2).maxOf { abs(x[it * 2] - x[it * 2 + 1]) }
        assertTrue(apart(play(GuitarSound.POWER, 45, 0.3, 1f, power)) > 0.05f)
        assertEquals(0f, apart(play(GuitarSound.LEAD, 69, 0.3)), 0f)
    }

    @Test
    fun `手を離すと止まり、大きくなりすぎない`() {
        for (sound in GuitarSound.entries) {
            val x = play(sound, if (sound == GuitarSound.LEAD) 72 else 45, 1.5, 1f, if (sound == GuitarSound.LEAD) null else power, hold = 0.5)
            assertTrue("$sound", x.all { it.isFinite() && abs(it) < 1.3f })
            assertTrue("$sound が鳴らない", loud(x, 0.05, 0.4) > 0.01)
            assertTrue("$sound が止まらない", loud(x, 1.2, 1.5) < 0.0005)
        }
    }

    @Test
    fun `同じ音は、何度鳴らしても、細かく分けても同じ`() {
        val whole = play(GuitarSound.HEAVY, 43, 0.3, 1f, power)
        val parts = FloatArray(whole.size)
        val voice = GuitarVoice()
        voice.start(GuitarSound.LEAD, 80, 1f, 3_000, rate)
        voice.start(GuitarSound.HEAVY, 43, 1f, (0.3 * rate).toInt(), rate, offsets = power)
        var at = 0
        while (at < parts.size / 2) {
            val count = minOf(129, parts.size / 2 - at)
            voice.render(parts, at, count, shape, 1f, 1f)
            at += count
        }
        org.junit.Assert.assertArrayEquals(whole, parts, 1e-6f)
    }

    @Test
    fun `歪んだギターの和音には、3 度が無い`() {
        for (root in 0..11) for (quality in ChordQuality.entries) {
            val strings = GuitarSound.strings(Chord(root, quality))
            assertEquals(3, strings.size)
            assertTrue(strings.all { it >= 40 } && strings[0] < 52)
            assertEquals(root, strings[0] % 12)
            assertTrue(strings[1] - strings[0] in 6..8)
        }
    }

    @Test
    fun `こだまは、間をあけて 2 回返り、途中で消せる`() {
        val dry = FloatArray(rate * 2).also { it[0] = 1f; it[1] = 1f }
        fun peaks(out: FloatArray) = out.indices.filter { it > 1 && abs(out[it]) > 0.01f }.map { it / 2 / rate.toDouble() }
        val out = FloatArray(dry.size)
        val knobs = GuitarSound.LEAD.knobs
        val echo = GuitarPedals(rate).also { it.set(knobs); it.process(dry, 0, out, 0, rate) }
        assertEquals(listOf(0.27, 0.54), peaks(out).map { Math.round(it * 100) / 100.0 })
        assertTrue(!echo.sounding)
        val cut = FloatArray(dry.size)
        GuitarPedals(rate).apply {
            set(knobs)
            process(dry, 0, cut, 0, 400)
            hush()
            process(dry, 400, cut, 400, rate - 400)
        }
        assertEquals(emptyList<Double>(), peaks(cut))
    }

    // --- つまみ ---------------------------------------------------------------

    /** つまみを [knobs] にして弾いた音。エフェクターも掛ける。 */
    private fun played(sound: GuitarSound, knobs: GuitarKnobs, seconds: Double = 1.0, tail: Double = 0.0): FloatArray {
        val frames = ((seconds + tail) * rate).toInt()
        val dry = FloatArray(frames * CHANNELS)
        val out = FloatArray(frames * CHANNELS)
        val chord = sound == GuitarSound.POWER || sound == GuitarSound.HEAVY
        val amp = GuitarShape(sound).also { it.set(knobs) }
        GuitarVoice().apply {
            start(sound, if (sound == GuitarSound.LEAD) 69 else if (chord) 45 else 33, 1f, (seconds * rate).toInt(), rate, offsets = if (chord) power else null, shape = amp)
            render(dry, 0, frames, shape, 1f, 1f)
        }
        GuitarPedals(rate).apply { set(knobs) }.process(dry, 0, out, 0, frames)
        return out
    }

    /** [x] の、隣り合うサンプルの差の大きさ。高い音が多いほど大きい。 */
    private fun sharp(x: FloatArray): Double =
        sqrt((2 until x.size).sumOf { val d = (x[it] - x[it - 2]).toDouble(); d * d } / x.sumOf { it.toDouble() * it })

    @Test
    fun `つまみをどこへ回しても、壊れず、うるさくなりすぎない`() {
        for (sound in GuitarSound.entries) {
            val usual = loud(played(sound, sound.knobs), 0.05, 0.9)
            for (corner in 0 until 64) {
                val knobs = GuitarKnob.entries.fold(GuitarKnobs()) { all, knob -> all.with(knob, (corner shr knob.ordinal and 1).toFloat()) }
                val x = played(sound, knobs)
                assertTrue("$sound $knobs", x.all { it.isFinite() && abs(it) < 2.5f })
                assertTrue("$sound $knobs ${loud(x, 0.05, 0.9) / usual}", loud(x, 0.05, 0.9) / usual in 0.3..3.0)
            }
        }
    }

    @Test
    fun `歪みを回しても、大きさはほとんど変わらない`() {
        for (sound in GuitarSound.entries) for (drive in listOf(0f, 0.25f, 0.75f, 1f)) {
            val ratio = loud(played(sound, GuitarKnobs(drive = drive)), 0.05, 0.9) / loud(played(sound, GuitarKnobs()), 0.05, 0.9)
            assertTrue("$sound $drive $ratio", ratio in 0.65..1.25)
        }
    }

    @Test
    fun `高音は鋭く、低音は丸くなる`() {
        for (sound in GuitarSound.entries) {
            // ベースは、歪ませないと高い音がほとんど無い。
            val drive = if (sound == GuitarSound.BASS) 0.9f else 0.5f
            fun at(low: Float, high: Float) = sharp(played(sound, GuitarKnobs(drive, low, high)))
            assertTrue("$sound", at(0.5f, 1f) > at(0.5f, 0.5f) * 1.1 && at(0.5f, 0f) < at(0.5f, 0.5f) * 0.96)
            assertTrue("$sound", at(1f, 0.5f) < at(0f, 0.5f) * 0.97)
        }
    }

    @Test
    fun `響きとこだまは、弾き終えたあとに残り、やがて止まる`() {
        fun after(knobs: GuitarKnobs) = loud(played(GuitarSound.POWER, knobs, 0.5, 0.5), 0.65, 0.95)
        val plain = after(GuitarKnobs())
        assertTrue(after(GuitarKnobs(room = 0.7f)) > plain * 20 + 0.001)
        assertTrue(after(GuitarKnobs(echo = 0.7f)) > plain * 20 + 0.001)
        val pedals = GuitarPedals(rate).apply { set(GuitarKnobs(echo = 1f, room = 1f)) }
        val silence = FloatArray(rate * CHANNELS)
        pedals.process(FloatArray(rate * CHANNELS).also { it[0] = 1f; it[1] = 1f }, 0, FloatArray(rate * CHANNELS), 0, rate)
        assertTrue(pedals.sounding)
        var seconds = 0
        while (pedals.sounding && seconds < 60) {
            pedals.process(silence, 0, FloatArray(rate * CHANNELS), 0, rate)
            seconds++
        }
        assertTrue("$seconds 秒たっても止まらない", seconds < 30)
    }

    @Test
    fun `回していない曲は、つまみを付ける前と同じ音で鳴り、回した位置は保存される`() {
        val song = Song.newSong("s", "x", 0L).withSounds(SoundSet.GUITAR)
        val wave = ToneSynth.timbre(Instrument.CHORD, song.leadVoice, song.soundSet, song.fm, song.strings, song.guitars).wave as ToneSynth.Waveform.Guitar
        assertEquals(GuitarSound.POWER.knobs, wave.knobs)
        val plain = play(GuitarSound.POWER, 45, 1.0, 1f, power)
        org.junit.Assert.assertArrayEquals(plain, played(GuitarSound.POWER, GuitarSound.POWER.knobs), 1e-6f)

        val turned = song.copy(guitars = mapOf(GuitarSound.HEAVY to GuitarKnobs(drive = 0.9f, echo = 0.3f)))
        val back = SongCodec.decodeSong(SongCodec.encodeSong(turned))!!
        assertEquals(turned.guitars, back.guitars)
        val broken = SongCodec.decodeSong(SongCodec.encodeSong(song.copy(guitars = mapOf(GuitarSound.BASS to GuitarKnobs(drive = 9f, room = -1f)))))!!
        assertEquals(1f, broken.guitars.of(GuitarSound.BASS).drive)
        assertEquals(0f, broken.guitars.of(GuitarSound.BASS).room)
    }

    // --- 生ドラム -------------------------------------------------------------

    @Test
    fun `生ドラムの音は、どれも鳴って、終わりは静か`() {
        val kit = LiveKit.samples(rate)
        assertEquals(LiveKit.size, kit.size)
        for ((index, x) in kit.withIndex()) {
            assertTrue("$index", x.all { it.isFinite() } && x.maxOf { abs(it) } in 0.05f..1.3f)
            assertTrue("$index の終わりが切れている", x.takeLast(200).all { abs(it) < 0.003f })
            assertTrue(LiveKit.rowOf(index) in 0 until DRUM_COUNT)
        }
        for (crashIndex in listOf(DRUM_COUNT, DRUM_COUNT + 1)) {
            val x = kit[crashIndex]
            val earlyEnd = (0.4 * rate).toInt() * CHANNELS
            val lateStart = (1.5 * rate).toInt() * CHANNELS
            val earlyRms = sqrt((0 until earlyEnd).sumOf { x[it].toDouble() * x[it] } / earlyEnd)
            val lateRms = sqrt((lateStart until x.size).sumOf { x[it].toDouble() * x[it] } / (x.size - lateStart))
            assertTrue("シンバルの余韻が長すぎる (index=$crashIndex early=$earlyRms late=$lateRms)", lateRms < earlyRms * 0.15)
        }
    }

    @Test
    fun `強いオープンハイハットはシンバルになり、タムは位置で叩き分ける`() {
        val hat = Voice.OPEN_HAT.ordinal
        val tom = Voice.TOM.ordinal
        assertEquals(hat, LiveKit.soundAt(hat, Pattern.Level.NORMAL, 0, 0))
        val crash = LiveKit.soundAt(hat, Pattern.Level.ACCENT, 0, 0)
        assertTrue(crash >= DRUM_COUNT)
        assertNotEquals(crash, LiveKit.soundAt(hat, Pattern.Level.ACCENT, 4, 0))
        assertEquals(3, (0..3).map { LiveKit.soundAt(tom, Pattern.Level.NORMAL, 0, it) }.toSet().size)
        for (voice in Voice.entries) if (voice.ordinal != hat && voice.ordinal != tom) {
            assertEquals(voice.ordinal, LiveKit.soundAt(voice.ordinal, Pattern.Level.ACCENT, 3, 3))
        }
    }

    // --- 弾き方 ---------------------------------------------------------------

    private fun song(genre: Genre, seed: Int = 1, from: Song = Song.newSong("s", "t", 0L)) =
        SongBuilder.build(SongEditor.withGenreSound(from, genre.recipe()), genre.recipe(), MusicKey(4, Scale.NATURAL_MINOR), 32, Random(seed))

    @Test
    fun `Aメロは押さえて刻み、サビは鳴らしきる`() {
        for (genre in listOf(Genre.ROCK, Genre.HARD_ROCK)) for (seed in 1..10) {
            val plan = PlaybackPlan.arrangement(song(genre, seed))
            fun open(bar: Int): Int {
                val pattern = plan.patternAt(bar)
                return (0 until STEPS_PER_BAR).count { pattern.isOn(ROW_CHORD, it) && pattern.levelAt(ROW_CHORD, it) != Pattern.Level.GHOST }
            }
            val bars = (0 until plan.barCount).map(::open)
            assertTrue("$genre $seed: $bars", bars.min() <= 2 && bars.max() >= 8)
            for (bar in 0 until plan.barCount) {
                val pattern = plan.patternAt(bar)
                for (step in 0 until STEPS_PER_BAR step 2) assertTrue(pattern.isOn(ROW_BASS, step))
                // コードの変わり目は、必ず鳴らす。
                for (change in plan.changes.filter { it.bar == bar }) {
                    assertTrue(pattern.isOn(ROW_CHORD, change.step) && pattern.levelAt(ROW_CHORD, change.step) != Pattern.Level.GHOST)
                }
            }
        }
    }

    @Test
    fun `ロックの曲は、ギターと生ドラムの音になる`() {
        val rock = song(Genre.ROCK)
        assertEquals(SoundSet.GUITAR, rock.soundSet)
        assertEquals(DrumKit.LIVE, rock.drumKit)
        assertEquals(ToneSynth.LeadVoice.ROCK_GUITAR, rock.leadVoice)
        assertEquals(SoundSet.HEAVY, song(Genre.HARD_ROCK).soundSet)
        // ほかのジャンルに替えたら、ふつうの音に戻る。
        val plain = Genre.BALLAD.recipe().copy(band = null)
        val next = SongEditor.withGenreSound(rock, plain)
        assertEquals(Triple(SoundSet.FM, DrumKit.NORMAL, plain.fmLead), Triple(next.soundSet, next.drumKit, next.leadVoice))
        // 音を変えずにリズムだけ当てたときは、弱い刻みが並ばない。
        val quiet = SongEditor.withGenre(Song.newSong("s", "t", 0L), 0, Genre.ROCK.recipe(), GenreOptions(sound = false), MusicKey(0, Scale.MAJOR), Random(1))
        assertTrue((0 until STEPS_PER_BAR).none { quiet.pattern(0).levelAt(ROW_CHORD, it) == Pattern.Level.GHOST })
        for (genre in Genre.entries) if (genre != Genre.ROCK && genre != Genre.HARD_ROCK && genre != Genre.VOCALOID) assertTrue(genre.recipe().band?.guitar != true)
    }

    @Test
    fun `鑑賞モードのロックは、どのブロックもギターの弾き方で、シンバルから始まる`() {
        val stream = Appreciation.Stream(Genre.ROCK, null, random = Random(3))
        repeat(7) { stream.grow() }
        val plan = stream.plan()
        val hat = Voice.OPEN_HAT.ordinal
        for (bar in 0 until plan.barCount step Appreciation.BLOCK) {
            val pattern = plan.patternAt(bar)
            assertTrue(pattern.isOn(hat, 0) && (LiveKit.nameOf(hat, pattern.levelAt(hat, 0)) != null))
        }
        val ending = stream.ending(7)
        assertTrue((LiveKit.nameOf(hat, ending.patternAt(1).levelAt(hat, 0)) != null))
    }

    @Test
    fun `書き出した曲も、ギターと生ドラムで鳴る`() {
        val rock = song(Genre.ROCK)
        val drums = DrumSynth.renderAll(rate)
        fun render(song: Song) = OfflineRenderer.render(song, PlaybackPlan.single(song, 0), drums, rate)
        fun only(song: Song, vararg rows: Int) = song.copy(tracks = List(TRACK_COUNT) { TrackSetting(muted = it !in rows) })
        val whole = render(rock)
        assertTrue(loud(whole, 0.0, 2.0) > 0.05)
        assertTrue(whole.all { abs(it) <= 1f })
        for (rows in listOf(intArrayOf(ROW_CHORD), intArrayOf(ROW_BASS), IntArray(DRUM_COUNT) { it })) {
            val ours = render(only(rock, *rows))
            assertTrue(loud(ours, 0.0, 2.0) > 0.01)
            val plain = render(only(rock.copy(soundSet = SoundSet.FM, drumKit = DrumKit.NORMAL), *rows))
            assertTrue(ours.indices.any { abs(ours[it] - plain[it]) > 0.02f })
        }
        org.junit.Assert.assertArrayEquals(whole, render(rock), 0f)
    }

    @Test
    fun `MIDI では、歪んだギターとシンバルになる`() {
        val rock = song(Genre.ROCK)
        val bytes = MidiExporter.export(rock, PlaybackPlan.arrangement(rock)).map { it.toInt() and 0xFF }
        fun has(vararg wanted: Int) = bytes.windowed(wanted.size).any { it == wanted.toList() }
        assertTrue(has(0xC0, 30) && has(0xC1, 34) && has(0xC2, 30))
        assertTrue(has(0x99, 49))
    }
}
