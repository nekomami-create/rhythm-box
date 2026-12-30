package com.example.rhythmbox.web

import com.example.rhythmbox.core.DrumKit
import com.example.rhythmbox.core.DrumSynth
import com.example.rhythmbox.core.Genre
import com.example.rhythmbox.core.PlaybackEngine
import kotlinx.browser.window
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLSelectElement

/**
 * 「鑑賞モード」画面。
 *
 * 元のアプリと同じく、終わりなく生成し続けて流しっぱなしにする
 * （[LiveAppreciation] が [com.example.rhythmbox.core.Appreciation.Stream] を
 * 伸ばし続けながら、Tone.js の Transport で正確なタイミングで鳴らす）。
 * 曲という単位が無いので、MP3 書き出しはこの画面には無い
 * （曲構成の画面にはある）。選べるのはジャンルだけ（本家と同じ）。
 */
object AppreciationScreen {
    private val sampleRate = PlaybackEngine.DEFAULT_SAMPLE_RATE
    private val drumSamples by lazy { DrumSynth.renderAll(sampleRate) }
    private val chipDrumSamples by lazy { DrumSynth.renderAll(sampleRate, DrumKit.CHIP) }

    private var engine: LiveAppreciation? = null
    private var rafHandle: Int? = null

    fun init() {
        val genreSelect = byId<HTMLSelectElement>("appr-genre")
        genreSelect.setOptions(listOf("auto" to "おまかせ") + Genre.entries.map { it.name to it.label })

        val button = byId<HTMLButtonElement>("appr-generate")
        val status = byId<HTMLElement>("appr-status")
        window.addEventListener("resize", { if (currentScreen == "appreciate") show() })
        button.textContent = "開始"

        button.onclick = {
            val current = engine
            if (current == null) {
                // 時計（Transport）は 1 つなので、曲と同時には鳴らせない（本家と同じ）。
                SequencerScreen.stop()
                button.disabled = true
                status.textContent = "準備しています…"
                window.setTimeout({
                    try {
                        val genre = genreSelect.value.takeUnless { it == "auto" }?.let { Genre.valueOf(it) }
                        // 調は本家と同じく選ばせない。場面ごとに移り変わる。
                        val live = LiveAppreciation(genre, null, drumSamples, chipDrumSamples, sampleRate)
                        engine = live
                        live.start start@{
                            if (engine !== live) {
                                live.stop()
                                return@start
                            }
                            status.textContent = "再生中。止めるまで終わりなく続きます。"
                            byId<HTMLElement>("screen-appreciate").classList.add("playing")
                            button.textContent = "停止"
                            button.disabled = false
                            startPicture(live)
                        }
                    } catch (e: Throwable) {
                        status.textContent = "失敗しました: ${e.message}"
                        engine = null
                        button.disabled = false
                    }
                }, 10)
            } else {
                stop()
            }
        }
    }

    fun stop() {
        val current = engine ?: return
        current.stop()
        engine = null
        byId<HTMLElement>("appr-status").textContent = "停止しました。"
        byId<HTMLElement>("screen-appreciate").classList.remove("playing")
        stopPicture()
        val button = byId<HTMLButtonElement>("appr-generate")
        button.textContent = "開始"
        button.disabled = false
    }

    // --- 絵 -----------------------------------------------------------------

    private val picture by lazy { AppreciationPicture(byId("appr-sky"), byId("appr-canvas")) }

    /** この画面を開いたとき。鳴っていなければ、止まった景色を描く。 */
    fun show() {
        if (engine == null) picture.still()
    }

    private fun stopPicture() {
        rafHandle?.let { window.cancelAnimationFrame(it) }
        rafHandle = null
        shown = null
        showInfo(null)
        show()
    }

    private fun startPicture(live: LiveAppreciation) {
        fun frame(timestamp: Double) {
            // ほかの画面を見ているあいだは描かない（音は続く）。
            if (currentScreen == "appreciate") {
                picture.frame(live, timestamp)
                live.heardStep()?.let { showInfo(live, it.toInt()) }
            }
            rafHandle = window.requestAnimationFrame(::frame)
        }
        rafHandle = window.requestAnimationFrame(::frame)
    }

    private var shown: List<String>? = null

    private fun showInfo(live: LiveAppreciation, step: Int) {
        val block = live.seenAt(step) ?: return
        val status = block.status
        showInfo(
            listOf(
                block.chords[step - block.startStep].name,
                status.section.label,
                "${status.genre.label} ・ ${status.key.name} ・ ${status.bpm} BPM",
            ),
        )
    }

    /** 和音・場所・ジャンルと調とテンポ（本家と同じ中身）。変わったときだけ書き換える。 */
    private fun showInfo(texts: List<String>?) {
        if (texts != null && texts == shown) return
        shown = texts
        listOf("appr-chord", "appr-section", "appr-scene").forEachIndexed { index, id ->
            byId<HTMLElement>(id).textContent = texts?.get(index) ?: ""
        }
    }
}
