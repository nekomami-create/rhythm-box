package com.example.rhythmbox.web

import com.example.rhythmbox.core.GameScene
import com.example.rhythmbox.core.Genre
import com.example.rhythmbox.core.GenreOptions
import kotlinx.browser.document
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.events.Event

/**
 * 「ジャンルから作る」（Android 版の GenreDialog に相当）。開いているパターンと
 * 曲構成に、テンポ・コード進行・リズム・旋律をまとめて当てはめる。
 */
object GenreDialog {
    private lateinit var dialog: HTMLElement
    private lateinit var select: GenreSelect

    /** 当てはめるパターン。開いているあいだに曲が先へ進んでも、変わらないように控える。 */
    private var pattern = 0

    fun init() {
        dialog = byId("genre-dialog")
        select = GenreSelect("genre-genre", "genre-scene", "genre-scene-field", allowRandom = false, ::describe)
        for (id in listOf("genre-tempo", "genre-chords", "genre-rhythm", "genre-melody")) {
            box(id).addEventListener("change", { showReady() })
        }
        document.querySelectorAll(".genre-open").let { found ->
            for (i in 0 until found.length) (found.item(i) as HTMLButtonElement).onclick = { open() }
        }
        byId<HTMLButtonElement>("genre-cancel").onclick = { close() }
        byId<HTMLButtonElement>("genre-apply").onclick = {
            val options = options()
            close()
            SequencerScreen.applyGenre(pattern, select.recipe(), options)
        }
        // 中身は子要素が覆っているので、dialog 自身へのクリックは枠の外（背景）だけ。
        dialog.addEventListener("click", { e: Event -> if (e.target == dialog) close() })
    }

    private fun open() {
        pattern = SequencerScreen.holdPattern()
        val name = SongStore.song.pattern(pattern).name
        byId<HTMLElement>("genre-rhythm-label").textContent = "リズム（パターン $name）"
        byId<HTMLElement>("genre-melody-label").textContent = "メロディ（パターン $name）"
        // 開くたびに既定へ戻す（本家と同じ）。旋律は、外し忘れて消してしまわないように。
        select.select(Genre.JPOP)
        val defaults = GenreOptions()
        box("genre-tempo").checked = defaults.tempo
        box("genre-chords").checked = defaults.chords
        box("genre-rhythm").checked = defaults.rhythm
        box("genre-melody").checked = defaults.melody
        box("genre-sound").checked = defaults.sound
        showReady()
        dialog.asDynamic().showModal()
    }

    private fun options() = GenreOptions(
        tempo = box("genre-tempo").checked,
        chords = box("genre-chords").checked,
        rhythm = box("genre-rhythm").checked,
        melody = box("genre-melody").checked,
        sound = box("genre-sound").checked,
    )

    private fun showReady() {
        val options = options()
        byId<HTMLButtonElement>("genre-apply").disabled =
            !(options.tempo || options.chords || options.rhythm || options.melody)
    }

    private fun describe(genre: Genre?, scene: GameScene?) {
        byId<HTMLElement>("genre-about").textContent = when {
            genre == null -> ""
            // 場面ごとに速さが違うので、場面のほうを説明する。
            scene != null -> "${Words.about(genre)} ・ ${scene.label}: ${Words.about(scene)}"
            else -> "${Words.about(genre)} ・ ${genre.bpmRange.first}〜${genre.bpmRange.last} BPM"
        }
    }

    private fun box(id: String): HTMLInputElement = byId(id)

    private fun close() {
        dialog.asDynamic().close()
    }
}
