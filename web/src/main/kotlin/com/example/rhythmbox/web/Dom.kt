package com.example.rhythmbox.web

import kotlinx.browser.document
import kotlinx.browser.window
import org.khronos.webgl.Int8Array
import org.khronos.webgl.set
import org.w3c.dom.HTMLAnchorElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLOptionElement
import org.w3c.dom.HTMLSelectElement
import org.w3c.dom.url.URL
import org.w3c.files.Blob
import org.w3c.files.BlobPropertyBag

/** [id] の要素を型付きで取る。無ければ例外（画面の組み立て漏れを早く気付けるように）。 */
inline fun <reified T : HTMLElement> byId(id: String): T =
    document.getElementById(id) as? T ?: error("要素が見つからない: $id")

/**
 * 再生ボタンを、止まっていれば ▶、鳴っていれば ■ にする。記号は CSS で描く
 * （文字の ▶ は、絵文字の四角いボタンになる端末がある）。文字は読み上げ用に残す。
 */
fun HTMLElement.showPlaying(playing: Boolean) {
    val label = if (playing) "停止" else "再生"
    if (textContent == label) return
    textContent = label
    title = label
    classList.toggle("on", playing)
}

fun HTMLSelectElement.setOptions(options: List<Pair<String, String>>, selectedValue: String? = null) {
    innerHTML = ""
    for ((value, label) in options) {
        val option = document.createElement("option") as HTMLOptionElement
        option.value = value
        option.textContent = label
        appendChild(option)
    }
    if (selectedValue != null) value = selectedValue
}

/** 開いている画面（タブの名前）。 */
var currentScreen = "home"
    private set

fun showScreen(name: String) {
    for (screen in KnobScreen.all) if (currentScreen == screen.id && name != screen.id) screen.leave()
    currentScreen = name
    val screens = listOf("home", "song", "appreciate", "pattern", "fm", "strings", "help")
    // リードとパッドはパターン画面の譜面だけを差し替えたもの。再生や小節の操作は共通。
    val view = SeqView.entries.firstOrNull { it.screen == name }
    val shown = if (view != null) "pattern" else name
    for (screen in screens) {
        byId<HTMLElement>("screen-$screen").classList.toggle("active", screen == shown)
    }
    SequencerScreen.show(view)
    SongScreen.redraw()
    HomeScreen.redraw()
    Tools.redraw()
    Tips.redraw()
    if (name == "appreciate") AppreciationScreen.show()
    for (screen in KnobScreen.all) if (name == screen.id) screen.show()
    val nav = byId<HTMLElement>("nav")
    val buttons = nav.querySelectorAll(".nav-btn")
    for (i in 0 until buttons.length) {
        val button = buttons.item(i) as HTMLElement
        button.classList.toggle("active", button.getAttribute("data-screen") == name)
    }
    // 入口から来たときに、途中から見えないように。
    window.scrollTo(0.0, 0.0)
}

/**
 * 閉じている [dialog] を、見えないまま 1 度だけ組み立てる。
 * 初めて出す文字の形を用意するのは重く、鳴っている最中に初めて開くと音が遅れる。
 */
fun layOutOnce(dialog: HTMLElement) {
    dialog.style.visibility = "hidden"
    dialog.style.display = "block"
    dialog.offsetHeight
    dialog.style.removeProperty("display")
    dialog.style.removeProperty("visibility")
}

/** バイト列をブラウザで参照できる一時 URL にする（ダウンロード用）。 */
fun blobUrl(bytes: ByteArray, mimeType: String): String {
    val array = Int8Array(bytes.size)
    for (i in bytes.indices) array[i] = bytes[i]
    return blobUrl(listOf(array), mimeType)
}

fun blobUrl(chunks: List<Int8Array>, mimeType: String): String =
    URL.createObjectURL(Blob(chunks.toTypedArray(), BlobPropertyBag(type = mimeType)))

/** その場でファイルとして渡す。押された処理の中で呼ぶ。 */
fun download(fileName: String, bytes: ByteArray, mimeType: String) {
    val url = blobUrl(bytes, mimeType)
    val link = document.createElement("a") as HTMLAnchorElement
    link.href = url
    link.download = fileName
    link.click()
    window.setTimeout({ URL.revokeObjectURL(url) }, 60_000)
}
