package com.example.rhythmbox.web

import com.example.rhythmbox.core.Chord
import com.example.rhythmbox.core.Pattern
import com.example.rhythmbox.core.PlaybackPlan
import com.example.rhythmbox.core.ROW_BASS
import com.example.rhythmbox.core.ROW_CHORD
import com.example.rhythmbox.core.STEPS_PER_BAR
import com.example.rhythmbox.core.Song
import com.example.rhythmbox.core.Voice
import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement
import kotlin.math.abs

/**
 * 「練習」（チュートリアル）。押す所を光る枠で囲み、押せたら次へ進む。3 つのパートに分けてある。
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
        /** とばされたときに、代わりに済ませておくこと。後の手順で使う音を入れる。 */
        val skip: () -> Unit = {},
        /** 渡されるのは、手順を始めたときの曲。 */
        val done: (before: Song) -> Boolean,
    )

    private class Part(val title: String, val about: String, val end: String, val screen: String, val steps: List<Step>)

    private val pattern: Pattern get() = SongStore.song.patterns[SequencerScreen.selected]

    /** この手順で、開いた画面（ダイアログ）を見たか。ミュートなら、いちど消したか。 */
    private var seen = false

    private val kick = Voice.KICK.ordinal
    private val snare = Voice.SNARE.ordinal
    private val hat = Voice.CLOSED_HAT.ordinal
    private val openHat = Voice.OPEN_HAT.ordinal
    private val clap = Voice.CLAP.ordinal

    private val basics = Part(
        title = "パート 1: 基本の音を並べる",
        about = "ドラム・コード・ベース・メロディを入れて、4 小節の短い曲を作ります。",
        end = "パート 1 はおしまいです。4 小節の曲ができました。「練習の曲」という名前で、自動で保存されています。" +
            "パート 2 では、同じ曲にメリハリを付けて、サビを作ります。",
        screen = "pattern",
        steps = listOf(
            place(kick, listOf(0, 4, 8, 12), "まずはドラムです。「キック」の行で光っている 4 つのマスを押してください。「ドン」という低い音が入ります。"),
            Step(
                "pattern", "「再生」を押してください。入れた音が、くり返し鳴ります。",
                { all("#seq-toggle") }, done = { SequencerScreen.playingPattern },
            ),
            place(snare, listOf(4, 12), "再生したまま、音を足せます。「スネア」の行で光っている 2 つのマスを押してください。「ドン・タン」というリズムになります。"),
            place(
                hat, listOf(0, 2, 4, 6, 8, 10, 12, 14),
                "「ハット」の行で光っている 8 つのマスを押してください。「チッチッ」という細かい音が入ると、リズムに勢いが出ます。",
            ),
            place(ROW_CHORD, listOf(0, 8), "次は伴奏です。「コード」の行で光っている 2 つのマスを押してください。いくつかの音が重なった、和音が鳴ります。"),
            place(ROW_BASS, listOf(0, 6, 8, 14), "「ベース」の行で光っている 4 つのマスを押してください。低い音が、コードを下から支えます。"),
            Step(
                "pattern", "コードの種類を変えます。「コード名」の段で光っているボタンを押し、好きなコードを選んで「決定」を押してください。",
                { all("#seq-chords .seq-chord").drop(4).take(1) }, done = { it.patterns != SongStore.song.patterns },
            ),
            go("lead", "リード", "次はメロディです。画面の上に並ぶタブから「リード」を押してください。"),
            Step(
                "lead", "「ランダム」を押してください。コードに合うメロディが自動でできます。好みに合わなければ、もう一度押すと別のメロディに変わります。",
                { all("#lead-randomize") }, done = { it.patterns != SongStore.song.patterns },
            ),
            dialog(
                "lead", "tool-sound", "sound-dialog",
                "メロディの音色を変えます。画面の下に並ぶボタンから「音色」を押し、「リード（メロディ）」の音色を選んで「閉じる」を押してください。",
            ),
            go("song", "曲構成", "最後に、曲として通して聴きます。画面の上に並ぶタブから「曲構成」を押してください。"),
            Step(
                "song", "「再生」を押してください。4 小節が通して鳴ります。小節ごとにコードが変わる様子を聴いてみてください。",
                { all("#song-play") }, done = { SequencerScreen.playingSong },
            ),
        ),
    )

    private val contrast = Part(
        title = "パート 2: メリハリを付けて、サビを作る",
        about = "小節ごとの変化、音の強弱、パッドの録音、メロディの手直しを練習します。",
        end = "パート 2 はおしまいです。パターン A が A メロ、パターン B がサビになりました。" +
            "パート 3 では、A と B を並べて 1 曲に仕上げます。",
        screen = "pattern",
        steps = listOf(
            Step(
                "pattern", "「再生」を押してください。パターン A の 4 小節が、くり返し鳴ります。",
                { all("#seq-toggle") }, done = { SequencerScreen.playingPattern },
            ),
            Step(
                "pattern", "4 小節目だけを変えます。「再生」の下に並ぶ 1〜4 のボタンは、小節の番号です。「4」を押すと、4 小節目のマスが表示されます。",
                ::lastBarTab, done = { SequencerScreen.heldBar == LAST_BAR },
            ),
            place(
                snare, listOf(13, 14, 15),
                "4 小節目の終わりに、「スネア」を 3 つ足してください。「タタタタ」と続く音が、次のくり返しへの合図になります。",
                bar = LAST_BAR,
            ),
            Step(
                "pattern", "音の強さを変えます。「スネア」の行の右端で光っているマスを、長押し（パソコンは右クリック）してください。合図の最後の音だけ強くなります。",
                { if (SequencerScreen.heldBar == LAST_BAR) listOfNotNull(cell(snare, 15)) else lastBarTab() },
                done = { SongStore.song.patterns[SequencerScreen.selected].at(LAST_BAR).levelAt(snare, 15) == Pattern.Level.ACCENT },
            ),
            Step(
                "pattern", "楽器の音を止めてみます。左端の「ハット」という名前を押すとハットの音が止まり、もう一度押すとまた鳴ります。止めてから、もう一度鳴らしてください。",
                { listOfNotNull(all("#seq-grid .seq-mute").getOrNull(hat)) },
                done = {
                    val muted = SongStore.song.tracks[hat].muted
                    if (muted) seen = true
                    seen && !muted
                },
            ),
            Step(
                "pattern", "パターン A をコピーして、サビ用のパターン B を作ります。「その他」を開いて「コピー」を押し、「B」を選んでください。",
                { if (byId<HTMLElement>("seq-more").hasAttribute("open")) all("#seq-copy") else all("#seq-more > summary") },
                done = { SequencerScreen.selected == CHORUS && !pattern.isEmpty() },
            ),
            go("pad", "パッド", "パターン B が開きました。サビらしく、音を増やします。画面の上に並ぶタブから「パッド」を押してください。"),
            Step(
                "pad", "「録音」を押し、鳴っている曲に合わせて「クラップ」のパッドを 2 回以上叩いてください。叩いた音が、パターン B に入ります。",
                {
                    if (!SequencerScreen.recording) all("#pad-record")
                    else listOfNotNull(all("#pad-grid .pad-button").getOrNull(clap))
                },
                done = { before -> hits(SongStore.song, clap) >= hits(before, clap) + 2 },
            ),
            Step(
                "pad", "「停止」を押してください。録音が終わります。録音をやり直したいときは、画面の下の「戻す」を押すと、録音した音がまとめて消えます。",
                { all("#seq-toggle") }, done = { !SequencerScreen.recording },
            ),
            go("lead", "リード", "サビ用のメロディを作ります。画面の上に並ぶタブから「リード」を押してください。"),
            Step(
                "lead", "「ランダム」を押してください。パターン B のメロディだけが、新しくなります。パターン A のメロディは変わりません。",
                { all("#lead-randomize") }, done = { it.patterns != SongStore.song.patterns },
            ),
            Step(
                "lead", "メロディを自分で直します。光っている青いマスを押して、音を 1 つ入れてください。青いマスは、コードに合う音です。",
                { listOfNotNull(blueCell()) }, done = { it.patterns != SongStore.song.patterns },
            ),
            Step(
                "lead", "音の長さを変えます。光っているマスを長押し（パソコンは右クリック）してください。左にある音の終わりが、長押ししたマスに変わります。",
                { listOfNotNull(endCell()) }, done = { it.patterns != SongStore.song.patterns },
            ),
            Step(
                "lead", "「再生」を押して、できあがったサビを聴いてみてください。",
                { all("#seq-toggle") }, done = { SequencerScreen.playingPattern },
            ),
        ),
    )

    private val finish = Part(
        title = "パート 3: 1 曲に仕上げる",
        about = "パターンを並べ、テンポや音量を整えて、音声ファイルにします。",
        end = "練習はすべておしまいです。1 曲を最初から最後まで作れました。自分の曲を始めるときは、画面のいちばん上の曲名を押して「新しい曲」を選んでください。",
        screen = "song",
        steps = listOf(
            Step(
                "song", "A メロの後ろに、サビを足します。「＋ パターンを追加」を押して、「B」を選んでください。",
                { all("#song-add") }, skip = { add(CHORUS) },
                done = { before -> SongStore.song.arrangement.size > before.arrangement.size },
            ),
            Step(
                "song", "同じ流れを、もう一度くり返します。「＋ パターンを追加」で「A」を足し、続けて「B」を足してください。",
                { all("#song-add") }, skip = { while (SongStore.song.arrangement.size < BLOCKS) add(SongStore.song.arrangement.size % 2) },
                done = { SongStore.song.arrangement.size >= BLOCKS },
            ),
            Step(
                "song", "最後のサビを長くします。いちばん下のパターンの「＋」を、「8 小節」と表示されるまで押してください。",
                { all("#song-blocks [data-key=\"${SongStore.song.arrangement.lastIndex}-more\"]") },
                done = { (SongStore.song.arrangement.lastOrNull()?.repeat ?: 0) >= 2 * PRACTICE_BARS },
            ),
            Step(
                "song", "「再生」を押してください。並べたパターンが上から順に鳴ります。鳴っている小節のコード名が光ります。",
                { all("#song-play") }, done = { SequencerScreen.playingSong },
            ),
            dialog(
                "song", "tool-tempo", "tempo-dialog",
                "曲の速さを変えます。画面の下の「テンポ」を押し、つまみを動かして好みの速さにしてから、「閉じる」を押してください。",
            ) { before -> SongStore.song.let { it.bpm != before.bpm || it.swing != before.swing } },
            dialog(
                "song", "seq-mixer", "mixer-dialog",
                "音量を整えます。画面の下の「ミキサー」を押し、「リード」の音量や「響きの量」を動かしてから、「閉じる」を押してください。",
            ),
            dialog(
                "song", "song-transpose", "transpose-dialog",
                "曲全体の高さを変えます。画面の下の「キー」を押し、「+2」を押してから「閉じる」を押してください。コードもメロディも、同じ幅だけ高くなります。",
            ) { before -> SongStore.song.patterns != before.patterns },
            Step(
                "song", "高さを元に戻します。画面の下の「戻す」を押してください。「戻す」は、直前の変更を 1 つ取り消すボタンです。",
                { all("#seq-undo") }, done = { it.patterns != SongStore.song.patterns },
            ),
            dialog(
                "song", "seq-song", "songs-dialog",
                "曲に名前を付けます。画面のいちばん上の曲名を押し、「曲名」の欄を好きな名前に書き換えてから、「閉じる」を押してください。",
            ) { before -> SongStore.song.name != before.name },
            dialog(
                "song", "tool-export", "export-dialog",
                "曲を音声ファイルにします。画面の下の「書き出し」を押し、「書き出す」を押すと、MP3 ファイルができます。ファイルが要らなければ、「閉じる」だけ押してください。",
            ),
        ),
    )

    private val parts = listOf(basics, contrast, finish)

    // --- 始める・やめる -------------------------------------------------------

    /** 進めているパート。始めていなければ null。 */
    private var part: Part? = null

    /** 何番目の手順か。手順の数と同じなら、終わりのひとこと。 */
    private var at = 0
    private var before: Song = SongStore.song
    private var timer: Int? = null

    /** できてから次へ進むまで、少しだけほめる。 */
    private var praisedAt: Double? = null
    private val rings = mutableListOf<HTMLElement>()

    /** 最後に見える所まで送った、押す所。 */
    private var shown: HTMLElement? = null
    private var shownAt = 0.0

    val running: Boolean get() = part != null

    fun init() {
        val dialog = byId<HTMLElement>("guide-dialog")
        for (id in listOf("tool-guide", "home-guide", "help-guide")) byId<HTMLButtonElement>(id).onclick = {
            drawParts()
            dialog.asDynamic().showModal()
        }
        byId<HTMLButtonElement>("guide-close").onclick = { dialog.asDynamic().close() }
        // 中身は子要素が覆っているので、dialog 自身へのクリックは枠の外（背景）だけ。
        dialog.addEventListener("click", { if (it.target == dialog) dialog.asDynamic().close() })
        byId<HTMLButtonElement>("guide-quit").onclick = { quit() }
        byId<HTMLButtonElement>("guide-next").onclick = { next() }
    }

    private fun drawParts() {
        val list = byId<HTMLElement>("guide-parts")
        list.innerHTML = ""
        parts.forEachIndexed { index, part ->
            val button = document.createElement("button") as HTMLButtonElement
            button.type = "button"
            fun add(tag: String, text: String) {
                button.appendChild(document.createElement(tag).also { it.textContent = text })
            }
            if (load(DONE_KEY + index) != null) add("i", "練習ずみ")
            add("b", part.title)
            add("small", part.about)
            button.onclick = {
                byId<HTMLElement>("guide-dialog").asDynamic().close()
                begin(index)
            }
            list.appendChild(button)
        }
    }

    private fun begin(index: Int) {
        val next = parts[index]
        SequencerScreen.stop()
        AppreciationScreen.stop()
        // ひとつ前のパートで作った曲が残っていれば、その続きから。無ければ、できたことにした曲を用意する。
        val made = load(SONG_KEY)?.takeIf { index > 0 && load(LAST_KEY) == "${index - 1}" }
        if (made != null && SongStore.library.songs.any { it.id == made }) {
            SongStore.select(made)
        } else {
            SongStore.begin("練習の曲")
            // 新しい曲に入っている見本の音は消す。曲構成には、パターン A だけを置いておく。
            SongStore.update { song ->
                song.copy(arrangement = song.arrangement.take(1), patterns = song.patterns.map { Pattern.empty(it.name) })
            }
        }
        SongStore.update { song -> if (index == 0) song else song.withBasics().let { if (index == 1) it else it.withChorus() } }
        save(SONG_KEY, SongStore.song.id)
        save(LAST_KEY, "")
        part = next
        at = 0
        showScreen(next.screen)
        SequencerScreen.showSong()
        enter()
        timer = timer ?: window.setInterval({ watch() }, WATCH_MS)
    }

    private fun quit() {
        timer?.let { window.clearInterval(it) }
        timer = null
        part = null
        frame(emptyList())
        byId<HTMLElement>("guide").classList.add("hidden")
        Tips.redraw()
    }

    // --- 進める ---------------------------------------------------------------

    /** 「とばす」「画面を戻す」「次のパートへ」。どれになるかは、いまのようすで決まる。 */
    private fun next() {
        val part = part ?: return
        val step = part.steps.getOrNull(at)
        when {
            step == null -> {
                val following = parts.indexOf(part) + 1
                if (following < parts.size) begin(following) else quit()
                return
            }
            away(step) -> showScreen(step.screen!!)
            else -> {
                if (praisedAt == null) step.skip()
                advance()
            }
        }
        watch()
    }

    private fun away(step: Step): Boolean = step.screen != null && step.screen != currentScreen

    private fun advance() {
        at++
        enter()
    }

    /** 手順の始まり。とばして来ていたら、その画面へ移る。 */
    private fun enter() {
        val part = part ?: return
        seen = false
        praisedAt = null
        shown = null
        before = SongStore.song
        // もうできていることは、手順ごと飛ばす。
        while (part.steps.getOrNull(at)?.done?.invoke(before) == true) at++
        val step = part.steps.getOrNull(at)
        if (step == null) {
            val index = parts.indexOf(part)
            save(DONE_KEY + index, "1")
            save(LAST_KEY, "$index")
        } else if (away(step)) {
            showScreen(step.screen!!)
        }
        watch()
    }

    /** 押せたかを見て、案内と枠を合わせる。 */
    private fun watch() {
        val part = part ?: return
        val step = part.steps.getOrNull(at)
        val now = window.performance.now()
        if (step != null && praisedAt == null && step.done(before)) praisedAt = now
        val praised = praisedAt
        if (praised != null && now - praised > PRAISE_MS) return advance()

        val last = part == parts.last()
        byId<HTMLElement>("guide").classList.remove("hidden")
        set("guide-step", if (praised != null) "できました！" else if (step == null) "おしまい" else "パート ${parts.indexOf(part) + 1}　${at + 1} / ${part.steps.size}")
        set("guide-text", step?.text ?: part.end)
        set("guide-next", if (step == null) "パート ${parts.indexOf(part) + 2} へ" else if (away(step)) "画面を戻す" else "とばす")
        set("guide-quit", if (step == null) "終わる" else "やめる")
        byId<HTMLElement>("guide-next").classList.toggle("hidden", step == null && last)
        val targets = if (step == null || praised != null || away(step)) emptyList() else step.targets()
        val first = targets.firstOrNull()
        if (first != null) {
            // 自分で画面を送ったときは引き戻さない。押す所が替わったか、ページの中で動いたときだけ。
            val place = first.getBoundingClientRect().top + window.scrollY
            if (first != shown || abs(place - shownAt) > 1) first.scrollIntoView(js("({ block: 'nearest' })"))
            shown = first
            shownAt = first.getBoundingClientRect().top + window.scrollY
        }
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

    // --- 手順の部品 -----------------------------------------------------------

    /** [row] の [steps] のマスを全部入れる手順。[bar] が null なら、1 小節だけのパターンに入れる。 */
    private fun place(row: Int, steps: List<Int>, text: String, bar: Int? = null): Step {
        fun missing() = pattern.at(bar ?: 0).let { grid -> steps.filterNot { grid.isOn(row, it) } }
        return Step(
            "pattern",
            text,
            { if (bar != null && SequencerScreen.heldBar != bar) lastBarTab() else missing().mapNotNull { cell(row, it) } },
            skip = {
                val index = SequencerScreen.selected
                SequencerScreen.changeSong { it.withPattern(index, it.patterns[index].filled(bar ?: 0, row, steps)) }
            },
            done = { missing().isEmpty() },
        )
    }

    /** 上のタブで [screen] へ移る手順。 */
    private fun go(screen: String, name: String, text: String): Step {
        require(name in text) { "案内に、押すタブの名前が無い: $name" }
        return Step(null, text, { all("#nav [data-screen=\"$screen\"]") }, skip = { showScreen(screen) }, done = { currentScreen == screen })
    }

    /** [button] で開く画面で何かを変えて、閉じる手順。 */
    private fun dialog(screen: String, button: String, dialog: String, text: String, changed: (before: Song) -> Boolean = { true }) = Step(
        screen, text, { all("#$button") },
        done = { before ->
            val open = byId<HTMLElement>(dialog).hasAttribute("open")
            if (open) seen = true
            seen && !open && changed(before)
        },
    )

    private fun lastBarTab(): List<HTMLElement> = listOfNotNull(all("#seq-bars .seq-bar").getOrNull(LAST_BAR))

    private fun cell(row: Int, step: Int): HTMLElement? =
        all("#seq-grid .seq-row").getOrNull(row)?.querySelectorAll(".seq-cell")?.item(step) as? HTMLElement

    /** まだ音の無い青いマスのうち、いま見えている範囲の真ん中に近いもの。 */
    private fun blueCell(): HTMLElement? {
        val roll = byId<HTMLElement>("lead-roll").getBoundingClientRect()
        val bottom = minOf(roll.bottom, byId<HTMLElement>("guide").getBoundingClientRect().top)
        val middle = (roll.top + bottom) / 2
        return rollRows().mapNotNull { it[PRACTICE_STEP] }
            .filter { it.classList.contains("chord") && !it.classList.contains("head") && !it.classList.contains("held") }
            .minByOrNull { cell -> cell.getBoundingClientRect().let { abs((it.top + it.bottom) / 2 - middle) } }
    }

    /** 開いている小節の音をひとつ選んで、いまとは違う終わりになるマス。伸ばせるなら伸ばし、すき間が無ければ縮める。 */
    private fun endCell(): HTMLElement? {
        val rows = rollRows()
        fun has(step: Int, name: String) = rows.firstOrNull { it[step]?.classList?.contains(name) == true }
        for (start in listOf(PRACTICE_STEP) + (0 until STEPS_PER_BAR)) {
            val row = has(start, "head") ?: continue
            val next = (start + 1 until STEPS_PER_BAR).firstOrNull { has(it, "head") != null } ?: STEPS_PER_BAR
            val end = (start + 1 until next).lastOrNull { has(it, "held") != null } ?: start
            val target = if (end + 1 < next) minOf(end + STRETCH, next - 1) else start + 1
            if (target < next && target != end) return row[target]
        }
        return null
    }

    private fun rollRows(): List<List<HTMLElement?>> = all("#lead-roll .seq-row").map { row ->
        val cells = row.querySelectorAll(".roll-cell")
        List(STEPS_PER_BAR) { cells.item(it) as? HTMLElement }
    }

    private fun all(selector: String): List<HTMLElement> =
        document.querySelectorAll(selector).let { found -> List(found.length) { found.item(it) as HTMLElement } }

    private fun add(index: Int) = SequencerScreen.changeSong { SongScreen.added(it, index) }

    /** 開いているパターンの、[row] の音の数。 */
    private fun hits(song: Song, row: Int): Int =
        song.patterns[SequencerScreen.selected].let { p -> (0 until p.barCount).sumOf { p.at(it).rowAt(row).countOneBits() } }

    // --- 練習の曲 -------------------------------------------------------------

    /** パート 1 で作るもののうち、足りないものを足す。 */
    private fun Song.withBasics(): Song {
        var a = patterns[VERSE]
        if (a.leadNoteCount() == 0) a = a.withLeads(verseLead)
        if (a.barCount < PRACTICE_BARS) a = a.withBarCount(PRACTICE_BARS)
        val rows = mapOf(
            kick to listOf(0, 4, 8, 12), snare to listOf(4, 12), hat to listOf(0, 2, 4, 6, 8, 10, 12, 14),
            ROW_CHORD to listOf(0, 8), ROW_BASS to listOf(0, 6, 8, 14),
        )
        for ((row, steps) in rows) for (bar in 0 until a.barCount) if (a.at(bar).rowAt(row) == 0) a = a.filled(bar, row, steps)
        return withPattern(VERSE, a)
    }

    /**
     * パート 2 で作るサビが無ければ足す。パターンを足すたびに同じコードで鳴るよう、
     * 小節ごとのコードもパターンの中へ置く。
     */
    private fun Song.withChorus(): Song {
        val a = patterns[VERSE].withChords(PlaybackPlan.single(this, VERSE).bars.map { it.chord })
        val song = withPattern(VERSE, a)
        val b = song.patterns[CHORUS]
        if (!b.isEmpty()) return song.withPattern(CHORUS, b.withChords(PlaybackPlan.single(song, CHORUS).bars.map { it.chord }))
        var made = a.copy(name = b.name).withLeads(chorusLead)
        for (bar in 0 until made.barCount) {
            made = made.filled(bar, openHat, listOf(2, 6, 10, 14)).filled(bar, clap, listOf(4, 12))
        }
        return song.withPattern(CHORUS, made)
    }

    private fun Pattern.filled(bar: Int, row: Int, steps: List<Int>): Pattern =
        steps.fold(this) { made, step -> made.setAt(bar, row, step, true) }

    private fun Pattern.withChords(chords: List<Chord>): Pattern = chords.foldIndexed(this) { bar, made, chord ->
        if (made.gridAt(bar).chords.any { it.step == 0 }) made else made.withChordAt(bar, 0, chord)
    }

    /** 置く位置と高さの並びから、1 小節のメロディを作る。音は次の音の手前まで伸ばす。 */
    private fun line(vararg notes: Pair<Int, Int>): List<Int> {
        val at = notes.toMap()
        return List(STEPS_PER_BAR) { at[it] ?: if (it < notes.first().first) Pattern.REST else Pattern.TIE }
    }

    /** C → Am → F → G に合うメロディ。 */
    private val verseLead = listOf(
        line(0 to 76, 4 to 79, 8 to 76, 12 to 74), line(0 to 72, 4 to 76, 8 to 72),
        line(0 to 72, 4 to 77, 8 to 76, 12 to 74), line(0 to 74, 4 to 71, 8 to 74),
    )
    private val chorusLead = listOf(
        line(0 to 79, 6 to 79, 8 to 84, 12 to 79), line(0 to 81, 6 to 79, 8 to 76, 12 to 76),
        line(0 to 77, 6 to 79, 8 to 81, 12 to 77), line(0 to 79, 6 to 77, 8 to 74),
    )

    // --- 覚えておくこと -------------------------------------------------------

    /** 保存できないブラウザでは、毎回はじめから練習することになるだけ。 */
    private fun save(key: String, value: String) {
        try {
            window.localStorage.setItem(key, value)
        } catch (_: Throwable) {
        }
    }

    private fun load(key: String): String? = try {
        window.localStorage.getItem(key)
    } catch (_: Throwable) {
        null
    }

    private const val DONE_KEY = "breakbox.guide.done."
    private const val SONG_KEY = "breakbox.guide.song"

    /** 練習の曲で、最後に終えたパート。途中なら空。 */
    private const val LAST_KEY = "breakbox.guide.last"

    private const val VERSE = 0
    private const val CHORUS = 1
    private const val PRACTICE_BARS = 4
    private const val LAST_BAR = PRACTICE_BARS - 1

    /** A・B・A・B と並べる。 */
    private const val BLOCKS = 4

    /** メロディの手直しをする位置と、いちどに伸ばす長さ。 */
    private const val PRACTICE_STEP = 8
    private const val STRETCH = 3

    private const val WATCH_MS = 100
    private const val PRAISE_MS = 700
    private const val RING = 3

    /** 案内と、帯や押す所とのすき間。 */
    private const val GAP = 8
}
