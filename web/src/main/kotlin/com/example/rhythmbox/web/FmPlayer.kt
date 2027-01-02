package com.example.rhythmbox.web

import com.example.rhythmbox.core.EdmKnob
import com.example.rhythmbox.core.EdmSound
import com.example.rhythmbox.core.FmKnob
import com.example.rhythmbox.core.FmSound
import com.example.rhythmbox.core.GuitarKnob
import com.example.rhythmbox.core.GuitarSound
import com.example.rhythmbox.core.Song
import com.example.rhythmbox.core.SoundSet
import com.example.rhythmbox.core.StringKnob
import com.example.rhythmbox.core.StringSound
import com.example.rhythmbox.core.ToneSynth
import com.example.rhythmbox.core.of
import com.example.rhythmbox.core.withFmLead
import kotlin.js.Promise
import kotlinx.browser.window

/** その場で計算して鳴らしてもらう 1 音（FM 音源・弦・ギター・EDM）。[patch] は音色の通し番号、[stretch] は音の伸び、[vibrato] は揺れの深さ。 */
internal class FmNote(
    val patch: Int,
    val midi: Int,
    val gateSeconds: Double,
    val velocity: Float,
    val stretch: Double = 1.0,
    val vibrato: Double = 0.0,
    /** 高速アルペジオで回す高さ（[midi] からの半音）と、進む速さ。ギターでは、一緒に弾く弦。 */
    val arpeggio: IntArray? = null,
    val ticks: Int = ToneSynth.ARPEGGIO_TICKS,
    /** ひとりでに付いた伴奏の音。次のコードが鳴っても止めない。 */
    val added: Boolean = false,
)

/** その場で計算する音なら、[midi] を鳴らす 1 音。[strings] は、一緒に弾く弦。 */
internal fun ToneSynth.Timbre.fmNote(midi: Int, gateSeconds: Double, velocity: Float, strings: IntArray? = null, added: Boolean = false): FmNote? {
    val live = wave as? ToneSynth.Waveform.Live ?: return null
    return FmNote(live.patch, midi, gateSeconds, velocity, live.stretch, modulation.vibratoDepth, strings, added = added)
}

/** FM 音源と弦を読み込めなかったときは、標準の音で代わりに鳴らす。 */
internal fun SoundSet.orStandard(): SoundSet = if (FmPlayer.failed && (withFmLead || gathers)) SoundSet.NORMAL else this

internal fun ToneSynth.LeadVoice.orStandard(): ToneSynth.LeadVoice =
    if (FmPlayer.failed && wave is ToneSynth.Waveform.Live) ToneSynth.LeadVoice.SQUARE else this

/** どこかに FM 音源の音を使っている曲か。 */
internal val Song.usesFm: Boolean get() = soundSet == SoundSet.FM || leadVoice.wave is ToneSynth.Waveform.Fm

/**
 * FM 音源と弦の音を鳴らす。
 *
 * 計算は、ブラウザの音声処理係（AudioWorklet）で動く :web-fm の束がする。画面の処理が
 * 長引いても音は途切れず、鳴っている音にもつまみが効く。ここは「何をいつ鳴らすか」を
 * 送るだけ。[outs] はコード・ベース・リードの音をつなぐ先。
 */
internal class FmPlayer private constructor(private val ctx: dynamic, private val node: dynamic) {
    /** [notes] を [time] に鳴らす。弦の和音は、並びの順にはじく。[choke] なら、同じ楽器の前の音は離す。 */
    fun play(part: Int, notes: List<FmNote>, time: Double, choke: Boolean) =
        notes.forEachIndexed { index, note -> send(part, note, time, choke && index == 0, held = false, order = index) }

    /** 鍵盤を押す。[up] まで鳴り続ける。 */
    fun down(part: Int, note: FmNote) = send(part, note, ctx.currentTime as Double, choke = false, held = true)

    fun up(part: Int, midi: Int) {
        val message: dynamic = js("({ type: 'up' })")
        message.part = part
        message.midi = midi
        node.port.postMessage(message)
    }

    private fun send(part: Int, note: FmNote, time: Double, choke: Boolean, held: Boolean, order: Int = 0) {
        val message: dynamic = js("({ type: 'note' })")
        message.part = part
        message.time = time
        message.choke = choke
        message.added = note.added
        message.held = held
        message.sound = note.patch
        message.order = order
        message.midi = note.midi
        message.gate = note.gateSeconds
        message.velocity = note.velocity
        message.stretch = note.stretch
        message.vibrato = note.vibrato
        message.arpeggio = note.arpeggio
        message.ticks = note.ticks
        node.port.postMessage(message)
        SoundingNow.add(note.patch, time, time + if (held) HELD_SECONDS else note.gateSeconds)
    }

    private var beat = 0.0

    /** 1 拍の秒数。EDM のこだまを、曲の速さに合わせる。 */
    fun tempo(seconds: Double) {
        if (seconds == beat) return
        beat = seconds
        val message: dynamic = js("({ type: 'tempo' })")
        message.beat = seconds
        node.port.postMessage(message)
    }

    /** [time] にキックが鳴る。EDM の音は、そのたびに [depth] の深さで引っ込む。 */
    fun kick(time: Double, beat: Double, depth: Float = 1f) {
        val message: dynamic = js("({ type: 'kick' })")
        message.time = time
        message.beat = beat
        message.depth = depth
        node.port.postMessage(message)
    }

    /** [time] に鳴っている音を、[fade] 秒の速さで消す。そのあとに鳴り始める音は消えない。 */
    fun cut(time: Double, fade: Double) {
        val message: dynamic = js("({ type: 'cut' })")
        message.time = time
        message.fade = fade
        node.port.postMessage(message)
    }

    /** 予約した音も取り消して、いますぐ止める。 */
    fun stop(fade: Double) {
        SoundingNow.hush()
        val message: dynamic = js("({ type: 'stop' })")
        message.fade = fade
        node.port.postMessage(message)
    }

    /** [song] のつまみの位置にする。 */
    fun knobs(song: Song) {
        val message: dynamic = js("({ type: 'knobs' })")
        val fm = FmSound.entries.map { sound -> song.fm.of(sound).let { knobs -> FmKnob.entries.map { knobs[it] } } }
        val strings = StringSound.entries.map { sound -> song.strings.of(sound).let { knobs -> StringKnob.entries.map { knobs[it] } } }
        val guitars = GuitarSound.entries.map { sound -> song.guitars.of(sound).let { knobs -> GuitarKnob.entries.map { knobs[it] } } }
        val edm = EdmSound.entries.map { sound -> song.edm.of(sound).let { knobs -> EdmKnob.entries.map { knobs[it] } } }
        message.values = (fm + strings + guitars + edm).map { it.toTypedArray() }.toTypedArray()
        node.port.postMessage(message)
    }

    companion object {
        /** 鍵盤を押したときに、ボタンの枠を光らせる長さ。 */
        private const val HELD_SECONDS = 0.4
        private const val PARTS = 3
        private const val LOAD_LIMIT_MS = 10_000

        /** 読み込めなかった。FM 音源と弦の曲は、標準の音で鳴らす。 */
        var failed = false
            private set
        private var ready = false
        private var loading: Promise<Unit>? = null

        /** 束を読み込む。失敗しても、待っていた側は先へ進む。 */
        fun load(ctx: dynamic): Promise<Unit> = loading ?: Promise<Unit> { done, _ ->
            fun finish(ok: Boolean) {
                if (ready || failed) return
                ready = ok
                failed = !ok
                done(Unit)
            }
            window.setTimeout({ finish(false) }, LOAD_LIMIT_MS)
            try {
                val version = kotlinx.browser.document.getElementById("home-version")?.textContent?.trim()
                    ?.takeIf { it.isNotEmpty() && it != "@version@" }
                val query = version?.let { "?v=${js("encodeURIComponent")(it)}" } ?: ""
                val worklet = ctx.audioWorklet
                worklet.addModule("fm-voices.js$query")
                    .then({ worklet.addModule("fm-processor.js$query") })
                    .then({ finish(true) }, { finish(false) })
            } catch (e: Throwable) {
                finish(false)
            }
        }.also { loading = it }

        /** [outs] につないだものを作る。読み込めていなければ null。 */
        fun create(ctx: dynamic, outs: List<dynamic>): FmPlayer? {
            if (!ready) return null
            return try {
                val options: dynamic = js("({ numberOfInputs: 0 })")
                options.numberOfOutputs = PARTS
                options.outputChannelCount = Array(PARTS) { 2 }
                val node = Tone.getContext().createAudioWorkletNode("fm", options)
                outs.forEachIndexed { index, out -> node.connect(out, index) }
                FmPlayer(ctx, node)
            } catch (e: Throwable) {
                failed = true
                null
            }
        }
    }
}
