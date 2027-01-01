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
import org.w3c.dom.HTMLSelectElement
import org.w3c.dom.events.Event

/**
 * 「音色」。どんな音で、どう弾くかを、ドラム・コード・ベース・リードごとに決める。
 *
 * 本家ではミキサーの中にあるもの。音量のつまみに埋もれて見つけにくいので、別の道具に分けた。
 * 鑑賞モードで開いたときは、流れている音の音色を変える（[AppreciationScreen.sound]）。そこでは
 * 「ジャンルに合わせる」も選べる。
 */
object SoundDialog {
    private val listening: Boolean get() = currentScreen == "appreciate"
    private val song: Song get() = if (listening) AppreciationScreen.mix else SongStore.song

    /** 音を用意し直す。 */
    private var onSound: () -> Unit = {}
    private val fields = SettingFields { song }

    /** 鑑賞モードでも選べる音色の欄を、いまの設定に合わせ直す処理。 */
    private val voices = mutableListOf<() -> Unit>()

    fun init(onSound: () -> Unit) {
        this.onSound = onSound
        val dialog = byId<HTMLElement>("sound-dialog")
        byId<HTMLButtonElement>("tool-sound").onclick = {
            dialog.classList.toggle("listening", listening)
            byId<HTMLElement>("sound-title").textContent = if (listening) "音色（鑑賞モード）" else "音色"
            byId<HTMLElement>("sound-about").textContent =
                if (listening) "鑑賞モードで流れる曲の音色を変えます。自分で作った曲の音色は変わりません。選んだ音色は、別のジャンルに変えても続きます。"
                else "開いている曲の音色を選びます。すべてのパターンの音色が変わります。再生しながらでも選べます。"
            refresh()
            dialog.asDynamic().showModal()
        }
        byId<HTMLButtonElement>("sound-close").onclick = { dialog.asDynamic().close() }
        // 中身は子要素が覆っているので、dialog 自身へのクリックは枠の外（背景）だけ。
        dialog.addEventListener("click", { e: Event -> if (e.target == dialog) dialog.asDynamic().close() })

        voice("mix-sound-set", SoundSet.entries, { it.label }, { it.soundSet }, { song, it -> song.copy(soundSet = it) }, { it.soundSet }) { sound, it ->
            sound.copy(soundSet = it)
        }
        voice("mix-drum-kit", DrumKit.entries, { it.label }, { it.drumKit }, { song, it -> song.copy(drumKit = it) }, { it.drumKit }) { sound, it ->
            sound.copy(drumKit = it)
        }
        voice("seq-bass-style", BassStyle.entries, Words::of, { it.bassStyle }, { song, it -> song.copy(bassStyle = it) }, { it.bassStyle }) { sound, it ->
            sound.copy(bassStyle = it)
        }
        voice(
            "mix-lead-voice", ToneSynth.LeadVoice.entries, { it.label },
            { it.leadVoice }, { song, it -> song.copy(leadVoice = it) }, { it.leadVoice },
        ) { sound, it -> sound.copy(leadVoice = it) }
        fields.choice("mix-chord-style", ChordStyle.entries, { it.chordStyle }, Words::of) { change(song.copy(chordStyle = it)) }
        fields.choice("mix-voicing", ChordVoicing.entries, { it.chordVoicing }, { it.label }) { change(song.copy(chordVoicing = it)) }
        fields.choice("mix-arp-speed", ArpeggioSpeed.entries, { it.arpeggioSpeed }, { it.label }) { change(song.copy(arpeggioSpeed = it)) }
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

    /**
     * 曲でも鑑賞モードでも選べる欄。曲では [inSong] を読んで [toSong] で書き、
     * 鑑賞モードでは [heard] を読んで [toHeard] で書く（null は「ジャンルに合わせる」）。
     */
    private fun <T : Enum<T>> voice(
        id: String,
        entries: List<T>,
        label: (T) -> String,
        inSong: (Song) -> T,
        toSong: (Song, T) -> Song,
        heard: (ListeningSound) -> T?,
        toHeard: (ListeningSound, T?) -> ListeningSound,
    ) {
        val select = byId<HTMLSelectElement>(id)
        val named = entries.map { it.name to label(it) }
        var shownFor: Boolean? = null
        voices += {
            if (shownFor != listening) select.setOptions(if (listening) listOf("" to "ジャンルに合わせる") + named else named)
            shownFor = listening
            select.value = (if (listening) heard(AppreciationScreen.sound) else inSong(SongStore.song))?.name ?: ""
        }
        select.addEventListener("change", {
            val picked = entries.firstOrNull { it.name == select.value }
            if (listening) {
                AppreciationScreen.changeSound(toHeard(AppreciationScreen.sound, picked))
                refresh()
            } else if (picked != null) {
                change(toSong(song, picked))
            }
        })
    }

    private fun change(next: Song) {
        if (listening) {
            AppreciationScreen.changeSound(AppreciationScreen.sound, next)
            refresh()
            return
        }
        SongStore.update { next }
        changed()
        KnobScreen.redrawAll()
    }

    /** ほかの画面で、曲の音色を変えた。 */
    fun changed() {
        refresh()
        onSound()
    }

    /** 表示を、開いている曲の設定に合わせる。 */
    fun refresh() {
        fields.sync()
        for (voice in voices) voice()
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
