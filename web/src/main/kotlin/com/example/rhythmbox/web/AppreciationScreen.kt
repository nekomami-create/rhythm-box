package com.example.rhythmbox.web

import com.example.rhythmbox.core.DrumKit
import com.example.rhythmbox.core.DrumSynth
import com.example.rhythmbox.core.Genre
import com.example.rhythmbox.core.PlaybackEngine
import com.example.rhythmbox.core.Song
import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement

/**
 * 「鑑賞モード」画面。
 *
 * 元のアプリと同じく、終わりなく生成し続けて流しっぱなしにする
 * （[LiveAppreciation] が [com.example.rhythmbox.core.Appreciation.Stream] を
 * 伸ばし続けながら、Tone.js の Transport で正確なタイミングで鳴らす）。
 * 曲という単位が無いので、MP3 書き出しはこの画面には無い
 * （曲構成の画面にはある）。
 *
 * 曲調（ジャンル）は、流れているあいだもボタンで変えられる（本家は、止めて選び直す）。
 * 音量などの設定（[mix]）と音色（[sound]）は開いている曲とは別に持ち、曲には触らない。
 */
object AppreciationScreen {
    private val sampleRate = PlaybackEngine.DEFAULT_SAMPLE_RATE
    private val drumSamples by lazy { DrumSynth.renderAll(sampleRate) }
    private val chipDrumSamples by lazy { DrumSynth.renderAll(sampleRate, DrumKit.CHIP) }

    private var engine: LiveAppreciation? = null
    private var rafHandle: Int? = null

    /** 選んである曲調。null は「おまかせ」。 */
    private var genre: Genre? = null
    private val genreButtons = mutableListOf<Pair<Genre?, HTMLButtonElement>>()

    /** 音の出口。使い回す。 */
    private var graph: MixerGraph? = null

    /** 音量・定位・ミュート・残響。ページを開き直すと、はじめに戻る。 */
    var mix = Song(id = "listening", name = "")
        set(value) {
            field = value
            graph?.apply(value)
        }

    /** 自分で選んだ音色。ページを開き直すと、曲調まかせに戻る。 */
    var sound = ListeningSound()
        private set

    /** 音色を変える。[levels] には、音の長さと揺れが入っている。 */
    fun changeSound(next: ListeningSound, levels: Song = mix) {
        sound = next
        mix = levels
        engine?.remake()
    }

    /** 流れている音のテンポ。流れていなければ null。 */
    val bpm: Int? get() = engine?.takeIf { sounding }?.bpm

    /** 準備が済んで、鳴っている。 */
    private var sounding = false

    fun setBpm(value: Int, done: Boolean) {
        if (sounding) engine?.setBpm(value, done)
    }

    fun init() {
        val row = byId<HTMLElement>("appr-genres")
        for (choice in listOf(null) + Genre.entries) {
            val button = document.createElement("button") as HTMLButtonElement
            button.type = "button"
            button.textContent = choice?.label ?: "おまかせ"
            button.onclick = { choose(choice) }
            row.appendChild(button)
            genreButtons += choice to button
        }
        redrawGenres()

        val button = byId<HTMLButtonElement>("appr-generate")
        window.addEventListener("resize", { if (currentScreen == "appreciate") show() })
        button.textContent = "開始"

        button.onclick = { if (engine == null) play() else stop() }
    }

    /** 曲調を選ぶ。止まっていれば流し始め、流れていれば、止めずに次の小節から変える。 */
    private fun choose(next: Genre?) {
        genre = next
        redrawGenres()
        if (engine == null) play() else if (sounding) engine?.change(next)
    }

    private fun redrawGenres() {
        for ((choice, button) in genreButtons) button.setAttribute("aria-pressed", (choice == genre).toString())
    }

    /** 流し始める。もう流れていれば、そのまま。 */
    fun play() {
        if (engine != null) return
        val button = byId<HTMLButtonElement>("appr-generate")
        val status = byId<HTMLElement>("appr-status")
        // 時計（Transport）は 1 つなので、曲と同時には鳴らせない（本家と同じ）。
        SequencerScreen.stop()
        button.disabled = true
        status.textContent = "準備しています…"
        window.setTimeout({
            try {
                val asked = genre
                val live = LiveAppreciation(asked, drumSamples, chipDrumSamples, ::outlet, { sound to mix }, sampleRate)
                engine = live
                live.start start@{
                    if (engine !== live) {
                        live.stop()
                        return@start
                    }
                    sounding = true
                    status.textContent = PLAYING
                    byId<HTMLElement>("screen-appreciate").classList.add("playing")
                    button.textContent = "停止"
                    button.disabled = false
                    // 準備を待つあいだに、選び直していた。
                    if (genre != asked) live.change(genre)
                    Tools.redraw()
                    startPicture(live)
                }
            } catch (e: Throwable) {
                status.textContent = "曲を始められませんでした: ${e.message}"
                engine = null
                button.disabled = false
            }
        }, 10)
    }

    fun stop() {
        val current = engine ?: return
        current.stop()
        engine = null
        sounding = false
        byId<HTMLElement>("appr-status").textContent = "停止しました。"
        byId<HTMLElement>("screen-appreciate").classList.remove("playing")
        stopPicture()
        val button = byId<HTMLButtonElement>("appr-generate")
        button.textContent = "開始"
        button.disabled = false
        Tools.redraw()
    }

    private fun outlet(ctx: dynamic): MixerGraph {
        val made = graph ?: MixerGraph(ctx)
        graph = made
        made.apply(mix)
        return made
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
                val status = byId<HTMLElement>("appr-status")
                val text = if (live.changing) CHANGING else PLAYING
                if (status.textContent != text) status.textContent = text
            }
            rafHandle = window.requestAnimationFrame(::frame)
        }
        rafHandle = window.requestAnimationFrame(::frame)
    }

    private const val PLAYING = "再生中です。「停止」を押すまで、新しい曲が続きます。"
    private const val CHANGING = "選んだジャンルの曲を用意しています…"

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
