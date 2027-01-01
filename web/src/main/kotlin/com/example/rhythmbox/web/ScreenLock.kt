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
    /** いま鳴らしている画面。 */
    private val players = mutableSetOf<String>()
    private var lock: dynamic = null
    private var asking = false

    fun init() {
        // 別のタブやアプリに移ると、ブラウザが外す。戻ってきたときに、掛け直す。
        document.addEventListener("visibilitychange", { update() })
    }

    /** [player] が鳴り始めた・止まった。 */
    fun keep(player: String, playing: Boolean) {
        if (if (playing) players.add(player) else players.remove(player)) update()
    }

    private fun update() {
        if (players.isEmpty()) {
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
