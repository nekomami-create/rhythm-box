package com.example.rhythmbox.core

import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 「打ち込み」（[DigitalBand]）、「J-POP」（[PopBand]）、「シティポップ」（[CityBand]）、「ボカロ」（[VocaloidBand]）、「バラード」（[BalladBand]）。 */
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
        val city = song(Genre.CITY_POP)
        assertEquals(Triple(SoundSet.CITY, DrumKit.LIVE, ToneSynth.LeadVoice.FM_EPIANO), Triple(city.soundSet, city.drumKit, city.leadVoice))
        val vocaloid = song(Genre.VOCALOID)
        assertEquals(Triple(SoundSet.VOCALOID, DrumKit.LIVE, ToneSynth.LeadVoice.VOCAL_SYNTH), Triple(vocaloid.soundSet, vocaloid.drumKit, vocaloid.leadVoice))
        val danmaku = GameScene.DANMAKU.recipe().let { SongBuilder.build(SongEditor.withGenreSound(Song.newSong("s", "t", 0L), it), it, key, 64, Random(1)) }
        assertEquals(Triple(SoundSet.DANMAKU, DrumKit.LIVE, ToneSynth.LeadVoice.FM_BRASS), Triple(danmaku.soundSet, danmaku.drumKit, danmaku.leadVoice))
        val ballad = song(Genre.BALLAD)
        assertEquals(Triple(SoundSet.BALLAD, DrumKit.LIVE, ToneSynth.LeadVoice.FM_EPIANO), Triple(ballad.soundSet, ballad.drumKit, ballad.leadVoice))
        val plain = Genre.BALLAD.recipe().copy(band = null)
        for (old in listOf(digital, pop, city, vocaloid, danmaku, ballad)) {
            val next = SongEditor.withGenreSound(old, plain)
            assertEquals(Triple(SoundSet.FM, DrumKit.NORMAL, plain.fmLead), Triple(next.soundSet, next.drumKit, next.leadVoice))
        }
        for (old in listOf(digital, pop, city, vocaloid, danmaku, ballad)) assertEquals(old, SongCodec.decodeSong(SongCodec.encodeSong(old)))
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
    fun `打ち込みとボカロのサビは、調が上がり、次の幕で戻る`() {
        for ((genre, lift) in listOf(Genre.DIGITAL to 3, Genre.VOCALOID to 2)) {
            var checked = 0
            for (seed in 0 until 12) {
                val stream = Appreciation.Stream(genre, key, random = Random(seed))
                val home = stream.status.key
                val statuses = mutableListOf(stream.status)
                repeat(4) { stream.grow(); statuses += stream.status }
                val scale = home.lifted(lift).diatonicChords().map { it.root }
                val plan = stream.plan()
                statuses.forEachIndexed { block, status ->
                    if (status.section == SongBuilder.Section.CHORUS) {
                        val own = plan.changes.filter { it.bar / Appreciation.BLOCK == block }
                        assertTrue("$genre $seed block=$block", own.count { it.chord.root in scale } * 2 > own.size)
                        checked++
                    }
                }
            }
            assertTrue("$genre でサビを一度も確認できなかった", checked > 0)
        }
        assertEquals(MusicKey(1, Scale.NATURAL_MINOR), MusicKey(10, Scale.NATURAL_MINOR).lifted(3))
        assertEquals(listOf(Genre.DIGITAL, Genre.VOCALOID), Genre.entries.filter { it.recipe().lift != 0 })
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
    fun `シティポップは 16 分のカッティングと跳ねるベース、エレピと薄いシンセで鳴る`() {
        assertEquals(0f, SoundSet.CITY.pump)
        for (seed in 0 until 20) {
            val made = song(Genre.CITY_POP, seed)
            fun notes(pattern: Int) = (0 until STEP_ROW_COUNT).sumOf { made.pattern(pattern).count(1, it) }
            assertTrue("$seed A=${notes(0)} C=${notes(2)}", notes(0) < notes(2))
            for (bar in 0 until SongBuilder.BLOCK) {
                val chorus = made.pattern(2).at(bar)
                assertTrue("$seed $bar", chorus.count(0, ROW_CHORD, Pattern.Level.GHOST) >= 6)
                assertTrue("$seed $bar", chorus.count(0, ROW_CHORD, Pattern.Level.ACCENT) >= 1)
                assertTrue("$seed $bar", chorus.count(0, ROW_BASS, Pattern.Level.ACCENT) >= 2)
                assertTrue("$seed $bar", chorus.count(0, ROW_BASS, Pattern.Level.GHOST) >= 1)
                val extras = added(made, made.pattern(2), bar)
                for (step in 0 until STEPS_PER_BAR) {
                    val atStep = extras[step]
                    val strong = chorus.isOn(ROW_CHORD, step) && chorus.levelAt(ROW_CHORD, step) == Pattern.Level.ACCENT
                    val change = (chorus.changeSteps shr step and 1) == 1
                    assertEquals(if (strong) 3 else 0, atStep.count { it.kind == AddedKind.EPIANO })
                    assertEquals(if (strong && change) 1 else 0, atStep.count { it.kind == AddedKind.PAD })
                    assertEquals(if (strong && change) 1 else 0, atStep.count { it.kind == AddedKind.CHORUS })
                    atStep.filter { it.kind == AddedKind.PAD }.forEach {
                        assertTrue(it.velocity < EdmBand.PAD_FROM)
                        assertEquals(3, it.offsets?.size)
                    }
                }
            }
        }
    }

    @Test
    fun `ボカロはシンセボイスと跳ねるピアノ、メリハリのある生ドラムで鳴る`() {
        assertTrue(SoundSet.VOCALOID.guitar && SoundSet.VOCALOID.leaps)
        for (seed in 0 until 15) {
            val made = song(Genre.VOCALOID, seed)
            // Bメロの最後 2 ステップで全員が止まる。
            assertTrue((0 until STEP_ROW_COUNT).all { row -> (14..15).none { made.pattern(1).at(3).isOn(row, it) } })
            for (bar in 0 until SongBuilder.BLOCK) {
                val chorus = made.pattern(2).at(bar)
                assertTrue(chorus.count(0, ROW_CHORD, Pattern.Level.ACCENT) >= 2)
                assertTrue(chorus.count(0, ROW_BASS, Pattern.Level.ACCENT) >= 1)
                assertTrue(chorus.count(0, Voice.KICK.ordinal) >= 5)
                val extras = added(made, made.pattern(2), bar)
                assertTrue("跳ねるピアノが十分入る", extras.sumOf { list -> list.count { it.kind == AddedKind.EPIANO } } >= 8)
            }
        }
    }

    @Test
    fun `弾幕はブラスと歪んだギター、16 分の高速ピアノ、細かい生ドラムで鳴る`() {
        assertTrue(SoundSet.DANMAKU.guitar && SoundSet.DANMAKU.leaps)
        val drums = DrumSynth.renderAll(rate)
        val recipe = GameScene.DANMAKU.recipe()
        for (seed in 0 until 10) {
            val made = SongBuilder.build(SongEditor.withGenreSound(Song.newSong("d", "t", 0L), recipe), recipe, key, 64, Random(seed))
            assertTrue((0 until STEP_ROW_COUNT).all { row -> (14..15).none { made.pattern(1).at(3).isOn(row, it) } })
            for (bar in 0 until SongBuilder.BLOCK) {
                val chorus = made.pattern(2).at(bar)
                assertTrue(chorus.count(0, ROW_CHORD, Pattern.Level.ACCENT) >= 2)
                assertTrue(chorus.count(0, ROW_BASS, Pattern.Level.ACCENT) >= 1)
                val extras = added(made, made.pattern(2), bar)
                assertEquals(16, extras.sumOf { list -> list.count { it.kind == AddedKind.EPIANO } })
            }
            if (seed == 0) {
                val x = OfflineRenderer.render(made, PlaybackPlan.arrangement(made), drums, rate)
                assertTrue(x.all { it.isFinite() && abs(it) <= 1f })
                assertTrue(MidiExporter.export(made, PlaybackPlan.arrangement(made)).size > 1000)
            }
        }
    }

    @Test
    fun `バラードは A メロがピアノだけ、B メロでベース、サビで生ドラムとストリングスになる`() {
        assertEquals(0f, SoundSet.BALLAD.pump)
        for (seed in 0 until 15) {
            val made = song(Genre.BALLAD, seed)
            for (bar in 0 until SongBuilder.BLOCK) {
                assertTrue(made.pattern(0).count(bar, ROW_CHORD) >= 1)
                assertEquals(0, made.pattern(0).count(bar, ROW_BASS))
                assertTrue((0 until DRUM_COUNT).all { made.pattern(0).count(bar, it) == 0 })
                assertEquals(0, added(made, made.pattern(0), bar).sumOf { it.size })

                assertTrue(made.pattern(1).count(bar, ROW_BASS) >= 1)
                assertTrue((0 until DRUM_COUNT).all { made.pattern(1).count(bar, it) == 0 })
                assertEquals(0, added(made, made.pattern(1), bar).sumOf { it.size })

                assertTrue((0 until DRUM_COUNT).sumOf { made.pattern(2).count(bar, it) } >= 8)
                val strings = added(made, made.pattern(2), bar).flatten().filter { it.kind == AddedKind.STRINGS }
                assertTrue(strings.isNotEmpty() && strings.all { it.offsets != null && it.offsets.size >= 3 })
                val choir = added(made, made.pattern(2), bar).flatten().filter { it.kind == AddedKind.CHOIR }
                assertTrue(choir.isNotEmpty() && choir.all { it.offsets != null && it.offsets.size >= 3 })
            }
        }
        val out = FloatArray(rate * 2 * CHANNELS)
        val voice = BowedVoice().apply { start(60, 1f, rate, rate, offsets = intArrayOf(0, 4, 7)) }
        voice.render(out, 0, rate * 2, 1f, 1f)
        assertTrue(out.all { it.isFinite() && abs(it) < 0.8f })
        val early = sqrt((0 until rate / 10 * CHANNELS).sumOf { out[it].toDouble() * out[it] })
        val mid = sqrt((rate / 3 * CHANNELS until rate * 2 / 3 * CHANNELS).sumOf { out[it].toDouble() * out[it] })
        assertTrue("弓はゆっくり立ち上がる early=$early mid=$mid", mid > early * 1.8)
    }

    @Test
    fun `コードの変わり目は、必ず鳴らす`() {
        for (genre in listOf(Genre.DIGITAL, Genre.JPOP, Genre.CITY_POP, Genre.VOCALOID, Genre.BALLAD)) for (seed in 0 until 30) {
            val stream = Appreciation.Stream(genre, null, random = Random(seed))
            val statuses = mutableListOf(stream.status)
            repeat(8) { stream.grow(); statuses += stream.status }
            val plan = stream.plan()
            val silent = plan.changes.filterNot { plan.patternAt(it.bar).isOn(ROW_CHORD, it.step) }
            // Bメロ最後の止まっているところで変わるコードだけは、鳴らない。
            assertTrue(
                "$genre $seed $silent",
                silent.all {
                    statuses[it.bar / Appreciation.BLOCK].section == SongBuilder.Section.B_MELODY &&
                        it.bar % Appreciation.BLOCK == Appreciation.BLOCK - 1 &&
                        it.step >= 12
                },
            )
            for (change in plan.changes - silent.toSet()) {
                assertTrue("$genre $seed", plan.patternAt(change.bar).levelAt(ROW_CHORD, change.step) != Pattern.Level.GHOST || genre == Genre.DIGITAL)
            }
        }
    }

    @Test
    fun `強く弾いたベースは 1 オクターブ跳ね、ほかの音源では大きくなる`() {
        assertEquals(12 to 1f, Bassline.hit(SoundSet.DIGITAL, Pattern.Level.ACCENT))
        assertEquals(12, Bassline.hit(SoundSet.POP, Pattern.Level.ACCENT).first)
        assertEquals(12 to Bassline.SLAP_POP, Bassline.hit(SoundSet.CITY, Pattern.Level.ACCENT))
        assertEquals(0 to Bassline.SLAP_GHOST, Bassline.hit(SoundSet.CITY, Pattern.Level.GHOST))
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
        assertTrue(PlaybackEngine.chordFrames(SoundSet.CITY, Pattern.Level.GHOST, 9000, rate) < 2000)
        assertEquals(9000L, PlaybackEngine.chordFrames(SoundSet.POP, Pattern.Level.NORMAL, 9000, rate))
        assertTrue(PlaybackEngine.chordFrames(SoundSet.CITY, Pattern.Level.NORMAL, 9000, rate) < 9000)
        assertTrue(PlaybackEngine.chordFrames(SoundSet.CITY, Pattern.Level.ACCENT, 40000, rate) < 15000)
        assertTrue(PlaybackEngine.chordVelocity(SoundSet.CITY, Pattern.Level.ACCENT, 1.5f) < 1.0f)
        assertEquals(9000L, PlaybackEngine.chordFrames(SoundSet.STRINGS, Pattern.Level.GHOST, 9000, rate))
    }

    @Test
    fun `シティポップのエレピは GM7 でも半音ぶつからない`() {
        val gm7 = Chord(7, ChordQuality.MAJOR_SEVENTH).voicing()
        val pattern = Pattern.empty("p").withRow(ROW_CHORD, 1).withLevel(ROW_CHORD, 0, Pattern.Level.ACCENT)
        val epiano = Accompaniment.added(SoundSet.CITY, pattern, 0, gm7).filter { it.kind == AddedKind.EPIANO }
        assertEquals(gm7, epiano.map { it.midi })
        val sorted = epiano.map { it.midi }.sorted()
        assertTrue(sorted.zipWithNext().all { (a, b) -> b - a > 1 })
    }

    @Test
    fun `シティポップの薄いシンセは、低くならず静かに広がる`() {
        val out = FloatArray(rate * 2 * CHANNELS)
        val voice = EdmVoice().apply {
            start(EdmSound.CHORD, 60, Accompaniment.CITY_PAD, rate, rate, offsets = intArrayOf(0, 4, 7, 11))
        }
        voice.render(out, 0, rate * 2, 1f, 1f)
        assertTrue(out.all { it.isFinite() && abs(it) < 0.35f })
        assertTrue(energy(out, 0) > 1.0 && energy(out, 1) > 1.0)
    }

    @Test
    fun `書き出した曲は、音が割れず、MIDI にもできる`() {
        val drums = DrumSynth.renderAll(rate)
        for (genre in listOf(Genre.DIGITAL, Genre.JPOP, Genre.CITY_POP, Genre.VOCALOID, Genre.BALLAD)) {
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
