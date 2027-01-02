package com.example.rhythmbox.web

import com.example.rhythmbox.core.Instrument
import com.example.rhythmbox.core.PlaybackEngine
import com.example.rhythmbox.core.STEPS_PER_BAR
import com.example.rhythmbox.core.Song
import com.example.rhythmbox.core.SoundSet
import com.example.rhythmbox.core.ToneSynth
import com.example.rhythmbox.core.withFmLead
import com.example.rhythmbox.core.secondsPerStep
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.browser.document
import kotlinx.browser.window
import org.khronos.webgl.Float32Array
import org.khronos.webgl.get
import org.w3c.dom.CanvasRenderingContext2D
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLCanvasElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.events.KeyboardEvent

/** ▶ で鳴る短い演奏。[hits] は、ステップ・長さ・強さ・音の高さ。 */
internal class Phrase(val bpm: Int, vararg val hits: Hit)
internal class Hit(val step: Int, val length: Int, val velocity: Float, vararg val midis: Int)

/** つまみ 1 つ。[range] は、回すと音がどう変わるか。 */
internal class Knob(val name: String, val label: String, val range: String)

/**
 * 画面で選べる音色 1 つ。[part] は、標準の音で代わりに鳴らすときの楽器、
 * [lowest] は鍵盤の左端の音、[start] はつまみのはじめの位置。
 */
internal class Patch(
    val label: String,
    val wave: ToneSynth.Waveform.Live,
    val part: Instrument,
    val lowest: Int,
    val start: List<Float>,
    val phrase: Phrase,
)

/** 同じつまみを持つ音色の集まり（FM 音源・弦・ロック・EDM）。[set] は、曲でこの音色を使う音源。 */
internal abstract class Bank(
    val label: String,
    val set: SoundSet,
    val patches: List<Patch>,
    val knobs: List<Knob>,
) {
    /** [song] に入っている、[patch] 番めの音色のつまみの位置。 */
    abstract fun read(song: Song, patch: Int): List<Float>

    abstract fun write(song: Song, patch: Int, values: List<Float>): Song

    /** [now] の音源で鳴っている曲で、[patch] 番めの音色を使うときの音源。 */
    open fun setFor(patch: Int, now: SoundSet?): SoundSet = now?.takeIf { it.family == set } ?: set

    /** [set] の曲で、はじめに選んでおく音色。 */
    open fun patchFor(set: SoundSet): Int = 0

    /** 止まっているあいだに出す、つまみの位置に合わせた形（-1〜1）。 */
    abstract fun stillWave(song: Song, patch: Int, count: Int): FloatArray
}

/**
 * 「音源」画面。つまみを回して、FM 音源・弦・ロック・EDM の音を作る。
 *
 * つまみの位置は開いている曲に入る。曲や鑑賞モードの音が鳴っていれば、
 * 鳴っている音も一緒に変わる。▶ で鳴る短い演奏は、音を試すためのもので、曲には入らない。
 */
internal object KnobScreen {
    const val ID = "synth"
    private val banks = listOf(FmBank, StringBank, GuitarBank, EdmBank)

    private var bank: Bank = FmBank
    private var chosen = 0
    private val patch: Patch get() = bank.patches[chosen]
    private val knobs: List<Knob> get() = bank.knobs
    private val song: Song get() = SongStore.song
    private val values: List<Float> get() = bank.read(song, chosen)

    /** 音色を見せて変える曲。鑑賞モードを流しているあいだは、聴こえている曲にする。つまみの位置は [song] のもの。 */
    private val heard: Song get() = AppreciationScreen.soundNow ?: song

    /**
     * 選んでいる音色の音源で、曲が鳴っているか。標準の音の曲では、どの音色も
     * 選ばれていないことにし、▶ も標準の音で鳴らす。
     */
    private val used: Boolean get() = mainSound(heard).let { it != null && it == bank.setFor(chosen, it) }

    /** 選んでいる音色を鳴らせるか。つまみも、このときだけ動く。 */
    private val live: Boolean get() = used && !FmPlayer.failed

    private val note: String
        get() = when {
            FmPlayer.failed -> "音を作る部品を読み込めなかったので、標準の音で鳴らしています。ページを再読み込みすると、直ることがあります。"
            used && AppreciationScreen.soundNow != null -> "鑑賞モードで流れている曲の音を変えられます。音色とつまみの位置は、開いている曲にも保存されます。"
            used -> "つまみの位置は、開いている曲に保存されます。鑑賞モードの音も、同じつまみの位置で鳴ります。"
            else -> "${if (AppreciationScreen.soundNow != null) "流れている曲" else "開いている曲"}は、${plainName}で鳴ります。「エレピ」や「ギター」などを押すと、曲の音も、押した音色に合わせて替わります。"
        }

    /** つまみの無い音源の呼び名。 */
    private val plainName: String
        get() = when {
            heard.soundSet.vocal -> "「${heard.soundSet.label}」"
            mainSound(heard) == null -> "ゲーム機の音"
            else -> "標準の音"
        }

    private var octave = 0

    private val soundButtons = mutableMapOf<Patch, HTMLButtonElement>()
    private val dials = mutableListOf<HTMLElement>()

    /** 全部の音色のつまみを戻す。 */
    private var resetAll: ResetButton<List<List<Float>>>? = null

    private fun <T : HTMLElement> part(name: String): T = byId<HTMLElement>("$ID-$name").unsafeCast<T>()

    fun init() {
        for (each in banks) {
            val row = document.createElement("div") as HTMLElement
            row.className = "synth-bank"
            row.setAttribute("role", "group")
            row.setAttribute("aria-label", each.label)
            val name = document.createElement("i") as HTMLElement
            name.textContent = each.label
            if (each.label.length > 2) name.classList.add(if (each.label[0] > 'z') "tiny" else "small")
            row.appendChild(name)
            each.patches.forEachIndexed { index, patch ->
                val button = document.createElement("button") as HTMLButtonElement
                button.type = "button"
                button.innerHTML = "<b></b><span></span>"
                button.querySelector("b")!!.textContent = patch.label
                button.onclick = { choose(each, index) }
                row.appendChild(button)
                soundButtons[patch] = button
            }
            part<HTMLElement>("sounds").appendChild(row)
        }
        for (index in knobs.indices) part<HTMLElement>("knobs").appendChild(dialOf(index))
        part<HTMLButtonElement>("play").onclick = { if (playing) stop() else play() }
        part<HTMLButtonElement>("standard").onclick = { use(SoundSet.NORMAL) }
        part<HTMLButtonElement>("fm").onclick = { useFamily(SoundSet.FM) }
        part<HTMLButtonElement>("strings").onclick = { useFamily(SoundSet.STRINGS) }
        part<HTMLButtonElement>("rock").onclick = { useFamily(SoundSet.GUITAR) }
        part<HTMLButtonElement>("edm").onclick = { useFamily(SoundSet.EDM) }
        part<HTMLButtonElement>("reset-listen").onclick = { AppreciationScreen.resetSound() }
        part<HTMLButtonElement>("reset").onclick = { store(patch.start) }
        resetAll = ResetButton(
            part("reset-all"), "全部の音色のつまみを標準にリセット",
            standard = { banks.flatMap { bank -> bank.patches.map { it.start } } },
            current = { banks.flatMap { bank -> bank.patches.indices.map { bank.read(song, it) } } },
            write = ::storeAll,
            owner = { song.id },
        )
        part<HTMLButtonElement>("melody").onclick = {
            val voice = melodyVoice(patch)
            if (voice != null) changeSound(heard.copy(leadVoice = voice))
        }
        part<HTMLButtonElement>("down").onclick = { shift(-1) }
        part<HTMLButtonElement>("up").onclick = { shift(1) }
        initKeys()
        redraw()
    }

    /** この画面を開いた。 */
    fun show() {
        redraw()
        window.requestAnimationFrame(::drawWave)
    }

    /** 音色を選ぶ。ほかの音源の音色なら、曲の音もその音源にそろえる。 */
    private fun choose(from: Bank, next: Int) {
        bank = from
        chosen = next
        if (!used) return use(from.setFor(next, mainSound(heard)), next)
        redraw()
        if (playing) play()
    }

    /** 曲の音が、別の画面や「戻す」で変わっていたら、選んでいる音色もそろえる。 */
    private fun follow() {
        if (!used) pick(mainSound(heard))
    }

    private fun pick(set: SoundSet?) {
        if (set == null) return
        val next = banks.firstOrNull { it.set == set.family } ?: return
        if (next === bank && next.setFor(chosen, set) == set) return
        bank = next
        chosen = next.patchFor(set)
    }

    // --- 曲の音 ---------------------------------------------------------------

    /** 開いている曲が [family] の仲間の音なら、そのままにする。 */
    private fun useFamily(family: SoundSet) {
        if (mainSound(heard)?.family != family) use(family)
    }

    /** 開いている曲の音を [next] にそろえる。[patch] を渡すと、その音色を選んだままにする。 */
    private fun use(next: SoundSet, patch: Int? = null) {
        if (patch == null) pick(next)
        val before = heard
        val now = mainSound(before)
        if (now == next) {
            redraw()
            if (playing) play()
            return
        }
        former[now ?: SoundSet.NORMAL] = Triple(song.id, before.soundSet, before.leadVoice)
        val back = former[next]?.takeIf { it.first == song.id }
        changeSound(
            when {
                // FM 音源と弦、ギターとヘヴィのあいだでは、選んであったメロディの音色を残す。
                next != SoundSet.NORMAL && before.leadVoice.wave is ToneSynth.Waveform.Live && familyOf(before.soundSet) == familyOf(next) ->
                    before.copy(soundSet = next)
                back != null -> before.copy(soundSet = back.second, leadVoice = back.third)
                else -> before.withSounds(next)
            },
        )
        if (playing) play()
    }

    /** メロディの音色を、そのまま使い回せる音源どうしは、同じ番号。 */
    private fun familyOf(set: SoundSet): Int = if (set.guitar) 1 else if (set.synth) 2 else 0

    /** 曲の音源とメロディの音色を [next] と同じにする。鑑賞モードを流していれば、流れている音も。 */
    private fun changeSound(next: Song) {
        AppreciationScreen.changeVoices(next)
        SongStore.update { it.copy(soundSet = next.soundSet, leadVoice = next.leadVoice) }
        SoundDialog.changed()
        redraw()
    }

    private fun melodyVoice(patch: Patch): ToneSynth.LeadVoice? =
        ToneSynth.LeadVoice.entries.firstOrNull { (it.wave as? ToneSynth.Waveform.Live)?.patch == patch.wave.patch }

    /** 開いている曲で、[patch] を鳴らしている楽器。 */
    private fun partsOf(patch: Patch): String {
        val parts = Instrument.entries.filter { plays(it, patch) }
        // 2 つ並ぶときは、ボタンの幅に収まるように縮める。
        val melody = if (parts.size > 1) "メロ" else "メロディ"
        return parts.joinToString("・") { if (it == Instrument.LEAD) melody else it.label }
    }

    private fun plays(instrument: Instrument, patch: Patch): Boolean {
        val wave = ToneSynth.timbre(instrument, heard.leadVoice, heard.soundSet).wave
        return (wave as? ToneSynth.Waveform.Live)?.patch == patch.wave.patch
    }

    /** 画面を、開いている曲に合わせる。 */
    fun redraw() {
        follow()
        shownSound = heard.soundSet to heard.leadVoice
        for ((each, button) in soundButtons) {
            button.setAttribute("aria-pressed", (each === patch && used).toString())
            button.querySelector("span")!!.textContent = partsOf(each)
        }
        val now = mainSound(heard)
        for ((name, each) in listOf("standard" to SoundSet.NORMAL, "fm" to SoundSet.FM, "strings" to SoundSet.STRINGS, "rock" to SoundSet.GUITAR, "edm" to SoundSet.EDM)) {
            part<HTMLElement>(name).setAttribute("aria-pressed", (each == now?.family).toString())
        }
        part<HTMLElement>("knobs").classList.toggle("off", !live)
        part<HTMLElement>("reset-listen").classList.toggle("hidden", AppreciationScreen.soundNow == null || AppreciationScreen.sound == ListeningSound())
        dials.forEachIndexed(::draw)
        part<HTMLButtonElement>("reset").disabled = !live || values == patch.start
        resetAll?.refresh()
        val voice = melodyVoice(patch)
        part<HTMLButtonElement>("melody").disabled = !live || voice == null || heard.leadVoice == voice
        part<HTMLButtonElement>("down").disabled = octave == -OCTAVES
        part<HTMLButtonElement>("up").disabled = octave == OCTAVES
        part<HTMLElement>("play").showPlaying(playing)
        NowPlaying.set(player, playing)
        part<HTMLElement>("note").textContent = note
    }

    // --- つまみ ---------------------------------------------------------------

    private fun store(next: List<Float>) {
        SongStore.update { bank.write(it, chosen, next) }
        applyKnobs()
        redraw()
    }

    /** 全部の音色のつまみを [all] にする。はじめの位置のままの音色は、曲に書かない。 */
    private fun storeAll(all: List<List<Float>>) {
        val places = banks.flatMap { bank -> bank.patches.indices.map { bank to it } }
        SongStore.update { old ->
            places.zip(all).fold(old.copy(fm = emptyMap(), strings = emptyMap(), guitars = emptyMap(), edm = emptyMap())) { song, (place, values) ->
                val (bank, index) = place
                if (values == bank.patches[index].start) song else bank.write(song, index, values)
            }
        }
        applyKnobs()
        redraw()
    }

    private fun turn(knob: Int, value: Float) {
        if (live) store(values.mapIndexed { index, old -> if (index == knob) value.coerceIn(0f, 1f) else old })
    }

    private fun dialOf(index: Int): HTMLElement {
        val box = document.createElement("div") as HTMLElement
        box.className = "synth-knob"
        box.innerHTML = """<div class="synth-dial" tabindex="0" role="slider" aria-valuemin="0" aria-valuemax="100"><svg viewBox="0 4 100 86" aria-hidden="true"><path class="synth-track" d="M21.7 78.3A40 40 0 1 1 78.3 78.3"/><path class="synth-arc" d="M21.7 78.3A40 40 0 1 1 78.3 78.3" pathLength="100"/><circle class="synth-edge" cx="50" cy="53" r="31"/><circle class="synth-body" cx="50" cy="50" r="31"/><circle class="synth-cap" cx="50" cy="50" r="25"/><rect class="synth-hand" x="47.4" y="20" width="5.2" height="17" rx="2.6"/></svg></div><b></b><span></span>"""
        val dial = box.querySelector(".synth-dial") as HTMLElement
        dials += dial

        var ring: KnobRing? = null
        var down = 0.0 to 0.0
        var tapped = -TWICE_MS
        dial.on("pointerdown") down@{ e ->
            if (!live) return@down
            e.preventDefault()
            dial.asDynamic().focus(js("({ preventScroll: true })"))
            dial.asDynamic().setPointerCapture(e.pointerId)
            ring?.release()
            ring = null
            val now = e.timeStamp as Double
            if (now - tapped < TWICE_MS) {
                turn(index, patch.start[index])
                tapped = -TWICE_MS
            } else {
                down = (e.clientX as Double) to (e.clientY as Double)
                ring = ringOn(index, dial).also { it.touch(down.first, down.second) }
                tapped = now
            }
        }
        dial.on("pointermove") move@{ e ->
            val x = e.clientX as Double
            val y = e.clientY as Double
            // 続けて 2 回押したのか、回しているのかを見分ける。
            if (tapped >= 0 && hypot(x - down.first, y - down.second) <= SLACK_PX) return@move
            if (ring != null) tapped = -TWICE_MS
            ring?.move(x, y)
        }
        for (end in listOf("pointerup", "pointercancel", "lostpointercapture")) dial.on(end) {
            ring?.release()
            ring = null
        }
        dial.on("keydown") key@{ e ->
            val value = when (e.key as String) {
                "ArrowUp", "ArrowRight" -> values[index] + 0.05f
                "ArrowDown", "ArrowLeft" -> values[index] - 0.05f
                "PageUp" -> values[index] + 0.2f
                "PageDown" -> values[index] - 0.2f
                "Home" -> 0f
                "End" -> 1f
                else -> return@key
            }
            turn(index, value)
            e.preventDefault()
        }
        return box
    }

    /** [dial] のまわりに、なぞる円を出す。大きさは、画面の端のつまみに合わせてそろえる。 */
    private fun ringOn(index: Int, dial: HTMLElement): KnobRing {
        fun middle(of: HTMLElement) = of.getBoundingClientRect().let { it.left + it.width / 2 }
        val edge = dials.minOf { middle(it).let { x -> min(x, window.innerWidth - x) } }
        val box = dial.getBoundingClientRect()
        return KnobRing(
            middle(dial), box.top + box.height * DIAL_MIDDLE, KnobRing.radiusFor(edge),
            knobs[index].label, patch.start[index], { values[index] }, { turn(index, it) },
        )
    }

    private fun draw(index: Int, dial: HTMLElement) {
        val knob = knobs[index]
        val value = values[index]
        if (dial.id != "$ID-knob-${knob.name}") {
            dial.id = "$ID-knob-${knob.name}"
            dial.setAttribute("aria-label", knob.label)
            dial.parentElement!!.querySelector("b")!!.textContent = knob.label
            dial.parentElement!!.querySelector("span")!!.textContent = knob.range
        }
        dial.querySelector(".synth-hand")!!.setAttribute("transform", "rotate(${-135 + value * 270} 50 50)")
        dial.querySelector(".synth-arc")!!.setAttribute("stroke-dasharray", if (value < 0.004f) "0 200" else "${value * 100} 200")
        dial.setAttribute("aria-valuenow", (value * 100).roundToInt().toString())
        dial.setAttribute("aria-disabled", (!live).toString())
    }

    // --- 試し弾き -------------------------------------------------------------

    /** 試し弾きの音。曲の音量やミュートは通さない。 */
    private var trial: FmPlayer? = null
    private var trialOut: dynamic = null
    private var standardOut: dynamic = null
    private var ctx: dynamic = null
    private var playing = false
    private val player = NowPlaying.Player({ "音源の試し弾き" }, ::play, ::stop)
    private var runs = 0
    private var schedule: dynamic = null

    private fun withTrial(block: () -> Unit) = SequencerScreen.withMixer { context, mixer ->
        if (trialOut == null) {
            ctx = context
            trialOut = mixer.trialInput(TRIAL_LEVEL)
            trial = FmPlayer.create(context, List(Instrument.entries.size) { trialOut })
            trial?.knobs(song)
            if (FmPlayer.failed) redraw()
        }
        block()
    }

    private fun play() {
        SequencerScreen.stop()
        AppreciationScreen.stop()
        stop()
        playing = true
        val run = ++runs
        redraw()
        withTrial {
            if (run != runs) return@withTrial
            val phrase = patch.phrase
            val own = live
            standardOut = ctx.createGain()
            standardOut.connect(trialOut)
            val transport = Tone.getTransport()
            transport.bpm.value = phrase.bpm
            var step = 0
            val beat = secondsPerStep(phrase.bpm) * 4
            trial?.tempo(beat)
            schedule = transport.scheduleRepeat({ time: Double ->
                // EDM の「うねり」が分かるよう、キックの代わりに拍を伝える。
                if (patch.wave is ToneSynth.Waveform.Edm && step % 4 == 0) trial?.kick(time, beat)
                for (hit in phrase.hits) if (hit.step == step) {
                    val gate = hit.length * secondsPerStep(phrase.bpm) * GATE
                    if (own) SoundMonitor.notes(patch.part, ToneSynth.timbre(patch.part).copy(wave = patch.wave), hit.midis.toList(), time, gate)
                    if (own) {
                        trial?.play(0, notesOf(hit.midis, gate, hit.velocity), time, choke = false)
                    } else {
                        for (midi in hit.midis) playStandard(midi, gate, hit.velocity, time)
                    }
                }
                step = (step + 1) % PHRASE_STEPS
            }, "16n")
            transport.start()
        }
    }

    /** 伴奏のギターと EDM の和音は、まとめて 1 つの音として鳴らす。 */
    private fun notesOf(midis: IntArray, gate: Double, velocity: Float): List<FmNote> =
        if (patch.part == Instrument.CHORD && (patch.wave is ToneSynth.Waveform.Guitar || patch.wave is ToneSynth.Waveform.Edm)) {
            val strings = if (midis.size > 1) midis.map { it - midis[0] }.toIntArray() else POWER_CHORD
            listOf(FmNote(patch.wave.patch, midis[0], gate, velocity, arpeggio = strings))
        } else {
            midis.map { FmNote(patch.wave.patch, it, gate, velocity) }
        }

    fun stop() {
        if (!playing) return
        playing = false
        SoundMonitor.hush()
        runs++
        val id = schedule
        if (id != null) {
            val transport = Tone.getTransport()
            transport.clear(id)
            transport.stop()
            standardOut.gain.setTargetAtTime(0.0, ctx.currentTime, FADE_SECONDS)
        }
        schedule = null
        trial?.stop(FADE_SECONDS)
        redraw()
    }

    /** 標準の音で、選んでいる音色と同じ役目の楽器を鳴らす。 */
    private fun playStandard(midi: Int, gate: Double, velocity: Float, time: Double) {
        val instrument = patch.part
        val lead = song.leadVoice.takeIf { it.wave !is ToneSynth.Waveform.Live } ?: ToneSynth.LeadVoice.SQUARE
        val set = song.soundSet.takeIf { it == SoundSet.CHIP } ?: SoundSet.NORMAL
        SoundMonitor.notes(instrument, ToneSynth.timbre(instrument, lead, set), listOf(midi), time, gate)
        val rate = PlaybackEngine.DEFAULT_SAMPLE_RATE
        SequencerScreen.playTone(instrument, midi, ToneSynth.timbre(instrument, lead, set), (gate * rate).toLong(), velocity, time, standardOut ?: trialOut)
    }

    // --- 鍵盤 ----------------------------------------------------------------

    private class Pressed(val key: Int, val midi: Int, var sounding: Boolean = false)

    private val pressed = mutableMapOf<String, Pressed>()
    private val keyViews = mutableMapOf<Int, HTMLElement>()

    /** 鍵盤の左端の音。 */
    private val lowest: Int get() = patch.lowest + octave * 12

    private fun shift(by: Int) {
        octave = (octave + by).coerceIn(-OCTAVES, OCTAVES)
        redraw()
    }

    private fun initKeys() {
        val board = part<HTMLElement>("keys")
        val whites = listOf(0, 2, 4, 5, 7, 9, 11, 12, 14, 16)
        for (key in 0..16) {
            val view = document.createElement("div") as HTMLElement
            val white = whites.indexOf(key)
            view.className = if (white >= 0) "synth-white" else "synth-black"
            view.setAttribute("data-key", key.toString())
            view.style.left = if (white >= 0) "${white * WIDTH}%" else "${(whites.indexOfFirst { it > key } - 0.31) * WIDTH}%"
            board.appendChild(view)
            keyViews[key] = view
        }
        fun under(e: dynamic): Int? =
            document.elementFromPoint(e.clientX as Double, e.clientY as Double)?.getAttribute("data-key")?.toInt()
        board.on("pointerdown") { e ->
            e.preventDefault()
            val key = under(e)
            if (key != null) {
                board.asDynamic().setPointerCapture(e.pointerId)
                press("p${e.pointerId}", key)
            }
        }
        board.on("pointermove") { e ->
            val finger = "p${e.pointerId}"
            // 押したまま滑らせると、次の鍵へ移る。
            if (finger in pressed) under(e)?.let { press(finger, it) }
        }
        for (end in listOf("pointerup", "pointercancel", "lostpointercapture")) board.on(end) { e -> lift("p${e.pointerId}") }
        document.addEventListener("keydown", { event ->
            val e = event as KeyboardEvent
            val key = COMPUTER_KEYS.indexOf(e.key.lowercase())
            val busy = e.repeat || e.ctrlKey || e.metaKey || e.altKey || document.querySelector("dialog[open]") != null
            if (currentScreen == ID && e.key.length == 1 && key >= 0 && !busy) press("k$key", key)
        })
        document.addEventListener("keyup", { event ->
            val key = COMPUTER_KEYS.indexOf((event as KeyboardEvent).key.lowercase())
            if (key >= 0) lift("k$key")
        })
        window.addEventListener("blur", { liftAll() })
    }

    private fun press(finger: String, key: Int) {
        if (pressed[finger]?.key == key) return
        lift(finger)
        val held = Pressed(key, lowest + key)
        pressed[finger] = held
        keyViews.getValue(key).classList.add("down")
        withTrial {
            val still = pressed[finger] === held
            if (!live) {
                playStandard(held.midi, SHORT_SECONDS, VELOCITY, ctx.currentTime as Double)
            } else if (still) {
                trial?.down(0, notesOf(intArrayOf(held.midi), 0.0, VELOCITY).single())
                SoundMonitor.notes(patch.part, ToneSynth.timbre(patch.part).copy(wave = patch.wave), listOf(held.midi), ctx.currentTime as Double, SHORT_SECONDS)
                held.sounding = true
            } else {
                // 音の用意ができる前に離した。
                trial?.play(0, notesOf(intArrayOf(held.midi), TAP_SECONDS, VELOCITY), ctx.currentTime as Double, choke = false)
            }
        }
    }

    private fun lift(finger: String) {
        val held = pressed.remove(finger) ?: return
        if (pressed.values.none { it.key == held.key }) keyViews.getValue(held.key).classList.remove("down")
        if (held.sounding) trial?.up(0, held.midi)
    }

    private fun liftAll() {
        for (finger in pressed.keys.toList()) lift(finger)
    }

    /** ほかの画面へ移った。 */
    fun leave() {
        stop()
        liftAll()
    }

    // --- 波の形 ---------------------------------------------------------------

    private val samples = Float32Array(MixerGraph.SCOPE_SIZE)
    private var drawn = 0.0

    private fun drawWave(now: Double) {
        if (currentScreen != ID) return
        window.requestAnimationFrame(::drawWave)
        if (now - drawn < DRAW_INTERVAL_MS) return
        drawn = now
        drawGlow()
        val canvas = part<HTMLElement>("wave") as HTMLCanvasElement
        val density = min(2.0, window.devicePixelRatio)
        val width = canvas.clientWidth.toDouble()
        val height = canvas.clientHeight.toDouble()
        if (canvas.width != (width * density).roundToInt()) {
            canvas.width = (width * density).roundToInt()
            canvas.height = (height * density).roundToInt()
        }
        val pen = canvas.getContext("2d") as CanvasRenderingContext2D
        pen.setTransform(density, 0.0, 0.0, density, 0.0, 0.0)
        pen.clearRect(0.0, 0.0, width, height)

        var top = 0f
        val scope = MixerGraph.scope
        if (scope != null) {
            scope.getFloatTimeDomainData(samples)
            for (i in 0 until MixerGraph.SCOPE_SIZE) top = max(top, abs(samples[i]))
        }
        val live = top > QUIET
        val still = if (live) null else bank.stillWave(song, chosen, SHOWN)
        // 波が止まって見えるよう、0 を上向きに横切るところから描く。
        val from = if (live) (1 until MixerGraph.SCOPE_SIZE - SHOWN).firstOrNull { samples[it - 1] < 0 && samples[it] >= 0 } ?: 0 else 0
        val scale = height * 0.4 / max(top, if (live) 0.06f else 1f)
        pen.beginPath()
        for (i in 0 until SHOWN) {
            val y = height / 2 - (still?.get(i) ?: samples[from + i]) * scale
            pen.lineTo(i * width / (SHOWN - 1), y)
        }
        pen.strokeStyle = if (live) "#ffd9a8" else "#a8643a"
        pen.lineWidth = 2.5
        pen.asDynamic().lineJoin = "round"
        pen.stroke()
    }

    /** 画面に出してある音源とメロディの音色。鑑賞モードでは、ジャンルと一緒に替わることがある。 */
    private var shownSound: Pair<SoundSet, ToneSynth.LeadVoice>? = null

    /** 鳴っている音色の、ボタンの枠を光らせる。つまみで変えられる音が、ひと目で分かるように。 */
    private fun drawGlow() {
        if (shownSound != heard.soundSet to heard.leadVoice) redraw()
        val time = MixerGraph.scope?.context?.currentTime as? Double ?: return
        for ((patch, button) in soundButtons) {
            val glow = ((SoundingNow.glow(patch.wave.patch, time) * 20).roundToInt() / 20.0).toString()
            if (button.style.getPropertyValue("--glow") != glow) button.style.setProperty("--glow", glow)
        }
    }

    private fun HTMLElement.on(type: String, action: (dynamic) -> Unit) = addEventListener(type, { action(it.asDynamic()) })

    /** つまみの位置を、鳴っている音に行き渡らせる。 */
    fun applyKnobs() {
        trial?.knobs(song)
        SequencerScreen.applyKnobs()
        AppreciationScreen.applyKnobs()
    }

    /** 音を切り替える前の、曲の音。聴き比べて戻したときに、選んであった音色へ戻す。 */
    private val former = mutableMapOf<SoundSet, Triple<String, SoundSet, ToneSynth.LeadVoice>>()

    /** [song] をおもに鳴らしている音源。チップ音源なら null。 */
    private fun mainSound(song: Song): SoundSet? = when {
        song.soundSet.withFmLead || song.soundSet.gathers -> song.soundSet
        else -> if (song.usesFm) SoundSet.FM else SoundSet.NORMAL.takeIf { it == song.soundSet }
    }

    private const val PHRASE_STEPS = STEPS_PER_BAR * 4
    private const val OCTAVES = 2

    /** 伴奏のギターと EDM の和音で、鍵盤 1 つを押したときに一緒に鳴らす音。 */
    private val POWER_CHORD = intArrayOf(0, 7, 12)
    private const val TRIAL_LEVEL = 0.75
    private const val VELOCITY = 0.85f
    private const val GATE = 0.94
    private const val FADE_SECONDS = 0.06
    private const val SHORT_SECONDS = 0.5
    private const val TAP_SECONDS = 0.12
    private const val TWICE_MS = 300.0
    private const val SLACK_PX = 4.0

    /** つまみの絵の、上の端から回る中心までの割合。 */
    private const val DIAL_MIDDLE = 46.0 / 86
    private const val DRAW_INTERVAL_MS = 30.0
    private const val SHOWN = 700
    private const val QUIET = 0.001f

    /** 白鍵 1 つの幅（%）。 */
    private const val WIDTH = 100.0 / 10

    /** パソコンのキーボードを、ピアノの並びに見立てたもの。 */
    private const val COMPUTER_KEYS = "awsedftgyhujkolp;"
}
