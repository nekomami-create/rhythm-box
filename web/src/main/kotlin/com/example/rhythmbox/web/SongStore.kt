package com.example.rhythmbox.web

import com.example.rhythmbox.core.Song
import com.example.rhythmbox.core.SongCodec
import com.example.rhythmbox.core.SongLibrary
import com.example.rhythmbox.core.SoundSet
import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.StorageEvent
import org.w3c.dom.events.Event
import org.w3c.dom.get
import kotlin.js.Date
import kotlin.random.Random

/**
 * 曲の保存（Android 版の SongRepository に相当）。編集のたびに少し待って、
 * ブラウザの localStorage に書く。
 *
 * 中身の形は本家と同じ [SongCodec]。違いは 1 曲ごとに別のキーへ書くこと。
 * 曲が増えても 1 回の保存は軽いままで、別のタブが開いている曲を、
 * こちらの古い内容で上書きしてしまうこともない。
 */
object SongStore {
    // 前の名前（BreakBox）のまま。変えると、保存してある曲が見えなくなる。
    private const val SONG_PREFIX = "breakbox.song."
    private const val CURRENT_KEY = "breakbox.current"
    private const val SAVE_DELAY_MS = 400

    /** これがあれば、保存してある曲の和音は [keepOldChords] を通っている。 */
    private const val CHORDS_KEY = "breakbox.chords"

    /** これがあれば、触っていない昔の「はじめての曲」は、いまの音に替えてある。 */
    private const val SOUND_KEY = "breakbox.sound"

    enum class Status { SAVED, FAILED }

    var library = SongLibrary()
        private set

    /** 今開いている曲。 */
    var song = Song.newSong("", "")
        private set

    /** 起動時に読めなかった曲の数。読めないものは消さずに残してある。 */
    var unreadable = 0
        private set

    /** 別の曲を開いた。 */
    var onOpened: () -> Unit = {}

    /** 開いている曲が、別のタブで書き換わった。 */
    var onChangedElsewhere: () -> Unit = {}
    var onStatus: (Status) -> Unit = {}

    /** まだ書いていない曲。 */
    private val unsaved = mutableSetOf<String>()

    private var timer: Int? = null

    fun load() {
        val songs = mutableListOf<Song>()
        var current: String? = null
        try {
            val storage = window.localStorage
            for (i in 0 until storage.length) {
                val key = storage.key(i) ?: continue
                if (!key.startsWith(SONG_PREFIX)) continue
                val song = storage[key]?.let(::read)?.songs?.firstOrNull()
                if (song != null) songs += song else unreadable++
            }
            current = storage[CURRENT_KEY]
            if (storage[CHORDS_KEY] == null) {
                for (i in songs.indices) songs[i] = keepOldChords(songs[i])
                unsaved += songs.map { it.id }
            }
            if (storage[SOUND_KEY] == null) {
                for (i in songs.indices) {
                    val fresh = Song.newSong(songs[i].id, songs[i].name, songs[i].updatedAt)
                    // 何か入れてある曲の音は変えない。
                    if (songs[i] != fresh.withSounds(SoundSet.NORMAL)) continue
                    songs[i] = fresh
                    unsaved += fresh.id
                }
            }
        } catch (e: dynamic) {
            // 保存が禁止されている。書こうとしたときに知らせる。
        }
        library = if (songs.isEmpty()) firstLibrary() else SongLibrary(songs.sortedByDescending { it.updatedAt }, current)
        song = library.current()!!
        // 「はじめての曲」だけなら、最初の編集まで何も書かない。
        if (songs.isNotEmpty()) flush()

        // 閉じる・切り替える直前の編集を落とさない。
        window.addEventListener("pagehide", { flush() })
        document.addEventListener("visibilitychange", { if (document.asDynamic().hidden == true) flush() })
        window.addEventListener("storage", { e: Event -> onStorage(e as StorageEvent) })
    }

    /** [text] を曲の集まりとして読む。Rhythm-boX のものでなければ null。 */
    fun read(text: String): SongLibrary? =
        runCatching { SongCodec.decode(text) }.getOrNull()?.takeIf { it.songs.isNotEmpty() }

    /** 開いている曲を差し替える。 */
    fun update(transform: (Song) -> Song) {
        song = transform(song).copy(updatedAt = now())
        library = library.replace(song)
        unsaved += song.id
        timer?.let { window.clearTimeout(it) }
        timer = window.setTimeout({ flush() }, SAVE_DELAY_MS)
    }

    fun select(id: String) {
        val next = library.songs.firstOrNull { it.id == id } ?: return
        flush()
        open(next)
    }

    fun create() = addAndOpen(Song.newSong(newId(), freeName("新しい曲"), now()))

    /** 開いている曲が、作ったままでまだ何も入っていない。 */
    val untouched: Boolean get() = song == Song.newSong(song.id, song.name, song.updatedAt)

    /** [name] という新しい曲を開く。何も入っていない曲を開いていれば、増やさずにそれを使う。 */
    fun begin(name: String) {
        if (untouched) library = library.remove(song.id).also { forget(song.id) }
        addAndOpen(Song.newSong(newId(), freeName(name), now()))
    }

    fun duplicate() = addAndOpen(song.copy(id = newId(), name = freeName("${song.name} のコピー"), updatedAt = now()))

    /**
     * 読み込んだ曲を足す。書き出した本人が読み込んでも元の曲を上書きしないよう、
     * id は必ず作り直す（本家と同じ）。
     */
    fun add(added: Song) =
        addAndOpen(added.copy(id = newId(), name = freeName(added.name.ifBlank { "読み込んだ曲" }), updatedAt = now()))

    /** [added] を、開かずに保存する。書けなければ null。 */
    fun keep(added: Song): Song? {
        val made = added.copy(id = newId(), name = freeName(added.name), updatedAt = now())
        library = library.replace(made).copy(currentId = song.id)
        unsaved += made.id
        if (saveNow()) return made
        // 一覧にだけ残って、閉じると消える曲を作らない。
        library = library.remove(made.id)
        unsaved -= made.id
        return null
    }

    /**
     * バックアップから戻す。同じ id の曲は上書きし、無いものは足すので、
     * 同じファイルを 2 回読んでも曲は増えない（本家と同じ）。
     */
    fun restore(backup: SongLibrary) {
        val incoming = backup.songs.associateBy { it.id }
        library = library.copy(songs = library.songs.filterNot { it.id in incoming } + incoming.values)
        unsaved += incoming.keys
        open(library.current()!!)
    }

    fun delete(id: String) {
        forget(id)
        val wasOpen = id == song.id
        val next = library.remove(id)
        library = if (next.songs.isEmpty()) firstLibrary() else next
        if (wasOpen) open(library.current()!!)
    }

    /** 保存してある [id] の曲を消す。 */
    private fun forget(id: String) {
        unsaved -= id
        try {
            window.localStorage.removeItem(SONG_PREFIX + id)
        } catch (e: dynamic) {
            onStatus(Status.FAILED)
        }
    }

    /** 今すぐ書いて、すべて保存できたかを返す。 */
    fun saveNow(): Boolean {
        flush()
        return unsaved.isEmpty()
    }

    /** まだ書いていない曲を、今すぐ書く。 */
    fun flush() {
        timer?.let { window.clearTimeout(it) }
        timer = null
        if (unsaved.isEmpty()) return
        try {
            for (id in unsaved.toList()) {
                val item = library.songs.firstOrNull { it.id == id }
                if (item != null) window.localStorage.setItem(SONG_PREFIX + id, compact(SongCodec.encodeSong(item)))
                unsaved -= id
            }
            window.localStorage.setItem(CURRENT_KEY, song.id)
            window.localStorage.setItem(CHORDS_KEY, "1")
            window.localStorage.setItem(SOUND_KEY, "1")
            onStatus(Status.SAVED)
        } catch (e: dynamic) {
            // 容量がいっぱいか、保存が禁止されている。次の編集でまた試す。
            onStatus(Status.FAILED)
        }
    }

    private fun addAndOpen(added: Song) {
        library = library.replace(added)
        unsaved += added.id
        open(added)
    }

    private fun open(next: Song) {
        song = next
        library = library.copy(currentId = next.id)
        flush()
        try {
            window.localStorage.setItem(CURRENT_KEY, next.id)
        } catch (e: dynamic) {
            onStatus(Status.FAILED)
        }
        onOpened()
    }

    /** 別のタブが書いた曲を取り込む。こちらに書きかけがある曲は、こちらを優先する。 */
    private fun onStorage(event: StorageEvent) {
        val id = event.key?.takeIf { it.startsWith(SONG_PREFIX) }?.removePrefix(SONG_PREFIX) ?: return
        if (id in unsaved) return
        val text = event.newValue
        if (text == null) {
            // 開いている曲は、向こうで消されても手元に残す。
            if (id != song.id) library = library.remove(id)
            return
        }
        val changed = read(text)?.songs?.firstOrNull() ?: return
        library = library.replace(changed).copy(currentId = song.id)
        if (id == song.id) {
            song = changed
            onChangedElsewhere()
        }
    }

    /**
     * 複数小節に対応する前のこの画面は、パターンの和音だけを鳴らし、曲構成に書いてある
     * 和音は見ていなかった。その頃に作った曲の響きが変わらないよう、曲構成のほうを
     * 鳴っていた和音に揃える。曲構成が初期値のままでない曲（Android 版で作った曲）は、
     * 本来の和音で鳴るようになるので触らない。
     */
    private fun keepOldChords(old: Song): Song {
        if (old.arrangement != Song.newSong("", "").arrangement) return old
        return old.copy(
            arrangement = old.arrangement.map { step ->
                step.copy(chords = List(step.repeat) { old.patternChord(step.patternIndex) })
            },
        )
    }

    private fun firstLibrary(): SongLibrary {
        val first = Song.newSong(newId(), "はじめての曲", now())
        // 触らないうちは書かないが、次に何かを書くときに一緒に残す。
        unsaved += first.id
        return SongLibrary(listOf(first), first.id)
    }

    /** 同じ名前がすでにあれば、末尾に番号を付けて区別する。 */
    private fun freeName(name: String): String {
        val taken = library.songs.map { it.name }.toSet()
        return generateSequence(1) { it + 1 }.map { if (it == 1) name else "$name ($it)" }.first { it !in taken }
    }

    /** [SongCodec] は読みやすいよう字下げするので、場所を取らないように詰める。 */
    private fun compact(text: String): String = JSON.stringify(JSON.parse<dynamic>(text))

    private fun newId(): String = List(4) { Random.nextInt().toUInt().toString(16).padStart(8, '0') }.joinToString("")

    private fun now(): Long = Date.now().toLong()
}
