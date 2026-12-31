package com.example.rhythmbox.web

import com.example.rhythmbox.core.FmKnob
import com.example.rhythmbox.core.FmKnobs
import com.example.rhythmbox.core.FmSound
import com.example.rhythmbox.core.Instrument
import com.example.rhythmbox.core.PlaybackEngine
import com.example.rhythmbox.core.STEPS_PER_BAR
import com.example.rhythmbox.core.Song
import com.example.rhythmbox.core.SoundSet
import com.example.rhythmbox.core.ToneSynth
import com.example.rhythmbox.core.of
import com.example.rhythmbox.core.secondsPerStep
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.browser.document
import kotlinx.browser.window
import org.khronos.webgl.Float32Array
import org.khronos.webgl.get
import org.w3c.dom.CanvasRenderingContext2D
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLCanvasElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.events.KeyboardEvent

/**
 * 「FM音源」画面。つまみを回して、FM 音源の音を作る。
 *
 * つまみの位置は開いている曲に入る（[Song.fm]）。曲や鑑賞モードの音が鳴っていれば、
 * 鳴っている音も一緒に変わる。▶ で鳴る短い演奏は、音を試すためのもので、曲には入らない。
 */
object FmScreen {
    /** ▶ で鳴る短い演奏。[hits] は、ステップ・長さ・強さ・音の高さ。 */
    private class Phrase(val bpm: Int, vararg val hits: Hit)
    private class Hit(val step: Int, val length: Int, val velocity: Float, vararg val midis: Int)

    private val phrases = mapOf(
        FmSound.EPIANO to Phrase(
            84,
            Hit(0, 6, .8f, 50, 60, 65, 69, 76), Hit(7, 2, .55f, 60, 65, 69), Hit(10, 5, .7f, 65, 69, 72, 76),
            Hit(16, 6, .8f, 55, 59, 65, 69, 76), Hit(23, 2, .55f, 59, 65, 69), Hit(26, 5, .7f, 65, 69, 74),
            Hit(32, 6, .8f, 48, 59, 64, 67, 74), Hit(39, 2, .55f, 59, 64, 67), Hit(42, 5, .7f, 64, 67, 71, 74),
            Hit(48, 7, .8f, 45, 55, 60, 64, 71), Hit(56, 2, .6f, 72), Hit(58, 2, .65f, 76), Hit(60, 4, .7f, 79),
        ),
        FmSound.BELL to Phrase(
            96,
            Hit(0, 6, .8f, 72), Hit(3, 4, .6f, 76), Hit(6, 8, .75f, 79), Hit(12, 4, .65f, 83), Hit(16, 8, .8f, 81),
            Hit(22, 4, .55f, 76), Hit(26, 6, .7f, 72), Hit(32, 6, .8f, 69), Hit(35, 4, .6f, 72), Hit(38, 8, .75f, 76),
            Hit(44, 4, .65f, 79), Hit(48, 12, .8f, 77), Hit(54, 4, .55f, 74), Hit(58, 6, .7f, 71),
        ),
        FmSound.BASS to Phrase(
            112,
            *listOf(33, 29, 36, 31).flatMapIndexed { bar, root ->
                val at = bar * STEPS_PER_BAR
                listOf(
                    Hit(at, 2, .95f, root), Hit(at + 3, 1, .6f, root), Hit(at + 4, 2, .8f, root + 12),
                    Hit(at + 7, 1, .6f, root), Hit(at + 8, 2, .9f, root), Hit(at + 10, 1, .65f, root + 7),
                    Hit(at + 11, 1, .65f, root + 10), Hit(at + 12, 2, .85f, root + 12), Hit(at + 14, 2, .7f, root + 7),
                )
            }.toTypedArray(),
        ),
        FmSound.BRASS to Phrase(
            116,
            Hit(0, 3, .95f, 53, 60, 65, 69), Hit(4, 1, .7f, 53, 60, 65, 69), Hit(6, 8, .95f, 55, 62, 67, 71),
            Hit(16, 3, .95f, 57, 64, 69, 72), Hit(20, 1, .7f, 57, 64, 69, 72), Hit(22, 8, .95f, 55, 62, 67, 74),
            Hit(32, 3, .95f, 53, 60, 65, 69), Hit(36, 1, .7f, 53, 60, 65, 69), Hit(38, 8, .95f, 55, 62, 67, 71),
            Hit(48, 14, 1f, 48, 60, 64, 67, 76),
        ),
    )
    private const val PHRASE_STEPS = STEPS_PER_BAR * 4

    /** つまみを回すと、音がどう変わるか。 */
    private val ranges = mapOf(
        FmKnob.BRIGHT to "丸い ⇔ 派手",
        FmKnob.METAL to "澄む ⇔ カーン",
        FmKnob.ATTACK to "速い ⇔ ゆっくり",
        FmKnob.RING to "短い ⇔ 長い",
        FmKnob.WOBBLE to "なし ⇔ ゆらゆら",
        FmKnob.ROUGH to "なし ⇔ ザラザラ",
    )

    private var sound = FmSound.EPIANO
    private var octave = 0
    private val song: Song get() = SongStore.song
    private val knobs: FmKnobs get() = song.fm.of(sound)

    /** 開いている曲で、いま選んでいる音色のつまみが効くか。 */
    private val usable: Boolean get() = song.usesFm && !FmPlayer.failed

    private val soundButtons = mutableMapOf<FmSound, HTMLButtonElement>()
    private val dials = mutableMapOf<FmKnob, HTMLElement>()

    fun init() {
        val row = byId<HTMLElement>("fm-sounds")
        for (each in FmSound.entries) {
            val button = document.createElement("button") as HTMLButtonElement
            button.type = "button"
            button.innerHTML = "<b></b><span></span>"
            button.querySelector("b")!!.textContent = each.label
            button.onclick = { choose(each) }
            row.appendChild(button)
            soundButtons[each] = button
        }
        for (knob in FmKnob.entries) byId<HTMLElement>("fm-knobs").appendChild(dialOf(knob))
        byId<HTMLButtonElement>("fm-play").onclick = { if (playing) stop() else play() }
        byId<HTMLButtonElement>("fm-standard").onclick = { use(SoundSet.NORMAL) }
        byId<HTMLButtonElement>("fm-on").onclick = { use(SoundSet.FM) }
        byId<HTMLButtonElement>("fm-reset").onclick = { store(sound.knobs) }
        byId<HTMLButtonElement>("fm-melody").onclick = {
            val voice = melodyVoice(sound)
            if (voice != null) changeSound { it.copy(leadVoice = voice) }
        }
        byId<HTMLButtonElement>("fm-down").onclick = { shift(-1) }
        byId<HTMLButtonElement>("fm-up").onclick = { shift(1) }
        initKeys()
        redraw()
    }

    /** この画面を開いた。 */
    fun show() {
        redraw()
        window.requestAnimationFrame(::drawWave)
    }

    private fun choose(next: FmSound) {
        sound = next
        redraw()
        if (playing) play()
    }

    // --- 曲の音 ---------------------------------------------------------------

    /** 音を切り替える前の、曲の音。聴き比べて戻したときに、選んであった音色へ戻す。 */
    private val former = mutableMapOf<SoundSet, Triple<String, SoundSet, ToneSynth.LeadVoice>>()

    /** 開いている曲の音を、FM 音源か標準の音にそろえる。 */
    private fun use(set: SoundSet) {
        if (if (set == SoundSet.FM) song.usesFm else !song.usesFm && song.soundSet == set) return
        former[if (set == SoundSet.FM) SoundSet.NORMAL else SoundSet.FM] = Triple(song.id, song.soundSet, song.leadVoice)
        val back = former[set]?.takeIf { it.first == song.id }
        changeSound { if (back == null) it.withSounds(set) else it.copy(soundSet = back.second, leadVoice = back.third) }
        if (playing) play()
    }

    private fun changeSound(change: (Song) -> Song) {
        SongStore.update(change)
        SoundDialog.changed()
        redraw()
    }

    private fun melodyVoice(sound: FmSound): ToneSynth.LeadVoice? =
        ToneSynth.LeadVoice.entries.firstOrNull { (it.wave as? ToneSynth.Waveform.Fm)?.sound == sound }

    /** 開いている曲で、[sound] を鳴らしている楽器。 */
    private fun partsOf(sound: FmSound): String = listOfNotNull(
        "コード".takeIf { song.soundSet == SoundSet.FM && sound == FmSound.EPIANO },
        "ベース".takeIf { song.soundSet == SoundSet.FM && sound == FmSound.BASS },
        "メロディ".takeIf { song.leadVoice == melodyVoice(sound) },
    ).joinToString("・")

    /** 画面を、開いている曲に合わせる。 */
    fun redraw() {
        for ((each, button) in soundButtons) {
            button.setAttribute("aria-pressed", (each == sound).toString())
            button.querySelector("span")!!.textContent = partsOf(each)
        }
        byId<HTMLElement>("fm-on").setAttribute("aria-pressed", song.usesFm.toString())
        byId<HTMLElement>("fm-standard").setAttribute("aria-pressed", (!song.usesFm && song.soundSet == SoundSet.NORMAL).toString())
        byId<HTMLElement>("fm-knobs").classList.toggle("off", !usable)
        for ((knob, dial) in dials) draw(knob, dial)
        byId<HTMLButtonElement>("fm-reset").disabled = !usable || knobs == sound.knobs
        val voice = melodyVoice(sound)
        byId<HTMLButtonElement>("fm-melody").disabled = !usable || voice == null || song.leadVoice == voice
        byId<HTMLButtonElement>("fm-down").disabled = octave == -OCTAVES
        byId<HTMLButtonElement>("fm-up").disabled = octave == OCTAVES
        byId<HTMLElement>("fm-play").showPlaying(playing)
        byId<HTMLElement>("fm-note").textContent = when {
            FmPlayer.failed -> "FM音源を読み込めなかったので、標準の音で鳴らしています。ページを再読み込みすると、直ることがあります。"
            !song.usesFm -> "開いている曲は、FM音源を使っていません。「FM音源」を押すと、曲の音が変わり、つまみも動かせます。"
            else -> "つまみの位置は、開いている曲に保存されます。鑑賞モードのFM音源も、同じ音になります。"
        }
    }

    // --- つまみ ---------------------------------------------------------------

    private fun store(next: FmKnobs) {
        SongStore.update { it.copy(fm = it.fm + (sound to next)) }
        applyKnobs()
        redraw()
    }

    /** つまみの位置を、鳴っている音に行き渡らせる。 */
    fun applyKnobs() {
        trial?.knobs(song.fm)
        SequencerScreen.applyKnobs()
        AppreciationScreen.applyKnobs()
    }

    private fun turn(knob: FmKnob, value: Float) {
        if (usable) store(knobs.with(knob, value))
    }

    private fun dialOf(knob: FmKnob): HTMLElement {
        val box = document.createElement("div") as HTMLElement
        box.className = "fm-knob"
        box.innerHTML = """<div class="fm-dial" tabindex="0" role="slider" aria-valuemin="0" aria-valuemax="100"><svg viewBox="0 4 100 86" aria-hidden="true"><path class="fm-track" d="M21.7 78.3A40 40 0 1 1 78.3 78.3"/><path class="fm-arc" d="M21.7 78.3A40 40 0 1 1 78.3 78.3" pathLength="100"/><circle class="fm-edge" cx="50" cy="53" r="31"/><circle class="fm-body" cx="50" cy="50" r="31"/><circle class="fm-cap" cx="50" cy="50" r="25"/><rect class="fm-hand" x="47.4" y="20" width="5.2" height="17" rx="2.6"/></svg></div><b></b><span></span>"""
        box.querySelector("b")!!.textContent = knob.label
        box.querySelector("span")!!.textContent = ranges.getValue(knob)
        val dial = box.querySelector(".fm-dial") as HTMLElement
        dial.id = "fm-knob-${knob.name.lowercase()}"
        dial.setAttribute("aria-label", knob.label)
        dials[knob] = dial

        var from: Triple<Double, Double, Float>? = null
        var tapped = -TWICE_MS
        dial.on("pointerdown") { e ->
            e.preventDefault()
            dial.asDynamic().focus(js("({ preventScroll: true })"))
            dial.asDynamic().setPointerCapture(e.pointerId)
            val now = e.timeStamp as Double
            if (now - tapped < TWICE_MS) {
                turn(knob, sound.knobs[knob])
                tapped = -TWICE_MS
            } else {
                from = Triple(e.clientX as Double, e.clientY as Double, knobs[knob])
                tapped = now
            }
        }
        dial.on("pointermove") move@{ e ->
            val (x, y, value) = from ?: return@move
            val moved = (e.clientX as Double) - x + (y - (e.clientY as Double))
            // 続けて 2 回押したのか、回しているのかを見分ける。
            if (abs(moved) > SLACK_PX) tapped = -TWICE_MS
            turn(knob, value + (moved / FULL_TURN_PX).toFloat())
        }
        for (end in listOf("pointerup", "pointercancel")) dial.on(end) { from = null }
        dial.on("keydown") key@{ e ->
            val value = when (e.key as String) {
                "ArrowUp", "ArrowRight" -> knobs[knob] + 0.05f
                "ArrowDown", "ArrowLeft" -> knobs[knob] - 0.05f
                "PageUp" -> knobs[knob] + 0.2f
                "PageDown" -> knobs[knob] - 0.2f
                "Home" -> 0f
                "End" -> 1f
                else -> return@key
            }
            turn(knob, value)
            e.preventDefault()
        }
        return box
    }

    private fun draw(knob: FmKnob, dial: HTMLElement) {
        val value = knobs[knob]
        dial.querySelector(".fm-hand")!!.setAttribute("transform", "rotate(${-135 + value * 270} 50 50)")
        dial.querySelector(".fm-arc")!!.setAttribute("stroke-dasharray", if (value < 0.004f) "0 200" else "${value * 100} 200")
        dial.setAttribute("aria-valuenow", (value * 100).roundToInt().toString())
        dial.setAttribute("aria-disabled", (!usable).toString())
    }

    // --- 試し弾き -------------------------------------------------------------

    /** 試し弾きの音。曲の音量やミュートは通さない。 */
    private var trial: FmPlayer? = null
    private var trialOut: dynamic = null
    private var standardOut: dynamic = null
    private var ctx: dynamic = null
    private var playing = false
    private var runs = 0
    private var schedule: dynamic = null

    private fun withTrial(block: () -> Unit) = SequencerScreen.withMixer { context, mixer ->
        if (trialOut == null) {
            ctx = context
            trialOut = mixer.trialInput(TRIAL_LEVEL)
            trial = FmPlayer.create(context, List(Instrument.entries.size) { trialOut })
            trial?.knobs(song.fm)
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
            val phrase = phrases.getValue(sound)
            val fm = usable
            standardOut = ctx.createGain()
            standardOut.connect(trialOut)
            val transport = Tone.getTransport()
            transport.bpm.value = phrase.bpm
            var step = 0
            schedule = transport.scheduleRepeat({ time: Double ->
                for (hit in phrase.hits) if (hit.step == step) {
                    val gate = hit.length * secondsPerStep(phrase.bpm) * GATE
                    if (fm) {
                        trial?.play(0, hit.midis.map { FmNote(sound, it, gate, hit.velocity) }, time, choke = false)
                    } else {
                        for (midi in hit.midis) playStandard(midi, gate, hit.velocity, time)
                    }
                }
                step = (step + 1) % PHRASE_STEPS
            }, "16n")
            transport.start()
        }
    }

    fun stop() {
        if (!playing) return
        playing = false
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
        val instrument = when (sound) {
            FmSound.EPIANO -> Instrument.CHORD
            FmSound.BASS -> Instrument.BASS
            else -> Instrument.LEAD
        }
        val lead = song.leadVoice.takeIf { it.wave !is ToneSynth.Waveform.Fm } ?: ToneSynth.LeadVoice.SQUARE
        val set = song.soundSet.takeIf { it != SoundSet.FM } ?: SoundSet.NORMAL
        val rate = PlaybackEngine.DEFAULT_SAMPLE_RATE
        SequencerScreen.playTone(instrument, midi, ToneSynth.timbre(instrument, lead, set), (gate * rate).toLong(), velocity, time, standardOut ?: trialOut)
    }

    // --- 鍵盤 ----------------------------------------------------------------

    private class Pressed(val key: Int, val midi: Int, var sounding: Boolean = false)

    private val pressed = mutableMapOf<String, Pressed>()
    private val keyViews = mutableMapOf<Int, HTMLElement>()
    private const val WIDTH = 100.0 / 10

    /** 鍵盤の左端の音。 */
    private val lowest: Int get() = octave * 12 + when (sound) {
        FmSound.EPIANO, FmSound.BRASS -> 60
        FmSound.BELL -> 72
        FmSound.BASS -> 36
    }

    private fun shift(by: Int) {
        octave = (octave + by).coerceIn(-OCTAVES, OCTAVES)
        redraw()
    }

    private fun initKeys() {
        val board = byId<HTMLElement>("fm-keys")
        val whites = listOf(0, 2, 4, 5, 7, 9, 11, 12, 14, 16)
        for (key in 0..16) {
            val view = document.createElement("div") as HTMLElement
            val white = whites.indexOf(key)
            view.className = if (white >= 0) "fm-white" else "fm-black"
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
            if (currentScreen == "fm" && e.key.length == 1 && key >= 0 && !busy) press("k$key", key)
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
        val voice = sound
        withTrial {
            val still = pressed[finger] === held
            if (!usable) {
                playStandard(held.midi, SHORT_SECONDS, VELOCITY, ctx.currentTime as Double)
            } else if (still) {
                trial?.down(0, FmNote(voice, held.midi, 0.0, VELOCITY))
                held.sounding = true
            } else {
                // 音の用意ができる前に離した。
                trial?.play(0, listOf(FmNote(voice, held.midi, TAP_SECONDS, VELOCITY)), ctx.currentTime as Double, choke = false)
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
        if (currentScreen != "fm") return
        window.requestAnimationFrame(::drawWave)
        if (now - drawn < DRAW_INTERVAL_MS) return
        drawn = now
        val canvas = byId<HTMLElement>("fm-wave") as HTMLCanvasElement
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
        val still = if (live) null else stillWave()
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

    /** 止まっているあいだに出す、つまみの位置から描いた 2 周ぶんの形。 */
    private fun stillWave(): FloatArray {
        val bright = (knobs.bright * 2.0).pow(1.6) * 1.2
        val metal = knobs.metal.toDouble().pow(1.3) * 2
        return FloatArray(SHOWN) {
            val p = it.toDouble() / SHOWN * PI * 4
            sin(p + bright * sin(p + knobs.rough * 1.4 * sin(p)) + metal * sin(p * 3.46)).toFloat()
        }
    }

    private fun HTMLElement.on(type: String, action: (dynamic) -> Unit) = addEventListener(type, { action(it.asDynamic()) })

    private const val OCTAVES = 2
    private const val TRIAL_LEVEL = 0.75
    private const val VELOCITY = 0.85f
    private const val GATE = 0.94
    private const val FADE_SECONDS = 0.06
    private const val SHORT_SECONDS = 0.5
    private const val TAP_SECONDS = 0.12
    private const val TWICE_MS = 300.0
    private const val SLACK_PX = 4.0

    /** 左端から右端まで回すのに動かす長さ。 */
    private const val FULL_TURN_PX = 190.0
    private const val DRAW_INTERVAL_MS = 30.0
    private const val SHOWN = 700
    private const val QUIET = 0.001f

    /** パソコンのキーボードを、ピアノの並びに見立てたもの。 */
    private const val COMPUTER_KEYS = "awsedftgyhujkolp;"
}
