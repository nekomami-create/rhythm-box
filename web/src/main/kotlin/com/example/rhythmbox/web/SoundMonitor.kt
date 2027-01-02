package com.example.rhythmbox.web

import com.example.rhythmbox.core.DrumKit
import com.example.rhythmbox.core.Instrument
import com.example.rhythmbox.core.SoundSet
import com.example.rhythmbox.core.ToneSynth
import com.example.rhythmbox.core.midiName
import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement

/**
 * 調べる用の表示。いま鳴っている音が、どの音源の何の音かを、画面の下に重ねて出す。
 *
 * 音は少し先まで予約してあるので、予約のたびに書き留めておき、音の時計が追いついたら出す。
 * 出していないあいだは、何もしない。
 */
internal object SoundMonitor {
    enum class Row(val label: String) { DRUMS("ドラム"), CHORD("コード"), BASS("ベース"), LEAD("メロディ") }

    private class Hit(val row: Row, val source: String, val what: String, val time: Double, val end: Double)

    private class View(val box: HTMLElement, val source: HTMLElement, val what: HTMLElement) {
        var shown: Hit? = null
        var words = ""
    }

    var on = false
        private set
    private val waiting = mutableListOf<Hit>()
    private val views = mutableMapOf<Row, View>()

    fun init() {
        val panel = byId<HTMLElement>("sound-monitor")
        for (row in Row.entries) {
            val box = document.createElement("div") as HTMLElement
            box.id = "monitor-${row.name.lowercase()}"
            box.innerHTML = "<span></span><b></b><i></i>"
            box.querySelector("span")!!.textContent = row.label
            panel.appendChild(box)
            views[row] = View(box, box.querySelector("b") as HTMLElement, box.querySelector("i") as HTMLElement)
        }
        val check = byId<HTMLInputElement>("sound-monitor-on")
        check.checked = runCatching { window.localStorage.getItem(KEY) }.getOrNull() == "1"
        check.onchange = {
            turn(check.checked)
            runCatching { window.localStorage.setItem(KEY, if (check.checked) "1" else "0") }
            Unit
        }
        turn(check.checked)
    }

    private fun turn(next: Boolean) {
        document.body!!.classList.toggle("monitoring", next)
        if (on == next) return
        on = next
        waiting.clear()
        for (view in views.values) {
            view.shown = null
            view.words = ""
            view.source.textContent = "—"
            view.what.textContent = ""
            view.box.classList.remove("sounding")
        }
        if (on) window.requestAnimationFrame(::draw)
    }

    fun drum(kit: DrumKit, name: String, time: Double) = add(Hit(Row.DRUMS, kit.label, name, time, time + DRUM_SECONDS))

    fun notes(instrument: Instrument, timbre: ToneSynth.Timbre, midis: List<Int>, time: Double, seconds: Double) {
        if (on) tone(instrument, timbre, midis.joinToString(" ", transform = ::midiName), time, seconds)
    }

    /** [what] は、音の高さやコードの名前。 */
    fun tone(instrument: Instrument, timbre: ToneSynth.Timbre, what: String, time: Double, seconds: Double) {
        if (!on) return
        val row = when (instrument) {
            Instrument.CHORD -> Row.CHORD
            Instrument.BASS -> Row.BASS
            Instrument.LEAD -> Row.LEAD
        }
        add(Hit(row, sourceOf(instrument, timbre), what, time, time + seconds.coerceAtLeast(SHORTEST_SECONDS)))
    }

    private fun sourceOf(instrument: Instrument, timbre: ToneSynth.Timbre): String = when (val wave = timbre.wave) {
        is ToneSynth.Waveform.Fm -> "FM ${wave.sound.label}"
        is ToneSynth.Waveform.Strings -> "弦 ${wave.sound.label}"
        is ToneSynth.Waveform.Guitar -> "ロック ${wave.sound.label}"
        is ToneSynth.Waveform.Edm -> "EDM ${wave.sound.label}"
        is ToneSynth.Waveform.Bowed -> "ストリングス"
        is ToneSynth.Waveform.Vocal -> wave.sound.label
        else -> {
            val lead = ToneSynth.LeadVoice.entries.firstOrNull {
                instrument == Instrument.LEAD && it.wave == wave && it.partials == timbre.partials && it.modulation.dutyTable == timbre.modulation.dutyTable
            }
            lead?.label ?: (if (wave is ToneSynth.Waveform.Additive) SoundSet.NORMAL else SoundSet.CHIP).label
        }
    }

    private fun add(hit: Hit) {
        if (!on) return
        waiting += hit
        if (waiting.size > MOST_WAITING) waiting.removeAt(0)
    }

    private fun draw(@Suppress("UNUSED_PARAMETER") now: Double) {
        if (!on) return
        window.requestAnimationFrame(::draw)
        val clock = Tone.getContext().rawContext.currentTime as Double
        for (hit in waiting.filter { it.time <= clock }) {
            waiting.remove(hit)
            val view = views.getValue(hit.row)
            // 同時に鳴った音は、並べて出す。
            view.words = if (view.shown?.time == hit.time) "${view.words}・${hit.what}" else hit.what
            view.shown = hit
            view.source.textContent = hit.source
            view.what.textContent = view.words
        }
        for (view in views.values) {
            val hit = view.shown ?: continue
            view.box.classList.toggle("sounding", clock < hit.end)
        }
    }

    /** 止めた。予約してあった音も、伸びるはずだった音も、鳴らない。 */
    fun hush() {
        waiting.clear()
        for (view in views.values) view.shown = view.shown?.let { Hit(it.row, it.source, it.what, it.time, 0.0) }
    }

    private const val KEY = "breakbox.monitor"
    private const val DRUM_SECONDS = 0.12
    private const val SHORTEST_SECONDS = 0.1
    private const val MOST_WAITING = 200
}
