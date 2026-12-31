package com.example.rhythmbox.web

import com.example.rhythmbox.core.DrumKit
import com.example.rhythmbox.core.DrumSynth
import com.example.rhythmbox.core.ExportScope
import com.example.rhythmbox.core.MidiExporter
import com.example.rhythmbox.core.OfflineRenderer
import com.example.rhythmbox.core.PlaybackEngine
import com.example.rhythmbox.core.PlaybackPlan
import com.example.rhythmbox.core.SongEditor
import com.example.rhythmbox.core.formatDuration
import kotlinx.browser.document
import kotlinx.browser.window
import org.khronos.webgl.Int8Array
import org.w3c.dom.HTMLAnchorElement
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.events.Event
import org.w3c.dom.url.URL

/**
 * 音声か MIDI の書き出し（Android 版の ExportDialog に相当）。曲構成・チェーン・
 * 開いているパターンから範囲を選ぶ。音声の形式だけ本家（M4A）と違って MP3。
 */
object ExportDialog {
    private const val DEFAULT_REPEATS = 2

    /** 音を描くのを、一度に何ミリ秒まで続けるか。合間に画面が動く。 */
    private const val SLICE_MILLIS = 40.0

    /** 隠れているあいだは、ブラウザが合間を 1 秒以上あけるので、まとめて進める。 */
    private const val HIDDEN_SLICE_MILLIS = 900.0

    private val sampleRate = PlaybackEngine.DEFAULT_SAMPLE_RATE
    private val drumSamples by lazy { DrumSynth.renderAll(sampleRate) }
    private val chipDrumSamples by lazy { DrumSynth.renderAll(sampleRate, DrumKit.CHIP) }

    private lateinit var dialog: HTMLElement
    private var midi = false
    private var scope = ExportScope.SONG
    private var repeats = DEFAULT_REPEATS

    /** 開いたときのパターン。鳴っている曲が先へ進んでも、変わらないように控える。 */
    private var pattern = 0

    /** 選んである範囲の並び。 */
    private var plan = PlaybackPlan(emptyList(), emptyList())

    /** 音声を作っている最中の番号。閉じたら進めて、続きをやめさせる。 */
    private var runs = 0
    private var working = false
    private var url: String? = null

    fun init() {
        dialog = byId("export-dialog")
        byId<HTMLButtonElement>("tool-export").onclick = { open() }
        byId<HTMLButtonElement>("song-mp3").onclick = { choose(midi = false) }
        byId<HTMLButtonElement>("song-midi").onclick = { choose(midi = true) }
        val scopes = byId<HTMLElement>("export-scopes")
        for (option in ExportScope.entries) {
            val button = document.createElement("button") as HTMLButtonElement
            button.type = "button"
            button.onclick = {
                scope = option
                redraw()
            }
            scopes.appendChild(button)
        }
        byId<HTMLButtonElement>("export-less").onclick = { repeat(repeats - 1) }
        byId<HTMLButtonElement>("export-more").onclick = { repeat(repeats + 1) }
        byId<HTMLButtonElement>("export-start").onclick = { if (midi) exportMidi() else exportAudio() }
        byId<HTMLButtonElement>("export-close").onclick = { dialog.asDynamic().close() }
        // 中身は子要素が覆っているので、dialog 自身へのクリックは枠の外（背景）だけ。作っている最中は閉じない。
        dialog.addEventListener("click", { e: Event -> if (e.target == dialog && !working) dialog.asDynamic().close() })
        dialog.addEventListener("close", {
            runs++
            working = false
            forget()
        })
    }

    private fun open() {
        pattern = SequencerScreen.holdPattern()
        scope = if (SongStore.song.arrangement.isEmpty()) ExportScope.CHAIN else ExportScope.SONG
        repeats = DEFAULT_REPEATS
        choose(midi)
        dialog.asDynamic().showModal()
    }

    private fun choose(midi: Boolean) {
        this.midi = midi
        byId<HTMLElement>("export-note").textContent = if (midi) {
            "音符のデータ（.mid）を保存します。作曲ソフト（DAW）で開くと、続きを作れます。" +
                "ドラム（チャンネル 10）・コード・ベース・リードは、別々のトラックに分かれます。" +
                "音の強さとハネは入りますが、音量・ミュート・音色は入りません。"
        } else {
            "そのまま聴ける音声ファイル（.mp3）を保存します。ミュートした楽器の音は入りません。"
        }
        redraw()
    }

    private fun repeat(times: Int) {
        repeats = times.coerceIn(1, ExportScope.MAX_REPEATS)
        redraw()
    }

    /** 選び直したら、前にできたものは引っ込める。 */
    private fun redraw() {
        forget()
        message("")
        val song = SongStore.song
        plan = scope.plan(song, pattern, repeats)
        val buttons = byId<HTMLElement>("export-scopes").children
        ExportScope.entries.forEachIndexed { index, option ->
            val button = buttons.item(index) as HTMLButtonElement
            val empty = option == ExportScope.SONG && song.arrangement.isEmpty()
            val detail = when {
                empty -> "曲構成にパターンがありません"
                option == ExportScope.CHAIN -> SongEditor.chainLabel(song, SongEditor.usedPatterns(song, pattern))
                option == ExportScope.PATTERN -> "パターン ${song.pattern(pattern).name}"
                else -> "${song.totalBars()} 小節"
            }
            button.innerHTML = ""
            for ((tag, text) in listOf("span" to Words.of(option), "small" to detail)) {
                button.appendChild(document.createElement(tag).also { it.textContent = text })
            }
            button.setAttribute("aria-pressed", (option == scope).toString())
            button.disabled = empty || working
        }
        for ((id, chosen) in listOf("song-mp3" to !midi, "song-midi" to midi)) {
            val kind = byId<HTMLButtonElement>(id)
            kind.setAttribute("aria-pressed", chosen.toString())
            kind.disabled = working
        }
        byId<HTMLElement>("export-repeat").classList.toggle("hidden", scope == ExportScope.SONG)
        byId<HTMLElement>("export-times").textContent = "$repeats 回"
        byId<HTMLButtonElement>("export-less").disabled = working || repeats <= 1
        byId<HTMLButtonElement>("export-more").disabled = working || repeats >= ExportScope.MAX_REPEATS
        byId<HTMLElement>("export-length").textContent = "書き出し: ${ExportScope.lengthLabel(song, plan)}"
        byId<HTMLButtonElement>("export-start").disabled = working
        byId<HTMLElement>("export-close").textContent = if (working) "中止" else "閉じる"
    }

    private fun message(text: String) {
        byId<HTMLElement>("export-status").textContent = text
    }

    private fun forget() {
        url?.let { URL.revokeObjectURL(it) }
        url = null
        byId<HTMLElement>("export-download").classList.add("hidden")
    }

    private fun exportMidi() {
        val song = SongStore.song
        val plan = plan
        try {
            val bytes = MidiExporter.export(song, plan)
            download("${SongsDialog.safeName(song)}.mid", bytes, "audio/midi")
            message("MIDI を書き出しました（${plan.barCount} 小節 ・ ${bytes.size / 1024 + 1} KB）")
        } catch (e: Throwable) {
            message("書き出せませんでした: ${e.message}")
        }
    }

    private fun exportAudio() {
        // 計算と取り合って、鳴っている音が途切れる（本家も止める）。
        SequencerScreen.stop()
        AppreciationScreen.stop()
        val song = SongStore.song
        val plan = plan
        val run = ++runs
        working = true
        redraw()
        message("書き出しています… 0 %")

        fun fail(e: Throwable) {
            working = false
            redraw()
            message("書き出せませんでした: ${e.message}")
        }

        fun finish(chunks: List<Int8Array>, seconds: Double) {
            working = false
            redraw()
            val made = blobUrl(chunks, "audio/mpeg")
            url = made
            val link = byId<HTMLAnchorElement>("export-download")
            link.href = made
            link.download = "${SongsDialog.safeName(song)}.mp3"
            link.classList.remove("hidden")
            val tenths = chunks.sumOf { it.length } * 10L / (1024 * 1024)
            message("書き出しました（${formatDuration(seconds)} ・ ${tenths / 10}.${tenths % 10} MB）")
        }

        var steps: OfflineRenderer.Steps? = null
        val writer = Mp3Writer(sampleRate)
        fun advance() {
            if (run != runs) return
            try {
                val now = steps ?: OfflineRenderer.Steps(
                    song, plan, drumSamples, sampleRate, chipVoiceSamples = chipDrumSamples,
                ).also { steps = it }
                val slice = if (document.asDynamic().hidden == true) HIDDEN_SLICE_MILLIS else SLICE_MILLIS
                val until = window.performance.now() + slice
                while (window.performance.now() < until) {
                    val block = now.next()
                    if (block == null) {
                        finish(writer.finish(), now.total.toDouble() / sampleRate)
                        return
                    }
                    writer.write(block)
                }
                message("書き出しています… ${(now.progress * 100).toInt()} %")
                window.setTimeout(::advance, 0)
            } catch (e: Throwable) {
                fail(e)
            }
        }
        // 直後に描画を挟まないと、知らせが出る前に最初の計算が始まる。
        window.setTimeout(::advance, 30)
    }
}
