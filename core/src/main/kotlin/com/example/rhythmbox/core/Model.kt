package com.example.rhythmbox.core

import kotlinx.serialization.Serializable

/** 1 小節あたりのステップ数（16 分音符 x 16）。 */
const val STEPS_PER_BAR = 16

/**
 * 1 小節の中でコードを置ける数。8 分音符の位置だけに置ける。
 *
 * 16 か所すべてに置けるようにはしていない。指で狙うには小さすぎるし、
 * コードが 16 分で動く曲はまず無い。8 分あれば、先取り（4 拍目の裏で
 * 次の和音が食い込む）もツーファイブ（1 小節に 2 つ）も書ける。
 */
const val CHORD_SLOTS = 8

/** コードを置ける位置の間隔（ステップ）。 */
const val CHORD_STEP = STEPS_PER_BAR / CHORD_SLOTS

/** [step] が入るコードの枠。 */
fun chordSlotOf(step: Int): Int = (step / CHORD_STEP).coerceIn(0, CHORD_SLOTS - 1)

/** [slot] 番目の枠が始まるステップ。 */
fun chordStepOf(slot: Int): Int = slot.coerceIn(0, CHORD_SLOTS - 1) * CHORD_STEP

/** ドラム音色の数。 */
val DRUM_COUNT = Voice.entries.size

/** グリッドに並ぶ行数（ドラム + コード + ベース）。リードはピアノロールで別扱い。 */
val STEP_ROW_COUNT = DRUM_COUNT + 2

/** ステップ行としてのコード / ベースの位置。 */
val ROW_CHORD = DRUM_COUNT
val ROW_BASS = DRUM_COUNT + 1

/** ミキサーのチャンネル数（ドラム 8 + コード / ベース / リード）。 */
val TRACK_COUNT = DRUM_COUNT + Instrument.entries.size

/** リズムボックスの音色。並び順がそのままトラックの並び順になる。 */
enum class Voice(val label: String, val shortLabel: String) {
    KICK("キック", "BD"),
    SNARE("スネア", "SD"),
    CLOSED_HAT("クローズドハット", "CH"),
    OPEN_HAT("オープンハット", "OH"),
    CLAP("クラップ", "CP"),
    RIM("リムショット", "RS"),
    TOM("タム", "TM"),
    WOODBLOCK("ウッドブロック", "WB"),
}

/**
 * ドラムの音の作り方。音色の並び（[Voice]）は変わらず、鳴る音だけが変わる。
 */
@Serializable
enum class DrumKit(val label: String) {
    /** アナログリズムマシン風（今までの音）。 */
    NORMAL("標準"),

    /** 生ドラム風（[LiveKit]）。 */
    LIVE("生ドラム"),

    /** EDM（[EdmKit]）。 */
    EDM("EDM"),

    /** ノイズと三角波だけで組んだチップ音源のドラム。 */
    CHIP("チップ"),
}

/**
 * 高速アルペジオで音を 1 つ進める間隔。
 *
 * 1/60 秒ごとに 1 音（[FAST]）は実機どおりだが、3 音の和音だと
 * ひとまわりが 20Hz になる。この辺りは耳がざらつきとして拾うところで、
 * 長く聴くと刺さる。既定は 1 つ落とした [NORMAL]。
 */
@Serializable
enum class ArpeggioSpeed(val label: String, val ticks: Int) {
    /** 1/60 秒ごと。実機と同じ速さで、いちばんきらめくが耳に刺さりやすい。 */
    FAST("速い", 1),

    /** 2 刻みごと。きらめきは残しつつ、ざらつきが減る。 */
    NORMAL("標準", 2),

    /** 3 刻みごと。1 音ずつ聞き分けられる、弦をつま弾くような響き。 */
    SLOW("ゆっくり", 3),
}

/**
 * コードとベースの音の作り方。
 *
 * リードは [ToneSynth.LeadVoice] で 1 音ずつ選べるが、コードとベースは
 * 「土台をどちらの世界で鳴らすか」という選び方のほうが合うので、まとめて切り替える。
 */
@Serializable
enum class SoundSet(val label: String) {
    /** FM 音源。コードはエレピ、ベースはベース。 */
    FM("FM音源"),

    /** 弦の物理モデル。コードはギター、ベースはベース。 */
    STRINGS("弦"),

    /** ロック。コードは歪んだギター、ベースは軽く歪ませたベース。 */
    GUITAR("ロックギター"),

    /** ハードロック。歪みが深く、低いほうが太い。 */
    HEAVY("ハードロックギター"),

    /** EDM。コードもベースも、重ねたノコギリ波。キックのたびに引っ込む。 */
    EDM("EDM"),

    /** 打ち込み。EDM の楽器に、左右に飛び回る光る音を足したもの（[Accompaniment]）。 */
    DIGITAL("デジタル"),

    /** J-POP。弦のギターとベースに、ピアノを重ねたもの（[Accompaniment]）。 */
    POP("ポップ"),

    /** シティポップ。16 分のカッティングギター、跳ねるベース、エレピ、後ろで薄く伸びるシンセ（[Accompaniment]）。 */
    CITY("シティ"),

    /** ボカロ。歪んだギターと跳ねるピアノ、シンセボイス、メリハリのある生ドラム（[Accompaniment]）。 */
    VOCALOID("ボカロ"),

    /** 弾幕。歪んだギターと高速の上下ピアノ、ブラス、細かく刻む生ドラム（[Accompaniment]）。 */
    DANMAKU("弾幕"),

    /** バラード。エレピと FM ベースに、サビからストリングスが重なる（[Accompaniment]）。 */
    BALLAD("バラード"),

    /** コーラス（うー）。和音を 4 人の声で包む。 */
    CHORUS("コーラス（うー）"),

    /** クワイア（あー）。和音を広がりのある合唱で包む。 */
    CHOIR("クワイア（あー）"),

    /** 加算合成（今までの音）。 */
    NORMAL("標準"),

    /** チップ音源。コードはパルス波、ベースは三角波。 */
    CHIP("チップ"),
    ;

    /** 歪んだギターで弾く音か。コードは、3 度を抜いた 3 本の弦になる（[GuitarSound.strings]）。 */
    val guitar: Boolean get() = this == GUITAR || this == HEAVY || this == VOCALOID || this == DANMAKU

    /** 人の声・コーラスで鳴らす音か。 */
    val vocal: Boolean get() = this == CHORUS || this == CHOIR

    /** 和音を、まとめて 1 つの音として鳴らすか。 */
    val gathers: Boolean get() = guitar || synth || vocal

    /** EDM の楽器（[EdmSound]）で鳴らすか。 */
    val synth: Boolean get() = this == EDM || this == DIGITAL

    /** つまみが同じ音源を、1 つにまとめたもの。 */
    val family: SoundSet
        get() = when (this) {
            HEAVY, VOCALOID, DANMAKU -> GUITAR
            DIGITAL -> EDM
            POP, CITY -> STRINGS
            BALLAD -> FM
            else -> this
        }

    /** キックのたびに、EDM の楽器がどれだけ引っ込むか。 */
    val pump: Float
        get() = when (this) {
            DIGITAL -> 0.35f
            CITY, BALLAD, CHORUS, CHOIR -> 0f
            else -> 1f
        }

    /** ベースの「強」が、1 オクターブ上へ跳ねる合図になる音か。 */
    val leaps: Boolean get() = this == DIGITAL || this == POP || this == CITY || this == VOCALOID || this == DANMAKU

    /** [level] で弾くコードが、弦を押さえた「チャッ」という短い音になるか。 */
    fun pressed(level: Pattern.Level): Boolean = (this == POP || this == CITY) && level == Pattern.Level.GHOST
}

/** 音程を持つ楽器。ミキサー上ではドラム 8 音色の後ろに並ぶ。 */
enum class Instrument(val label: String, val shortLabel: String) {
    CHORD("コード", "CHD"),
    BASS("ベース", "BAS"),
    LEAD("リード", "LED");

    /** ミキサー / トラック設定での位置。 */
    val trackIndex: Int get() = DRUM_COUNT + ordinal
}

/** コードの種類。[intervals] はルートからの半音差。 */
enum class ChordQuality(val suffix: String, val intervals: List<Int>) {
    MAJOR("", listOf(0, 4, 7)),
    MINOR("m", listOf(0, 3, 7)),
    SEVENTH("7", listOf(0, 4, 7, 10)),
    MINOR_SEVENTH("m7", listOf(0, 3, 7, 10)),
    MAJOR_SEVENTH("M7", listOf(0, 4, 7, 11)),
    SUS4("sus4", listOf(0, 5, 7)),
    DIMINISHED("dim", listOf(0, 3, 6)),
    AUGMENTED("aug", listOf(0, 4, 8)),

    // ここから下は後から足したもの。並び順が保存の中身に影響しないよう、末尾に足していく。
    SUS2("sus2", listOf(0, 2, 7)),
    SIXTH("6", listOf(0, 4, 7, 9)),
    MINOR_SIXTH("m6", listOf(0, 3, 7, 9)),
    ADD_NINTH("add9", listOf(0, 4, 7, 14)),
    HALF_DIMINISHED("m7-5", listOf(0, 3, 6, 10)),
    NINTH("9", listOf(0, 4, 7, 10, 14)),
    MAJOR_NINTH("M9", listOf(0, 4, 7, 11, 14)),
    MINOR_NINTH("m9", listOf(0, 3, 7, 10, 14)),

    /**
     * 7sus4。ドミナントの 3 度を 4 度に預けた形。
     * V7sus4 → V7 と解けるので、sus4 を「宙吊りのまま」にせずに済む。
     */
    SEVENTH_SUS4("7sus4", listOf(0, 5, 7, 10)),

    /** 減七。どの音から見ても短 3 度で並び、半音上の和音へ強く引っぱる。 */
    DIMINISHED_SEVENTH("dim7", listOf(0, 3, 6, 9)),
}

/**
 * ベースの動き方。
 *
 * 既定は [ROOT]（今までの音）。今までは 1 小節じゅうルートを弾き続けていた。
 * 和音のほうは 7th も転回形も付くようになったのに、ベースだけが 1 音のまま
 * だったので、そこを動かせるようにする。
 */
enum class BassStyle(val label: String) {
    /** ずっとルート（今までの動き）。 */
    ROOT("ルート"),

    /** ルートと 5 度を交互に。 */
    FIFTH("5度も"),

    /** 5 度も弾いたうえで、小節の最後は次のコードへ半音で入る。 */
    WALK("動く"),
}

/**
 * 和音をどう組み立てるか。
 *
 * 既定は [PLAIN]（今までの音）。上げると、前の和音からの動きが小さくなる
 * 転回形を選ぶようになり、さらに上げると低いルートが足されて厚くなる。
 * 響きが変わるので、古い曲がひとりでに変わらないよう既定は据え置きにしてある。
 */
enum class ChordVoicing(val label: String) {
    /** その和音だけを見て音を決める（今までの動き）。 */
    PLAIN("そのまま"),

    /** 前の和音から動きの小さい転回形を選ぶ（声部の進行）。 */
    SMOOTH("なめらか"),

    /** なめらかに繋いだうえで、低いルートを足す。 */
    THICK("厚く"),
    ;

    /** 転回形を選び直すか。 */
    val smooth: Boolean get() = this != PLAIN

    /** 低いルートを足すか。 */
    val lowRoot: Boolean get() = this == THICK
}

/** 和音。[root] は C=0 の半音番号。 */
@Serializable
data class Chord(
    val root: Int = 0,
    val quality: ChordQuality = ChordQuality.MAJOR,
    /**
     * ルート以外の音をベースに置くとき（分数コード / オンコード）の音。
     * 指定が無ければルートをそのまま弾く。
     */
    val bass: Int? = null,
) {
    val name: String get() = ROOT_NAMES[root.mod(12)] + quality.suffix +
        (bass?.let { "/" + ROOT_NAMES[it.mod(12)] } ?: "")

    /** 調に合わせて ♯ / ♭ を使い分けた表示名。保存や識別には [name] を使う。 */
    fun nameIn(key: MusicKey): String {
        val r = root.mod(12)
        val rel = (r - key.tonic).mod(12)
        val flatRoot = key.usesFlats || (r !in key.scalePitches() && rel in setOf(1, 3, 8, 10))
        val rootLabel = (if (flatRoot) FLAT_ROOT_NAMES else ROOT_NAMES)[r]
        val bassLabel = bass?.let {
            val b = it.mod(12)
            val sharpThird = (b - r).mod(12) == 4 && r in setOf(2, 4, 9, 11)
            (if (sharpThird) ROOT_NAMES else if (key.usesFlats) FLAT_ROOT_NAMES else ROOT_NAMES)[b]
        }
        return rootLabel + quality.suffix + (bassLabel?.let { "/$it" } ?: "")
    }

    /**
     * 実際に鳴らす構成音（MIDI ノート番号）。
     * ルートが高いコードは 1 オクターブ下げて、コードが変わっても
     * 音の高さが飛び跳ねないようにしている（クローズドボイシング風）。
     */
    fun voicing(): List<Int> {
        val r = root.mod(12)
        val base = if (r >= 6) CHORD_BASE_MIDI - 12 + r else CHORD_BASE_MIDI + r
        return quality.intervals.map { base + it }
    }

    /** ベースが弾く音（MIDI ノート番号）。分数コードならそちらを弾く。 */
    fun bassMidi(): Int = BASS_BASE_MIDI + (bass ?: root).mod(12)

    /** [semitones] 半音だけ動かしたコード。種類は変わらない。 */
    fun transposed(semitones: Int): Chord = copy(
        root = (root + semitones).mod(12),
        bass = bass?.let { (it + semitones).mod(12) },
    )

    companion object {
        val ROOT_NAMES = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
        val FLAT_ROOT_NAMES = listOf("C", "D♭", "D", "E♭", "E", "F", "G♭", "G", "A♭", "A", "B♭", "B")

        /** コードの基準（C4）。 */
        const val CHORD_BASE_MIDI = 60

        /** ベースの基準（C2）。 */
        const val BASS_BASE_MIDI = 36

        fun of(name: String): Chord? {
            // 「C/E」のように / の後ろが付いていたら、そこはベースの音。
            val slash = name.indexOf('/')
            val head = if (slash >= 0) name.take(slash) else name
            val bass = if (slash >= 0) pitchOf(name.drop(slash + 1)) ?: return null else null
            val rootLength = if (head.length >= 2 && head[1] == '#') 2 else 1
            val root = ROOT_NAMES.indexOf(head.take(rootLength))
            if (root < 0) return null
            val suffix = head.drop(rootLength)
            val quality = ChordQuality.entries.firstOrNull { it.suffix == suffix } ?: return null
            return Chord(root, quality, bass)
        }

        private fun pitchOf(name: String): Int? = ROOT_NAMES.indexOf(name).takeIf { it >= 0 }
    }
}

/**
 * 打ち込みの中に置いたコード。[step] から次に置いたものまで、この和音が鳴る。
 *
 * 打点（CHD 行の ON/OFF）とは別のもの。打点は「いつ弾くか」で、こちらは
 * 「何の和音になっているか」。弾かない小節でもコードは変わり続けるし、
 * 逆に和音が変わらないまま何度も弾くこともある。
 */
@Serializable
data class ChordAt(val step: Int, val chord: Chord)

/**
 * 1 小節ぶんの打ち込み（ドラム・コード・ベースの ON/OFF と強弱）。
 *
 * パターンが 2 小節以上のとき、2 小節目から先をこれで持つ。
 * 1 小節目は [Pattern] が直接持ったままにしてある。そうしておくと、
 * 小節数を足す前に保存した曲がそのまま読めるし、
 * 新しい曲を古いアプリが読んでも 1 小節目だけは鳴る。
 */
@Serializable
data class BarGrid(
    val rows: List<Int> = List(STEP_ROW_COUNT) { 0 },
    val accents: List<Int> = emptyList(),
    val ghosts: List<Int> = emptyList(),
    /**
     * この小節で和音が変わる位置。空なら、この小節では変わらない
     * （前の小節から続いているか、曲構成が決めたコードになる）。
     */
    val chords: List<ChordAt> = emptyList(),
) {
    fun rowAt(row: Int): Int = rows.getOrElse(row) { 0 } and Pattern.STEP_MASK

    fun isEmpty(): Boolean = rows.all { it and Pattern.STEP_MASK == 0 }

    fun hitCount(): Int = rows.sumOf { (it and Pattern.STEP_MASK).countOneBits() }

    /** 行数が足りない・鳴らないステップに強弱だけ残った中身を整える。 */
    fun normalized(): BarGrid = BarGrid(
        rows = List(STEP_ROW_COUNT) { rowAt(it) },
        accents = compact(List(STEP_ROW_COUNT) { maskAt(accents, it) and rowAt(it) }),
        ghosts = compact(List(STEP_ROW_COUNT) { maskAt(ghosts, it) and rowAt(it) }),
        // 置ける位置（8 分音符）に寄せ、同じ枠に 2 つあれば後のほうを残して
        // 順に並べておく。読むときに毎回並べ替えなくて済む。
        chords = chords
            .filter { it.step in 0 until STEPS_PER_BAR }
            .map { it.copy(step = chordStepOf(chordSlotOf(it.step))) }
            .associateBy { it.step }
            .values
            .sortedBy { it.step },
    )

    private fun maskAt(masks: List<Int>, row: Int): Int =
        masks.getOrElse(row) { 0 } and Pattern.STEP_MASK

    private fun compact(masks: List<Int>): List<Int> =
        if (masks.all { it and Pattern.STEP_MASK == 0 }) emptyList() else masks
}

/**
 * 1 つのパターン。長さは 1 小節から [MAX_BARS] 小節まで。
 *
 * ドラム・コード・ベースの ON/OFF は [rows] の 1 要素（Int）のビットで持つ（bit n = ステップ n）。
 * [rows] / [accents] / [ghosts] が 1 小節目で、2 小節目から先は [extraBars] に入る。
 * この形にしてあるのは、1 小節しか持てなかった頃の保存データがそのまま読めるから。
 *
 * リードだけは音程が要るので、ステップごとの MIDI ノート番号を [leads] に持つ（[REST] は休符）。
 * [leads] も小節ごとに 1 本ずつ入っている。
 *
 * 小節を指定して読む・書くときは [at] と [toggleAt] などを使う。
 * 引数に小節を取らない [isOn] / [toggle] などは 1 小節目に効くので、
 * 鳴らす側は必ず [at]（実際には [PlaybackPlan.patternAt]）を通すこと。
 */
@Serializable
data class Pattern(
    val name: String,
    val rows: List<Int> = List(STEP_ROW_COUNT) { 0 },
    /** 旧形式（1 小節ぶんだけの旋律）。以前の保存データを読むためだけに残している。 */
    val lead: List<Int> = emptyList(),
    /** 繰り返しごとの旋律。1 つ目が 1 回目の小節、2 つ目が 2 回目…。 */
    val leads: List<List<Int>> = listOf(emptyLead()),
    /** 強く鳴らすステップ（[rows] と同じ形のビット）。空なら強弱なし。 */
    val accents: List<Int> = emptyList(),
    /** 弱く鳴らすステップ（[rows] と同じ形のビット）。 */
    val ghosts: List<Int> = emptyList(),
    /**
     * 2 小節目から先の打ち込み。1 小節のパターンでは空。
     * 1 小節目は上の [rows] / [accents] / [ghosts] がそのまま持っている。
     */
    val extraBars: List<BarGrid> = emptyList(),
    /**
     * 旋律の強弱。小節ごとに 1 つ、ビットがステップ（[leads] と同じ並び）。
     * 使っていない曲では空のままにして、保存の中身が増えないようにする。
     */
    val leadAccents: List<Int> = emptyList(),
    val leadGhosts: List<Int> = emptyList(),
    /**
     * 1 小節目で和音が変わる位置。2 小節目から先は [extraBars] の中にある。
     * 空にしておけば、コードは今までどおり曲構成が決める。
     */
    val chords: List<ChordAt> = emptyList(),
) {
    /** 実際に使う旋律の一覧。旧形式しか無いときはそれを 1 小節ぶんとして扱う。 */
    val leadBars: List<List<Int>>
        get() = when {
            // 新しい形が空のままで旧形式に中身があるなら、そちらを使う（読み込み互換）。
            lead.isNotEmpty() && leads.all { line -> line.all { it == REST } } -> listOf(lead)
            leads.isEmpty() -> listOf(emptyLead())
            else -> leads
        }

    /** 旋律を何小節ぶん持っているか。 */
    val leadBarCount: Int get() = leadBars.size

    /**
     * このパターンの長さ（小節数）。
     *
     * 打ち込みと旋律の長いほうに合わせる。旋律だけ複数小節ぶん持てた頃に保存した曲は
     * 打ち込みが 1 小節ぶんしか無いので、そこは旋律のほうで拾う。
     */
    val barCount: Int get() = maxOf(gridCount, leadBarCount).coerceIn(1, MAX_BARS)

    /** 打ち込みを何小節ぶん持っているか。旋律より短いことがある（古い保存データ）。 */
    private val gridCount: Int get() = 1 + extraBars.size

    /** [bar] 小節目の打ち込み。持っている数より先を訊かれたら頭から繰り返す。 */
    fun gridAt(bar: Int): BarGrid {
        val index = bar.mod(barCount).mod(gridCount)
        return if (index == 0) BarGrid(rows, accents, ghosts, chords) else extraBars[index - 1]
    }

    /**
     * [bar] 小節目の打ち込みだけを持つ、1 小節ぶんのパターン。
     *
     * 旋律は削らずに残してあるので、返ってきたものに [leadAt] もそのまま使える。
     * その代わり返り値の [barCount] は旋律ぶんだけ元のまま残る。
     * 打ち込みはもう 1 小節ぶんしかないので、何小節目を訊いても同じものが返る。
     *
     * 再生と書き出しは [PlaybackPlan.patternAt] がここを通すので、
     * 鳴らす側は小節数を意識しなくていい。
     */
    fun at(bar: Int): Pattern {
        if (extraBars.isEmpty()) return this
        val grid = gridAt(bar)
        return copy(
            rows = grid.rows,
            accents = grid.accents,
            ghosts = grid.ghosts,
            chords = grid.chords,
            extraBars = emptyList(),
        )
    }

    /** [bar] 小節目の打ち込みを差し替える。 */
    fun withGrid(bar: Int, grid: BarGrid): Pattern {
        val fixed = grid.normalized()
        val index = bar.mod(barCount)
        if (index == 0 && gridCount == 1) {
            return copy(
                rows = fixed.rows,
                accents = fixed.accents,
                ghosts = fixed.ghosts,
                chords = fixed.chords,
            )
        }
        // 打ち込みが旋律より短いパターンに書き込むときは、
        // 足りない小節を今の中身で埋めてから差し替える（鳴り方は変わらない）。
        val grids = List(barCount) { gridAt(it) }.toMutableList()
        grids[index] = fixed
        return copy(
            rows = grids[0].rows,
            accents = grids[0].accents,
            ghosts = grids[0].ghosts,
            chords = grids[0].chords,
            extraBars = grids.drop(1),
        )
    }

    /** [bar] 小節目だけを 1 小節ぶんのパターンとして書き換える。 */
    private fun editBar(bar: Int, edit: (Pattern) -> Pattern): Pattern =
        withGrid(bar, edit(at(bar)).gridAt(0))

    fun toggleAt(bar: Int, row: Int, step: Int): Pattern = editBar(bar) { it.toggle(row, step) }

    fun setAt(bar: Int, row: Int, step: Int, on: Boolean): Pattern =
        editBar(bar) { it.set(row, step, on) }

    fun clearRowAt(bar: Int, row: Int): Pattern = editBar(bar) { it.clearRow(row) }

    fun cycleLevelAt(bar: Int, row: Int, step: Int): Pattern =
        editBar(bar) { it.cycleLevel(row, step) }

    fun withLevelsAt(bar: Int, row: Int, accent: Int, ghost: Int): Pattern =
        editBar(bar) { it.withLevels(row, accent, ghost) }

    /** [other] のリズム（打ち込みと強弱）を [bar] 小節目だけに受け取る。 */
    fun withRhythmAt(bar: Int, other: Pattern): Pattern =
        editBar(bar) { it.withRhythmOf(other) }

    /** 打ち込みだけを全小節ぶん消す（旋律と長さはそのまま）。 */
    fun clearedRhythm(): Pattern = copy(
        rows = List(STEP_ROW_COUNT) { 0 },
        accents = emptyList(),
        ghosts = emptyList(),
        // 置いたコードは打ち込みとは別物なので、打ち込みを消しても残す。
        extraBars = List(extraBars.size) { BarGrid() },
    )

    /**
     * 小節数を [count] に変える。
     *
     * 増やしたぶんは今ある小節を順に写す。1 小節のループを 2 小節に伸ばしたときに
     * 後半が無音になると、長さが変わったのではなく壊れたように聞こえるため。
     * 減らすぶんは切り落とす（戻しても中身は返らない）。
     */
    fun withBarCount(count: Int): Pattern {
        val target = count.coerceIn(1, MAX_BARS)
        if (target == barCount && target == gridCount && target == leadBarCount) return this
        val grids = List(target) { gridAt(it) }
        return copy(
            rows = grids[0].rows,
            accents = grids[0].accents,
            ghosts = grids[0].ghosts,
            chords = grids[0].chords,
            extraBars = grids.drop(1),
        ).withLeadsRepeated(target)
    }

    /**
     * [bar] の [step] で鳴っている和音。その小節に置かれていなければ null。
     *
     * 置いた和音が効くのは、**その小節の中だけ**。次に置いたものが来るまで
     * 続き、小節の終わりで切れる。小節の頭に何も置いていない小節は null が
     * 返り、そこは曲構成のコードが鳴る。
     *
     * 小節をまたいで引き継いでいた頃は、1 つ置いただけでパターン全体の
     * コードを打ち込みが決めてしまい、曲構成側の 4 小節の進行が丸ごと
     * 消えた。小節の中の進行と小節をまたぐ進行は別のものなので、
     * ここで混ぜない。
     */
    fun chordAt(bar: Int, step: Int): Chord? =
        gridAt(bar.mod(barCount)).chords.lastOrNull { it.step <= step }?.chord

    /** 打ち込みにコードが 1 つでも置いてあるか。 */
    val hasChords: Boolean
        get() = chords.isNotEmpty() || extraBars.any { it.chords.isNotEmpty() }

    /**
     * [bar] の [step] にコードを置く（同じ枠にあれば差し替え）。
     * 置ける位置は 8 分音符ごとなので、間の [step] は手前の枠に寄る。
     */
    fun withChordAt(bar: Int, step: Int, chord: Chord): Pattern {
        val at = chordStepOf(chordSlotOf(step))
        return editBar(bar) { it.copy(chords = it.chords + ChordAt(at, chord)) }
    }

    /**
     * [bar] の途中で [changes] のとおりに和音を変える。変わったところで必ず聞こえるよう、
     * コードとベースの打点も置く（無いと、前の和音が鳴り続けて旋律とぶつかる）。
     */
    fun withChangesAt(bar: Int, changes: List<MelodyGenerator.ChordChange>): Pattern =
        changes.fold(this) { acc, change ->
            acc.withChordAt(bar, change.atStep, change.chord)
                .setAt(bar, ROW_CHORD, change.atStep, true)
                .setAt(bar, ROW_BASS, change.atStep, true)
        }

    /** [bar] の [step] の枠に置いたコードを外す。 */
    fun withoutChordAt(bar: Int, step: Int): Pattern {
        val at = chordStepOf(chordSlotOf(step))
        return editBar(bar) { it.copy(chords = it.chords.filterNot { placed -> placed.step == at }) }
    }

    /** [bar] の [slot] 番目の枠に置いてあるコード。無ければ null。 */
    fun chordSlotAt(bar: Int, slot: Int): Chord? {
        val at = chordStepOf(slot)
        return gridAt(bar).chords.firstOrNull { it.step == at }?.chord
    }

    /** [bar] に置いたコードだけを外す（ほかの小節はそのまま）。 */
    fun withoutChordsAt(bar: Int): Pattern = editBar(bar) { it.copy(chords = emptyList()) }

    /** 置いたコードをすべて外す（コードは曲構成に任せる形に戻る）。 */
    fun withoutChords(): Pattern = copy(
        chords = emptyList(),
        extraBars = extraBars.map { it.copy(chords = emptyList()) },
    )

    fun isOn(row: Int, step: Int): Boolean = (rowAt(row) shr step) and 1 == 1

    fun rowAt(row: Int): Int = rows.getOrElse(row) { 0 } and STEP_MASK

    fun toggle(row: Int, step: Int): Pattern = withRow(row, rowAt(row) xor (1 shl step))

    fun set(row: Int, step: Int, on: Boolean): Pattern {
        val bit = 1 shl step
        return withRow(row, if (on) rowAt(row) or bit else rowAt(row) and bit.inv())
    }

    fun clearRow(row: Int): Pattern = withRow(row, 0)

    /** [step] の強さ。アクセントを付けていなければ [Level.NORMAL]。 */
    fun levelAt(row: Int, step: Int): Level = when {
        !isOn(row, step) -> Level.NORMAL
        (maskAt(accents, row) shr step) and 1 == 1 -> Level.ACCENT
        (maskAt(ghosts, row) shr step) and 1 == 1 -> Level.GHOST
        else -> Level.NORMAL
    }

    /** [step] の強さを 普通 → 強 → 弱 → 普通 と巡回させる。鳴っていないステップは変えない。 */
    fun cycleLevel(row: Int, step: Int): Pattern {
        if (!isOn(row, step)) return this
        return withLevel(row, step, next(levelAt(row, step)))
    }

    fun withLevel(row: Int, step: Int, level: Level): Pattern {
        val bit = 1 shl step
        val accent = maskAt(accents, row).let { if (level == Level.ACCENT) it or bit else it and bit.inv() }
        val ghost = maskAt(ghosts, row).let { if (level == Level.GHOST) it or bit else it and bit.inv() }
        return copy(
            accents = compact(List(STEP_ROW_COUNT) { if (it == row) accent else maskAt(accents, it) }),
            ghosts = compact(List(STEP_ROW_COUNT) { if (it == row) ghost else maskAt(ghosts, it) }),
        )
    }

    /** 行ごとの強さをまとめて置く（生成用）。 */
    fun withLevels(row: Int, accent: Int, ghost: Int): Pattern = copy(
        accents = compact(List(STEP_ROW_COUNT) { if (it == row) accent and STEP_MASK else maskAt(accents, it) }),
        ghosts = compact(List(STEP_ROW_COUNT) { if (it == row) ghost and STEP_MASK else maskAt(ghosts, it) }),
    )

    /**
     * [other] のリズム（打ち込みと強弱）を丸ごと受け取る。旋律はこちらのものを残す。
     *
     * 自動生成の結果を書き戻すときに使う。copy(rows = ...) と個別に写していると、
     * 強弱のような項目を足したときに写し忘れて静かに落ちるので、ここに集約する。
     */
    fun withRhythmOf(other: Pattern): Pattern = copy(
        rows = List(STEP_ROW_COUNT) { other.rowAt(it) },
        accents = compact(List(STEP_ROW_COUNT) { other.maskAt(other.accents, it) }),
        ghosts = compact(List(STEP_ROW_COUNT) { other.maskAt(other.ghosts, it) }),
    )

    /** その行の強さをすべて普通に戻す。 */
    fun clearLevels(row: Int): Pattern = withLevels(row, 0, 0)

    internal fun maskAt(masks: List<Int>, row: Int): Int = masks.getOrElse(row) { 0 } and STEP_MASK

    /**
     * 強弱がひとつも無ければ空のままにする。
     * 0 が並んだだけの行を持たせると、強弱を使っていない曲の保存内容が
     * 意味もなく変わってしまう。
     */
    internal fun compact(masks: List<Int>): List<Int> =
        if (masks.all { it and STEP_MASK == 0 }) emptyList() else masks

    /** [step] の次にこの行が鳴るステップ。小節内に無ければ [STEPS_PER_BAR]（＝小節末）。 */
    /**
     * [step] より前に、その行が何回鳴ったか（＝この打点が何回目か）。
     *
     * 状態を持たずに数えるので、ループしても書き出しても同じ位置で同じ答えになる。
     * アルペジオが次にどの音を鳴らすか、ベースがルートか 5 度か、はこれで決まる。
     */
    fun hitIndex(row: Int, step: Int): Int =
        (rowAt(row) and ((1 shl step.coerceIn(0, STEPS_PER_BAR)) - 1)).countOneBits()

    fun nextHit(row: Int, step: Int): Int {
        val bits = rowAt(row)
        for (next in (step + 1) until STEPS_PER_BAR) {
            if ((bits shr next) and 1 == 1) return next
        }
        return STEPS_PER_BAR
    }

    /** [bar] 回目の小節の [step] にある音。範囲外の [bar] は折り返す。 */
    fun leadAt(bar: Int, step: Int): Int =
        leadBars[bar.mod(leadBarCount)].getOrElse(step) { REST }

    internal fun leadMaskAt(masks: List<Int>, bar: Int): Int =
        masks.getOrElse(bar) { 0 } and STEP_MASK

    /** [step] にある旋律の音の強さ。音が無ければ [Level.NORMAL]。 */
    fun leadLevelAt(bar: Int, step: Int): Level {
        if (!isNote(leadAt(bar, step))) return Level.NORMAL
        val index = bar.mod(leadBarCount)
        return when {
            (leadMaskAt(leadAccents, index) shr step) and 1 == 1 -> Level.ACCENT
            (leadMaskAt(leadGhosts, index) shr step) and 1 == 1 -> Level.GHOST
            else -> Level.NORMAL
        }
    }

    /**
     * 旋律の音の強さを 普通 → 強 → 弱 → 普通 と巡回させる。
     * 音の無いステップは変えない。
     */
    fun cycleLeadLevel(bar: Int, step: Int): Pattern {
        if (!isNote(leadAt(bar, step))) return this
        val index = bar.mod(leadBarCount)
        val bit = 1 shl step
        val level = next(leadLevelAt(bar, step))
        val accent = leadMaskAt(leadAccents, index)
            .let { if (level == Level.ACCENT) it or bit else it and bit.inv() }
        val ghost = leadMaskAt(leadGhosts, index)
            .let { if (level == Level.GHOST) it or bit else it and bit.inv() }
        return copy(
            leadAccents = compact(
                List(leadBarCount) { if (it == index) accent else leadMaskAt(leadAccents, it) },
            ),
            leadGhosts = compact(
                List(leadBarCount) { if (it == index) ghost else leadMaskAt(leadGhosts, it) },
            ),
        )
    }

    fun withLead(bar: Int, step: Int, midi: Int): Pattern {
        val bars = leadBars
        val index = bar.mod(bars.size)
        // 音を消すときは、その音に続いていたタイも一緒に消す（行き場のない印を残さない）。
        val tail = if (midi == REST) step + tieRun(bar, step) else step
        val updated = bars.mapIndexed { line, notes ->
            if (line == index) {
                List(STEPS_PER_BAR) {
                    when {
                        it == step -> midi
                        it in (step + 1)..tail -> REST
                        else -> notes.getOrElse(it) { REST }
                    }
                }
            } else {
                notes
            }
        }
        return withLeads(updated)
    }

    /**
     * [step] の音を [until] まで伸ばす（間をタイで埋める）。
     * すでにちょうどそこまで伸びていれば元の長さに戻す。
     */
    fun withLeadTie(bar: Int, step: Int, until: Int): Pattern {
        if (!isNote(leadAt(bar, step)) || until <= step) return this
        val end = step + tieRun(bar, step)
        // すでにちょうどそこまで伸びているなら、伸ばす前の長さに戻す。
        val shrinkToNote = end == until
        val bars = leadBars
        val index = bar.mod(bars.size)
        val updated = bars.mapIndexed { line, notes ->
            if (line == index) {
                List(STEPS_PER_BAR) {
                    when {
                        it in (step + 1)..until -> if (shrinkToNote) REST else TIE
                        it in (until + 1)..end -> REST
                        else -> notes.getOrElse(it) { REST }
                    }
                }
            } else {
                notes
            }
        }
        return withLeads(updated)
    }

    /** [bar] 回目の小節で、[step] の次に新しい音が鳴るステップ。無ければ [STEPS_PER_BAR]。 */
    fun nextLead(bar: Int, step: Int): Int {
        for (next in (step + 1) until STEPS_PER_BAR) {
            if (isNote(leadAt(bar, next))) return next
        }
        return STEPS_PER_BAR
    }

    /** [step] の音に続くタイの数（小節内だけを見る）。 */
    fun tieRun(bar: Int, step: Int): Int {
        var count = 0
        for (next in (step + 1) until STEPS_PER_BAR) {
            if (leadAt(bar, next) != TIE) break
            count++
        }
        return count
    }

    /**
     * [step] で鳴っている音の始まりのステップ。タイの途中なら遡る。
     * この小節より前から続いている（先頭がタイ）ときは -1。
     */
    fun leadHead(bar: Int, step: Int): Int {
        var cursor = step
        while (cursor >= 0) {
            val value = leadAt(bar, cursor)
            if (isNote(value)) return cursor
            if (value != TIE) return -1
            cursor--
        }
        return -1
    }

    /**
     * [step] を長押ししたときに、長さを変える対象になる音の位置。無ければ -1。
     *
     * 長押ししたところが音そのものならそれ自身、そうでなければ「それより前にある
     * いちばん近い音」。間に休符が挟まっていても遡る（休符ぶんを埋めて伸ばすため）。
     */
    fun stretchTarget(bar: Int, step: Int): Int {
        if (isNote(leadAt(bar, step))) return step
        for (cursor in (step - 1) downTo 0) {
            if (isNote(leadAt(bar, cursor))) return cursor
        }
        return -1
    }

    /** [step] で実際に鳴っている音の高さ。鳴っていなければ [REST]。 */
    fun soundingLead(bar: Int, step: Int): Int {
        val head = leadHead(bar, step)
        if (head >= 0) return leadAt(bar, head)
        // ここまでが全部タイでなければ、単に鳴っていない。
        if ((0..step).any { leadAt(bar, it) != TIE }) return REST
        // 小節の頭から続いている。前の小節の終わりの音を引き継ぐ。
        var cursor = bar - 1
        repeat(leadBarCount) {
            val previous = leadHead(cursor, STEPS_PER_BAR - 1)
            if (previous >= 0) return leadAt(cursor, previous)
            if (leadAt(cursor, 0) != TIE) return REST
            cursor--
        }
        return REST
    }

    /**
     * 以前の名前。旋律だけ複数小節ぶん持てた頃の呼び方で、今は
     * パターンの長さそのものを変える [withBarCount] と同じ。
     */
    fun withLeadBarCount(count: Int): Pattern = withBarCount(count)

    fun withLeads(bars: List<List<Int>>): Pattern {
        val fixed = bars.ifEmpty { listOf(emptyLead()) }
            .take(MAX_LEAD_BARS)
            .map { notes -> List(STEPS_PER_BAR) { notes.getOrElse(it) { REST } } }
        // 音の無いステップに強弱だけ残っても意味がないので落とす。
        // 音を消す・小節数を変える操作はすべてここを通るので、1 か所で済む。
        val played = fixed.map { notes ->
            notes.indices.fold(0) { bits, step ->
                if (isNote(notes[step])) bits or (1 shl step) else bits
            }
        }
        return copy(
            lead = emptyList(),
            leads = fixed,
            leadAccents = compact(List(fixed.size) { leadMaskAt(leadAccents, it) and played[it] }),
            leadGhosts = compact(List(fixed.size) { leadMaskAt(leadGhosts, it) and played[it] }),
        )
    }

    /** [bar] 小節目の旋律を [notes] に置き換える。強弱は普通に戻す。 */
    fun withLeadsAt(bar: Int, notes: List<Int>): Pattern {
        val index = bar.mod(leadBarCount)
        fun others(masks: List<Int>) = List(leadBarCount) { if (it == index) 0 else leadMaskAt(masks, it) }
        return copy(leadAccents = others(leadAccents), leadGhosts = others(leadGhosts))
            .withLeads(leadBars.toMutableList().also { it[index] = notes })
    }

    /**
     * 旋律だけを [count] 小節ぶんにする。足りないぶんは今ある小節を順に写す。
     * 強弱も音と一緒に写す（[withLeads] は音しか知らないので、写した小節の強弱が落ちる）。
     */
    fun withLeadsRepeated(count: Int): Pattern {
        val bars = leadBars
        if (count == bars.size) return withLeads(bars)
        fun repeated(masks: List<Int>) = List(count) { leadMaskAt(masks, it.mod(bars.size)) }
        return copy(leadAccents = repeated(leadAccents), leadGhosts = repeated(leadGhosts))
            .withLeads(List(count) { bars[it.mod(bars.size)] })
    }

    /** [bar] 回目の小節の音だけ消す。 */
    fun clearLead(bar: Int): Pattern =
        withLeads(leadBars.mapIndexed { line, notes -> if (line == bar.mod(leadBarCount)) emptyLead() else notes })

    /** 旋律をすべて消して 1 小節ぶんに戻す。 */
    fun clearAllLeads(): Pattern = withLeads(listOf(emptyLead()))

    /** 中身も長さも空に戻す（1 小節の空パターン）。 */
    fun cleared(): Pattern = copy(
        rows = List(STEP_ROW_COUNT) { 0 },
        accents = emptyList(),
        ghosts = emptyList(),
        extraBars = emptyList(),
        lead = emptyList(),
        leads = listOf(emptyLead()),
        leadAccents = emptyList(),
        leadGhosts = emptyList(),
    )

    fun isEmpty(): Boolean =
        (0 until gridCount).all { gridAt(it).isEmpty() } &&
            leadBars.all { line -> line.all { it == REST } }

    fun leadNoteCount(): Int = leadBars.sumOf { line -> line.count { isNote(it) } }

    fun hitCount(): Int = (0 until gridCount).sumOf { gridAt(it).hitCount() } + leadNoteCount()

    /** 古い保存データ（行数が足りない・旧形式の旋律）を今の形に揃える。 */
    fun normalized(): Pattern = copy(
        rows = List(STEP_ROW_COUNT) { rowAt(it) },
        // 鳴らないステップに強弱だけ残っていても意味がないので落とす。
        accents = compact(List(STEP_ROW_COUNT) { maskAt(accents, it) and rowAt(it) }),
        ghosts = compact(List(STEP_ROW_COUNT) { maskAt(ghosts, it) and rowAt(it) }),
        extraBars = extraBars.take(MAX_BARS - 1).map { it.normalized() },
        // 置いたコードも、範囲外・重複を落として並べておく。
        chords = BarGrid(chords = chords).normalized().chords,
        // 旋律は withLeads を通す。音の無いところに残った強弱もそこで落ちる。
    ).withLeads(leadBars)

    /** その行を丸ごと置き換える。消したステップの強弱も一緒に落ちる。 */
    internal fun withRow(row: Int, value: Int): Pattern {
        val bits = value and STEP_MASK
        // 消したステップの強弱も落とす。置き直したときに前の強さが残っていると驚く。
        return copy(
            rows = List(STEP_ROW_COUNT) { if (it == row) bits else rowAt(it) },
            accents = compact(List(STEP_ROW_COUNT) { maskAt(accents, it).let { m -> if (it == row) m and bits else m } }),
            ghosts = compact(List(STEP_ROW_COUNT) { maskAt(ghosts, it).let { m -> if (it == row) m and bits else m } }),
        )
    }

    /**
     * ステップの強さ。
     *
     * 実機のリズムマシンにアクセントが付いているのと同じ理由で入れている。
     * すべて同じ音量だと、打ち込みがどうしても機械的に聞こえる。
     */
    enum class Level(val gain: Float) {
        /** 幽霊音。裏拍の細かい刻みなど、鳴っているのが分かればいい音。 */
        GHOST(0.4f),

        /** 既定。アクセントを付けていない曲はすべてこれで、今までと同じ音になる。 */
        NORMAL(1.0f),

        /** アクセント。 */
        ACCENT(1.5f),
    }

    companion object {
        /** 有効なステップだけを残すマスク。 */
        const val STEP_MASK = (1 shl STEPS_PER_BAR) - 1

        /** リードの休符。 */
        const val REST = -1

        /**
         * 直前の音を伸ばす印（タイ）。このステップでは発音せず、前の音がそのまま続く。
         * 小節をまたいでも続くので、2 小節にわたる長音も書ける。
         */
        const val TIE = -2

        /** 実際に発音する音（休符でもタイでもない）か。 */
        fun isNote(value: Int): Boolean = value >= 0

        /** 1 つのパターンが持てる小節数の上限。 */
        const val MAX_BARS = 8

        /** 以前の名前。旋律だけ複数小節ぶん持てた頃の呼び方。 */
        const val MAX_LEAD_BARS = MAX_BARS

        /** 巡回の順番。押すたびに 普通 → 強 → 弱 と変わって元に戻る。 */
        fun next(level: Level): Level = when (level) {
            Level.NORMAL -> Level.ACCENT
            Level.ACCENT -> Level.GHOST
            Level.GHOST -> Level.NORMAL
        }

        /** 音の入っていない 1 小節ぶんの旋律。 */
        fun emptyLead(): List<Int> = List(STEPS_PER_BAR) { REST }

        fun empty(name: String) = Pattern(name)

        /** "x..x..x." のような文字列からパターンを組み立てる（テストやプリセット用）。 */
        fun of(name: String, vararg rowSpecs: String): Pattern {
            require(rowSpecs.size <= STEP_ROW_COUNT) { "too many rows" }
            val rows = MutableList(STEP_ROW_COUNT) { 0 }
            rowSpecs.forEachIndexed { row, spec ->
                var bits = 0
                spec.take(STEPS_PER_BAR).forEachIndexed { step, c ->
                    if (c != '.' && c != ' ' && c != '-') bits = bits or (1 shl step)
                }
                rows[row] = bits
            }
            return Pattern(name, rows)
        }
    }
}

/** ソング（曲構成）の 1 ブロック: パターンを [repeat] 小節ぶん繰り返す。 */
@Serializable
data class ArrangementStep(
    val patternIndex: Int,
    val repeat: Int = 1,
    /** 小節ごとのコード。足りないぶんは最後のコードが続く。 */
    val chords: List<Chord> = emptyList(),
) {
    fun chordAt(barInBlock: Int, fallback: Chord): Chord =
        chords.getOrNull(barInBlock) ?: chords.lastOrNull() ?: fallback

    /** コードの数を [repeat] に合わせる（増えたぶんは直前のコードを引き継ぐ）。 */
    fun withChordSlots(fallback: Chord): ArrangementStep =
        copy(chords = List(repeat.coerceAtLeast(1)) { chordAt(it, fallback) })

    fun withChord(barInBlock: Int, chord: Chord, fallback: Chord): ArrangementStep {
        val slots = withChordSlots(fallback).chords.toMutableList()
        if (barInBlock !in slots.indices) return this
        slots[barInBlock] = chord
        return copy(chords = slots)
    }
}

/** トラックごとのミキサー設定。 */
@Serializable
data class TrackSetting(
    val volume: Float = 0.7f,
    val muted: Boolean = false,
    /**
     * 音の伸び（サステイン）。コード / ベース / リードだけで効く。
     * 0.5 が既定で、古い保存データもこの値として読める。
     */
    val hold: Float = ToneSynth.DEFAULT_HOLD,
    /**
     * 左右の位置（定位）。-1 で左端、0 で中央（既定）、1 で右端。
     * 古い保存データは 0 として読めるので、今までと同じ聞こえ方になる。
     */
    val pan: Float = 0f,
)

/** 1 曲ぶんのデータ。パターン一式・曲構成・ミキサー設定をまとめて保存する。 */
@Serializable
data class Song(
    val id: String,
    val name: String,
    val bpm: Int = DEFAULT_BPM,
    val masterVolume: Float = 0.75f,
    val patterns: List<Pattern> = defaultPatterns(),
    /** パターン単体で試聴するときに鳴らすコード。曲構成に足すときの初期値にもなる。 */
    val patternChords: List<Chord> = defaultPatternChords(),
    val arrangement: List<ArrangementStep> = emptyList(),
    val tracks: List<TrackSetting> = List(TRACK_COUNT) { TrackSetting() },
    /**
     * ハネ具合。0 でまっすぐ（既定）、上げるほど裏の 16 分が後ろにずれる。
     * 0.67 あたりが三連のシャッフル。
     */
    val swing: Float = 0f,
    /** コード行の弾き方。 */
    val chordStyle: ChordStyle = ChordStyle.BLOCK,
    /** リードの音色。 */
    val leadVoice: ToneSynth.LeadVoice = ToneSynth.LeadVoice.SQUARE,
    /**
     * リードの揺れ（ビブラート）。0 で揺らさない（既定＝今までの音）。
     * 実機のチップ音源は音量を変えられないぶん、揺らして表情を付けていた。
     */
    val leadVibrato: Float = 0f,
    /** ドラムの音の作り方。 */
    val drumKit: DrumKit = DrumKit.NORMAL,
    /** コードとベースの音の作り方。 */
    val soundSet: SoundSet = SoundSet.NORMAL,
    /** FM 音源のつまみの位置。触っていない音色は入っていない（[of] で読む）。 */
    val fm: Map<FmSound, FmKnobs> = emptyMap(),
    /** 弦のつまみの位置。[fm] と同じ。 */
    val strings: Map<StringSound, StringKnobs> = emptyMap(),
    /** ロックの楽器のつまみの位置。[fm] と同じ。 */
    val guitars: Map<GuitarSound, GuitarKnobs> = emptyMap(),
    /** EDM の楽器のつまみの位置。 */
    val edm: Map<EdmSound, EdmKnobs> = emptyMap(),
    /** 高速アルペジオで音を進める速さ。 */
    val arpeggioSpeed: ArpeggioSpeed = ArpeggioSpeed.NORMAL,
    /**
     * 残響（リバーブ）の量。0 で掛けない（既定＝今までの音）。
     * 0 のときは処理そのものを飛ばすので、古い曲は 1 サンプルも変わらない。
     */
    val reverb: Float = 0f,
    /** 残響の広さ。 */
    val roomSize: RoomSize = RoomSize.MEDIUM,
    /** 和音の組み立て方。既定は今までの音。 */
    val chordVoicing: ChordVoicing = ChordVoicing.PLAIN,
    /** ベースの動き方。既定は今までの音。 */
    val bassStyle: BassStyle = BassStyle.ROOT,
    /**
     * 調（キー）と音階。null なら曲に出てくるコードから推定する（今までの動き）。
     * モードやペンタトニックはコードから当てられないので、使いたい人が指定する。
     */
    val key: MusicKey? = null,
    /**
     * コードパッドに並べる和音。空なら調から作る（調を変えると付いてくる）。
     * 1 つでも自分で決めたら、その時点で 12 個ぶんを持つ。
     * [chordPadStandalone] が入だと使わない（そちらは調から毎回作る）。
     */
    val chordPads: List<Chord> = emptyList(),
    /**
     * コードパッドの単独モード。入だと [chordPads] を無視して、その調の
     * 主和音 7 つ（[chordPadSevenths] で 7th 化）だけを並べる。パッドは
     * 選び直せない。曲ごとの好みなので、他の設定と同じように保存する。
     */
    val chordPadStandalone: Boolean = false,
    /** 単独モードで、7 つを三和音のままにするか 7th にするか。 */
    val chordPadSevenths: Boolean = false,
    val updatedAt: Long = 0L,
) {
    /**
     * コード・ベース・メロディの音を [set] にそろえた曲。
     * 弦のときのメロディは FM 音源にする。はじく音ばかりだと、メロディが埋もれる。
     */
    fun withSounds(set: SoundSet): Song = copy(
        soundSet = set,
        leadVoice = when (set) {
            SoundSet.FM, SoundSet.BALLAD -> leadVoice.takeIf { it.wave is ToneSynth.Waveform.Fm } ?: ToneSynth.LeadVoice.FM_EPIANO
            SoundSet.VOCALOID -> leadVoice.takeIf { it.wave is ToneSynth.Waveform.Vocal } ?: ToneSynth.LeadVoice.VOCAL_SYNTH
            SoundSet.DANMAKU -> leadVoice.takeIf { it.wave is ToneSynth.Waveform.Fm } ?: ToneSynth.LeadVoice.FM_BRASS
            SoundSet.STRINGS, SoundSet.POP, SoundSet.CITY -> leadVoice.takeIf { it.wave is ToneSynth.Waveform.Fm || it.wave is ToneSynth.Waveform.Strings } ?: ToneSynth.LeadVoice.FM_EPIANO
            SoundSet.GUITAR, SoundSet.HEAVY -> ToneSynth.LeadVoice.ROCK_GUITAR
            SoundSet.EDM, SoundSet.DIGITAL -> ToneSynth.LeadVoice.EDM_LEAD
            SoundSet.CHORUS, SoundSet.CHOIR -> leadVoice.takeIf { it.wave is ToneSynth.Waveform.Vocal } ?: ToneSynth.LeadVoice.VOCAL_HUM
            SoundSet.NORMAL -> ToneSynth.LeadVoice.SQUARE
            SoundSet.CHIP -> ToneSynth.LeadVoice.PULSE_25
        },
    )

    fun pattern(index: Int): Pattern = patterns[index.coerceIn(patterns.indices)]

    fun patternChord(index: Int): Chord =
        patternChords.getOrNull(index.coerceIn(patterns.indices)) ?: Chord()

    fun track(index: Int): TrackSetting = tracks.getOrNull(index) ?: TrackSetting()

    fun withPattern(index: Int, pattern: Pattern): Song =
        copy(patterns = patterns.toMutableList().also { it[index] = pattern })

    fun withPatternChord(index: Int, chord: Chord): Song =
        copy(patternChords = List(patterns.size) { if (it == index) chord else patternChord(it) })

    fun withTrack(index: Int, setting: TrackSetting): Song =
        copy(tracks = List(TRACK_COUNT) { if (it == index) setting else track(it) })

    /** 曲構成の総小節数。 */
    fun totalBars(): Int = arrangement.sumOf { it.repeat.coerceAtLeast(0) }

    /** 曲構成を通しで再生したときの秒数。 */
    fun totalSeconds(): Double = totalBars() * STEPS_PER_BAR * secondsPerStep(bpm)

    companion object {
        const val DEFAULT_BPM = 110

        /**
         * 新しい曲と鑑賞モードの音。保存した曲に書いていないときの音（[soundSet] の既定）とは
         * 別にしてあるので、昔の曲の音は変わらない。
         */
        val DEFAULT_SOUND = SoundSet.FM
        const val MIN_BPM = 40
        const val MAX_BPM = 240
        const val PATTERN_COUNT = 8

        /** A〜H の 8 パターン。最初の 2 つはお手本として埋めておく。 */
        fun defaultPatterns(): List<Pattern> = List(PATTERN_COUNT) { index ->
            val name = ('A' + index).toString()
            when (index) {
                0 -> Pattern.of(
                    name,
                    "x...x...x...x...", // BD
                    "....x.......x...", // SD
                    "x.x.x.x.x.x.x.x.", // CH
                    "................", // OH
                    "................", // CP
                    "................", // RS
                    "................", // TM
                    "................", // WB
                    "x.......x.......", // コード
                    "x...x..x..x.x...", // ベース
                )
                1 -> Pattern.of(
                    name,
                    "x.....x...x.....",
                    "....x.......x...",
                    "x.x.x.x.x.x.x...",
                    "..............x.",
                    "....x.......x...",
                    "................",
                    "............x.x.",
                    "................",
                    "x...x...x...x...",
                    "x.x...x.x.x...x.",
                )
                else -> Pattern.empty(name)
            }
        }

        /** パターンごとの試聴コード（C - Am - F - G を繰り返す）。 */
        fun defaultPatternChords(): List<Chord> {
            val cycle = listOf(
                Chord(0, ChordQuality.MAJOR),   // C
                Chord(9, ChordQuality.MINOR),   // Am
                Chord(5, ChordQuality.MAJOR),   // F
                Chord(7, ChordQuality.MAJOR),   // G
            )
            return List(PATTERN_COUNT) { cycle[it % cycle.size] }
        }

        fun newSong(id: String, name: String, now: Long = 0L): Song {
            val chords = defaultPatternChords()
            return Song(
                id = id,
                name = name,
                arrangement = listOf(
                    ArrangementStep(0, 4, listOf(chords[0], chords[1], chords[2], chords[3])),
                    ArrangementStep(1, 4, listOf(chords[0], chords[1], chords[2], chords[3])),
                ),
                updatedAt = now,
            ).withSounds(DEFAULT_SOUND)
        }
    }
}

/** 保存ファイルの中身（曲のライブラリ）。 */
@Serializable
data class SongLibrary(
    val songs: List<Song> = emptyList(),
    val currentId: String? = null,
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 2
    }

    fun current(): Song? = songs.firstOrNull { it.id == currentId } ?: songs.firstOrNull()

    fun replace(song: Song): SongLibrary {
        val index = songs.indexOfFirst { it.id == song.id }
        val next = if (index >= 0) songs.toMutableList().also { it[index] = song } else songs + song
        return copy(songs = next, currentId = song.id)
    }

    fun remove(id: String): SongLibrary {
        val next = songs.filterNot { it.id == id }
        return copy(songs = next, currentId = if (currentId == id) next.firstOrNull()?.id else currentId)
    }
}

/**
 * コード行の弾き方。
 *
 * 和音をまとめて鳴らすだけだと伴奏が硬い。1 音ずつ散らすと、
 * 同じ打ち込みのままで弾いているように聞こえる。
 */
@Serializable
enum class ChordStyle(val label: String) {
    /** 和音をまとめて鳴らす（今までの音）。 */
    BLOCK("和音"),

    /** 低い音から高い音へ 1 つずつ。 */
    UP("上へ"),

    /** 高い音から低い音へ 1 つずつ。 */
    DOWN("下へ"),

    /** 上がって下りてを繰り返す。 */
    UP_DOWN("上下"),

    /**
     * 1/60 秒で構成音を回す（チップ音源の高速アルペジオ）。
     *
     * 実機は 1 声部で 1 音しか出せないので、和音は「速く回して重なって聞こえさせる」。
     * ステップ単位の [UP] とは 2 桁違う速さで、和音というより 1 つの音色に聞こえる。
     *
     * 画面に出す名前は「高速」。「高速アルペジオ」だと 7 文字あって、
     * 弾き方の 5 つを 1 行に並べたときに右へはみ出す。上へ / 下へ / 上下 と
     * 並んでいるので、回すものだということは並びから分かる。
     */
    CHIP_ARPEGGIO("高速"),
    ;

    /** 発音中に音程を回す弾き方か。回す仕事は再生側が持つ。 */
    val chipArpeggio: Boolean get() = this == CHIP_ARPEGGIO

    /**
     * [index] 回目に鳴らす音を [voicing] から選ぶ。BLOCK なら全部。
     *
     * 何回目かはステップから数える（状態を持たない）ので、
     * ループしても同じところで同じ音が鳴る。
     */
    fun notesAt(voicing: List<Int>, index: Int): List<Int> {
        if (this == BLOCK || voicing.isEmpty()) return voicing
        // 高速アルペジオはいちばん下の音だけを鳴らし、あとは発音中に音程を動かす。
        if (this == CHIP_ARPEGGIO) return listOf(voicing.first())
        val size = voicing.size
        val position = when (this) {
            UP -> index.mod(size)
            DOWN -> size - 1 - index.mod(size)
            // 端を 2 回鳴らさないよう、折り返しは 2*(size-1) 周期にする。
            else -> {
                val period = if (size > 1) 2 * (size - 1) else 1
                val step = index.mod(period)
                if (step < size) step else period - step
            }
        }
        return listOf(voicing[position])
    }
}

/** 16 分音符 1 ステップぶんの秒数。 */
fun secondsPerStep(bpm: Int): Double = 60.0 / (bpm.coerceAtLeast(1) * 4.0)

/** 秒数を m:ss 表記にする。 */
fun formatDuration(seconds: Double): String {
    val total = seconds.toInt().coerceAtLeast(0)
    return "${total / 60}:${(total % 60).toString().padStart(2, '0')}"
}

/** MIDI ノート番号を "C4" のような名前にする。 */
fun midiName(midi: Int): String = Chord.ROOT_NAMES[midi.mod(12)] + (midi / 12 - 1)
