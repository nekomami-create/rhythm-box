package com.example.rhythmbox.web

import com.example.rhythmbox.core.ArpeggioSpeed
import com.example.rhythmbox.core.BassStyle
import com.example.rhythmbox.core.ChordStyle
import com.example.rhythmbox.core.ChordVoicing
import com.example.rhythmbox.core.DrumKit
import com.example.rhythmbox.core.Instrument
import com.example.rhythmbox.core.Song
import com.example.rhythmbox.core.SoundSet
import com.example.rhythmbox.core.ToneSynth
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.events.Event

/**
 * 「音色」。どんな音で、どう弾くかを、ドラム・コード・ベース・リードごとに決める。
 *
 * 本家ではミキサーの中にあるもの。音量のつまみに埋もれて見つけにくいので、別の道具に分けた。
 * 鑑賞モードの音色は曲調が決めるので、そこでは出さない。
 */
object SoundDialog {
    private val song: Song get() = SongStore.song

    /** 音を用意し直す。 */
    private var onSound: () -> Unit = {}
    private val fields = SettingFields { song }

    fun init(onSound: () -> Unit) {
        this.onSound = onSound
        val dialog = byId<HTMLElement>("sound-dialog")
        byId<HTMLButtonElement>("tool-sound").onclick = {
            refresh()
            dialog.asDynamic().showModal()
        }
        byId<HTMLButtonElement>("sound-close").onclick = { dialog.asDynamic().close() }
        // 中身は子要素が覆っているので、dialog 自身へのクリックは枠の外（背景）だけ。
        dialog.addEventListener("click", { e: Event -> if (e.target == dialog) dialog.asDynamic().close() })

        fields.choice("mix-sound-set", SoundSet.entries, { it.soundSet }, { it.label }) { change(song.copy(soundSet = it)) }
        fields.choice("mix-drum-kit", DrumKit.entries, { it.drumKit }, { it.label }) { change(song.copy(drumKit = it)) }
        fields.choice("mix-chord-style", ChordStyle.entries, { it.chordStyle }, { it.label }) { change(song.copy(chordStyle = it)) }
        fields.choice("mix-voicing", ChordVoicing.entries, { it.chordVoicing }, { it.label }) { change(song.copy(chordVoicing = it)) }
        fields.choice("mix-arp-speed", ArpeggioSpeed.entries, { it.arpeggioSpeed }, { it.label }) { change(song.copy(arpeggioSpeed = it)) }
        fields.choice("seq-bass-style", BassStyle.entries, { it.bassStyle }, Words::of) { change(song.copy(bassStyle = it)) }
        fields.choice("mix-lead-voice", ToneSynth.LeadVoice.entries, { it.leadVoice }, { it.label }) { change(song.copy(leadVoice = it)) }
        fields.slider("mix-vibrato", { it.leadVibrato }, ::vibratoLabel, onChange = { change(song.copy(leadVibrato = it)) })
        val holds = listOf(
            "mix-chord-hold" to Instrument.CHORD,
            "mix-bass-hold" to Instrument.BASS,
            "mix-lead-hold" to Instrument.LEAD,
        )
        for ((id, instrument) in holds) {
            val track = instrument.trackIndex
            fields.slider(id, { it.track(track).hold }, ::holdLabel, onChange = {
                change(song.withTrack(track, song.track(track).copy(hold = it)))
            })
        }
        refresh()
    }

    private fun change(next: Song) {
        SongStore.update { next }
        refresh()
        onSound()
    }

    /** 表示を、開いている曲の設定に合わせる。 */
    fun refresh() {
        fields.sync()
        // 効かないときに出ていても選びようがない。
        byId<HTMLElement>("mix-arp-field").classList.toggle("hidden", !song.chordStyle.chipArpeggio)
    }

    /** 揺れのつまみの位置を言葉にする（本家と同じ区切り）。 */
    private fun vibratoLabel(amount: Float): String = when {
        amount < 0.05f -> "なし"
        amount < 0.35f -> "浅め"
        amount < 0.7f -> "標準"
        else -> "深め"
    }

    private fun holdLabel(hold: Float): String = when {
        hold < 0.2f -> "短"
        hold < 0.42f -> "やや短"
        hold <= 0.58f -> "標準"
        hold <= 0.8f -> "やや長"
        else -> "長"
    }
}
