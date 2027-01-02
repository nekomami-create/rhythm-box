package com.example.rhythmbox.core

import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 人の声・コーラス（[VocalVoice]）。 */
class VocalSynthTest {
    private val rate = 44_100

    private fun render(sound: VocalSound, midi: Int, offsets: IntArray? = null, gateSec: Double = 0.8, totalSec: Double = 2.0): Pair<VocalVoice, FloatArray> {
        val out = FloatArray((rate * totalSec).toInt() * CHANNELS)
        val voice = VocalVoice().apply {
            start(sound, midi, 1f, (rate * gateSec).toInt(), rate, offsets = offsets)
        }
        voice.render(out, 0, out.size / CHANNELS, 1f, 1f)
        return voice to out
    }

    private fun rms(x: FloatArray, fromFrame: Int = 0, toFrame: Int = x.size / CHANNELS): Double {
        var sum = 0.0
        for (i in fromFrame * CHANNELS until toFrame * CHANNELS) sum += x[i].toDouble() * x[i]
        return sqrt(sum / ((toFrame - fromFrame) * CHANNELS).coerceAtLeast(1))
    }

    private fun highRatio(x: FloatArray): Double {
        var prev = 0.0
        var hpEnergy = 0.0
        var total = 0.0
        for (i in x.indices step CHANNELS) {
            val s = x[i].toDouble()
            val d = s - prev
            prev = s
            hpEnergy += d * d
            total += s * s
        }
        return hpEnergy / total.coerceAtLeast(1e-12)
    }

    @Test
    fun `ハミング・コーラス・クワイア・シンセボイスが有限な音として鳴り、離鍵後に消える`() {
        for (sound in VocalSound.entries) {
            val offsets = if (sound.singers == 1) null else intArrayOf(0, 4, 7, 11)
            val midi = if (sound.singers == 1) 69 else 60
            val (voice, out) = render(sound, midi, offsets, gateSec = 0.9, totalSec = 3.2)
            assertTrue("$sound finite", out.all { it.isFinite() })
            val peak = out.maxOf { abs(it) }
            val level = rms(out, (rate * 0.2).toInt(), (rate * 0.9).toInt())
            assertTrue("$sound peak=$peak", peak in 0.05f..0.85f)
            assertTrue("$sound rms=$level", level > 0.03)
            assertTrue("$sound stopped", !voice.sounding)
        }
    }

    @Test
    fun `コーラスとクワイアはゆっくり立ち上がり、左右に広がる`() {
        for (sound in listOf(VocalSound.CHORUS, VocalSound.CHOIR)) {
            val (_, out) = render(sound, 60, intArrayOf(0, 4, 7, 11), gateSec = 1.0, totalSec = 2.2)
            val early = rms(out, 0, (rate * 0.08).toInt())
            val mid = rms(out, (rate * 0.35).toInt(), (rate * 0.85).toInt())
            assertTrue("$sound early=$early mid=$mid", mid > early * 2.0)

            var left = 0.0
            var right = 0.0
            var diff = 0.0
            for (i in 0 until out.size step CHANNELS) {
                val l = out[i].toDouble()
                val r = out[i + 1].toDouble()
                left += l * l
                right += r * r
                diff += (l - r) * (l - r)
            }
            assertTrue("$sound stereo diff=$diff", diff > 0.05 && left > 1.0 && right > 1.0)
        }
    }

    @Test
    fun `クワイアはハミングより中高域が明るい`() {
        val (_, hum) = render(VocalSound.HUM, 60, gateSec = 0.8, totalSec = 1.2)
        val (_, choir) = render(VocalSound.CHOIR, 60, gateSec = 0.8, totalSec = 1.2)
        assertTrue("choir=${highRatio(choir)} hum=${highRatio(hum)}", highRatio(choir) > highRatio(hum) * 1.5)
    }

    @Test
    fun `シンセボイスはハミングより立ち上がりが速く、中高域が明るい`() {
        val (_, hum) = render(VocalSound.HUM, 69, gateSec = 0.8, totalSec = 1.2)
        val (_, synth) = render(VocalSound.SYNTH_VOICE, 69, gateSec = 0.8, totalSec = 1.2)
        assertTrue("synth=${highRatio(synth)} hum=${highRatio(hum)}", highRatio(synth) > highRatio(hum) * 1.8)
        val synthAttack = rms(synth, 0, (rate * 0.03).toInt()) / rms(synth, (rate * 0.15).toInt(), (rate * 0.45).toInt())
        val humAttack = rms(hum, 0, (rate * 0.03).toInt()) / rms(hum, (rate * 0.15).toInt(), (rate * 0.45).toInt())
        assertTrue("synthAttack=$synthAttack humAttack=$humAttack", synthAttack > humAttack * 1.5)

        val drums = DrumSynth.renderAll(rate)
        val song = Song.newSong("synth-voice", "t", 0L)
            .copy(soundSet = SoundSet.VOCALOID, leadVoice = ToneSynth.LeadVoice.VOCAL_SYNTH)
            .let { s -> s.withPattern(0, s.pattern(0).withRow(ROW_CHORD, 1).withLead(0, 0, 74).withLeadTie(0, 0, 4)) }
        assertEquals(song, SongCodec.decodeSong(SongCodec.encodeSong(song)))
        val plan = PlaybackPlan.arrangement(song)
        val pcm = OfflineRenderer.render(song, plan, drums, rate)
        assertTrue(pcm.all { it.isFinite() && abs(it) <= 1f })
        assertTrue(rms(pcm) > 0.01)
        assertTrue(MidiExporter.export(song, plan).size > 100)
    }

    @Test
    fun `曲の書き出し・MIDI・保存往復が声の音色に対応する`() {
        val drums = DrumSynth.renderAll(rate)
        for ((set, lead) in listOf(
            SoundSet.CHORUS to ToneSynth.LeadVoice.VOCAL_HUM,
            SoundSet.CHOIR to ToneSynth.LeadVoice.VOCAL_CHOIR,
        )) {
            val song = Song.newSong("vocal", "t", 0L)
                .copy(soundSet = set, leadVoice = lead)
                .let { s ->
                    val p = s.pattern(0)
                        .withRow(ROW_CHORD, 1)
                        .withLead(0, 0, 69)
                        .withLeadTie(0, 0, 8)
                    s.withPattern(0, p)
                }
            assertEquals(song, SongCodec.decodeSong(SongCodec.encodeSong(song)))
            val plan = PlaybackPlan.arrangement(song)
            val pcm = OfflineRenderer.render(song, plan, drums, rate)
            assertTrue("$set finite", pcm.all { it.isFinite() && abs(it) <= 1f })
            assertTrue("$set rms", rms(pcm) > 0.01)
            val midi = MidiExporter.export(song, plan)
            assertTrue("$set midi", midi.size > 100)
        }
    }

    @Test
    fun `鑑賞モードのバラードでは、FM エレピとハミングの両方が主旋律に選ばれる`() {
        val leads = (0 until 40).map { seed ->
            Appreciation.Stream(Genre.BALLAD, MusicKey(0, Scale.MAJOR), random = Random(seed)).status.recipe.fmLead
        }.toSet()
        assertTrue("leads=$leads", ToneSynth.LeadVoice.FM_EPIANO in leads && ToneSynth.LeadVoice.VOCAL_HUM in leads)
    }
}
