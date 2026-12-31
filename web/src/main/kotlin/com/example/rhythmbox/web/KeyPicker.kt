package com.example.rhythmbox.web

import com.example.rhythmbox.core.Chord
import com.example.rhythmbox.core.ChordSuggester
import com.example.rhythmbox.core.MusicKey
import com.example.rhythmbox.core.Scale
import com.example.rhythmbox.core.Song
import com.example.rhythmbox.core.SongEditor
import org.w3c.dom.HTMLSelectElement

/** 曲の調。「自動」なら、コードから推定する。 */
fun keyOf(song: Song): MusicKey = song.key ?: ChordSuggester.detectKey(SongEditor.chords(song))

/** 曲の調と音階を選ぶ、2 つ並びの欄（Android 版の KeyDialog に相当）。[onPick] の null は「自動」。 */
internal class KeyPicker(rootId: String, scaleId: String, onPick: (MusicKey?) -> Unit) {
    private val root = byId<HTMLSelectElement>(rootId)
    private val scale = byId<HTMLSelectElement>(scaleId)
    private var key = MusicKey(0)

    init {
        scale.setOptions(Scale.entries.map { it.name to Words.of(it) })
        root.addEventListener("change", {
            onPick(root.value.toIntOrNull()?.let { MusicKey(it, Scale.valueOf(scale.value)) })
        })
        scale.addEventListener("change", { onPick(MusicKey(key.tonic.mod(12), Scale.valueOf(scale.value))) })
    }

    fun draw(song: Song) {
        key = keyOf(song)
        val auto = keyOf(song.copy(key = null))
        root.setOptions(
            listOf("" to "自動 ${auto.name}") + Chord.ROOT_NAMES.mapIndexed { index, name -> index.toString() to name },
            selectedValue = song.key?.tonic?.mod(12)?.toString() ?: "",
        )
        scale.value = key.scale.name
    }
}
