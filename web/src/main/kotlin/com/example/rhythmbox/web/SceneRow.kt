package com.example.rhythmbox.web

import com.example.rhythmbox.core.GameScene
import com.example.rhythmbox.core.Genre
import kotlinx.browser.document
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement

/**
 * ゲームの場面（街・ダンジョンなど）を選ぶボタンの列。場面を持つジャンルを選んでいる
 * あいだだけ、ジャンルの下に出す。「おまかせ」は null。
 */
internal class SceneRow(private val row: HTMLElement, onPick: (GameScene?) -> Unit) {
    private val buttons = (listOf(null) + GameScene.entries).map { choice ->
        val button = document.createElement("button") as HTMLButtonElement
        button.type = "button"
        button.textContent = choice?.label ?: "おまかせ"
        if (choice != null) button.title = Words.about(choice)
        button.onclick = { onPick(choice) }
        row.appendChild(button)
        choice to button
    }

    fun show(genre: Genre?) {
        row.classList.toggle("hidden", genre?.scenes.isNullOrEmpty())
    }

    /** 選んでいる場面に印を付ける。 */
    fun press(scene: GameScene?) {
        for ((choice, button) in buttons) button.setAttribute("aria-pressed", (choice == scene).toString())
    }
}
