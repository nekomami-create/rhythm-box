package com.example.rhythmbox.web

import com.example.rhythmbox.core.ArrangementStep
import com.example.rhythmbox.core.Chord
import com.example.rhythmbox.core.ChordSuggester
import com.example.rhythmbox.core.DrumKit
import com.example.rhythmbox.core.DrumSynth
import com.example.rhythmbox.core.GameScene
import com.example.rhythmbox.core.Genre
import com.example.rhythmbox.core.OfflineRenderer
import com.example.rhythmbox.core.PlaybackEngine
import com.example.rhythmbox.core.PlaybackPlan
import com.example.rhythmbox.core.Song
import com.example.rhythmbox.core.SongBuilder
import com.example.rhythmbox.core.SongEditor
import com.example.rhythmbox.core.formatDuration
import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.HTMLAnchorElement
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.HTMLSelectElement
import org.w3c.dom.url.URL
import kotlin.random.Random

/**
 * 「曲構成」画面（Android 版の SongScreen に相当）。パターンを並べて曲にする。
 *
 * 本家ではメニューにあるオート作曲・調・音声の書き出しも、ここに置いてある。
 * 書き換えと再生は [SequencerScreen] が受け持ち、ここは並べて見せるだけ。
 */
object SongScreen {
    /** 曲を作るときの長さの初期値（本家と同じ）。 */
    private const val DEFAULT_BARS = 8

    /** ブロックの見た目を決めるもの。これが同じなら、作り直さなくてよい。 */
    private data class Look(
        val index: Int,
        val step: ArrangementStep,
        val pattern: String,
        val fallback: Chord,
        /** パターンの中に置いた和音があり、そちらが鳴る。 */
        val overridden: Boolean,
        val last: Boolean,
    )

    /** 1 ブロックぶんの表示。[from] は、曲の何小節目から始まるか。 */
    private class Block(val look: Look, val view: HTMLElement, val chords: List<HTMLElement>, var from: Int = 0)

    private val sampleRate = PlaybackEngine.DEFAULT_SAMPLE_RATE
    private val drumSamples by lazy { DrumSynth.renderAll(sampleRate) }
    private val chipDrumSamples by lazy { DrumSynth.renderAll(sampleRate, DrumKit.CHIP) }

    private var blocks: List<Block> = emptyList()
    private lateinit var keyPicker: KeyPicker

    /** 書き出した音と、そのときの曲。曲を変えたら、古い音は渡さない。 */
    private var url: String? = null
    private var rendered: Song? = null

    fun init() {
        byId<HTMLButtonElement>("song-play").onclick = { SequencerScreen.toggle(PlayMode.SONG) }
        val loop = byId<HTMLButtonElement>("song-loop")
        loop.onclick = {
            SequencerScreen.loopSong = !SequencerScreen.loopSong
            showPlaying()
        }
        byId<HTMLButtonElement>("song-undo").onclick = { SequencerScreen.undo() }
        byId<HTMLButtonElement>("song-add").onclick = {
            PatternPicker.open("追加するパターン", PICK_HINT, SongStore.song.patterns) { picked ->
                SequencerScreen.changeSong { SongEditor.withBlockAdded(it, picked) }
            }
        }
        initChords()
        initCompose()
        byId<HTMLButtonElement>("song-mp3").onclick = { export() }
    }

    private fun initChords() {
        val follow = byId<HTMLInputElement>("song-follow-melody")
        byId<HTMLButtonElement>("song-story").onclick = {
            SequencerScreen.changeSongChords(follow.checked) { song, key -> SongEditor.withStory(song, key, Random) }
        }
        val cadence = byId<HTMLSelectElement>("song-cadence")
        cadence.addEventListener("change", {
            val bars = cadence.value.toInt()
            cadence.value = ""
            SequencerScreen.changeSongChords(follow.checked) { song, key -> SongEditor.withCadence(song, bars, key, Random) }
        })
        keyPicker = KeyPicker("song-key-root", "song-key-scale") { picked ->
            SongStore.update { it.copy(key = picked) }
            SequencerScreen.showSong()
        }
    }

    private fun initCompose() {
        val genreSelect = byId<HTMLSelectElement>("song-genre")
        genreSelect.setOptions(listOf("" to "おまかせ") + Genre.entries.map { it.name to it.label })
        val sceneSelect = byId<HTMLSelectElement>("song-scene")
        // 場面ごとに速さも明暗も違うジャンル（ゲーム音楽）でだけ選ぶ。
        fun showScenes() {
            val scenes = Genre.entries.firstOrNull { it.name == genreSelect.value }?.scenes.orEmpty()
            sceneSelect.setOptions(scenes.map { it.name to it.label })
            byId<HTMLElement>("song-scene-field").classList.toggle("hidden", scenes.isEmpty())
        }
        genreSelect.addEventListener("change", { showScenes() })
        showScenes()
        val barsSelect = byId<HTMLSelectElement>("song-bars")
        barsSelect.setOptions(SongBuilder.BAR_CHOICES.map { it.toString() to "$it 小節" }, DEFAULT_BARS.toString())

        byId<HTMLButtonElement>("song-generate").onclick = {
            val genre = Genre.entries.firstOrNull { it.name == genreSelect.value } ?: Genre.entries.random(Random)
            val scene = GameScene.entries.firstOrNull { it.name == sceneSelect.value }
            SequencerScreen.compose(SongEditor.recipeFor(genre, scene, Random), barsSelect.value.toInt())
        }
    }

    /** 開いている曲に合わせて描き直す。見えていないあいだは何もしない。 */
    fun redraw() {
        if (currentScreen != "song") return
        val song = SongStore.song
        val total = song.totalBars()
        byId<HTMLElement>("song-length").textContent = "$total 小節 ・ ${formatDuration(song.totalSeconds())}"
        for (id in listOf("song-play", "song-story", "song-mp3")) byId<HTMLButtonElement>(id).disabled = total == 0
        byId<HTMLButtonElement>("song-undo").disabled = !SequencerScreen.canUndo
        byId<HTMLElement>("song-empty").classList.toggle("hidden", total > 0)
        byId<HTMLElement>("song-download").classList.toggle("hidden", rendered !== song)
        byId<HTMLSelectElement>("song-cadence").setOptions(
            listOf("" to "終わり…") + listOf(2, 4, 8).filter { it <= total }.map { "$it" to "最後の $it 小節を終止形に" },
        )
        keyPicker.draw(song)

        drawBlocks(song)
        showPlaying()
    }

    /** 変わったブロックだけを作り直す。長い曲を全部作り直すと、再生中の音が遅れかねない。 */
    private fun drawBlocks(song: Song) {
        val box = byId<HTMLElement>("song-blocks")
        // 作り直しても、キーボードで押していた所に居続けられるようにする。
        val focused = document.activeElement?.getAttribute("data-key")
        val old = blocks
        var from = 0
        blocks = song.arrangement.mapIndexed { index, step ->
            val pattern = song.pattern(step.patternIndex)
            val look = Look(
                index, step, pattern.name, song.patternChord(step.patternIndex),
                overridden = pattern.hasChords, last = index == song.arrangement.lastIndex,
            )
            val before = old.getOrNull(index)
            val block = if (before?.look == look) before else blockView(look)
            if (before == null) box.appendChild(block.view) else if (before !== block) box.replaceChild(block.view, before.view)
            block.from = from
            from += step.repeat
            block
        }
        for (gone in old.drop(blocks.size)) box.removeChild(gone.view)
        if (focused != null && document.activeElement?.getAttribute("data-key") != focused) {
            (box.querySelector("[data-key='$focused']") as HTMLElement?)?.focus()
        }
    }

    private fun blockView(look: Look): Block {
        val index = look.index
        val step = look.step
        val order = index + 1
        val view = element("div", "song-block")
        val head = element("div", "song-block-head")
        view.appendChild(head)
        fun button(key: String, text: String, label: String, enabled: Boolean, onClick: () -> Unit): HTMLButtonElement {
            val made = element("button", "", text) as HTMLButtonElement
            made.type = "button"
            made.setAttribute("aria-label", "$order 番目の$label")
            made.setAttribute("data-key", "$index-$key")
            made.disabled = !enabled
            made.onclick = { onClick() }
            return made
        }
        fun change(edit: (Song) -> Song) = SequencerScreen.changeSong(edit)
        fun repeat(count: Int) = change { SongEditor.withBlockRepeat(it, index, count) }

        head.appendChild(element("span", "song-block-order", "$order"))
        val name = look.pattern
        head.appendChild(
            button("pattern", name, "パターン $name", enabled = true) {
                PatternPicker.open("$order 番目のパターン", PICK_HINT, SongStore.song.patterns) { picked ->
                    change { SongEditor.withBlockPattern(it, index, picked) }
                }
            }.also { it.className = "song-block-pattern" },
        )
        head.appendChild(button("less", "−", "小節を減らす", step.repeat > 1) { repeat(step.repeat - 1) })
        head.appendChild(element("span", "song-block-bars", "${step.repeat} 小節"))
        head.appendChild(button("more", "＋", "小節を増やす", step.repeat < PlaybackPlan.MAX_REPEAT) { repeat(step.repeat + 1) })
        head.appendChild(element("span", "song-block-gap"))
        head.appendChild(button("up", "↑", "ブロックを上へ", index > 0) { change { SongEditor.withBlockMoved(it, index, -1) } })
        head.appendChild(
            button("down", "↓", "ブロックを下へ", !look.last) {
                change { SongEditor.withBlockMoved(it, index, 1) }
            },
        )
        head.appendChild(button("remove", "×", "ブロックを削除", enabled = true) { change { SongEditor.withoutBlock(it, index) } })

        val row = element("div", "song-chords")
        view.appendChild(row)
        val chords = List(step.repeat) { bar ->
            val chord = step.chordAt(bar, look.fallback)
            button("chord$bar", chord.name, "${bar + 1} 小節目のコード ${chord.name}", enabled = true) {
                pickChord(index, bar)
            }.also { row.appendChild(it) }
        }
        if (look.overridden) {
            view.appendChild(element("small", "", "パターン $name には「コード」の帯で置いた和音があり、そちらが優先されます。"))
        }
        return Block(look, view, chords)
    }

    private fun pickChord(index: Int, bar: Int) {
        val song = SongStore.song
        val step = song.arrangement[index]
        val key = keyOf(song)
        val (before, after) = SongEditor.chordsAround(song, index, bar)
        ChordPicker.open(
            title = "${index + 1}-${bar + 1} 小節目",
            suggestionTitle = (before?.let { "${it.name} のつぎに合うコード" } ?: "このキーでよく使うコード") + "（${key.name}）",
            current = step.chordAt(bar, song.patternChord(step.patternIndex)),
            suggestions = ChordSuggester.suggest(before, key, after),
            onPreview = SequencerScreen::previewChord,
            onPick = { picked -> SequencerScreen.changeSong { SongEditor.withBlockChord(it, index, bar, picked) } },
        )
    }

    private fun element(tag: String, className: String, text: String = ""): HTMLElement =
        (document.createElement(tag) as HTMLElement).also {
            it.className = className
            it.textContent = text
        }

    /** 鳴っている小節を光らせ、再生ボタンのまわりを今の状態にする。 */
    fun showPlaying() {
        if (currentScreen != "song") return
        val at = SequencerScreen.songBar
        val loop = SequencerScreen.loopSong
        byId<HTMLElement>("song-play").textContent = if (at != null) "停止" else "再生"
        byId<HTMLElement>("song-loop").setAttribute("aria-pressed", loop.toString())
        byId<HTMLElement>("song-place").textContent = "${SongStore.song.bpm} BPM ・ ループ " + (if (loop) "オン" else "オフ") +
            (if (at != null) " ・ ${at + 1} 小節目" else "")
        for (block in blocks) {
            val inBlock = if (at == null) -1 else at - block.from
            block.view.classList.toggle("playing", inBlock in block.chords.indices)
            block.chords.forEachIndexed { bar, chord -> chord.classList.toggle("playing", bar == inBlock) }
        }
    }

    /** 曲を頭から終わりまで 1 回ぶん音にして、MP3 で渡す（本家の「音声を書き出す」。形式だけ違う）。 */
    private fun export() {
        val status = byId<HTMLElement>("song-status")
        val button = byId<HTMLButtonElement>("song-mp3")
        val download = byId<HTMLAnchorElement>("song-download")
        // 計算のあいだは画面ごと止まり、鳴らしていると途切れる。
        SequencerScreen.stop()
        AppreciationScreen.stop()
        button.disabled = true
        download.classList.add("hidden")
        status.textContent = "書き出しています…"
        // 直後に描画を挟まないと、知らせが出る前に重い処理で固まって見える。
        window.setTimeout({
            val song = SongStore.song
            try {
                val samples = OfflineRenderer.render(
                    song,
                    PlaybackPlan.arrangement(song),
                    drumSamples,
                    sampleRate,
                    chipVoiceSamples = chipDrumSamples,
                )
                val next = blobUrl(encodeMp3Stereo(OfflineRenderer.toPcm16(samples), sampleRate))
                url?.let { URL.revokeObjectURL(it) }
                url = next
                rendered = song
                download.href = next
                download.download = "${SongsDialog.safeName(song)}.mp3"
                status.textContent = ""
            } catch (e: Throwable) {
                status.textContent = "失敗しました: ${e.message}"
            }
            redraw()
        }, 30)
    }

    private const val PICK_HINT = "枠の付いたパターンには中身があります。"
}
