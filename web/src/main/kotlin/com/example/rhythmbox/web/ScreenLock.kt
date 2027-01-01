package com.example.rhythmbox.web

import kotlinx.browser.document
import kotlinx.browser.window

/**
 * 鳴っているあいだ、画面が自動で暗くならないようにする（Screen Wake Lock）。
 *
 * 止まっているあいだは、電池を減らさないよう、端末の設定に任せる。
 * 対応していないブラウザや、省電力モードで断られたときは、何もしない。
 */
object ScreenLock {
    private var playing = false
    private var lock: dynamic = null
    private var asking = false

    fun init() {
        // 別のタブやアプリに移ると、ブラウザが外す。戻ってきたときに、掛け直す。
        document.addEventListener("visibilitychange", { update() })
    }

    /** 鳴り始めた・止まった（[NowPlaying]）。 */
    fun keep(on: Boolean) {
        playing = on
        update()
    }

    private fun update() {
        if (!playing) {
            val held = lock
            lock = null
            if (held != null) held.release()
            return
        }
        if (lock != null || asking || document.asDynamic().hidden == true) return
        val api = window.navigator.asDynamic().wakeLock ?: return
        asking = true
        api.request("screen").then(
            { got: dynamic ->
                asking = false
                lock = got
                got.addEventListener("release", { if (lock === got) lock = null })
                // 待っているあいだに、止まっていることがある。
                update()
            },
            { _: dynamic -> asking = false },
        )
    }
}
