package com.example.rhythmbox.web

import com.example.rhythmbox.core.Appreciation
import com.example.rhythmbox.core.Excerpt
import com.example.rhythmbox.core.GameScene
import com.example.rhythmbox.core.Genre
import com.example.rhythmbox.core.PlaybackEngine
import com.example.rhythmbox.core.STEPS_PER_BAR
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

    private var engine: LiveAppreciation? = null
    private var rafHandle: Int? = null

    /** 選んである曲調。null は「おまかせ」。 */
    private var genre: Genre? = null
    private val genreButtons = mutableListOf<Pair<Genre?, HTMLButtonElement>>()

    /** ゲームを選んでいるときの場面。null は「おまかせ」。 */
    private var scene: GameScene? = null
    private lateinit var scenes: SceneRow

    /** 音の出口。使い回す。 */
    private var graph: MixerGraph? = null

    /** はじめの音量・定位・ミュート・残響。楽器は左右に散らしておく。 */
    val startMix = Song(id = "listening", name = "").let { song ->
        song.copy(tracks = song.tracks.mapIndexed { track, setting -> setting.copy(pan = Appreciation.PANS[track]) })
    }

    /** 音量・定位・ミュート・残響。ページを開き直すと、はじめに戻る。 */
    var mix = startMix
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

    /** 流れている音の音色を、曲の形にしたもの。流れていなければ null。 */
    val soundNow: Song? get() = engine?.takeIf { sounding }?.let { sound.on(mix, it.status.recipe) }

    /** 流れている音を [next] の音源とメロディの音色にする。替えないほうは、ジャンルまかせのまま残す。 */
    fun changeVoices(next: Song) {
        val now = soundNow ?: return
        changeSound(
            sound.copy(
                soundSet = if (next.soundSet == now.soundSet) sound.soundSet else next.soundSet,
                leadVoice = if (next.leadVoice == now.leadVoice) sound.leadVoice else next.leadVoice,
            ),
        )
    }

    /** 鑑賞モードの音色を、ジャンルごとの元の音に戻す。 */
    fun resetSound() {
        if (sound == ListeningSound()) return
        changeSound(ListeningSound())
        SoundDialog.refresh()
        KnobScreen.redraw()
    }

    /** FM 音源と弦のつまみは、開いている曲と同じ位置にする。 */
    fun applyKnobs() {
        graph?.fm?.knobs(SongStore.song)
    }

    /** 流れている音のテンポ。流れていなければ null。 */
    val bpm: Int? get() = engine?.takeIf { sounding }?.bpm

    private val player = NowPlaying.Player({ "鑑賞モード" }, ::play, ::stop)

    /** 準備が済んで、鳴っている。 */
    private var sounding = false

    fun setBpm(value: Int, done: Boolean) {
        if (sounding) engine?.setBpm(value, done)
    }

    /** いま聴いているところまでの曲。鳴っていなければ null。 */
    fun heard(): Heard? = engine?.takeIf { sounding }?.heard()

    /** [heard] の終わりの [bars] 小節を、流れていたときと同じ音の曲にする。 */
    fun songOf(heard: Heard, bars: Int): Song {
        val status = heard.status
        val blocks = minOf(bars / Appreciation.BLOCK, heard.blocks)
        val base = sound.on(mix, status.recipe).copy(
            name = status.label,
            bpm = status.bpm,
            key = status.key,
            // つまみは、開いている曲の位置で鳴らしている。
            fm = SongStore.song.fm,
            strings = SongStore.song.strings,
            guitars = SongStore.song.guitars,
            edm = SongStore.song.edm,
        )
        return Excerpt.of(base, heard.plan, heard.last - blocks + 1, blocks)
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
        scenes = SceneRow(byId("appr-scenes")) { choose(genre, it) }
        redrawGenres()

        val button = byId<HTMLButtonElement>("appr-generate")
        window.addEventListener("resize", { if (currentScreen == "appreciate") show() })

        button.onclick = { if (engine == null) play() else stop() }
    }

    /** 曲調を選ぶ。止まっていれば流し始め、流れていれば、今の曲を終わらせてから変える。 */
    private fun choose(next: Genre?, at: GameScene? = null) {
        genre = next
        scene = at
        redrawGenres()
        if (engine == null) play() else if (sounding) engine?.change(next, at)
    }

    private fun redrawGenres() {
        for ((choice, button) in genreButtons) button.setAttribute("aria-pressed", (choice == genre).toString())
        scenes.show(genre)
        scenes.press(scene)
    }

    /** 流し始める。もう流れていれば、そのまま。 */
    fun play() {
        if (engine != null) return
        val button = byId<HTMLButtonElement>("appr-generate")
        val status = byId<HTMLElement>("appr-status")
        // 時計（Transport）は 1 つなので、曲と同時には鳴らせない（本家と同じ）。
        SequencerScreen.stop()
        KnobScreen.stop()
        button.disabled = true
        status.textContent = "準備しています…"
        NowPlaying.set(player, true)
        window.setTimeout({
            try {
                val asked = genre to scene
                val live = LiveAppreciation(genre, scene, ::outlet, { sound to mix }, sampleRate)
                engine = live
                live.start start@{
                    if (engine !== live) {
                        live.stop()
                        return@start
                    }
                    sounding = true
                    status.textContent = ""
                    byId<HTMLElement>("screen-appreciate").classList.add("playing")
                    button.showPlaying(true)
                    button.disabled = false
                    byId<HTMLElement>("appr-keep").classList.remove("hidden")
                    // 準備を待つあいだに、選び直していた。
                    if (genre to scene != asked) live.change(genre, scene)
                    Tools.redraw()
                    startPicture(live)
                }
            } catch (e: Throwable) {
                status.textContent = "曲を始められませんでした: ${e.message}"
                engine = null
                button.disabled = false
                NowPlaying.set(player, false)
            }
        }, 10)
    }

    fun stop() {
        val current = engine ?: return
        current.stop()
        SoundMonitor.hush()
        engine = null
        sounding = false
        byId<HTMLElement>("appr-status").textContent = ""
        byId<HTMLElement>("screen-appreciate").classList.remove("playing")
        byId<HTMLElement>("appr-keep").classList.add("hidden")
        stopPicture()
        val button = byId<HTMLButtonElement>("appr-generate")
        button.showPlaying(false)
        NowPlaying.set(player, false)
        button.disabled = false
        Tools.redraw()
        KnobScreen.redraw()
    }

    private fun outlet(ctx: dynamic): MixerGraph {
        val made = graph ?: MixerGraph(ctx)
        graph = made
        made.apply(mix)
        applyKnobs()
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
        for (id in listOf("appr-now", "appr-next")) showProgression(id, null, -1)
        show()
    }

    private fun startPicture(live: LiveAppreciation) {
        fun frame(timestamp: Double) {
            // ほかの画面を見ているあいだは描かない（音は続く）。
            if (currentScreen == "appreciate") {
                picture.frame(live, timestamp)
                val step = live.heardStep()?.toInt()
                if (step != null) showInfo(live, step)
                val status = byId<HTMLElement>("appr-status")
                // 鳴っているかどうかはボタンで分かるので、書くのは待たせているときだけ。
                val text = when {
                    step != null && live.djAt(step) -> DJ_CHANGING
                    live.changing || step != null && live.endingAt(step) -> CHANGING
                    else -> ""
                }
                if (status.textContent != text) status.textContent = text
            }
            rafHandle = window.requestAnimationFrame(::frame)
        }
        rafHandle = window.requestAnimationFrame(::frame)
    }

    private const val CHANGING = "今の曲を締めくくっています…"
    private const val DJ_CHANGING = "次のジャンルへつないでいます…"

    private var shown: List<String>? = null

    private fun showInfo(live: LiveAppreciation, step: Int) {
        val block = live.seenAt(step) ?: return
        val status = block.status
        val bpmText = "${status.bpm} BPM"
        showInfo(
            listOf(
                block.chords[step - block.startStep].nameIn(status.key),
                status.section.label,
                "${status.label} ・ ${status.key.displayName} ・ $bpmText",
            ),
            bpmText = bpmText,
        )
        // 次の進行は、始まる 1 小節前から見せる。
        val next = live.seenAt(step + STEPS_PER_BAR)?.takeIf { it !== block && it.status.progression.name != status.progression.name }
        showProgression("appr-now", block, step - block.startStep)
        showProgression("appr-next", next, -1)
    }

    /** 右上に出している進行。同じあいだは書き換えない。 */
    private val progressions = HashMap<String, SeenBlock?>()

    /** [block] で使っている進行の名前とコードを出し、[at] ステップ目で鳴っているコードを目立たせる。 */
    private fun showProgression(id: String, block: SeenBlock?, at: Int) {
        val card = byId<HTMLElement>(id)
        if (progressions[id] !== block) {
            progressions[id] = block
            card.classList.toggle("shown", block != null)
            // 消えていくあいだは、名前を残しておく。
            if (block != null) fillProgression(card, block)
        }
        val chords = card.querySelectorAll("[data-from]")
        for (index in 0 until chords.length) {
            val chord = chords.item(index) as HTMLElement
            val from = chord.getAttribute("data-from")!!.toInt()
            val until = (chords.item(index + 1) as? HTMLElement)?.getAttribute("data-from")?.toInt() ?: Int.MAX_VALUE
            val on = at in from until until
            if (chord.classList.contains("on") != on) chord.classList.toggle("on", on)
        }
    }

    private fun fillProgression(card: HTMLElement, block: SeenBlock) {
        card.querySelector("b")!!.textContent = block.status.progression.name
        val bars = card.querySelector(".appr-bars") as HTMLElement
        bars.innerHTML = ""
        var carryFrom: Int? = null
        for (start in block.chords.indices step STEPS_PER_BAR) {
            val bar = document.createElement("span") as HTMLElement
            val barEnd = minOf(start + STEPS_PER_BAR, block.chords.size)
            for (step in start until barEnd) {
                if (step > start && block.chords[step] == block.chords[step - 1]) continue
                val heldToBarEnd = (step + 1 until barEnd).all { block.chords[it] == block.chords[step] }
                val anticipatesNextBar = step > start && heldToBarEnd && barEnd < block.chords.size &&
                    block.chords[step] == block.chords[barEnd]
                if (anticipatesNextBar) {
                    carryFrom = step
                    continue
                }
                val chord = document.createElement("i") as HTMLElement
                chord.textContent = block.chords[step].nameIn(block.status.key)
                val from = if (step == start && carryFrom != null) carryFrom else step
                if (step == start) carryFrom = null
                chord.setAttribute("data-from", from.toString())
                bar.appendChild(chord)
            }
            bars.appendChild(bar)
        }
        fit(bars)
    }

    /** 4 小節が 2 行に収まるまで、コードの文字を縮める。 */
    private fun fit(bars: HTMLElement) {
        var size = 1.0
        bars.style.setProperty("--fit", "1")
        while (size > SMALLEST && bars.scrollWidth > bars.clientWidth) {
            size -= 0.05
            bars.style.setProperty("--fit", size.toString())
        }
    }

    private const val SMALLEST = 0.7

    /** [LONG_NAME] 文字以上のコード名は、小さめに出す。 */
    private const val LONG_NAME = 5

    /** 和音・場所・ジャンルと調とテンポ（本家と同じ中身）。変わったときだけ書き換える。 */
    private fun showInfo(texts: List<String>?, bpmText: String? = null) {
        if (texts != null && texts == shown) return
        shown = texts
        byId<HTMLElement>("appr-chord").textContent = texts?.get(0) ?: ""
        byId<HTMLElement>("appr-section").textContent = texts?.get(1) ?: ""
        val scene = byId<HTMLElement>("appr-scene")
        val sceneText = texts?.get(2)
        if (sceneText == null) {
            scene.textContent = ""
        } else if (bpmText != null && sceneText.endsWith(bpmText)) {
            scene.textContent = sceneText.removeSuffix(bpmText)
            val bpmSpan = document.createElement("span") as HTMLElement
            bpmSpan.className = "bpm-now"
            bpmSpan.textContent = bpmText
            scene.appendChild(bpmSpan)
        } else {
            scene.textContent = sceneText
        }
        byId<HTMLElement>("appr-chord").classList.toggle("long", (texts?.first()?.length ?: 0) >= LONG_NAME)
    }
}
