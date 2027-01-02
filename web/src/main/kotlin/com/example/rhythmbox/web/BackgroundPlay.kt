package com.example.rhythmbox.web

import kotlinx.browser.document
import kotlinx.browser.window
import org.khronos.webgl.Uint8Array
import org.khronos.webgl.set
import org.w3c.dom.Audio
import org.w3c.dom.url.URL
import org.w3c.files.Blob
import org.w3c.files.BlobPropertyBag

/**
 * 画面を消したり、別のアプリやタブに移ったりしても、鳴らし続ける。
 *
 * ブラウザは、計算して作った音だけのページを「音楽の再生」とは見なさず、隠れると止めることが
 * ある。次の 3 つで、音楽の再生として扱ってもらう。
 *
 * - iPhone には、音楽を鳴らすページだと伝える（`navigator.audioSession`）
 * - 鳴っているあいだ、音の無い音声ファイルを一緒に流す。ロック画面のボタンは、これが無いと出ない
 * - ロック画面に、名前と再生・停止のボタンを出す（`navigator.mediaSession`）
 *
 * 隠れているあいだは、`setTimeout` の間隔が 1 秒以上に延ばされる。音の用意が遅れないよう、
 * 後回しの仕事は [soon] で頼む。
 */
object BackgroundPlay {
    /** 音の無い音声ファイル。5 秒より短いと、音楽の再生とは見なされない。 */
    private val silence: Audio by lazy {
        Audio(URL.createObjectURL(Blob(arrayOf(silentWav()), BlobPropertyBag("audio/wav")))).apply {
            loop = true
            setAttribute("playsinline", "")
        }
    }

    /** 鳴らしている画面と、最後に鳴らした画面。 */
    private var current: NowPlaying.Player? = null
    private var last: NowPlaying.Player? = null

    private val hidden get() = document.asDynamic().hidden == true
    private val session get() = window.navigator.asDynamic().mediaSession

    fun init() {
        val audio = window.navigator.asDynamic().audioSession
        if (audio != null) audio.type = "playback"
        document.addEventListener("visibilitychange", { if (hidden) stretch() else comeBack() })
        // 戻ってきただけでは鳴らせないブラウザでは、次に触ったときに続ける。
        document.addEventListener("click", { if (!hidden) revive() }, true)
        handle("play") { if (current == null) last?.start?.invoke() }
        handle("pause") { current?.stop?.invoke() }
        handle("stop") { current?.stop?.invoke() }
    }

    /** 対応していないボタンを頼むと、例外になるブラウザがある。 */
    private fun handle(action: String, work: () -> Unit) {
        try {
            session?.setActionHandler(action, work)
        } catch (_: Throwable) {
        }
    }

    /** [player] が鳴り始めた。null なら止まった。 */
    fun follow(player: NowPlaying.Player?) {
        current = player
        if (player != null) {
            last = player
            introduce(player)
            playSilence()
        } else {
            silence.pause()
        }
        if (session != null) session.playbackState = if (player != null) "playing" else "paused"
    }

    private fun playSilence() {
        // 断られても、画面を見ているあいだの音には関わらない。
        silence.play().asDynamic().catch { _: dynamic -> Unit }
    }

    private fun introduce(player: NowPlaying.Player) {
        if (session == null || window.asDynamic().MediaMetadata == undefined) return
        val about: dynamic = js("({})")
        about.title = player.title()
        about.artist = "Tanuki-boX"
        about.artwork = js("[{ src: 'card.jpg', sizes: '1200x630', type: 'image/jpeg' }]")
        session.metadata = metadata(about)
    }

    @Suppress("UNUSED_PARAMETER")
    private fun metadata(about: dynamic): dynamic = js("new MediaMetadata(about)")

    // --- 隠れているあいだ -----------------------------------------------------

    /**
     * [work] を [millis] ミリ秒後に回す。隠れているあいだは、間隔を延ばされない Tone.js の時計
     * （別スレッドで刻む）に頼む。
     */
    fun soon(millis: Int, work: () -> Unit) {
        if (hidden && current != null && context()?.state == "running") {
            context().setTimeout(work, millis.coerceAtLeast(1) / 1000.0)
        } else {
            window.setTimeout(work, millis)
        }
    }

    /** 鳴らし始めるまでは、時計を作らない。 */
    private fun context(): dynamic = if (last == null) null else Tone.getContext()

    private var shrinking: Int? = null

    /** 隠れると処理が後回しにされやすいので、音を長めに先まで予約する。操作への遅れは問題にならない。 */
    private fun stretch() {
        stopShrinking()
        if (current != null) reach(HIDDEN_REACH_SECONDS)
    }

    private fun comeBack() {
        revive()
        if (last == null || reached() <= REACH_SECONDS) return
        // 一度に縮めると、予約済みの所をもう一度たどって音が二重に鳴る。時間が進むより遅く縮める。
        stopShrinking()
        var seen = context().currentTime as Double
        shrinking = window.setInterval({
            val now = context().currentTime as Double
            reach(maxOf(REACH_SECONDS, reached() - (now - seen) / 2))
            seen = now
            if (reached() <= REACH_SECONDS) stopShrinking()
        }, SHRINK_MS)
    }

    private fun stopShrinking() {
        shrinking?.let { window.clearInterval(it) }
        shrinking = null
    }

    private fun reached(): Double = context().lookAhead as Double

    private fun reach(seconds: Double) {
        context().lookAhead = seconds
        checkBeatsOften() // 予約の長さを変えると、見に行く間隔も変わってしまう
    }

    /** 電話などで止められていたら、続ける。 */
    private fun revive() {
        if (current == null) return
        if (silence.paused) playSilence()
        val raw = context().rawContext
        if (raw.state != "running" && raw.state != "closed") raw.resume()
    }

    /** 10 秒の無音（8 kHz・8 bit・モノラルの WAV）。 */
    private fun silentWav(): Uint8Array {
        val rate = 8000
        val size = rate * 10
        val bytes = Uint8Array(44 + size)
        var at = 0
        fun text(value: String) = value.forEach { bytes[at++] = it.code.toByte() }
        fun number(value: Int, count: Int) = repeat(count) { bytes[at++] = (value shr (8 * it)).toByte() }
        text("RIFF"); number(36 + size, 4); text("WAVEfmt "); number(16, 4)
        number(1, 2); number(1, 2); number(rate, 4); number(rate, 4); number(1, 2); number(8, 2)
        text("data"); number(size, 4)
        while (at < bytes.length) bytes[at++] = 0x80.toByte()
        return bytes
    }

    private const val REACH_SECONDS = 0.1
    private const val HIDDEN_REACH_SECONDS = 0.5
    private const val SHRINK_MS = 30
}
