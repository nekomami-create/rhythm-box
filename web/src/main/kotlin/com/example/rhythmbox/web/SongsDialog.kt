package com.example.rhythmbox.web

import com.example.rhythmbox.core.Song
import com.example.rhythmbox.core.SongCodec
import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.HTMLAnchorElement
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.events.Event
import org.w3c.dom.url.URL
import org.w3c.files.FileReader
import org.w3c.files.get
import kotlin.js.Date

/** 曲の一覧と、ファイルでの持ち出し・読み込み。 */
object SongsDialog {
    private lateinit var dialog: HTMLElement
    private lateinit var nameInput: HTMLInputElement

    /** ファイルを選んだあとにすること（読み込みか、バックアップから戻すか）。 */
    private var onFile: (String) -> Unit = {}

    fun init() {
        dialog = byId("songs-dialog")
        nameInput = byId("song-name")
        byId<HTMLButtonElement>("seq-song").onclick = {
            message("")
            render()
            dialog.asDynamic().showModal()
        }
        byId<HTMLButtonElement>("songs-close").onclick = { dialog.asDynamic().close() }
        // 中身は子要素が覆っているので、dialog 自身へのクリックは枠の外（背景）だけ。
        dialog.addEventListener("click", { e: Event -> if (e.target == dialog) dialog.asDynamic().close() })

        nameInput.addEventListener("change", {
            val name = nameInput.value.trim()
            if (name.isNotEmpty()) SongStore.update { it.copy(name = name) }
            showName()
            render()
        })
        byId<HTMLButtonElement>("song-new").onclick = {
            SongStore.create()
            message("「${SongStore.song.name}」を作りました。")
            render()
        }
        byId<HTMLButtonElement>("song-duplicate").onclick = {
            SongStore.duplicate()
            message("「${SongStore.song.name}」を作りました。")
            render()
        }

        byId<HTMLButtonElement>("song-export").onclick = {
            val song = SongStore.song
            download("${safeName(song)}.breakbox.json", SongCodec.encodeSong(song))
            message("「${song.name}」を書き出しました。")
        }
        byId<HTMLButtonElement>("song-import").onclick = { chooseFile(::importSong) }
        byId<HTMLButtonElement>("songs-backup").onclick = {
            val library = SongStore.library
            download("BreakBox-${today()}.breakbox-all.json", SongCodec.encode(library))
            message("${library.songs.size} 曲をバックアップしました。")
        }
        byId<HTMLButtonElement>("songs-restore").onclick = { chooseFile(::restore) }

        val fileInput = byId<HTMLInputElement>("song-file")
        fileInput.addEventListener("change", {
            val file = fileInput.files?.get(0)
            if (file != null) {
                val reader = FileReader()
                reader.onload = { onFile(reader.result as String) }
                reader.onerror = { message("ファイルを読めませんでした。", error = true) }
                reader.readAsText(file)
            }
        })

        SongStore.onStatus = { status ->
            val failed = status == SongStore.Status.FAILED
            val label = byId<HTMLElement>("seq-save-status")
            label.textContent = if (failed) "保存できません" else "保存済み"
            label.classList.toggle("error", failed)
            label.title = if (failed) "ブラウザの保存容量がいっぱいか、保存が禁止されています。" else ""
        }
        if (SongStore.unreadable > 0) {
            val label = byId<HTMLElement>("seq-save-status")
            label.textContent = "読めない曲が ${SongStore.unreadable} 件"
            label.classList.add("error")
        }
        showName()
    }

    /** パターン画面の上に、開いている曲の名前を出す。 */
    fun showName() {
        byId<HTMLElement>("seq-song").textContent = SongStore.song.name
    }

    private fun importSong(text: String) {
        val library = SongStore.read(text)
        if (library == null) {
            message("BreakBox の曲ファイルではないようです。", error = true)
            return
        }
        if (library.songs.size > 1) {
            message("${library.songs.size} 曲入りのバックアップです。「バックアップを戻す」で読んでください。", error = true)
            return
        }
        SongStore.add(library.songs.first())
        message("「${SongStore.song.name}」を読み込みました。" + missingParts(SongStore.song))
        render()
    }

    private fun restore(text: String) {
        val library = SongStore.read(text)
        if (library == null) {
            message("BreakBox のファイルではないようです。", error = true)
            return
        }
        val here = SongStore.library.songs.map { it.id }.toSet()
        val replaced = library.songs.count { it.id in here }
        if (replaced > 0 && !window.confirm("今ある $replaced 曲が、バックアップの内容に置き換わります。戻しますか？")) return
        SongStore.restore(library)
        message("${library.songs.size} 曲を戻しました。")
        render()
    }

    /** Android 版で作った曲のうち、この画面ではまだ鳴らせないものを知らせる。 */
    private fun missingParts(song: Song): String {
        val parts = buildList {
            if (song.patterns.any { it.barCount > 1 }) add("2 小節目以降")
            if (song.patterns.any { it.leadNoteCount() > 0 }) add("リード")
            if (song.swing > 0f) add("ハネ")
        }
        return if (parts.isEmpty()) "" else "${parts.joinToString("・")}は、この画面ではまだ鳴りません（データは残っています）。"
    }

    private fun render() {
        val current = SongStore.song
        nameInput.value = current.name
        val list = byId<HTMLElement>("songs-list")
        list.innerHTML = ""
        val songs = SongStore.library.songs
        for (song in songs.sortedByDescending { it.updatedAt }) {
            val row = document.createElement("div") as HTMLElement
            row.className = "song-row"

            val open = document.createElement("button") as HTMLButtonElement
            open.type = "button"
            open.className = "song-open" + (if (song.id == current.id) " active" else "")
            open.setAttribute("aria-pressed", (song.id == current.id).toString())
            val name = document.createElement("span") as HTMLElement
            name.className = "song-title"
            name.textContent = song.name
            val detail = document.createElement("span") as HTMLElement
            detail.className = "song-detail"
            detail.textContent = "${song.bpm} BPM・${dateLabel(song.updatedAt)}"
            open.appendChild(name)
            open.appendChild(detail)
            open.addEventListener("click", {
                if (song.id != SongStore.song.id) SongStore.select(song.id)
                dialog.asDynamic().close()
            })

            val delete = document.createElement("button") as HTMLButtonElement
            delete.type = "button"
            delete.className = "secondary song-delete"
            delete.textContent = "削除"
            delete.setAttribute("aria-label", "${song.name} を削除")
            delete.disabled = songs.size <= 1
            delete.addEventListener("click", {
                if (window.confirm("「${song.name}」を削除します。元には戻せません。")) {
                    SongStore.delete(song.id)
                    message("「${song.name}」を削除しました。")
                    render()
                }
            })
            row.appendChild(open)
            row.appendChild(delete)
            list.appendChild(row)
        }
    }

    private fun message(text: String, error: Boolean = false) {
        val label = byId<HTMLElement>("songs-message")
        label.textContent = text
        label.classList.toggle("error", error)
    }

    private fun chooseFile(then: (String) -> Unit) {
        onFile = then
        val input = byId<HTMLInputElement>("song-file")
        input.value = "" // 同じファイルをもう一度選んでも change が来るように
        input.click()
    }

    private fun download(fileName: String, text: String) {
        val url = blobUrl(text.encodeToByteArray(), "application/json")
        val link = document.createElement("a") as HTMLAnchorElement
        link.href = url
        link.download = fileName
        link.click()
        window.setTimeout({ URL.revokeObjectURL(url) }, 60_000)
    }

    /** ファイル名に使えない文字を落とす（本家と同じ決め方）。 */
    private fun safeName(song: Song): String =
        song.name.map { if (it.isLetterOrDigit() || it == ' ' || it == '-' || it == '_') it else '_' }
            .joinToString("").ifBlank { "BreakBox" }

    private fun two(value: Int): String = value.toString().padStart(2, '0')

    private fun today(): String = Date().let { "${it.getFullYear()}-${two(it.getMonth() + 1)}-${two(it.getDate())}" }

    private fun dateLabel(time: Long): String =
        Date(time.toDouble()).let { "${it.getMonth() + 1}/${it.getDate()} ${it.getHours()}:${two(it.getMinutes())}" }
}
