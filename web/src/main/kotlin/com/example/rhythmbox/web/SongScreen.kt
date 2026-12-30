package com.example.rhythmbox.web

import com.example.rhythmbox.core.Chord
import com.example.rhythmbox.core.DrumKit
import com.example.rhythmbox.core.DrumSynth
import com.example.rhythmbox.core.Genre
import com.example.rhythmbox.core.MusicKey
import com.example.rhythmbox.core.OfflineRenderer
import com.example.rhythmbox.core.PlaybackEngine
import com.example.rhythmbox.core.PlaybackPlan
import com.example.rhythmbox.core.Song
import com.example.rhythmbox.core.SongBuilder
import com.example.rhythmbox.core.SongEditor
import kotlinx.browser.window
import org.w3c.dom.HTMLAnchorElement
import org.w3c.dom.HTMLAudioElement
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLSelectElement
import org.w3c.dom.url.URL
import kotlin.random.Random

/**
 * 「曲構成（オート作曲）」画面。ジャンル・調・長さを決めて 1 曲まるごと作る。
 *
 * 作った曲は保存するまで一覧に入らない（気に入るまで何度も作り直せるように）。
 * 保存した曲は、ほかの画面で直したあと、ここでまた通しで聴ける。
 */
object SongScreen {
    private val sampleRate = PlaybackEngine.DEFAULT_SAMPLE_RATE
    private val drumSamples by lazy { DrumSynth.renderAll(sampleRate) }
    private val chipDrumSamples by lazy { DrumSynth.renderAll(sampleRate, DrumKit.CHIP) }

    /** 作ったばかりで、まだ保存していない曲。 */
    private var unsaved: Song? = null

    /** 下のプレーヤーに入っている音。 */
    private var url: String? = null

    fun init() {
        val genreSelect = byId<HTMLSelectElement>("song-genre")
        genreSelect.setOptions(Genre.entries.map { it.name to it.label })

        val rootSelect = byId<HTMLSelectElement>("song-key-root")
        rootSelect.setOptions(Chord.ROOT_NAMES.mapIndexed { i, n -> i.toString() to n })

        val scaleSelect = byId<HTMLSelectElement>("song-key-scale")
        scaleSelect.setOptions(listOf("major" to "メジャー", "minor" to "マイナー"))

        val barsSelect = byId<HTMLSelectElement>("song-bars")
        barsSelect.setOptions(
            SongBuilder.BAR_CHOICES.map { it.toString() to "$it 小節" },
            selectedValue = "32",
        )

        byId<HTMLButtonElement>("song-generate").onclick = {
            produce {
                val genre = Genre.valueOf(genreSelect.value)
                val key = MusicKey(rootSelect.value.toInt(), scaleSelect.value == "minor")
                val song = compose(genre, key, barsSelect.value.toInt())
                play(song)
                unsaved = song
                "${song.totalBars()} 小節・${song.bpm} BPM・${key.name} で作りました。残すには「この曲を保存」を押してください。"
            }
        }
        byId<HTMLButtonElement>("song-render").onclick = {
            produce {
                val song = SongStore.song
                play(song)
                unsaved = null
                "「${song.name}」を通しで聴けます。"
            }
        }
        byId<HTMLButtonElement>("song-save").onclick = { save() }
        showOpenSong()
    }

    private fun compose(genre: Genre, key: MusicKey, bars: Int): Song {
        val recipe = SongEditor.recipeFor(genre, scene = null, Random)
        // 調を曲に持たせておくと、リードの色分けやコードのパッドが、推定ではなくこの調になる。
        val base = Song.newSong("", "${genre.label} ${key.name}").copy(key = key)
        return SongBuilder.build(SongEditor.withChipSound(base, recipe), recipe, key, bars, Random)
    }

    /** 時間のかかる [work] をして、返ってきた文を出す。 */
    private fun produce(work: () -> String) {
        val status = byId<HTMLElement>("song-status")
        val result = byId<HTMLElement>("song-result")
        status.textContent = "作っています…"
        result.classList.add("hidden")
        setBusy(true)
        SequencerScreen.stop()
        byId<HTMLAudioElement>("song-audio").pause()
        // 直後に描画を挟まないと「作っています」が出る前に重い処理で固まって見える。
        window.setTimeout({
            try {
                status.textContent = work()
                byId<HTMLElement>("song-save").classList.toggle("hidden", unsaved == null)
                result.classList.remove("hidden")
            } catch (e: Throwable) {
                status.textContent = "失敗しました: ${e.message}"
            } finally {
                setBusy(false)
            }
        }, 10)
    }

    private fun setBusy(busy: Boolean) {
        byId<HTMLButtonElement>("song-generate").disabled = busy
        byId<HTMLButtonElement>("song-render").disabled = busy || SongStore.song.totalBars() == 0
    }

    /** [song] を頭から終わりまで音にして、プレーヤーに入れる。 */
    private fun play(song: Song) {
        val samples = OfflineRenderer.render(
            song,
            PlaybackPlan.arrangement(song),
            drumSamples,
            sampleRate,
            chipVoiceSamples = chipDrumSamples,
        )
        val next = blobUrl(encodeMp3Stereo(OfflineRenderer.toPcm16(samples), sampleRate))
        byId<HTMLAudioElement>("song-audio").src = next
        val download = byId<HTMLAnchorElement>("song-download")
        download.href = next
        download.download = "${SongsDialog.safeName(song)}.mp3"
        url?.let { URL.revokeObjectURL(it) }
        url = next
    }

    private fun save() {
        val song = unsaved ?: return
        SongStore.add(song)
        unsaved = null
        byId<HTMLElement>("song-save").classList.add("hidden")
        val name = SongStore.song.name
        byId<HTMLElement>("song-status").textContent = if (SongStore.saved) {
            "「$name」を保存して開きました。パターン・パッド・リードの画面で直せます。"
        } else {
            "「$name」を開きましたが、ブラウザに保存できませんでした。パターン画面の曲名から、ファイルに書き出してください。"
        }
        showOpenSong()
    }

    /** いま開いている曲を出す（ほかの画面で切り替えたり直したりしたあとに）。 */
    fun showOpenSong() {
        val song = SongStore.song
        byId<HTMLElement>("song-open-name").textContent = song.name
        byId<HTMLElement>("song-open-detail").textContent =
            if (song.totalBars() == 0) "曲構成が空なので、通しでは聴けません。" else "${song.totalBars()} 小節・${song.bpm} BPM"
        setBusy(false)
    }
}
