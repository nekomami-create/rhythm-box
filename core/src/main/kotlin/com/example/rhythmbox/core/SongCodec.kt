package com.example.rhythmbox.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** 曲データ（ライブラリ）と JSON テキストの相互変換。 */
object SongCodec {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(library: SongLibrary): String = json.encodeToString(SongLibrary.serializer(), library)

    /**
     * 曲を 1 つだけ書き出す（持ち出し・受け渡し用）。
     * ライブラリと同じ形にしておくと、読む側は 1 つの経路で扱える。
     */
    fun encodeSong(song: Song): String = encode(SongLibrary(listOf(song), song.id))

    /**
     * 書き出した曲を読む。ライブラリ形式のファイルを渡されたときは先頭の曲を返す。
     * 読めなければ null。
     */
    fun decodeSong(text: String): Song? = decode(text)?.songs?.firstOrNull()

    /** 壊れたファイルでもアプリを落とさないよう、読めなければ null を返す。 */
    fun decode(text: String): SongLibrary? = runCatching {
        json.decodeFromString(SongLibrary.serializer(), text)
    }.getOrNull()?.let(::sanitize)

    /** JSON 内の保存データ版数を先読みする。無ければ null。 */
    fun peekSchemaVersion(text: String): Int? = runCatching {
        json.parseToJsonElement(text).jsonObject["schemaVersion"]?.jsonPrimitive?.intOrNull
    }.getOrNull()

    /** いまのアプリより新しい版で書かれたデータか。 */
    fun isFromNewerVersion(text: String): Boolean =
        (peekSchemaVersion(text) ?: 0) > SongLibrary.CURRENT_SCHEMA_VERSION

    /**
     * 想定外の値（トラック数不足・範囲外の BPM など）を安全な形に整える。
     * 音程まわりを足す前の古い保存データも、ここで今の形に揃える。
     */
    private fun sanitize(library: SongLibrary): SongLibrary {
        val songs = library.songs.map { song ->
            song.copy(
                bpm = song.bpm.coerceIn(Song.MIN_BPM, Song.MAX_BPM),
                masterVolume = song.masterVolume.coerceIn(0f, 1f),
                swing = song.swing.coerceIn(0f, 1f),
                leadVibrato = song.leadVibrato.coerceIn(0f, 1f),
                fm = song.fm.mapValues { it.value.coerced() },
                strings = song.strings.mapValues { it.value.coerced() },
                guitars = song.guitars.mapValues { it.value.coerced() },
                edm = song.edm.mapValues { it.value.coerced() },
                key = song.key?.let { it.copy(tonic = it.tonic.mod(12)) },
                patterns = List(Song.PATTERN_COUNT) { index ->
                    val pattern = song.patterns.getOrNull(index) ?: Pattern.empty(('A' + index).toString())
                    // normalized() が、鳴らないステップに残った強弱も落とす。
                    pattern.normalized().let { fixed ->
                        // 音域の外の音は休符にしておく（壊れたファイル対策）。
                        fixed.withLeads(
                            fixed.leadBars.map { notes ->
                                notes.map {
                                    if (it in MIN_MIDI..MAX_MIDI || it == Pattern.TIE) it else Pattern.REST
                                }
                            },
                        )
                    }
                },
                patternChords = List(Song.PATTERN_COUNT) { index ->
                    sanitizeChord(song.patternChords.getOrNull(index))
                },
                tracks = List(TRACK_COUNT) { index ->
                    val track = song.tracks.getOrNull(index) ?: TrackSetting()
                    track.copy(
                        volume = track.volume.coerceIn(0f, 1f),
                        hold = track.hold.coerceIn(0f, 1f),
                    )
                },
                arrangement = song.arrangement
                    .filter { it.patternIndex in 0 until Song.PATTERN_COUNT }
                    .map { step ->
                        step.copy(
                            repeat = step.repeat.coerceIn(1, PlaybackPlan.MAX_REPEAT),
                            chords = step.chords.map { sanitizeChord(it) },
                        )
                    },
            )
        }
        return library.copy(songs = songs)
    }

    private fun sanitizeChord(chord: Chord?): Chord =
        if (chord == null) {
            Chord()
        } else {
            chord.copy(root = chord.root.mod(12), bass = chord.bass?.mod(12))
        }

    private const val MIN_MIDI = 24
    private const val MAX_MIDI = 108
}
