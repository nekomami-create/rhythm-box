package com.example.rhythmbox.web

import com.example.rhythmbox.core.Chord
import com.example.rhythmbox.core.DrumKit
import com.example.rhythmbox.core.DrumSynth
import com.example.rhythmbox.core.Genre
import com.example.rhythmbox.core.MusicKey
import com.example.rhythmbox.core.Pattern
import com.example.rhythmbox.core.PlaybackEngine
import com.example.rhythmbox.core.STEPS_PER_BAR
import com.example.rhythmbox.core.Scale
import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.CanvasRenderingContext2D
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLCanvasElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLSelectElement

/**
 * 「鑑賞モード」画面。
 *
 * 元のアプリと同じく、終わりなく生成し続けて流しっぱなしにする
 * （[LiveAppreciation] が [com.example.rhythmbox.core.Appreciation.Stream] を
 * 伸ばし続けながら、Tone.js の Transport で正確なタイミングで鳴らす）。
 * 曲という単位が無いので、MP3 書き出しはこの画面には無い
 * （曲構成の画面にはある）。
 */
object AppreciationScreen {
    private val sampleRate = PlaybackEngine.DEFAULT_SAMPLE_RATE
    private val drumSamples by lazy { DrumSynth.renderAll(sampleRate) }
    private val chipDrumSamples by lazy { DrumSynth.renderAll(sampleRate, DrumKit.CHIP) }

    private var engine: LiveAppreciation? = null
    private var rafHandle: Int? = null

    fun init() {
        val genreSelect = byId<HTMLSelectElement>("appr-genre")
        genreSelect.setOptions(listOf("auto" to "おまかせ") + Genre.entries.map { it.name to it.label })

        val rootSelect = byId<HTMLSelectElement>("appr-key-root")
        rootSelect.setOptions(listOf("auto" to "おまかせ") + Chord.ROOT_NAMES.mapIndexed { i, n -> i.toString() to n })

        val scaleSelect = byId<HTMLSelectElement>("appr-key-scale")
        scaleSelect.setOptions(
            listOf(
                "major" to "メジャー",
                "minor" to "マイナー",
                "dorian" to "ドリアン",
                "mixolydian" to "ミクソリディアン",
            ),
        )

        val button = byId<HTMLButtonElement>("appr-generate")
        val status = byId<HTMLElement>("appr-status")
        val result = byId<HTMLElement>("appr-result")
        val info = byId<HTMLElement>("appr-info")
        val canvas = byId<HTMLCanvasElement>("appr-canvas")
        button.textContent = "開始"

        button.onclick = {
            val current = engine
            if (current == null) {
                button.disabled = true
                status.textContent = "準備しています…"
                window.setTimeout({
                    try {
                        val genre = genreSelect.value.takeUnless { it == "auto" }?.let { Genre.valueOf(it) }
                        val key = if (rootSelect.value == "auto") {
                            null
                        } else {
                            MusicKey(rootSelect.value.toInt(), scaleOf(scaleSelect.value))
                        }
                        val live = LiveAppreciation(genre, key, drumSamples, chipDrumSamples, sampleRate)
                        engine = live
                        live.start {
                            status.textContent = "再生中。止めるまで終わりなく続きます。"
                            result.classList.remove("hidden")
                            button.textContent = "停止"
                            button.disabled = false
                            startVisualizer(live, canvas, info)
                        }
                    } catch (e: Throwable) {
                        status.textContent = "失敗しました: ${e.message}"
                        engine = null
                        button.disabled = false
                    }
                }, 10)
            } else {
                current.stop()
                engine = null
                stopVisualizer()
                status.textContent = "停止しました。"
                result.classList.add("hidden")
                button.textContent = "開始"
            }
        }
    }

    private fun scaleOf(value: String): Scale = when (value) {
        "minor" -> Scale.NATURAL_MINOR
        "dorian" -> Scale.DORIAN
        "mixolydian" -> Scale.MIXOLYDIAN
        else -> Scale.MAJOR
    }

    // --- ビジュアライザ（LeadTrailVisualizer の簡易版） ---------------------

    private fun stopVisualizer() {
        rafHandle?.let { window.cancelAnimationFrame(it) }
        rafHandle = null
    }

    private fun startVisualizer(live: LiveAppreciation, canvas: HTMLCanvasElement, info: HTMLElement) {
        val ctx = canvas.getContext("2d") as CanvasRenderingContext2D
        fun frame(@Suppress("UNUSED_PARAMETER") timestamp: Double) {
            draw(live, canvas, ctx, info)
            rafHandle = window.requestAnimationFrame(::frame)
        }
        rafHandle = window.requestAnimationFrame(::frame)
    }

    private const val TRAIL_STEPS = 64
    private const val LOWEST_MIDI = 48
    private const val HIGHEST_MIDI = 84

    private fun draw(live: LiveAppreciation, canvas: HTMLCanvasElement, ctx: CanvasRenderingContext2D, info: HTMLElement) {
        val plan = live.plan()
        val bar = live.currentBar
        val step = live.currentStep
        if (bar >= plan.barCount) return

        val chord = plan.chordAt(bar, step)
        info.innerHTML = ""
        live.sectionAt(bar)?.let { addChip(info, it.label) }
        addChip(info, chord.name)

        val width = canvas.width.toDouble()
        val height = canvas.height.toDouble()
        ctx.fillStyle = "#11141a"
        ctx.fillRect(0.0, 0.0, width, height)

        // 直近ぶんのリードの高さを線で描く。
        var b = bar
        var s = step
        val pitches = arrayOfNulls<Int>(TRAIL_STEPS)
        for (i in TRAIL_STEPS - 1 downTo 0) {
            if (b >= 0) {
                val pattern = plan.patternAt(b)
                val patternBar = plan.patternBarAt(b)
                val midi = pattern.soundingLead(patternBar, s)
                if (Pattern.isNote(midi)) pitches[i] = midi
            }
            s--
            if (s < 0) {
                s = STEPS_PER_BAR - 1
                b--
            }
        }

        fun y(midi: Int): Double =
            height - (midi - LOWEST_MIDI).toDouble() / (HIGHEST_MIDI - LOWEST_MIDI) * height

        ctx.strokeStyle = "#6fd7a8"
        ctx.lineWidth = 2.0
        ctx.beginPath()
        var drawing = false
        for (index in 0 until TRAIL_STEPS) {
            val midi = pitches[index]
            val x = width * index / (TRAIL_STEPS - 1)
            if (midi == null) {
                drawing = false
                continue
            }
            val yy = y(midi)
            if (!drawing) {
                ctx.moveTo(x, yy)
                drawing = true
            } else {
                ctx.lineTo(x, yy)
            }
        }
        ctx.stroke()

        pitches.last()?.let { midi ->
            ctx.fillStyle = "#6fd7a8"
            ctx.beginPath()
            ctx.arc(width, y(midi), 5.0, 0.0, 2 * kotlin.math.PI)
            ctx.fill()
        }
    }

    private fun addChip(container: HTMLElement, text: String) {
        val span = document.createElement("span") as HTMLElement
        span.className = "chip"
        span.textContent = text
        container.appendChild(span)
    }
}
