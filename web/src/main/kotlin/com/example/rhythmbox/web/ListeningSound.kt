package com.example.rhythmbox.web

import com.example.rhythmbox.core.AddedKind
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
    fun kit(recipe: GenreRecipe): DrumKit = drumKit ?: recipe.drumKit

    fun toneSet(recipe: GenreRecipe): SoundSet = (soundSet ?: recipe.soundSet).orStandard()

    fun bass(recipe: GenreRecipe): BassStyle = bassStyle ?: recipe.bassStyle

    private fun lead(recipe: GenreRecipe, set: SoundSet): ToneSynth.LeadVoice =
        leadVoice ?: if (recipe.chip) recipe.leadVoice else recipe.leadFor(set)

    /** [levels] に、[recipe] の曲を流しているときの音色を書いたもの。 */
    fun on(levels: Song, recipe: GenreRecipe): Song {
        val set = soundSet ?: recipe.soundSet
        return levels.copy(
            soundSet = set,
            leadVoice = lead(recipe, set),
            drumKit = kit(recipe),
            bassStyle = bass(recipe),
        )
    }

    /** ひとりでに付く伴奏の音色。 */
    fun added(kind: AddedKind, levels: Song): ToneSynth.Timbre = with(ToneSynth) {
        addedTimbre(kind).withHold(levels.track(Instrument.CHORD.trackIndex).hold)
    }

    fun timbre(instrument: Instrument, recipe: GenreRecipe, levels: Song): ToneSynth.Timbre {
        // 曲調にまかせるときは、本家の鑑賞モードと同じ。コードとベースだけを選んであれば、リードもそろえる。
        val lead = lead(recipe, toneSet(recipe)).orStandard()
        return with(ToneSynth) {
            val base = timbre(instrument, lead, toneSet(recipe)).withHold(levels.track(instrument.trackIndex).hold)
            if (instrument == Instrument.LEAD) base.withVibrato(levels.leadVibrato) else base
        }
    }
}
