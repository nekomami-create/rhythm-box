package com.example.rhythmbox.web

import com.example.rhythmbox.core.Pattern
import com.example.rhythmbox.core.ROW_CHORD
import com.example.rhythmbox.core.Voice
import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement

/**
 * 教わりながら 1 曲作る。押す所を光る枠で囲み、押せたら次へ進む。
 *
 * 本物の画面をそのまま使い、練習用の新しい曲で進めるので、作りかけの曲には触らない。
 * 「できたか」は曲と画面の状態だけを見て決める（[Step.done]）。どう操作したかは問わない。
 */
object Tutorial {
    private class Step(
        /** この手順をする画面。画面を移ること自体が手順なら null。 */
        val screen: String?,
        val text: String,
        /** 枠で囲む所。済んだ所は外していく。 */
        val targets: () -> List<HTMLElement>,
        val done: () -> Boolean,
    )

    private val pattern: Pattern get() = SongStore.song.patterns[0]

    /** この手順で、開いた画面（ダイアログ）を見たか。 */
    private var opened = false

    private val steps = listOf(
        place(Voice.KICK.ordinal, listOf(0, 4, 8, 12), "まずはドラム。光っている「キック」の 4 つのマスを押してください。"),
        Step(
            "pattern", "「再生」を押すと、いま置いた音がくり返し鳴ります。",
            { all("#seq-toggle") }, { SequencerScreen.playingPattern },
        ),
        place(Voice.SNARE.ordinal, listOf(4, 12), "鳴らしたまま足せます。「スネア」を 2 つ。ドン・タンのリズムになります。"),
        place(Voice.CLOSED_HAT.ordinal, listOf(0, 2, 4, 6, 8, 10, 12, 14), "「ハット」を 1 つおきに 8 つ。細かく刻むと、前に進む感じが出ます。"),
        place(ROW_CHORD, listOf(0, 8), "次は伴奏。「コード」の行の 2 つを押すと、和音が鳴ります。"),
        Step(
            "pattern", "和音を変えてみます。「コード名」の段の光っている所を押し、好きなコードを選んで決定してください。",
            { all("#seq-chords .seq-chord").drop(4).take(1) }, { pattern.chords.isNotEmpty() },
        ),
        Step(null, "メロディを付けます。上の「リード」を押してください。", { tab("lead") }, { currentScreen == "lead" }),
        Step(
            "lead", "「ランダム」を押すと、コードに合うメロディができます。気に入るまで、あとで何度でも押せます。",
            { all("#lead-randomize") }, { pattern.leadBars.any { line -> line.any { Pattern.isNote(it) } } },
        ),
        Step(
            "lead", "音を変えてみます。下の「音色」を開き、リードの音色を選んで閉じてください。",
            { all("#tool-sound") },
            {
                val open = byId<HTMLElement>("sound-dialog").hasAttribute("open")
                if (open) opened = true
                opened && !open
            },
        ),
        Step(null, "曲にまとめます。上の「曲構成」を押してください。", { tab("song") }, { currentScreen == "song" }),
        Step(
            "song", "「再生」で通して鳴ります。小節ごとにコードが変わるので、同じくり返しでも曲らしくなります。",
            { all("#song-play") }, { SequencerScreen.playingSong },
        ),
    )

    private const val END =
        "できました！ この曲は自動で保存されています。「＋ パターンを追加」で長くしたり、「戻す」でやり直したり、自由にいじってください。"

    /** 何番目の手順か。[steps] の数と同じなら、終わりのひとこと。始めていなければ null。 */
    private var at: Int? = null
    private var timer: Int? = null

    /** できてから次へ進むまで、少しだけほめる。 */
    private var praisedAt: Double? = null
    private val rings = mutableListOf<HTMLElement>()

    val running: Boolean get() = at != null

    fun init() {
        for (id in listOf("home-guide", "help-guide")) byId<HTMLButtonElement>(id).onclick = { begin() }
        byId<HTMLButtonElement>("guide-quit").onclick = { quit() }
        byId<HTMLButtonElement>("guide-next").onclick = { next() }
    }

    private fun begin() {
        SequencerScreen.stop()
        AppreciationScreen.stop()
        SongStore.begin("練習の曲")
        // 1 つめのパターンだけを、何も無いところから作る。
        SongStore.update { it.copy(arrangement = it.arrangement.take(1)).withPattern(0, Pattern.empty(it.patterns[0].name)) }
        at = 0
        showScreen("pattern")
        SequencerScreen.showSong()
        enter()
        timer = timer ?: window.setInterval({ watch() }, WATCH_MS)
    }

    private fun quit() {
        timer?.let { window.clearInterval(it) }
        timer = null
        at = null
        frame(emptyList())
        byId<HTMLElement>("guide").classList.add("hidden")
        Tips.redraw()
    }

    /** 「とばす」「画面を戻す」「ヘルプを見る」。どれになるかは、いまのようすで決まる。 */
    private fun next() {
        val index = at ?: return
        val step = steps.getOrNull(index)
        when {
            step == null -> {
                quit()
                showScreen("help")
            }
            away(step) -> showScreen(step.screen!!)
            else -> advance()
        }
        watch()
    }

    private fun away(step: Step): Boolean = step.screen != null && step.screen != currentScreen

    private fun advance() {
        at = at!! + 1
        enter()
    }

    /** 手順の始まり。とばして来ていたら、その画面へ移る。 */
    private fun enter() {
        opened = false
        praisedAt = null
        val step = steps.getOrNull(at!!)
        if (step != null && away(step)) showScreen(step.screen!!)
        step?.targets?.invoke()?.firstOrNull()?.scrollIntoView(js("({ block: 'nearest' })"))
        watch()
    }

    /** 押せたかを見て、案内と枠を合わせる。 */
    private fun watch() {
        val index = at ?: return
        val step = steps.getOrNull(index)
        val now = window.performance.now()
        if (step != null && praisedAt == null && step.done()) praisedAt = now
        val praised = praisedAt
        if (praised != null && now - praised > PRAISE_MS) return advance()

        byId<HTMLElement>("guide").classList.remove("hidden")
        set("guide-step", if (praised != null) "いいですね！" else if (step == null) "おしまい" else "${index + 1} / ${steps.size}")
        set("guide-text", step?.text ?: END)
        set("guide-next", if (step == null) "ヘルプを見る" else if (away(step)) "画面を戻す" else "とばす")
        set("guide-quit", if (step == null) "終わる" else "やめる")
        val targets = if (step == null || praised != null || away(step)) emptyList() else step.targets()
        frame(targets)
        keepClear(targets)
    }

    /** 読み上げが何度も鳴らないよう、変わったときだけ書く。 */
    private fun set(id: String, text: String) {
        val element = byId<HTMLElement>(id)
        if (element.textContent != text) element.textContent = text
    }

    /** [targets] を光る枠で囲む。譜面は描き直されるので、マス自体には印を付けず、上に重ねる。 */
    private fun frame(targets: List<HTMLElement>) {
        while (rings.size > targets.size) rings.removeLast().remove()
        while (rings.size < targets.size) {
            val ring = document.createElement("div") as HTMLElement
            ring.className = "guide-ring"
            document.body!!.appendChild(ring)
            rings += ring
        }
        for ((ring, target) in rings.zip(targets)) {
            val box = target.getBoundingClientRect()
            ring.style.left = "${box.left - RING}px"
            ring.style.top = "${box.top - RING}px"
            ring.style.width = "${box.width + 2 * RING}px"
            ring.style.height = "${box.height + 2 * RING}px"
        }
    }

    /** 案内が押す所に重なるときは、上へよける。 */
    private fun keepClear(targets: List<HTMLElement>) {
        if (targets.isEmpty()) return
        val guide = byId<HTMLElement>("guide")
        val bar = byId<HTMLElement>("tools").getBoundingClientRect().top
        val room = bar - guide.offsetHeight - 2 * GAP
        val covered = targets.map { it.getBoundingClientRect() }.any { it.bottom > room && it.top < bar }
        guide.classList.toggle("above", covered)
    }

    /** [row] の [at] のマスを全部入れる手順。 */
    private fun place(row: Int, at: List<Int>, text: String) = Step(
        "pattern",
        text,
        {
            val line = all("#seq-grid .seq-row").getOrNull(row)
            val cells = line?.querySelectorAll(".seq-cell")
            at.filterNot { pattern.isOn(row, it) }.mapNotNull { cells?.item(it) as? HTMLElement }
        },
        { at.all { pattern.isOn(row, it) } },
    )

    private fun tab(screen: String) = all("#nav [data-screen=\"$screen\"]")

    private fun all(selector: String): List<HTMLElement> =
        document.querySelectorAll(selector).let { found -> List(found.length) { found.item(it) as HTMLElement } }

    private const val WATCH_MS = 100
    private const val PRAISE_MS = 700
    private const val RING = 3

    /** 案内と、帯や押す所とのすき間。 */
    private const val GAP = 8
}
