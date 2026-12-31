package com.example.rhythmbox.web

import com.example.rhythmbox.core.BassStyle
import com.example.rhythmbox.core.DrumKit
import com.example.rhythmbox.core.GenreRecipe
import com.example.rhythmbox.core.Instrument
import com.example.rhythmbox.core.Song
import com.example.rhythmbox.core.SoundSet
import com.example.rhythmbox.core.ToneSynth

/**
 * 鑑賞モードで、曲調の代わりに自分で選んだ音色。null は曲調にまかせる。
 *
 * [levels] は鑑賞モードのミキサーと同じもの。音の長さと揺れをここから読む。
 */
data class ListeningSound(
    val leadVoice: ToneSynth.LeadVoice? = null,
    val soundSet: SoundSet? = null,
    val drumKit: DrumKit? = null,
    val bassStyle: BassStyle? = null,
) {
    fun chipDrums(recipe: GenreRecipe): Boolean = drumKit?.let { it == DrumKit.CHIP } ?: recipe.chip

    fun toneSet(recipe: GenreRecipe): SoundSet = (soundSet ?: recipe.soundSet).orStandard()

    fun bass(recipe: GenreRecipe): BassStyle = bassStyle ?: recipe.bassStyle

    fun timbre(instrument: Instrument, recipe: GenreRecipe, levels: Song): ToneSynth.Timbre {
        // 曲調にまかせるときは、本家の鑑賞モードと同じ。コードとベースだけを選んであれば、リードもそろえる。
        val lead = (leadVoice ?: if (recipe.chip) recipe.leadVoice else recipe.leadFor(toneSet(recipe))).orStandard()
        return with(ToneSynth) {
            val base = timbre(instrument, lead, toneSet(recipe)).withHold(levels.track(instrument.trackIndex).hold)
            if (instrument == Instrument.LEAD) base.withVibrato(levels.leadVibrato) else base
        }
    }
}
