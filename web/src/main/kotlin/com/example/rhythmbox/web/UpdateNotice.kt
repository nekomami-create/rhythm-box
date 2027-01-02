package com.example.rhythmbox.web

import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement
import kotlin.js.Date

/**
 * タブを開きっぱなしの利用者へ、新しい版が公開されたときに控えめな案内を出す。
 * 手元ビルド（開発版）や検査中は通信しない。
 */
object UpdateNotice {
    private const val CHECK_INTERVAL_MS = 30 * 60 * 1000.0
    private var current = ""
    private var lastCheckedAt = 0.0
    private var dismissed = false

    fun init() {
        current = byId<HTMLElement>("home-version").textContent?.trim() ?: ""
        if (current.isEmpty() || current == "開発版" || current == "@version@") return

        val banner = byId<HTMLElement>("update-notice")
        byId<HTMLButtonElement>("update-reload").onclick = { window.location.reload() }
        byId<HTMLButtonElement>("update-dismiss").onclick = {
            dismissed = true
            banner.classList.add("hidden")
        }

        lastCheckedAt = Date.now()
        window.setTimeout({ check(banner) }, CHECK_INTERVAL_MS.toInt())
        document.addEventListener("visibilitychange", {
            if (document.asDynamic().hidden != true && Date.now() - lastCheckedAt >= CHECK_INTERVAL_MS) {
                check(banner)
            }
        })
    }

    private fun check(banner: HTMLElement) {
        if (dismissed) return
        lastCheckedAt = Date.now()
        val url = "version.txt?t=${lastCheckedAt.toLong()}"
        try {
            window.fetch(url, js("({ cache: 'no-store' })")).then({ response ->
                if (!response.ok) return@then null
                response.text()
            }).then({ text ->
                val latest = (text as? String)?.trim() ?: return@then
                if (latest.isNotEmpty() && latest != "開発版" && latest != "@version@" && latest != current) {
                    banner.classList.remove("hidden")
                }
            }).catch { }
        } catch (_: Throwable) {
        }
    }
}
