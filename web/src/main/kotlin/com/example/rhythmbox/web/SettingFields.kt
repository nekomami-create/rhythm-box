package com.example.rhythmbox.web

import com.example.rhythmbox.core.Song
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement
import org.w3c.dom.HTMLSelectElement
import kotlin.math.roundToInt

/** HTML に書いてある選択欄とつまみを、[song] の設定ひとつずつに結びつける。 */
class SettingFields(private val song: () -> Song) {
    /** 表示を、曲に合わせ直す処理。 */
    private val syncs = mutableListOf<() -> Unit>()

    fun sync() {
        for (sync in syncs) sync()
    }

    fun <T : Enum<T>> choice(id: String, entries: List<T>, current: (Song) -> T, label: (T) -> String, onPick: (T) -> Unit) {
        val select = byId<HTMLSelectElement>(id)
        select.setOptions(entries.map { it.name to label(it) })
        syncs += { select.value = current(song()).name }
        select.addEventListener("change", { onPick(entries.first { it.name == select.value }) })
    }

    /** [onInput] は動かしている間ずっと、[onChange] は離したときに 1 回だけ呼ばれる。 */
    fun slider(
        id: String,
        current: (Song) -> Float,
        label: (Float) -> String,
        onInput: (Float) -> Unit = {},
        onChange: (Float) -> Unit = {},
    ) {
        val input = byId<HTMLInputElement>(id)
        val output = byId<HTMLElement>("$id-label")
        syncs += {
            input.value = percent(current(song()))
            output.textContent = label(current(song()))
        }
        input.addEventListener("input", {
            output.textContent = label(fraction(input))
            onInput(fraction(input))
        })
        input.addEventListener("change", { onChange(fraction(input)) })
    }

    companion object {
        fun percent(value: Float): String = (value * 100).roundToInt().toString()

        fun fraction(input: HTMLInputElement): Float = input.value.toInt() / 100f
    }
}
