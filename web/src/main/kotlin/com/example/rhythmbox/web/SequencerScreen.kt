package com.example.rhythmbox.web

import com.example.rhythmbox.core.DrumKit
import com.example.rhythmbox.core.DrumSynth
import com.example.rhythmbox.core.Pattern
import com.example.rhythmbox.core.PlaybackEngine
import com.example.rhythmbox.core.STEPS_PER_BAR
import com.example.rhythmbox.core.Voice
import kotlinx.browser.document
import org.khronos.webgl.Float32Array
import org.khronos.webgl.set
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLInputElement

/**
 * 「パターン」画面（Android 版の Sequencer 画面に相当）。段階的に機能を
 * 増やしていく最初の段階として、まずはドラム 8 音色・1 小節ぶんの打ち込み
 * グリッドと再生だけに絞ってある。コード・ベース行、強弱、ミュート、
 * パターン A〜H 切り替え、ランダム生成、ミキサーは次の段階で足す。
 *
 * 鑑賞モードと違って決まった長さ（1 小節）のループなので、先読みや
 * バックグラウンドでの用意は不要。ドラムの音源は声部ごとに 1 回だけ
 * ネイティブ AudioBuffer に変換しておき、どのステップで鳴らすかは
 * 再生のたびに [Pattern.isOn] を直接見るだけで済む。再生中にグリッドを
 * クリックして打ち込みを変えても、次の周回からすぐ反映される。
 */
object SequencerScreen {
    private val sampleRate = PlaybackEngine.DEFAULT_SAMPLE_RATE
    private val drumBuffers by lazy { DrumSynth.renderAll(sampleRate, DrumKit.NORMAL) }

    private var pattern = Pattern(name = "A")
    private var ctx: dynamic = null
    private var transport: dynamic = null
    private var scheduleId: dynamic = null
    private var nativeDrumBuffers: List<dynamic>? = null
    private var playing = false
    private var absoluteStep = 0

    private lateinit var cells: List<List<HTMLElement>>

    fun init() {
        val grid = byId<HTMLElement>("seq-grid")
        val builtRows = mutableListOf<List<HTMLElement>>()
        Voice.entries.forEach { voice ->
            val row = voice.ordinal
            val rowDiv = document.createElement("div") as HTMLElement
            rowDiv.className = "seq-row"
            val label = document.createElement("span") as HTMLElement
            label.className = "seq-label"
            label.textContent = voice.shortLabel
            rowDiv.appendChild(label)

            val rowCells = mutableListOf<HTMLElement>()
            for (step in 0 until STEPS_PER_BAR) {
                val cell = document.createElement("div") as HTMLElement
                cell.className = seqCellClass(step, on = false)
                cell.addEventListener("click", {
                    pattern = pattern.toggleAt(0, row, step)
                    cell.className = seqCellClass(step, pattern.isOn(row, step))
                })
                rowDiv.appendChild(cell)
                rowCells += cell
            }
            grid.appendChild(rowDiv)
            builtRows += rowCells
        }
        cells = builtRows

        val button = byId<HTMLButtonElement>("seq-toggle")
        val bpmInput = byId<HTMLInputElement>("seq-bpm")
        button.onclick = {
            if (playing) {
                stopPlayback()
                button.textContent = "再生"
            } else {
                startPlayback(bpmInput.value.toIntOrNull() ?: 120)
                button.textContent = "停止"
            }
        }
        bpmInput.addEventListener("change", {
            val t = transport
            if (t != null) t.bpm.value = bpmInput.value.toIntOrNull() ?: 120
        })
    }

    private fun seqCellClass(step: Int, on: Boolean): String =
        "seq-cell" + (if (step % 4 == 0) " beat" else "") + (if (on) " on" else "")

    private fun toAudioBuffer(ctx: dynamic, samples: FloatArray, sampleRate: Int): dynamic {
        val frames = samples.size / 2
        val buffer = ctx.createBuffer(2, frames, sampleRate)
        val left = Float32Array(frames)
        val right = Float32Array(frames)
        for (i in 0 until frames) {
            left[i] = samples[i * 2]
            right[i] = samples[i * 2 + 1]
        }
        buffer.copyToChannel(left, 0)
        buffer.copyToChannel(right, 1)
        return buffer
    }

    private fun startPlayback(bpm: Int) {
        playing = true
        Tone.start().then({
            val t = Tone.getTransport()
            transport = t
            ctx = Tone.getContext().rawContext
            val cached = nativeDrumBuffers
            val natives = cached ?: drumBuffers.map { toAudioBuffer(ctx, it, sampleRate) }.also { nativeDrumBuffers = it }
            t.bpm.value = bpm
            absoluteStep = 0

            scheduleId = t.scheduleRepeat({ time: Double ->
                val step = absoluteStep % STEPS_PER_BAR
                // パターンは毎ステップ最新の状態を読む。先読みも事前変換も不要
                // （固定長ループならではの単純さ。鑑賞モードの RealtimeEngine とは違う）。
                for (voice in Voice.entries) {
                    if (pattern.isOn(voice.ordinal, step)) {
                        val source = ctx.createBufferSource()
                        source.buffer = natives[voice.ordinal]
                        source.connect(ctx.destination)
                        source.start(time)
                    }
                }
                highlightStep(step)
                absoluteStep++
                Unit
            }, "16n")
            t.start()
            Unit
        })
    }

    private fun highlightStep(step: Int) {
        for (row in cells) {
            for (s in row.indices) {
                row[s].classList.toggle("playing", s == step)
            }
        }
    }

    private fun stopPlayback() {
        playing = false
        val t = transport
        if (t != null) {
            val id = scheduleId
            if (id != null) t.clear(id)
            t.stop()
        }
        for (row in cells) {
            for (cell in row) cell.classList.remove("playing")
        }
    }
}
