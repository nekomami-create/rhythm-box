package com.example.rhythmbox.web

import com.example.rhythmbox.core.Chord
import com.example.rhythmbox.core.ChordProgressions
import com.example.rhythmbox.core.ChordQuality
import com.example.rhythmbox.core.ChordSuggestion
import kotlinx.browser.document
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.events.Event

/** コードを選ぶダイアログ（Android 版の ChordPickerDialog に相当）。 */
object ChordPicker {
    private var chord = Chord()
    private var suggestions: List<ChordSuggestion> = emptyList()
    private var onPreview: (Chord) -> Unit = {}
    private var onPick: (Chord) -> Unit = {}
    private var onRemove: () -> Unit = {}

    private var drawProgressions: () -> List<ChordProgressions.Seed> = { emptyList() }

    /** 欄を開くまでは空。数が多く、毎回作ると再生中の音が遅れかねない。 */
    private var progressions: List<ChordProgressions.Seed> = emptyList()
    private var barsLeft = 1
    private var overBars = true
    private var onProgression: (ChordProgressions.Seed, Boolean) -> Unit = { _, _ -> }
    private var onClearAll: (() -> Unit)? = null

    fun init() {
        val dialog = byId<HTMLElement>("chord-dialog")
        byId<HTMLButtonElement>("chord-ok").onclick = {
            close()
            onPick(chord)
        }
        byId<HTMLButtonElement>("chord-remove").onclick = {
            close()
            onRemove()
        }
        byId<HTMLButtonElement>("chord-cancel").onclick = { close() }
        val section = byId<HTMLElement>("chord-progressions")
        section.addEventListener("toggle", {
            if (section.hasAttribute("open") && progressions.isEmpty()) {
                progressions = drawProgressions()
                renderProgressions()
            }
        })
        byId<HTMLButtonElement>("chord-clear-all").onclick = {
            close()
            onClearAll?.invoke()
        }
        for ((id, value) in listOf("progression-bars" to true, "progression-one" to false)) {
            byId<HTMLButtonElement>(id).onclick = {
                overBars = value
                renderProgressions()
            }
        }
        // 中身は子要素が覆っているので、dialog 自身へのクリックは枠の外（背景）だけ。
        dialog.addEventListener("click", { e: Event -> if (e.target == dialog) close() })
    }

    /**
     * [removable] は、その枠にすでにコードが置いてあるか。[barsLeft] は、開いている
     * 小節からパターンの終わりまでの小節数。[onClearAll] は、置いたコードが無ければ null。
     * パッドの和音を選ぶときは進行を置けないので、[progressions] を null にして欄ごと隠す。
     */
    fun open(
        title: String,
        suggestionTitle: String,
        current: Chord,
        suggestions: List<ChordSuggestion>,
        onPreview: (Chord) -> Unit,
        onPick: (Chord) -> Unit,
        removable: Boolean = false,
        onRemove: () -> Unit = {},
        progressions: (() -> List<ChordProgressions.Seed>)? = null,
        barsLeft: Int = 1,
        onProgression: (seed: ChordProgressions.Seed, overBars: Boolean) -> Unit = { _, _ -> },
        onClearAll: (() -> Unit)? = null,
    ) {
        chord = current
        this.suggestions = suggestions
        this.onPreview = onPreview
        this.onPick = onPick
        this.onRemove = onRemove
        drawProgressions = progressions ?: { emptyList() }
        byId<HTMLElement>("chord-progressions").classList.toggle("hidden", progressions == null)
        this.progressions = emptyList()
        this.barsLeft = barsLeft
        this.onProgression = onProgression
        this.onClearAll = onClearAll
        // 本来の読み方は小節ごと。1 小節しか入らないなら、進行にならないので小節の中へ。
        overBars = barsLeft > 1
        byId<HTMLElement>("chord-progressions").removeAttribute("open")
        byId<HTMLElement>("chord-clear-all").classList.toggle("hidden", onClearAll == null)
        renderProgressions()
        byId<HTMLElement>("chord-title").textContent = title
        byId<HTMLElement>("chord-suggest-title").textContent = suggestionTitle
        byId<HTMLElement>("chord-remove").classList.toggle("hidden", !removable)
        render()
        byId<HTMLElement>("chord-dialog").asDynamic().showModal()
    }

    private fun close() {
        byId<HTMLElement>("chord-dialog").asDynamic().close()
    }

    private fun choose(next: Chord) {
        chord = next
        render()
        onPreview(next)
    }

    private fun render() {
        byId<HTMLElement>("chord-name").textContent = chord.name
        byId<HTMLElement>("chord-feel").textContent = Words.feel(chord.quality)
        fill(
            "chord-suggestions",
            suggestions.map { Triple("${it.chord.name}  ${it.degree}", it.chord == chord, it.chord) },
        )
        fill(
            "chord-roots",
            Chord.ROOT_NAMES.mapIndexed { root, name ->
                Triple(name, root == chord.root.mod(12), chord.copy(root = root))
            },
        )
        fill(
            "chord-qualities",
            ChordQuality.entries.map {
                Triple(it.suffix.ifEmpty { "maj" }, it == chord.quality, chord.copy(quality = it))
            },
        )
        // ルート以外の構成音は、そのままベースに置いて自然に響く。
        val basses = chord.quality.intervals.drop(1).map { (chord.root + it).mod(12) }.distinct().take(3)
        fill(
            "chord-basses",
            listOf(Triple("なし", chord.bass == null, chord.copy(bass = null))) +
                basses.map { Triple(Chord.ROOT_NAMES[it], chord.bass == it, chord.copy(bass = it)) },
        )
    }

    private fun renderProgressions() {
        for ((id, value) in listOf("progression-bars" to true, "progression-one" to false)) {
            val button = byId<HTMLElement>(id)
            button.classList.toggle("active", overBars == value)
            button.setAttribute("aria-pressed", (overBars == value).toString())
        }
        byId<HTMLElement>("progression-hint").textContent = when {
            !overBars -> "開いている小節の中に、1 拍に 1 つずつコードを置きます。コードは、「コード」の行にマスを入れた位置で鳴ります。"
            barsLeft < ChordProgressions.BARS ->
                "開いている小節から、1 小節に 1 つずつコードを置きます。パターンの残りが $barsLeft 小節なので、（ ）の付いたコードは入りません。" +
                    "全部入れるには、先に「＋」で小節を増やしてください。"
            else -> "開いている小節から、1 小節に 1 つずつコードを置きます。「Am G」のように 2 つ以上並んだ小節では、小節の途中でもコードが変わります。"
        }
        val list = byId<HTMLElement>("progression-list")
        list.innerHTML = ""
        for ((index, seed) in progressions.withIndex()) {
            if (index == 0 || seed.generated != progressions[index - 1].generated) {
                val heading = document.createElement("p") as HTMLElement
                heading.className = "chord-heading"
                heading.textContent = if (seed.generated) "おまかせ（コードを選ぶ画面を開くたびに、新しく作ります）" else "定番"
                list.appendChild(heading)
            }
            val button = document.createElement("button") as HTMLButtonElement
            button.type = "button"
            button.className = "progression"
            val name = document.createElement("small") as HTMLElement
            name.textContent = seed.name
            val chords = document.createElement("span") as HTMLElement
            chords.textContent = seed.chords.indices
                .map { index ->
                    val label = if (overBars) seed.label(index) else seed.chords[index].name
                    if (overBars && index >= barsLeft) "($label)" else label
                }
                .joinToString(" - ")
            button.appendChild(name)
            button.appendChild(chords)
            button.onclick = {
                close()
                onProgression(seed, overBars)
            }
            list.appendChild(button)
        }
    }

    /** [options] は、表示名・選択中か・押したときのコード。 */
    private fun fill(id: String, options: List<Triple<String, Boolean, Chord>>) {
        val box = byId<HTMLElement>(id)
        box.innerHTML = ""
        for ((label, picked, next) in options) {
            val button = document.createElement("button") as HTMLButtonElement
            button.type = "button"
            button.className = "chord-chip" + (if (picked) " active" else "")
            button.textContent = label
            button.setAttribute("aria-pressed", picked.toString())
            button.addEventListener("click", { choose(next) })
            box.appendChild(button)
        }
    }
}
