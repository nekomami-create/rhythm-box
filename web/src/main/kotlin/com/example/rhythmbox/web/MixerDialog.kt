package com.example.rhythmbox.web

import com.example.rhythmbox.core.ArpeggioSpeed
import com.example.rhythmbox.core.BassStyle
import com.example.rhythmbox.core.ChordStyle
import com.example.rhythmbox.core.ChordVoicing
import com.example.rhythmbox.core.DrumKit
import com.example.rhythmbox.core.Instrument
import com.example.rhythmbox.core.RoomSize
import com.example.rhythmbox.core.Song
import com.example.rhythmbox.core.SoundSet
import com.example.rhythmbox.core.TrackSetting
import com.example.rhythmbox.core.Voice
import kotlinx.browser.document
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.HTMLSelectElement
import org.w3c.dom.events.Event
import kotlin.math.roundToInt

/**
 * ミキサー（Android 版の MixerDialog に相当）。全パターン共通の音の設定を持つ。
 *
 * 設定は本家と同じ [Song] に入れる（打ち込みと和音は [SequencerScreen] が持ち、
 * ここの [song] のものは使わない）。リードの行は、パターン画面にリードが
 * まだ無いので出していない。
 */
object MixerDialog {
    var song = Song(id = "web", name = "")
        private set

    /** 音量・定位・ミュート・残響が変わった（ノードの値だけで済む）。 */
    private var onLevels: () -> Unit = {}

    /** 音色や弾き方が変わった（音を用意し直す）。 */
    private var onSound: () -> Unit = {}

    private class TrackRow(val mute: HTMLButtonElement, val volume: HTMLInputElement, val pan: HTMLSelectElement)

    private val tracks: List<Pair<Int, String>> =
        Voice.entries.map { it.ordinal to it.shortLabel } +
            listOf(Instrument.CHORD, Instrument.BASS).map { it.trackIndex to it.shortLabel }

    private val rows = mutableMapOf<Int, TrackRow>()

    private val panChoices = listOf(-1f to "左", -0.5f to "左寄", 0f to "中央", 0.5f to "右寄", 1f to "右")

    fun init(onLevels: () -> Unit, onSound: () -> Unit) {
        this.onLevels = onLevels
        this.onSound = onSound
        val dialog = byId<HTMLElement>("mixer-dialog")
        byId<HTMLButtonElement>("seq-mixer").onclick = { dialog.asDynamic().showModal() }
        byId<HTMLButtonElement>("mix-close").onclick = { dialog.asDynamic().close() }
        // 中身は子要素が覆っているので、dialog 自身へのクリックは枠の外（背景）だけ。
        dialog.addEventListener("click", { e: Event -> if (e.target == dialog) dialog.asDynamic().close() })

        val list = byId<HTMLElement>("mix-tracks")
        for ((track, label) in tracks) {
            list.appendChild(trackRow(track, label))
            // その行だけの設定は、HTML に書いてあるものを行の下へ移す。
            if (track == Instrument.CHORD.trackIndex) list.appendChild(byId<HTMLElement>("mix-chord"))
            if (track == Instrument.BASS.trackIndex) list.appendChild(byId<HTMLElement>("mix-bass"))
        }

        choice("mix-sound-set", SoundSet.entries, song.soundSet, { it.label }) { sound(song.copy(soundSet = it)) }
        choice("mix-drum-kit", DrumKit.entries, song.drumKit, { it.label }) { sound(song.copy(drumKit = it)) }
        choice("mix-room", RoomSize.entries, song.roomSize, { it.label }) { levels(song.copy(roomSize = it)) }
        choice("mix-chord-style", ChordStyle.entries, song.chordStyle, { it.label }) { sound(song.copy(chordStyle = it)) }
        choice("mix-voicing", ChordVoicing.entries, song.chordVoicing, { it.label }) { sound(song.copy(chordVoicing = it)) }
        choice("mix-arp-speed", ArpeggioSpeed.entries, song.arpeggioSpeed, { it.label }) { sound(song.copy(arpeggioSpeed = it)) }
        choice("seq-bass-style", BassStyle.entries, song.bassStyle, { it.label }) { sound(song.copy(bassStyle = it)) }

        slider("mix-reverb", song.reverb, ::reverbLabel, onInput = { levels(song.copy(reverb = it)) })
        for ((id, instrument) in listOf("mix-chord-hold" to Instrument.CHORD, "mix-bass-hold" to Instrument.BASS)) {
            val track = instrument.trackIndex
            slider(id, song.track(track).hold, ::holdLabel, onChange = { sound(song.withTrack(track, song.track(track).copy(hold = it))) })
        }

        byId<HTMLButtonElement>("mix-unmute").onclick = { levels(allTracks { it.copy(muted = false) }) }
        byId<HTMLButtonElement>("mix-centre").onclick = { levels(allTracks { it.copy(pan = 0f) }) }
        refresh()
    }

    fun isMuted(track: Int): Boolean = song.track(track).muted

    fun toggleMute(track: Int) {
        val setting = song.track(track)
        levels(song.withTrack(track, setting.copy(muted = !setting.muted)))
    }

    private fun allTracks(change: (TrackSetting) -> TrackSetting): Song = song.copy(tracks = song.tracks.map(change))

    private fun levels(next: Song) {
        song = next
        refresh()
        onLevels()
    }

    private fun sound(next: Song) {
        song = next
        refresh()
        onSound()
    }

    /** 別のところから変わりうる表示を、設定に合わせる。 */
    private fun refresh() {
        for ((track, row) in rows) {
            val setting = song.track(track)
            row.mute.setAttribute("aria-pressed", setting.muted.toString())
            row.volume.value = percent(setting.volume)
            row.pan.value = setting.pan.toString()
        }
        // 効かないときに出ていても選びようがない。
        byId<HTMLElement>("mix-room-field").classList.toggle("hidden", song.reverb <= 0f)
        byId<HTMLElement>("mix-arp-field").classList.toggle("hidden", !song.chordStyle.chipArpeggio)
    }

    private fun trackRow(track: Int, label: String): HTMLElement {
        val row = document.createElement("div") as HTMLElement
        row.className = "mix-track"

        val mute = document.createElement("button") as HTMLButtonElement
        mute.type = "button"
        mute.className = "seq-mute" + (if (track >= Instrument.CHORD.trackIndex) " melodic" else "")
        mute.textContent = label
        mute.setAttribute("aria-label", "$label をミュート")
        mute.addEventListener("click", { toggleMute(track) })

        val volume = document.createElement("input") as HTMLInputElement
        volume.type = "range"
        volume.min = "0"
        volume.max = "100"
        volume.setAttribute("aria-label", "$label の音量")
        volume.addEventListener("input", {
            levels(song.withTrack(track, song.track(track).copy(volume = fraction(volume))))
        })

        val pan = document.createElement("select") as HTMLSelectElement
        pan.setAttribute("aria-label", "$label の定位")
        pan.setOptions(panChoices.map { (value, name) -> value.toString() to name })
        pan.addEventListener("change", {
            levels(song.withTrack(track, song.track(track).copy(pan = pan.value.toFloat())))
        })

        row.appendChild(mute)
        row.appendChild(volume)
        row.appendChild(pan)
        rows[track] = TrackRow(mute, volume, pan)
        return row
    }

    private fun <T : Enum<T>> choice(id: String, entries: List<T>, current: T, label: (T) -> String, onPick: (T) -> Unit) {
        val select = byId<HTMLSelectElement>(id)
        select.setOptions(entries.map { it.name to label(it) }, current.name)
        select.addEventListener("change", { onPick(entries.first { it.name == select.value }) })
    }

    /** [onInput] は動かしている間ずっと、[onChange] は離したときに 1 回だけ呼ばれる。 */
    private fun slider(
        id: String,
        initial: Float,
        label: (Float) -> String,
        onInput: (Float) -> Unit = {},
        onChange: (Float) -> Unit = {},
    ) {
        val input = byId<HTMLInputElement>(id)
        val output = byId<HTMLElement>("$id-label")
        input.value = percent(initial)
        output.textContent = label(initial)
        input.addEventListener("input", {
            output.textContent = label(fraction(input))
            onInput(fraction(input))
        })
        input.addEventListener("change", { onChange(fraction(input)) })
    }

    private fun percent(value: Float): String = (value * 100).roundToInt().toString()

    private fun fraction(input: HTMLInputElement): Float = input.value.toInt() / 100f

    /** 残響のつまみの位置を言葉にする（本家と同じ区切り）。 */
    private fun reverbLabel(amount: Float): String = when {
        amount <= 0f -> "なし"
        amount < 0.3f -> "うっすら"
        amount < 0.6f -> "標準"
        amount < 0.85f -> "深め"
        else -> "たっぷり"
    }

    private fun holdLabel(hold: Float): String = when {
        hold < 0.2f -> "短"
        hold < 0.42f -> "やや短"
        hold <= 0.58f -> "標準"
        hold <= 0.8f -> "やや長"
        else -> "長"
    }
}
