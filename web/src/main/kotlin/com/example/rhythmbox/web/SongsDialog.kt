package com.example.rhythmbox.web

import com.example.rhythmbox.core.Song
import com.example.rhythmbox.core.SongCodec
import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.events.Event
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
        for (button in all("song-name")) {
            button.onclick = {
                message("")
                render()
                dialog.asDynamic().showModal()
            }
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
            download("${safeName(song)}.tanuki-box.json", SongCodec.encodeSong(song))
            message("「${song.name}」を書き出しました。")
        }
        byId<HTMLButtonElement>("song-import").onclick = { chooseFile(::importSong) }
        byId<HTMLButtonElement>("songs-backup").onclick = {
            val library = SongStore.library
            download("Tanuki-boX-${today()}.tanuki-box-all.json", SongCodec.encode(library))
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
            for (label in all("save-status")) {
                label.textContent = if (failed) "保存できません" else "保存済み"
                label.classList.toggle("error", failed)
                label.title = if (failed) "ブラウザの保存容量がいっぱいか、ブラウザの設定で保存が止められています。" else ""
            }
        }
        if (SongStore.unreadable > 0) {
            for (label in all("save-status")) {
                label.textContent = "読めない曲が ${SongStore.unreadable} 件"
                label.classList.add("error")
            }
        }
        showName()
    }

    /** 画面の上に、開いている曲の名前を出す。 */
    fun showName() {
        for (button in all("song-name")) button.textContent = SongStore.song.name
    }

    /** 曲名と保存の知らせは、どの画面でも上に出ている。 */
    private fun all(className: String): List<HTMLElement> =
        document.querySelectorAll(".$className").let { found -> List(found.length) { found.item(it) as HTMLElement } }

    private fun importSong(text: String) {
        val library = SongStore.read(text)
        if (library == null) {
            val hint = if (SongCodec.isFromNewerVersion(text)) {
                "読み込めませんでした。新しい版の Tanuki-boX で作られたファイルです。ページを再読み込みして最新版にしてから試してください。"
            } else {
                "読み込めませんでした。Tanuki-boX で書き出した曲のファイルを選んでください。"
            }
            message(hint, error = true)
            return
        }
        if (library.songs.size > 1) {
            message("${library.songs.size} 曲入りのバックアップです。「バックアップから戻す」を使ってください。", error = true)
            return
        }
        SongStore.add(library.songs.first())
        message("「${SongStore.song.name}」を読み込みました。")
        render()
    }

    private fun restore(text: String) {
        val library = SongStore.read(text)
        if (library == null) {
            val hint = if (SongCodec.isFromNewerVersion(text)) {
                "読み込めませんでした。新しい版の Tanuki-boX で作られたファイルです。ページを再読み込みして最新版にしてから試してください。"
            } else {
                "読み込めませんでした。Tanuki-boX のバックアップのファイルを選んでください。"
            }
            message(hint, error = true)
            return
        }
        val here = SongStore.library.songs.map { it.id }.toSet()
        val replaced = library.songs.count { it.id in here }
        if (replaced > 0 && !window.confirm("保存してある曲のうち $replaced 曲が、バックアップの内容に置き換わります。バックアップから戻しますか？")) return
        SongStore.restore(library)
        message("${library.songs.size} 曲をバックアップから戻しました。")
        render()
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
                if (window.confirm("「${song.name}」を削除しますか？ 削除した曲は、元に戻せません。")) {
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

    private fun download(fileName: String, text: String) =
        download(fileName, text.encodeToByteArray(), "application/json")

    /** ファイル名に使えない文字を落とす（本家と同じ決め方）。 */
    fun safeName(song: Song): String =
        song.name.map { if (it.isLetterOrDigit() || it == ' ' || it == '-' || it == '_') it else '_' }
            .joinToString("").ifBlank { "Tanuki-boX" }

    private fun two(value: Int): String = value.toString().padStart(2, '0')

    private fun today(): String = Date().let { "${it.getFullYear()}-${two(it.getMonth() + 1)}-${two(it.getDate())}" }

    private fun dateLabel(time: Long): String =
        Date(time.toDouble()).let { "${it.getMonth() + 1}/${it.getDate()} ${it.getHours()}:${two(it.getMinutes())}" }
}
