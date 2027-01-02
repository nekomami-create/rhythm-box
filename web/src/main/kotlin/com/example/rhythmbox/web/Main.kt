package com.example.rhythmbox.web

import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.HTMLElement

fun main() {
    window.onload = {
        val nav = byId<HTMLElement>("nav")
        val buttons = nav.querySelectorAll(".nav-btn")
        for (i in 0 until buttons.length) {
            val button = buttons.item(i) as HTMLElement
            button.addEventListener("click", {
                val screen = button.getAttribute("data-screen") ?: return@addEventListener
                showScreen(screen)
            })
        }

        AppreciationScreen.init()
        SongStore.load()
        ChordPicker.init()
        PatternPicker.init()
        RhythmDialog.init()
        GenreDialog.init()
        TransposeDialog.init()
        ExportDialog.init()
        TempoDialog.init()
        KeepDialog.init()
        SongScreen.init()
        SequencerScreen.init()
        KnobScreen.init()
        SongsDialog.init()
        HomeScreen.init()
        Tools.init()
        LeaveGuard.init()
        ScreenLock.init()
        BackgroundPlay.init()
        TabFlick.init()
        SoundMonitor.init()
        Tips.init()
        Tutorial.init()
        UpdateNotice.init()
        HelpContent.render()
        MoonFace.prepare { if (currentScreen == "appreciate") AppreciationScreen.show() }
        // 鳴らしながら開く画面。
        for (dialog in listOf("sound-dialog", "mixer-dialog", "rhythm-dialog", "keep-dialog")) layOutOnce(byId(dialog))
        Unit
    }
}
