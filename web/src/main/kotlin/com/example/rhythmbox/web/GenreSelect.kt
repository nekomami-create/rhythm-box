package com.example.rhythmbox.web

import com.example.rhythmbox.core.GameScene
import com.example.rhythmbox.core.Genre
import com.example.rhythmbox.core.GenreRecipe
import com.example.rhythmbox.core.SongEditor
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLSelectElement
import kotlin.random.Random

/**
 * ジャンルと場面を選ぶ欄。場面は、場面ごとに速さも明暗も違うジャンル
 * （ゲーム音楽）でだけ出す。[allowRandom] なら「おまかせ」も選べる。
 */
internal class GenreSelect(
    genreId: String,
    sceneId: String,
    sceneFieldId: String,
    allowRandom: Boolean,
    private val onChange: (Genre?, GameScene?) -> Unit = { _, _ -> },
) {
    private val genreSelect = byId<HTMLSelectElement>(genreId)
    private val sceneSelect = byId<HTMLSelectElement>(sceneId)
    private val sceneField = byId<HTMLElement>(sceneFieldId)

    /** 選んだジャンル。null は「おまかせ」。 */
    val genre: Genre? get() = Genre.entries.firstOrNull { it.name == genreSelect.value }

    val scene: GameScene? get() = GameScene.entries.firstOrNull { it.name == sceneSelect.value }

    init {
        val random = if (allowRandom) listOf("" to "おまかせ") else emptyList()
        genreSelect.setOptions(random + Genre.entries.map { it.name to it.label })
        genreSelect.addEventListener("change", { showScenes() })
        sceneSelect.addEventListener("change", { onChange(genre, scene) })
        showScenes()
    }

    fun select(genre: Genre) {
        genreSelect.value = genre.name
        showScenes()
    }

    private fun showScenes() {
        val scenes = genre?.scenes.orEmpty()
        sceneSelect.setOptions(scenes.map { it.name to it.label }, GameScene.FIELD.name)
        sceneField.classList.toggle("hidden", scenes.isEmpty())
        onChange(genre, scene)
    }

    fun recipe(): GenreRecipe = SongEditor.recipeFor(genre ?: Genre.entries.random(Random), scene, Random)
}
