package com.example.rhythmbox.web

import org.w3c.dom.HTMLButtonElement

/**
 * 画面の設定を、まとめて標準に戻すボタン。
 *
 * 「戻す」では戻せない設定に使うので、押した直後は、押すと元どおりになるボタンに変わる。
 * そのあとで何か動かすか、別の曲を開くと、取り消せなくなる。
 */
internal class ResetButton<T : Any>(
    private val button: HTMLButtonElement,
    private val label: String,
    private val standard: () -> T,
    private val current: () -> T,
    private val write: (T) -> Unit,
    /** 設定の持ち主（曲）。 */
    private val owner: () -> String,
) {
    private var before: Pair<String, T>? = null

    private val undoable: T? get() = before?.takeIf { it.first == owner() }?.second

    init {
        button.onclick = {
            val last = undoable
            if (last != null) {
                before = null
                write(last)
            } else {
                before = owner() to current()
                write(standard())
            }
            refresh()
        }
    }

    fun refresh() {
        val clean = current() == standard()
        if (!clean || undoable == null) before = null
        button.textContent = if (before == null) label else "リセットを取り消す"
        button.disabled = clean && before == null
    }
}
