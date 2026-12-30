package com.example.rhythmbox.core

/** ファイル（音声・MIDI）に書き出す範囲。 */
enum class ExportScope(val label: String) {
    SONG("曲構成をそのまま"),
    CHAIN("チェーンを繰り返し"),
    PATTERN("このパターンを繰り返し");

    /** 書き出す範囲に対応する再生プラン。[patternIndex] は開いているパターン。曲は繰り返さない。 */
    fun plan(song: Song, patternIndex: Int, repeats: Int): PlaybackPlan = when (this) {
        SONG -> PlaybackPlan.arrangement(song)
        CHAIN -> PlaybackPlan.chain(song, SongEditor.usedPatterns(song, patternIndex)).repeated(repeats)
        PATTERN -> PlaybackPlan.single(song, patternIndex).repeated(repeats)
    }

    companion object {
        /** 繰り返せる回数の上限。 */
        const val MAX_REPEATS = 32

        /** [plan] を書き出したときのおおよその長さ（表示用）。 */
        fun lengthLabel(song: Song, plan: PlaybackPlan): String {
            val bars = plan.barCount
            if (bars == 0) return "0 小節"
            val seconds = bars * STEPS_PER_BAR * secondsPerStep(song.bpm) + OfflineRenderer.DEFAULT_TAIL_SECONDS
            return "$bars 小節 ・ 約 ${formatDuration(seconds)}"
        }
    }
}
