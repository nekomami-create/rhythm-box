package com.example.rhythmbox.web

import com.example.rhythmbox.core.GameScene
import com.example.rhythmbox.core.Genre
import com.example.rhythmbox.core.Song
import com.example.rhythmbox.core.SongEditor
import com.example.rhythmbox.core.formatDuration
import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.CanvasRenderingContext2D
import org.w3c.dom.HTMLCanvasElement
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement
import kotlin.math.min
import kotlin.random.Random

/**
 * 最初に開く画面。「聴く」「おまかせで作る」「自分で打ち込む」から選ぶ。
 * どれも、ほかの画面にある機能への近道で、ここだけの機能は無い。
 */
object HomeScreen {
    /** おまかせで作る曲の長さ（小節）。サビや C メロのある、ひととおりの構成になる。 */
    private const val BARS = 32

    /** ここで作ったままの曲と、そのジャンル。手を加えると [SongStore.song] は別のものになる。 */
    private var made: Song? = null
    private var genre = Genre.JPOP
    private var scene: GameScene? = null

    /** ここで作った曲を開いている。 */
    val madeHere: Boolean get() = made?.id == SongStore.song.id

    fun init() {
        byId<HTMLButtonElement>("home-listen").onclick = {
            showScreen("appreciate")
            AppreciationScreen.play()
        }

        val genres = byId<HTMLElement>("home-genres")
        val scenes = SceneRow(byId("home-scenes")) { begin(Genre.GAME, it) }
        for (choice in listOf(null) + Genre.entries) {
            val button = document.createElement("button") as HTMLButtonElement
            button.type = "button"
            button.className = "home-genre"
            button.textContent = choice?.label ?: "おまかせ"
            button.onclick = {
                scenes.show(choice)
                val open = choice?.scenes?.isNotEmpty() == true
                genres.querySelector("[aria-expanded]")?.setAttribute("aria-expanded", open.toString())
                // ゲームは場面でまるで違う曲になるので、場面を押してから作る。
                if (!open) begin(choice ?: Genre.entries.random(Random), null)
            }
            if (choice?.scenes?.isNotEmpty() == true) button.setAttribute("aria-expanded", "false")
            genres.appendChild(button)
        }
        byId<HTMLButtonElement>("home-play").onclick = { SequencerScreen.toggle(PlayMode.SONG) }
        byId<HTMLButtonElement>("home-again").onclick = {
            // 手を加えた曲は書き換えず、別の曲にする。
            if (SongStore.song === made) compose() else begin(genre, scene)
        }
        byId<HTMLButtonElement>("home-edit").onclick = { showScreen("song") }

        byId<HTMLButtonElement>("home-continue").onclick = { showScreen("pattern") }
        byId<HTMLButtonElement>("home-new").onclick = {
            SongStore.create()
            showScreen("pattern")
        }
        window.addEventListener("resize", { animate() })
        redraw()
    }

    // --- たぬき -------------------------------------------------------------

    private val calm = window.matchMedia("(prefers-reduced-motion: reduce)").matches
    private val tanuki by lazy { LightTanuki(calm) }
    private var nextFrame: Int? = null
    private var paintedAt = 0.0

    /** この画面を開いているあいだだけ動かす。細かい動きは要らないので、1 秒に 20 回ほど描く。 */
    private fun animate() {
        nextFrame?.let { window.cancelAnimationFrame(it) }
        nextFrame = null
        if (currentScreen != "home") return
        val now = window.performance.now()
        if (calm || now - paintedAt > 45) {
            paintedAt = now
            paintTanuki()
        }
        if (!calm) nextFrame = window.requestAnimationFrame { animate() }
    }

    private fun paintTanuki() {
        val canvas = byId<HTMLCanvasElement>("home-tanuki")
        val width = canvas.clientWidth.toDouble()
        val height = canvas.clientHeight.toDouble()
        val ratio = min(window.devicePixelRatio, 2.0)
        val pen = canvas.getContext("2d") as CanvasRenderingContext2D
        if (canvas.width != (width * ratio).toInt()) {
            canvas.width = (width * ratio).toInt()
            canvas.height = (height * ratio).toInt()
        }
        pen.setTransform(ratio, 0.0, 0.0, ratio, 0.0, 0.0)
        pen.clearRect(0.0, 0.0, width, height)
        val unit = min(width / LightTanuki.WIDTH, height / LightTanuki.HEIGHT)
        // 見出しのほうを向いて立つ。
        tanuki.draw(pen, width / 2 - 4 * unit, height, unit, window.performance.now() / 1000, walk = null, faceLeft = true)
    }

    /** いま開いている曲には触らず、新しい曲として作る。 */
    private fun begin(genre: Genre, scene: GameScene?) {
        this.genre = genre
        this.scene = scene
        SongStore.begin(if (scene == null) "${genre.label}の曲" else "${genre.label}（${scene.label}）の曲")
        compose()
    }

    private fun compose() {
        SequencerScreen.stop()
        SequencerScreen.compose(SongEditor.recipeFor(genre, scene, Random), BARS)
        made = SongStore.song
        SequencerScreen.toggle(PlayMode.SONG)
        byId<HTMLElement>("home-made").scrollIntoView(js("({ block: 'nearest' })"))
    }

    /** 開いている曲と再生のようすに合わせる。見えていないあいだは何もしない。 */
    fun redraw() {
        animate()
        if (currentScreen != "home") return
        val song = SongStore.song
        val mine = madeHere
        Tools.redraw()
        byId<HTMLElement>("home-made").classList.toggle("hidden", !mine)
        if (mine) {
            byId<HTMLElement>("home-made-name").textContent = song.name
            byId<HTMLElement>("home-made-about").textContent =
                "${song.totalBars()} 小節 ・ ${formatDuration(song.totalSeconds())} ・ ${song.bpm} BPM"
            byId<HTMLElement>("home-play").showPlaying(SequencerScreen.playingSong)
        }
        val blank = SongStore.untouched
        byId<HTMLElement>("home-continue").textContent = if (blank) "音を並べ始める" else "「${song.name}」の続きを作る"
        byId<HTMLElement>("home-new").classList.toggle("hidden", blank)
    }
}
