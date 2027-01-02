package com.example.rhythmbox.core

import kotlin.math.roundToInt

/**
 * 曲を標準 MIDI ファイル（SMF フォーマット 1）に書き出す。
 *
 * 音声（M4A）は「聴く」ためのもので、そこから先に手を入れられない。
 * MIDI で出せれば DAW に持っていって続きが作れる。
 *
 * Android の API を使わない純 Kotlin なので、JVM の単体テストで
 * 書き出した中身をそのまま検証できる。
 */
object MidiExporter {

    /** 4 分音符あたりのティック数。16 分 1 ステップがちょうど 120 になる。 */
    const val TICKS_PER_QUARTER = 480

    /** 1 ステップ（16 分音符）のティック数。 */
    const val TICKS_PER_STEP = TICKS_PER_QUARTER / 4

    /**
     * ドラムの音を GM のドラムマップに対応づける。
     * チャンネル 10（0 から数えて 9）で鳴らすと、どの音源でもそれらしい音が出る。
     */
    private val DRUM_NOTES = mapOf(
        Voice.KICK to 36,
        Voice.SNARE to 38,
        Voice.CLOSED_HAT to 42,
        Voice.OPEN_HAT to 46,
        Voice.CLAP to 39,
        Voice.RIM to 37,
        Voice.TOM to 45,
        Voice.WOODBLOCK to 76,
    )

    private const val DRUM_CHANNEL = 9

    /** 音程のあるパートのチャンネルと、GM の音色番号。 */
    private val PROGRAMS = mapOf(
        Instrument.CHORD to (0 to 18), // ロックオルガン
        Instrument.BASS to (1 to 38), // シンセベース
        Instrument.LEAD to (2 to 80), // シンセリード
    )

    /** 歪んだギターの曲の、GM の音色番号。 */
    private const val DISTORTION_GUITAR = 30
    private const val PICKED_BASS = 34
    private const val CLEAN_GUITAR = 27
    private const val FINGER_BASS = 33
    private const val SLAP_BASS = 36
    private const val ACOUSTIC_PIANO = 0
    private const val CHOIR_AAHS = 52
    private const val VOICE_OOHS = 53
    private const val SYNTH_VOICE = 54
    private const val SAW_LEAD = 81

    private fun programOf(song: Song, instrument: Instrument): Int = when {
        instrument == Instrument.LEAD && song.leadVoice == ToneSynth.LeadVoice.ROCK_GUITAR -> DISTORTION_GUITAR
        instrument == Instrument.LEAD && song.leadVoice == ToneSynth.LeadVoice.VOCAL_SYNTH -> SYNTH_VOICE
        instrument == Instrument.LEAD && song.leadVoice == ToneSynth.LeadVoice.VOCAL_CHOIR -> CHOIR_AAHS
        instrument == Instrument.LEAD && (song.leadVoice == ToneSynth.LeadVoice.VOCAL_HUM || song.leadVoice == ToneSynth.LeadVoice.VOCAL_CHORUS) -> VOICE_OOHS
        instrument == Instrument.CHORD && song.soundSet.guitar -> DISTORTION_GUITAR
        instrument == Instrument.BASS && song.soundSet.guitar -> PICKED_BASS
        instrument == Instrument.LEAD && song.leadVoice.wave is ToneSynth.Waveform.Edm -> SAW_LEAD
        instrument == Instrument.CHORD && song.soundSet.synth -> SAW_LEAD
        instrument == Instrument.CHORD && (song.soundSet == SoundSet.POP || song.soundSet == SoundSet.CITY) -> CLEAN_GUITAR
        instrument == Instrument.CHORD && song.soundSet == SoundSet.BALLAD -> ACOUSTIC_PIANO
        instrument == Instrument.CHORD && song.soundSet == SoundSet.CHORUS -> VOICE_OOHS
        instrument == Instrument.CHORD && song.soundSet == SoundSet.CHOIR -> CHOIR_AAHS
        instrument == Instrument.BASS && (song.soundSet == SoundSet.POP || song.soundSet == SoundSet.BALLAD || song.soundSet.vocal) -> FINGER_BASS
        instrument == Instrument.BASS && song.soundSet == SoundSet.CITY -> SLAP_BASS
        else -> PROGRAMS.getValue(instrument).second
    }

    /** 強さを MIDI のベロシティに移す。 */
    private fun velocityOf(level: Pattern.Level): Int = when (level) {
        Pattern.Level.GHOST -> 54
        Pattern.Level.NORMAL -> 100
        Pattern.Level.ACCENT -> 127
    }

    /** 1 つの音。[start] と [length] はティック。 */
    private data class Note(val start: Int, val length: Int, val midi: Int, val velocity: Int)

    /**
     * [plan] の内容を SMF のバイト列にする。
     *
     * 鳴らし方は再生と同じ規則で決める。ハネはステップの開始位置に、
     * 強弱はベロシティに、コードの弾き方は鳴らす音の選び方に反映される。
     */
    fun export(song: Song, plan: PlaybackPlan): ByteArray {
        val starts = stepStarts(song, plan.barCount)
        val drums = mutableListOf<Note>()
        val parts = Instrument.entries.associateWith { mutableListOf<Note>() }

        for (bar in 0 until plan.barCount) {
            val pattern = plan.patternAt(bar)
            val leadBar = plan.patternBarAt(bar)
            for (step in 0 until STEPS_PER_BAR) {
                val at = bar * STEPS_PER_BAR + step
                val start = starts[at]
                // 和音は小節の頭だけでなく、打ち込みに置いた位置でも変わる。
                val chord = plan.chordAt(bar, step)

                for (voice in Voice.entries) {
                    if (!pattern.isOn(voice.ordinal, step)) continue
                    val other = song.drumKit.stage?.midiOf(voice.ordinal, pattern.levelAt(voice.ordinal, step))
                    if (other != null && other < 0) continue
                    drums += Note(
                        start = start,
                        // 打楽器は長さを持たないので、短く置いて切る。
                        length = TICKS_PER_STEP / 2,
                        midi = other ?: DRUM_NOTES.getValue(voice),
                        velocity = velocityOf(pattern.levelAt(voice.ordinal, step)),
                    )
                }

                if (pattern.isOn(ROW_CHORD, step)) {
                    val level = pattern.levelAt(ROW_CHORD, step)
                    val span = spanTicks(starts, at, pattern.nextHit(ROW_CHORD, step) - step, bar, plan.barCount)
                    val length = if (song.soundSet.pressed(level)) minOf(span, TICKS_PER_STEP / 4) else span
                    val velocity = velocityOf(level)
                    val index = pattern.hitIndex(ROW_CHORD, step)
                    // 書き出す音は、アプリで鳴っているものと同じにする。
                    // 繋がりを解いた結果はプランが持っているので、そこから取る。
                    val voicing =
                        if (song.chordVoicing.smooth) plan.voicingAt(bar, step) else chord.voicing()
                    val notes = if (song.soundSet.guitar) {
                        GuitarSound.strings(chord)
                    } else if (song.chordVoicing.lowRoot && !song.chordStyle.chipArpeggio) {
                        listOf(Voicing.lowRoot(chord)) + voicing
                    } else {
                        voicing
                    }
                    for (midi in song.chordStyle.notesAt(notes, index)) {
                        parts.getValue(Instrument.CHORD) += Note(start, length, midi, velocity)
                    }
                }

                // ひとりでに付く分散和音。J-POP のピアノは、ギターと同じ音を重ねるだけなので書かない。
                if (song.soundSet.synth) {
                    val voicing = if (song.chordVoicing.smooth) plan.voicingAt(bar, step) else chord.voicing()
                    for (note in Accompaniment.added(song.soundSet, pattern, step, voicing)) {
                        parts.getValue(Instrument.CHORD) += Note(start, TICKS_PER_STEP / 2, note.midi, velocityOf(Pattern.Level.GHOST))
                    }
                }

                if (pattern.isOn(ROW_BASS, step)) {
                    val nextHit = pattern.nextHit(ROW_BASS, step)
                    val steps = minOf(nextHit - step, BASS_MAX_STEPS)
                    val level = pattern.levelAt(ROW_BASS, step)
                    val leap = Bassline.hit(song.soundSet, level).first
                    // 向かう先は「次に和音が変わるところ」。再生と同じ規則にする。
                    parts.getValue(Instrument.BASS) += Note(
                        start = start,
                        length = spanTicks(starts, at, steps, bar, plan.barCount),
                        midi = Bassline.noteAt(
                            chord = chord,
                            next = plan.nextChordAt(bar, step),
                            hitIndex = plan.bassHitIndex(bar, step),
                            last = nextHit >= plan.nextChangeStepAt(bar, step),
                            style = song.bassStyle,
                        ) + leap,
                        velocity = velocityOf(if (leap > 0) Pattern.Level.NORMAL else level),
                    )
                }

                val lead = pattern.leadAt(leadBar, step)
                if (Pattern.isNote(lead)) {
                    parts.getValue(Instrument.LEAD) += Note(
                        start = start,
                        length = leadTicks(starts, plan, bar, step, at),
                        midi = lead,
                        // 旋律には強弱を持たせていないので、どの音も同じ強さで書く。
                        velocity = velocityOf(pattern.leadLevelAt(leadBar, step)),
                    )
                }
            }
        }

        val tracks = mutableListOf<Bytes>()
        tracks += tempoTrack(song)
        for ((instrument, notes) in parts) {
            if (notes.isEmpty()) continue
            val channel = PROGRAMS.getValue(instrument).first
            tracks += noteTrack(instrument.label, channel, programOf(song, instrument), notes)
        }
        if (drums.isNotEmpty()) tracks += noteTrack("ドラム", DRUM_CHANNEL, null, drums)
        return file(tracks)
    }

    /** リードの音の長さ。タイで伸びていればそのぶんまで。 */
    private fun leadTicks(starts: IntArray, plan: PlaybackPlan, bar: Int, step: Int, at: Int): Int {
        var held = 1
        var cursorBar = bar
        var cursorStep = step
        while (held < STEPS_PER_BAR * 4) {
            cursorStep++
            if (cursorStep >= STEPS_PER_BAR) {
                cursorStep = 0
                cursorBar++
                if (cursorBar >= plan.barCount) break
            }
            if (plan.patternAt(cursorBar).leadAt(plan.patternBarAt(cursorBar), cursorStep) != Pattern.TIE) break
            held++
        }
        if (held > 1) return spanTicks(starts, at, held, bar, plan.barCount)
        val next = plan.patternAt(bar).nextLead(plan.patternBarAt(bar), step)
        return spanTicks(starts, at, minOf(next - step, LEAD_MAX_STEPS), bar, plan.barCount)
    }

    /** [at] から [steps] ステップぶんのティック数。小節をまたいでも正しく測る。 */
    private fun spanTicks(starts: IntArray, at: Int, steps: Int, bar: Int, barCount: Int): Int {
        val end = (at + steps.coerceAtLeast(1)).coerceAtMost(barCount * STEPS_PER_BAR)
        val endTick = if (end < starts.size) starts[end] else starts.last() + TICKS_PER_STEP
        return (endTick - starts[at]).coerceAtLeast(1)
    }

    /**
     * 各ステップの開始ティック。
     * ハネているときは、表を長く・裏を同じだけ短くする（再生と同じ扱い）。
     */
    private fun stepStarts(song: Song, barCount: Int): IntArray {
        val total = barCount * STEPS_PER_BAR
        val starts = IntArray(total + 1)
        val shift = song.swing.coerceIn(0f, 1f) * 0.5
        var tick = 0.0
        for (index in 0 until total) {
            starts[index] = tick.roundToInt()
            val step = index % STEPS_PER_BAR
            tick += TICKS_PER_STEP * if (step % 2 == 0) 1.0 + shift else 1.0 - shift
        }
        starts[total] = tick.roundToInt()
        return starts
    }

    // --- SMF の組み立て -----------------------------------------------------

    /**
     * 伸びるバイト列。1 バイトずつリストに入れると、長い曲では目に見えて遅い
     * （ブラウザでは、そのあいだ鳴っている音が途切れる）。
     */
    private class Bytes {
        private var data = ByteArray(1024)
        var size = 0
            private set

        fun put(value: Int): Bytes {
            reserve(1)
            data[size++] = value.toByte()
            return this
        }

        fun put(vararg values: Int): Bytes {
            for (value in values) put(value)
            return this
        }

        fun put(bytes: ByteArray, count: Int = bytes.size): Bytes {
            reserve(count)
            bytes.copyInto(data, size, 0, count)
            size += count
            return this
        }

        fun put(other: Bytes): Bytes = put(other.data, other.size)

        fun putShort(value: Int): Bytes = put(value shr 8, value)

        fun putInt(value: Int): Bytes = put(value shr 24, value shr 16, value shr 8, value)

        /** SMF の可変長数値。7 ビットずつ、続きがあれば最上位ビットを立てる。 */
        fun putLength(value: Int): Bytes {
            val safe = value.coerceAtLeast(0)
            var shift = 28
            while (shift > 0 && safe shr shift == 0) shift -= 7
            while (shift > 0) {
                put(((safe shr shift) and 0x7F) or 0x80)
                shift -= 7
            }
            return put(safe and 0x7F)
        }

        fun toByteArray(): ByteArray = data.copyOf(size)

        private fun reserve(count: Int) {
            if (size + count > data.size) data = data.copyOf(maxOf(data.size * 2, size + count))
        }
    }

    private fun tempoTrack(song: Song): Bytes {
        // テンポ（1 拍あたりのマイクロ秒）
        val microsPerBeat = (60_000_000.0 / song.bpm).roundToInt()
        return Bytes()
            .put(0, 0xFF, 0x51, 0x03)
            .put(microsPerBeat shr 16, microsPerBeat shr 8, microsPerBeat)
            // 拍子 4/4
            .put(0, 0xFF, 0x58, 0x04, 0x04, 0x02, 0x18, 0x08)
            .putTrackName(song.name)
            .putEndOfTrack()
    }

    private fun noteTrack(name: String, channel: Int, program: Int?, notes: List<Note>): Bytes {
        val events = Bytes().putTrackName(name)
        if (program != null) events.put(0, 0xC0 or channel, program)
        // 「鳴らす」「止める」を時刻順に並べ替えてから、差分の時刻で書く。
        data class Event(val tick: Int, val on: Boolean, val midi: Int, val velocity: Int)
        val ordered = notes
            .flatMap {
                listOf(
                    Event(it.start, true, it.midi, it.velocity),
                    Event(it.start + it.length, false, it.midi, 0),
                )
            }
            // 同じ時刻なら「止める」を先に書く。同じ音が重なったときに切れ残らない。
            .sortedBy { it.tick * 2 + if (it.on) 1 else 0 }

        var last = 0
        for (event in ordered) {
            events.putLength(event.tick - last)
            events.put((if (event.on) 0x90 else 0x80) or channel)
            events.put(event.midi.coerceIn(0, 127))
            events.put(event.velocity.coerceIn(0, 127))
            last = event.tick
        }
        return events.putEndOfTrack()
    }

    private fun Bytes.putTrackName(name: String): Bytes {
        val bytes = name.encodeToByteArray()
        val count = minOf(bytes.size, 127)
        return put(0, 0xFF, 0x03).putLength(count).put(bytes, count)
    }

    private fun Bytes.putEndOfTrack(): Bytes = put(0, 0xFF, 0x2F, 0x00)

    private fun file(tracks: List<Bytes>): ByteArray {
        val out = Bytes()
            .put("MThd".encodeToByteArray())
            .putInt(6)
            .putShort(1) // フォーマット 1（パートごとにトラックを分ける）
            .putShort(tracks.size)
            .putShort(TICKS_PER_QUARTER)
        for (track in tracks) out.put("MTrk".encodeToByteArray()).putInt(track.size).put(track)
        return out.toByteArray()
    }

    private const val BASS_MAX_STEPS = 4
    private const val LEAD_MAX_STEPS = 4
}
