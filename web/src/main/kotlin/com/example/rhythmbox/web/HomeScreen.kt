package com.example.rhythmbox.web

import com.example.rhythmbox.core.Genre
import com.example.rhythmbox.core.Song
import com.example.rhythmbox.core.SongEditor
import com.example.rhythmbox.core.formatDuration
import kotlinx.browser.document
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement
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

    fun init() {
        byId<HTMLButtonElement>("home-listen").onclick = {
            showScreen("appreciate")
            AppreciationScreen.play()
        }

        val genres = byId<HTMLElement>("home-genres")
        for (choice in listOf(null) + Genre.entries) {
            val button = document.createElement("button") as HTMLButtonElement
            button.type = "button"
            button.className = "home-genre"
            button.textContent = choice?.label ?: "おまかせ"
            button.onclick = {
                genre = choice ?: Genre.entries.random(Random)
                begin()
            }
            genres.appendChild(button)
        }
        byId<HTMLButtonElement>("home-play").onclick = { SequencerScreen.toggle(PlayMode.SONG) }
        byId<HTMLButtonElement>("home-again").onclick = {
            // 手を加えた曲は書き換えず、別の曲にする。
            if (SongStore.song === made) compose() else begin()
        }
        byId<HTMLButtonElement>("home-edit").onclick = { showScreen("song") }

        byId<HTMLButtonElement>("home-continue").onclick = { showScreen("pattern") }
        byId<HTMLButtonElement>("home-new").onclick = {
            SongStore.create()
            showScreen("pattern")
        }
        redraw()
    }

    /** いま開いている曲には触らず、新しい曲として作る。 */
    private fun begin() {
        SongStore.begin("${genre.label}の曲")
        compose()
    }

    private fun compose() {
        SequencerScreen.stop()
        SequencerScreen.compose(SongEditor.recipeFor(genre, null, Random), BARS)
        made = SongStore.song
        SequencerScreen.toggle(PlayMode.SONG)
        byId<HTMLElement>("home-made").scrollIntoView(js("({ block: 'nearest' })"))
    }

    /** 開いている曲と再生のようすに合わせる。見えていないあいだは何もしない。 */
    fun redraw() {
        if (currentScreen != "home") return
        val song = SongStore.song
        val mine = made?.id == song.id
        byId<HTMLElement>("home-made").classList.toggle("hidden", !mine)
        if (mine) {
            byId<HTMLElement>("home-made-name").textContent = song.name
            byId<HTMLElement>("home-made-about").textContent =
                "${song.totalBars()} 小節 ・ ${formatDuration(song.totalSeconds())} ・ ${song.bpm} BPM"
            byId<HTMLElement>("home-play").textContent = if (SequencerScreen.playingSong) "停止" else "再生"
        }
        val blank = SongStore.untouched
        byId<HTMLElement>("home-continue").textContent = if (blank) "打ち込みを始める" else "「${song.name}」の続き"
        byId<HTMLElement>("home-new").classList.toggle("hidden", blank)
    }
}
