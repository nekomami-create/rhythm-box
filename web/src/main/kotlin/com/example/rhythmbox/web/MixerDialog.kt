package com.example.rhythmbox.web

import com.example.rhythmbox.core.Instrument
import com.example.rhythmbox.core.RoomSize
import com.example.rhythmbox.core.Song
import com.example.rhythmbox.core.TRACK_COUNT
import com.example.rhythmbox.core.TrackSetting
import kotlinx.browser.document
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.HTMLSelectElement
import org.w3c.dom.events.Event
import kotlin.math.abs

/**
 * ミキサー（Android 版の MixerDialog に相当）。どの画面からも開ける。
 * 音色と弾き方は [SoundDialog] に分けてある。
 *
 * 設定は [SongStore] の開いている曲に入る。鑑賞モードの画面で開いたときは、流れている音の
 * 音量・定位・ミュート・残響を変える（[AppreciationScreen.mix]）。
 */
object MixerDialog {
    private val listening: Boolean get() = currentScreen == "appreciate"
    private val song: Song get() = if (listening) AppreciationScreen.mix else SongStore.song

    /** 音量・定位・ミュート・残響が変わった（ノードの値だけで済む）。 */
    private var onLevels: () -> Unit = {}

    private class TrackRow(val mute: HTMLButtonElement, val volume: HTMLInputElement, val pan: HTMLSelectElement)

    private val tracks: List<Pair<Int, String>> =
        List(TRACK_COUNT) { it to Words.sound(it).name }

    private val rows = mutableMapOf<Int, TrackRow>()

    private val fields = SettingFields { song }

    /** ミキサーで変えられる設定だけを抜き出したもの。音の長さ（[TrackSetting.hold]）は「音色」のもの。 */
    private data class Mix(val tracks: List<TrackSetting>, val reverb: Float, val room: RoomSize)

    private fun mixOf(song: Song) =
        Mix(List(TRACK_COUNT) { song.track(it).copy(hold = TrackSetting().hold) }, song.reverb, song.roomSize)

    private lateinit var reset: ResetButton<Mix>

    private val panChoices = listOf(-1f to "左", -0.5f to "左寄", 0f to "中央", 0.5f to "右寄", 1f to "右")

    fun init(onLevels: () -> Unit) {
        this.onLevels = onLevels
        val dialog = byId<HTMLElement>("mixer-dialog")
        byId<HTMLButtonElement>("seq-mixer").onclick = {
            dialog.classList.toggle("listening", listening)
            byId<HTMLElement>("mixer-title").textContent = if (listening) "ミキサー（鑑賞モード）" else "ミキサー"
            byId<HTMLElement>("mix-about").textContent = if (listening) "鑑賞モードで流れる曲の音量と響きを変えます。自分で作った曲の設定は変わりません。" else "開いている曲の音量と響きを変えます。楽器の音は「音色」で選べます。"
            refresh()
            dialog.asDynamic().showModal()
        }
        byId<HTMLButtonElement>("mix-close").onclick = { dialog.asDynamic().close() }
        // 中身は子要素が覆っているので、dialog 自身へのクリックは枠の外（背景）だけ。
        dialog.addEventListener("click", { e: Event -> if (e.target == dialog) dialog.asDynamic().close() })

        val list = byId<HTMLElement>("mix-tracks")
        for ((track, label) in tracks) list.appendChild(trackRow(track, label))

        fields.choice("mix-room", RoomSize.entries, { it.roomSize }, { it.label }) { levels(song.copy(roomSize = it)) }
        fields.slider("mix-reverb", { it.reverb }, ::reverbLabel, onInput = { levels(song.copy(reverb = it)) })
        // ハネは「テンポ」にあるが、鳴らす時刻が変わるだけなので、ここで一緒に扱う。
        fields.slider("seq-swing", { it.swing }, ::swingLabel, onInput = { levels(song.copy(swing = it)) })

        byId<HTMLButtonElement>("mix-unmute").onclick = { levels(allTracks { it.copy(muted = false) }) }
        byId<HTMLButtonElement>("mix-centre").onclick = { levels(allTracks { it.copy(pan = 0f) }) }
        reset = ResetButton(
            byId("mix-reset"), "すべて標準にリセット", { mixOf(if (listening) AppreciationScreen.startMix else Song(id = "", name = "")) }, { mixOf(song) },
            write = { mix ->
                val tracks = mix.tracks.mapIndexed { track, it -> it.copy(hold = song.track(track).hold) }
                levels(song.copy(tracks = tracks, reverb = mix.reverb, roomSize = mix.room))
            },
            owner = { song.id },
        )
        refresh()
    }

    fun toggleMute(track: Int) {
        val setting = song.track(track)
        levels(song.withTrack(track, setting.copy(muted = !setting.muted)))
    }

    private fun allTracks(change: (TrackSetting) -> TrackSetting): Song = song.copy(tracks = song.tracks.map(change))

    private fun levels(next: Song) {
        if (listening) AppreciationScreen.mix = next else SongStore.update { next }
        refresh()
        if (!listening) onLevels()
    }

    /** 表示を、開いている曲の設定に合わせる。 */
    fun refresh() {
        fields.sync()
        reset.refresh()
        for ((track, row) in rows) {
            val setting = song.track(track)
            row.mute.setAttribute("aria-pressed", setting.muted.toString())
            row.volume.value = SettingFields.percent(setting.volume)
            row.pan.value = panChoices.minBy { abs(it.first - setting.pan) }.first.toString()
        }
        // 効かないときに出ていても選びようがない。
        byId<HTMLElement>("mix-room-field").classList.toggle("hidden", song.reverb <= 0f)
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
            levels(song.withTrack(track, song.track(track).copy(volume = SettingFields.fraction(volume))))
        })

        val pan = document.createElement("select") as HTMLSelectElement
        pan.setAttribute("aria-label", "$label の左右")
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

    /** 残響のつまみの位置を言葉にする（本家と同じ区切り）。 */
    private fun reverbLabel(amount: Float): String = when {
        amount <= 0f -> "なし"
        amount < 0.3f -> "うっすら"
        amount < 0.6f -> "標準"
        amount < 0.85f -> "深め"
        else -> "たっぷり"
    }

    /** ハネのつまみの位置を言葉にする（本家と同じ区切り）。 */
    private fun swingLabel(swing: Float): String = when {
        swing < 0.04f -> "まっすぐ"
        swing < 0.5f -> "軽く"
        swing < 0.8f -> "三連"
        else -> "強め"
    }
}
