package com.example.rhythmbox.core

/**
 * 曲まるごとのキーを上げ下げする。
 *
 * コードとベースは「その小節のコード」から音が決まるのでコードを動かせば付いてくるが、
 * リードは音の高さを直接持っているので、こちらも同じだけずらさないと和音から外れる。
 */
object Transposer {

    /** 一度にずらせる幅（半音）。上下 1 オクターブまで。 */
    const val MAX_SHIFT = 12

    /**
     * [semitones] 半音だけ動かした曲を返す。
     *
     * リードがピアノロールの外へ出てしまう場合は、曲全体をオクターブ単位で
     * 折り返して収める。音程の関係は変わらないので、旋律の形は保たれる。
     * 音域が広くてそれでも収まらないときだけ、はみ出した音を 1 つずつ折り返す
     * （譜面の外に残すと、鳴るのに見えず、直せない音になる）。
     */
    fun transpose(song: Song, semitones: Int): Song {
        val shift = semitones.coerceIn(-MAX_SHIFT, MAX_SHIFT)
        if (shift == 0) return song
        val leadShift = shift + leadOctaveFix(song, shift) * 12

        return song.copy(
            patterns = song.patterns.map { pattern ->
                withChordsMoved(pattern, shift).withLeads(
                    pattern.leadBars.map { notes ->
                        notes.map { if (Pattern.isNote(it)) folded(it + leadShift) else it }
                    },
                )
            },
            // 調を指定してあるなら、それも一緒に動かす。
            key = song.key?.let { it.copy(tonic = (it.tonic + shift).mod(12)) },
            patternChords = song.patternChords.map { it.transposed(shift) },
            arrangement = song.arrangement.map { step ->
                step.copy(chords = step.chords.map { it.transposed(shift) })
            },
            // 自分で決めたコードパッドも、曲に合わせて選んだ和音なので付いてくる。
            chordPads = song.chordPads.map { it.transposed(shift) },
        )
    }

    /** パターンの中に置いた和音を動かす。曲構成より優先して鳴るので、残すと元のキーのまま鳴る。 */
    private fun withChordsMoved(pattern: Pattern, shift: Int): Pattern {
        fun moved(chords: List<ChordAt>) = chords.map { it.copy(chord = it.chord.transposed(shift)) }
        return pattern.copy(
            chords = moved(pattern.chords),
            extraBars = pattern.extraBars.map { it.copy(chords = moved(it.chords)) },
        )
    }

    /**
     * リードを音域に収めるために、さらに何オクターブ動かすか。
     * はみ出す音がいちばん少なくなる所を選ぶ（同じなら、動かす幅の小さいほう）。
     */
    private fun leadOctaveFix(song: Song, shift: Int): Int {
        val notes = song.patterns
            .flatMap { it.leadBars }
            .flatten()
            .filter { Pattern.isNote(it) }
            .map { it + shift }
        return OCTAVES.minByOrNull { octaves -> notes.count { folded(it + octaves * 12) != it + octaves * 12 } } ?: 0
    }

    /** 音域の外なら、入るまでオクターブで折り返した高さ。 */
    private fun folded(midi: Int): Int {
        var note = midi
        while (note < LOWEST_LEAD) note += 12
        while (note > HIGHEST_LEAD) note -= 12
        return note
    }

    /** 折り返しの候補。動かす幅の小さい順。 */
    private val OCTAVES = listOf(0, -1, 1, -2, 2)

    /** ピアノロールで書ける範囲（C4〜C6）。 */
    private const val LOWEST_LEAD = 60
    private const val HIGHEST_LEAD = 84
}
