package com.example.rhythmbox.core

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.random.Random

/**
 * 鑑賞モード。終わりなく新しい小節を作り続けて、聴くだけの画面に流す。
 *
 * [SongBuilder] は決まった長さの曲をまとめて組むが、ここは逆に、あらかじめ
 * 長さを決めない。再生が先へ進むたびに [Stream.grow] を呼び、続きを
 * 1 ブロックずつ足していく。
 *
 * リズム・コード進行・リードが食い違わないのは、1 ブロックの中身をぜんぶ
 * 同じ材料（[Era.key]・[Era.recipe] が選んだ進行の型・同じ乱数の流れ）から
 * 組むため。SongBuilder が 1 曲ぶんでやっていることを、ブロック単位で
 * 際限なく繰り返しているだけで、別の理屈は使っていない。
 *
 * ただしブロックごとに進行をまるごと引き直すと、コード進行そのものが
 * 毎回よそへ飛んでしまう。4 ブロック（16 小節）を起承転結の 1 組として、
 * 転だけ別の進行に変え、結で起の進行へ戻す（[Stream.grow] を参照）。
 *
 * 場面（調・テンポ）は一定のブロック数ごとに移り変わる。ずっと同じ場面の
 * ままだと単調になるが、毎ブロック変えると逆に「曲」として聴けなくなる
 * ので、数十秒〜数分単位の「場面」で区切る。切り替わるのは句（起承転結）
 * の区切りだけで、しかもそこは必ず終止（[Cadence]）に着地させてから次の
 * 場面へ渡す。句の途中でいきなり別ジャンルへ飛ぶと、曲が終止しないまま
 * 断ち切られたように聞こえるため。
 *
 * ジャンルだけは、始まってからは変わらない（最初に選んだ・おまかせで
 * 引いたジャンルのまま）。[Stream] に wander を渡したときだけ、約 90 秒
 * （[WANDER_SECONDS]）ごとに、場面と一緒にジャンルも替わる。テンポは [Stream.setBpm] で聴きながら自分で動かせる。
 */
object Appreciation {

    /** 1 ブロックの小節数。[SongBuilder] と揃えてある。 */
    const val BLOCK = SongBuilder.BLOCK

    /**
     * 起承転結、1 まとまりのブロック数。[BLOCK] と掛けて 16 小節。
     *
     * ブロックごとに進行をまるごと引き直すと、コードが毎回よそへ飛んで
     * リードもそれに引きずられ、「曲」ではなく断片の連続に聞こえていた。
     * 4 ブロックを 1 つの起承転結として、起（0）・承（1）は同じ進行、
     * 転（2）だけ別の進行に変えて、結（3）で起の進行へ戻す。
     */
    const val PHRASE_BLOCKS = 4

    /** 起承転結のうち「転」に当たるブロックの位置（0 始まり）。 */
    private const val TURN_BLOCK = 2

    /** 起承転結のうち「結」に当たるブロックの位置（0 始まり）。 */
    private const val CODA_BLOCK = PHRASE_BLOCKS - 1

    /**
     * 4 ブロック（16 小節）の並び方の型。
     * 「起承転結」は聞き慣れない人もいるので、画面には幕の呼び名（[Status.section]）を出す。
     */
    enum class PhraseForm(val sections: List<SongBuilder.Section>) {
        /** 基本型: Aメロ → Bメロ → サビ → Cメロ */
        STANDARD(
            listOf(
                SongBuilder.Section.A_MELODY,
                SongBuilder.Section.B_MELODY,
                SongBuilder.Section.CHORUS,
                SongBuilder.Section.C_MELODY,
            ),
        ),
        /** 頭サビ型: サビ → Aメロ → Bメロ → サビ */
        CHORUS_FIRST(
            listOf(
                SongBuilder.Section.CHORUS,
                SongBuilder.Section.A_MELODY,
                SongBuilder.Section.B_MELODY,
                SongBuilder.Section.CHORUS,
            ),
        ),
        /** サビ 2 連型: Aメロ → Bメロ → サビ → サビ */
        DOUBLE_CHORUS(
            listOf(
                SongBuilder.Section.A_MELODY,
                SongBuilder.Section.B_MELODY,
                SongBuilder.Section.CHORUS,
                SongBuilder.Section.CHORUS,
            ),
        ),
        /** じっくり型: Aメロ → Aメロ → Bメロ → サビ */
        SLOW_BUILD(
            listOf(
                SongBuilder.Section.A_MELODY,
                SongBuilder.Section.A_MELODY,
                SongBuilder.Section.B_MELODY,
                SongBuilder.Section.CHORUS,
            ),
        ),
    }

    /**
     * 楽器を左右に散らした、はじめの置き方（-1 が左端、1 が右端）。並びは [Song.tracks] と同じ。
     * 低い音と拍の芯は真ん中に残す。端に寄せると、片側だけが重く聞こえる。
     */
    val PANS: List<Float> = Voice.entries.map {
        when (it) {
            Voice.KICK, Voice.SNARE -> 0f
            Voice.CLOSED_HAT -> 0.5f
            Voice.OPEN_HAT -> 0.4f
            Voice.CLAP -> -0.35f
            Voice.RIM -> 0.6f
            Voice.TOM -> -0.6f
            Voice.WOODBLOCK -> -0.7f
        }
    } + Instrument.entries.map {
        when (it) {
            Instrument.CHORD -> -0.45f
            Instrument.BASS -> 0f
            Instrument.LEAD -> 0.35f
        }
    }

    /** [Stream.ending] の小節数。主和音へ向かう 1 小節と、主和音を伸ばす 1 小節。 */
    const val ENDING_BARS = 2

    /** [Stream.ending] の進行。画面に名前と和音を出すために使う。 */
    val ENDING = ProgressionTemplate("終止形", listOf(CADENCE_DOMINANT_DEGREE, 0))

    /** ジャンルを手で替えたときの、DJ 風のつなぎ（[Stream.bridge]）。画面に名前を出すためのもの。 */
    val BRIDGE = ProgressionTemplate("DJつなぎ", listOf(1, CADENCE_DOMINANT_DEGREE))

    /** [Stream.ending] の締めの音を伸ばす長さ（ステップ）。残りの 1 拍は休む。 */
    private const val LAST_NOTE_STEPS = STEPS_PER_BAR - 4

    /** 旋律が下り始める度数。5 度。 */
    private const val CADENCE_DOMINANT_DEGREE = 4

    /**
     * 小節の後半で、次の和音を先取りする確率。
     *
     * 鑑賞モードは 1 小節に 1 和音が続くと、進行がずっと同じ速さでしか
     * 動かず単調になる。ここだけ（打ち込みでの手作業とは別に）ときどき
     * 後半だけ次の小節の和音を先取りして、和音の動きに緩急を付ける。
     */
    private const val MID_BAR_CHANCE = 0.3

    /**
     * ブロック最後の小節も、後半だけ差し替える確率。
     *
     * こちらは他の 3 小節（[MID_BAR_CHANCE]）より控えめにしてある。次の
     * ブロックの頭の和音は乱数の並びを崩さずには先読みできないので、
     * 差し替え先はそのブロック最初の和音（[pickMidBarMovements] 参照）。
     * 毎回だと不自然なので、頻度を落として時々だけにしている。
     */
    private const val LAST_BAR_WRAP_CHANCE = 0.1

    /**
     * 小節の途中で和音を差し替えるときに選べる位置（小節の後半のみ）。
     *
     * 毎回ちょうど真ん中（8 ステップ目）だと、切り替わりの間隔そのものが
     * 単調に聞こえる。後半のうちどこで動くかにも幅を持たせる。
     */
    private val MID_BAR_STEPS = listOf(STEPS_PER_BAR / 2, STEPS_PER_BAR * 5 / 8, STEPS_PER_BAR * 3 / 4)

    /**
     * 転で、近い調へ寄り道する確率。
     *
     * 起・承・結は場面の調のまま、転だけこの確率で属調・下属調・平行調の
     * いずれかへ実際に転調する。結では必ず元の進行（[Era.mainProgression]）・
     * 元の調に戻るので、転はあくまで一時的な寄り道になる。
     */
    private const val MODULATION_CHANCE = 0.4

    /**
     * 場面が移り変わるまでのブロック数の範囲。
     *
     * 常に同じ数だと切り替わりが規則的に聞こえてしまうので、幅を持たせて
     * ブロックごとに引き直す。1 ブロックはジャンルのテンポで数秒〜十数秒
     * なので、この範囲でだいたい 2〜5 分ごとの場面転換になる。
     */
    private val DRIFT_BLOCKS = 16..28

    /** ジャンルも移り変わるときの、1 つのジャンルを流す長さの目安（秒）。 */
    const val WANDER_SECONDS = 90.0

    /** 1 句（16 小節）がこれより長い曲は、B メロにも別の進行を付ける（秒）。 */
    private const val SLOW_PHRASE_SECONDS = 36.0

    /** DJ 風につなぐときのテンポ差の上限と、候補があるときに選ぶ確率。 */
    const val DJ_BPM_WINDOW = 28
    private const val DJ_CHANCE = 0.72

    /** 鑑賞モードで、ときどき主旋律をハミングに替えるジャンルと確率。 */
    private val HUM_GENRES = setOf(Genre.BALLAD, Genre.CITY_POP, Genre.JPOP)
    private const val HUM_CHANCE = 0.4

    private const val LEAD_MIDDLE = 72

    /** 鳴らせる調の候補。ロクリアンやブルースのような癖の強い音階は外してある。 */
    private val KEY_SCALES = listOf(Scale.MAJOR, Scale.NATURAL_MINOR, Scale.DORIAN, Scale.MIXOLYDIAN)

    /**
     * 今どんな場面を流しているかの読み取り専用スナップショット。
     * 画面表示だけでなく、音色（チップ音源かどうか・リードの音色など）を
     * 組み立て直すのにも使う。[recipe] は場面転換のたびに中で選び直した、
     * その場面そのものの中身（呼び直すと別のものが返る値ではない）。
     */
    data class Status(
        val genre: Genre,
        val key: MusicKey,
        val bpm: Int,
        val blocksIntoEra: Int,
        val recipe: GenreRecipe,
        /** 直近で作ったブロックが、起承転結のどこに当たるか（Aメロ/Bメロ/サビ/Cメロ）。 */
        val section: SongBuilder.Section,
        /** 直近で作ったブロックで使っている進行。 */
        val progression: ProgressionTemplate,
        /** ゲームの場面。ほかのジャンルでは null。 */
        val scene: GameScene? = null,
        /** このブロックの終わりの [ENDING_BARS] 小節で、曲が終わるか。次のブロックからジャンルが替わる。 */
        val ending: Boolean = false,
        /** この場面が続く予定のブロック数（起承転結のまとまり単位）。 */
        val eraBlocks: Int = 16,
        /** このブロックの終わりの [ENDING_BARS] 小節で、DJ 風に次のジャンルへつなぐか。 */
        val djTransition: Boolean = false,
        /** [djTransition] が true のときの、次のジャンルのテンポ。 */
        val nextBpm: Int? = null,
    ) {
        /** 画面に出す、曲調の名前。「ゲーム（街）」のように、場面まで入れる。 */
        val label: String get() = if (scene == null) genre.label else "${genre.label}（${scene.label}）"
    }

    /** DJ 風につなぐ行き先。[from] の調とテンポから、無理なく移れるように決めてある。 */
    class Handoff(val from: MusicKey, val genre: Genre, val scene: GameScene?, val key: MusicKey, val bpm: Int)

    /**
     * [from] を聴いているところから [genre]（null ならほかのどれか）へ手で替えるとき、DJ 風につなぐか。
     * つなぐのは、テンポが近いときだけ、[DJ_CHANCE] の割合で。つながないときは null。
     */
    fun handoff(from: Status, genre: Genre?, scene: GameScene?, random: Random = Random.Default): Handoff? {
        val near = nearby(genre?.let(::listOf) ?: Genre.entries.filter { it != from.genre }, scene, from.bpm, random)
        if (near.isEmpty() || random.nextDouble() >= DJ_CHANCE) return null
        val (next, nextScene, band) = near.random(random)
        return Handoff(from.key, next, nextScene, harmonicKeyFor(from.key, random), band.random(random))
    }

    /** [genres] のうち、[bpm] から無理なく移れるもの。場面と、移れるテンポの範囲も付ける。 */
    private fun nearby(genres: List<Genre>, scene: GameScene?, bpm: Int, random: Random): List<Triple<Genre, GameScene?, IntRange>> =
        genres.mapNotNull { genre ->
            val resolvedScene = if (genre.scenes.isEmpty()) null else scene ?: genre.scenes.random(random)
            val band = SongEditor.recipeFor(genre, resolvedScene, random).bpmRange
            val low = maxOf(band.first, bpm - DJ_BPM_WINDOW)
            val high = minOf(band.last, bpm + DJ_BPM_WINDOW)
            if (low <= high) Triple(genre, resolvedScene, low..high) else null
        }

    /** 五度圏の近親調（同じ調・属調・下属調・平行調）から 1 つ選ぶ。 */
    private fun harmonicKeyFor(from: MusicKey, random: Random): MusicKey {
        val candidates = buildList {
            add(from)
            add(MusicKey((from.tonic + 7).mod(12), from.scale))
            add(MusicKey((from.tonic + 5).mod(12), from.scale))
            when (from.scale) {
                Scale.MAJOR -> add(MusicKey((from.tonic + 9).mod(12), Scale.NATURAL_MINOR))
                Scale.NATURAL_MINOR -> add(MusicKey((from.tonic + 3).mod(12), Scale.MAJOR))
                else -> Unit
            }
        }
        return candidates.random(random)
    }

    /** DJ 風のつなぎで、[to] の主和音へ向かう 2 小節の和音。2 つ目は、途中の V7sus4 を経て着く V7。 */
    private fun leadingTo(to: MusicKey): Pair<Chord, Chord> {
        val second = to.diatonicChords()[1]
        val quality = if (second.quality == ChordQuality.DIMINISHED) ChordQuality.HALF_DIMINISHED else ChordQuality.MINOR_SEVENTH
        return second.copy(quality = quality) to Chord((to.tonic + 7).mod(12), ChordQuality.SEVENTH)
    }

    /** [leadingTo] の 1 小節目の途中で変わる和音。 */
    private fun hangingOver(to: MusicKey) =
        listOf(MelodyGenerator.ChordChange(Chord((to.tonic + 7).mod(12), ChordQuality.SEVENTH_SUS4), STEPS_PER_BAR / 2))

    /** 場面ひとつぶんの、変わらない設定。 */
    private class Era(
        val genre: Genre,
        val key: MusicKey,
        val recipe: GenreRecipe,
        val bpm: Int,
        /** 次の場面まで、あと何ブロックか。0 になったら引き直す。 */
        var blocksLeft: Int,
        /** 場面が続く予定のブロック数。 */
        val plannedBlocks: Int,
        /** サビ以外で使う進行。同じ和音が続きすぎないよう、句（16 小節）が変わるたびに引き直す。 */
        var mainProgression: ProgressionTemplate,
        /** サビで使う、対になる進行。場面が終わるまで同じにして、同じ曲だと分かるようにする。 */
        val turnProgression: ProgressionTemplate,
        /** B メロだけの進行。1 句が長い、遅い曲にだけ付ける。 */
        val bridgeProgression: ProgressionTemplate?,
        val scene: GameScene?,
        /** いまの 4 ブロック（16 小節）の並び方の型。 */
        var phraseForm: PhraseForm,
    ) {
        var blocksPlayed: Int = 0

        /** 直近のサビで選んだ調（サビが連続するときに揃える）。 */
        var lastChorusKey: MusicKey? = null

        /** 場面が始まったときの進行の調。途中で進行を替えても、終わりは必ず同じ主和音へ帰る。 */
        val homeKey: MusicKey = mainProgression.keyFor(key)

        /** この場面で、もう使った進行。 */
        val used: MutableSet<ProgressionTemplate> = listOfNotNull(mainProgression, turnProgression, bridgeProgression).toMutableSet()

        /** ここまでに作った長さ（秒）。 */
        var seconds: Double = 0.0

        /** 終止まで作り終えた。次は新しい場面から。 */
        var closed: Boolean = false
    }

    /**
     * 鑑賞の続きを持ち続ける器。[grow] を呼ぶたびに、鳴らせる範囲が
     * [BLOCK] 小節ぶん伸びる。
     *
     * @param genre 開始時のジャンル。null なら最初からおまかせ。
     * @param key 開始時の調。null なら最初からおまかせ。
     * @param scene ゲームの場面（街・ダンジョンなど）。選んだ場面は、曲が移り変わっても
     *   続く。渡さなければおまかせで引き、曲が移り変わるたびに引き直す。
     * @param wander 場面が変わるときに、ジャンルも替える。1 つのジャンルは約 90 秒になる。
     */
    class Stream(
        genre: Genre?,
        key: MusicKey?,
        private val scene: GameScene? = null,
        private val random: Random = Random.Default,
        private val wander: Boolean = false,
        /** DJ 風につないで始めるときの行き先。最初の場面だけ、ジャンル・調・テンポをここから取る。 */
        opening: Handoff? = null,
    ) {
        private var era: Era =
            if (opening == null) newEra(genre, key, scene)
            else newEra(opening.genre, opening.key, opening.scene, forcedBpm = opening.bpm, alignKey = true)
        private var pendingEra: Era? = null
        private var djClosing: Boolean = false
        private var previousLead: List<Int>? = null

        /** 最後に使った終わり方。同じものを続けない。 */
        private var lastCadence: Cadence? = null

        /** 直近で作ったブロックの進行。 */
        private var latest: ProgressionTemplate = era.mainProgression

        /**
         * 聴きながら自分で決めたテンポ。null ならジャンルのテンポ帯から
         * おまかせで決まる（[Era.bpm]）。一度決めたら、場面が変わっても
         * （ジャンルは変わらないので）そのまま引き継がれる。
         */
        private var bpmOverride: Int? = null

        // パターンもブロックごとに 1 つ増やし続ける。スロットを使い回すと、
        // 先のブロックが後で同じ場所を上書きしたとき、もう鳴らし終えたはずの
        // 昔の小節まで中身が変わって見えてしまう（再生は前にしか進まないので
        // 実害は出ないが、育てる速さを少しでも間違えると事故になる作りだった）。
        // Pattern は軽いオブジェクトなので、bars と同じく増やしっぱなしにする。
        private val mutablePatterns = mutableListOf<Pattern>()
        private val mutableBars = mutableListOf<Bar>()

        /** ブロックごとの、実際に鳴っている調。 */
        private val soundingKeys = mutableListOf<MusicKey>()

        /** ブロックごとの、ジャンルの中身。 */
        private val recipes = mutableListOf<GenreRecipe>()

        /** ここまでに作った小節数。 */
        val barCount: Int get() = mutableBars.size

        /** いまの場面のスナップショット。 */
        val status: Status
            get() = Status(
                era.genre,
                era.key,
                bpmOverride ?: era.bpm,
                era.blocksPlayed,
                era.recipe,
                // 直近で作ったブロック（blocksPlayed 件目、1 始まり）の位置。
                section = era.phraseForm.sections[(era.blocksPlayed - 1).mod(PHRASE_BLOCKS)],
                progression = latest,
                scene = era.scene,
                ending = wander && era.closed && !djClosing,
                djTransition = wander && era.closed && djClosing,
                nextBpm = if (wander && era.closed && djClosing) (bpmOverride ?: pendingEra?.bpm) else null,
                eraBlocks = when {
                    era.closed -> era.blocksPlayed
                    wander -> {
                        val phraseSeconds = BLOCK * STEPS_PER_BAR * secondsPerStep(bpmOverride ?: era.bpm) * PHRASE_BLOCKS
                        val phrases = ceil(WANDER_SECONDS / phraseSeconds - 0.5).toInt().coerceAtLeast(1)
                        maxOf(era.blocksPlayed, phrases * PHRASE_BLOCKS)
                    }
                    else -> maxOf(era.blocksPlayed, era.plannedBlocks)
                },
            )

        init {
            grow()
        }

        /** 今の音声エンジンにそのまま渡せる再生プラン。 */
        fun plan(): PlaybackPlan = PlaybackPlan(mutablePatterns.toList(), mutableBars.toList())

        /**
         * テンポを自分で決める。次に作るブロックから、以降ずっとこのテンポで
         * 鳴る（場面が変わってもジャンルは変わらないので、引き直されない）。
         */
        fun setBpm(bpm: Int) {
            bpmOverride = bpm.coerceIn(Song.MIN_BPM, Song.MAX_BPM)
        }

        /**
         * もう 1 ブロック作って、鳴らせる範囲を伸ばす。
         *
         * 中身の組み立ては [SongBuilder.build] の 1 ブロックぶんとほぼ同じ
         * （進行を選ぶ → 7th で色付け → sus4 を散らす → リズムを作る →
         * 最後の小節だけ崩す → コードに合わせて旋律を作る）。SongBuilder は
         * これを決まった数のパターンに割り当てて終わるが、ここは終わらせずに
         * 呼ばれるたびに繰り返す。
         */
        fun grow() {
            // 場面転換は起承転結の区切り（結を鳴らし終えたところ）でだけ起きる。
            // ブロックの途中でいきなり別ジャンルへ切り替わると、曲が終止しないまま
            // 断ち切られたように聞こえるため、句の途中では blocksLeft が尽きていても
            // 待つ。
            val phraseBlock = era.blocksPlayed % PHRASE_BLOCKS
            // ジャンルは引き継ぐ（wander なら別のジャンルにする）。調とテンポは
            // おまかせで引き直す。
            if (era.closed) {
                val planned = pendingEra
                if (planned != null) {
                    era = planned
                    pendingEra = null
                    djClosing = false
                } else {
                    val next = if (wander) Genre.entries.filter { it != era.genre }.random(random) else era.genre
                    era = newEra(next, null, scene)
                }
            } else if (phraseBlock == 0 && era.blocksPlayed > 0) {
                val nextPhraseSec = BLOCK * STEPS_PER_BAR * secondsPerStep(bpmOverride ?: era.bpm) * PHRASE_BLOCKS
                val isFinalPhrase = if (wander) era.seconds + nextPhraseSec * 1.5 >= WANDER_SECONDS else era.blocksLeft <= PHRASE_BLOCKS
                era.phraseForm = pickPhraseForm(era.genre, firstPhrase = false, finalPhrase = isFinalPhrase)
                era.lastChorusKey = null
                if (!era.mainProgression.long) {
                    val now = setOf(era.mainProgression, era.turnProgression, era.bridgeProgression)
                    era.mainProgression = freshProgression(era.recipe, era.used, now) ?: era.mainProgression
                }
                era.used += era.mainProgression
            }
            val section = era.phraseForm.sections[phraseBlock]
            // 場面の最後の結かどうか。ここだけは進行の終わりに関係なく、
            // しっかり主和音へ着地させる（下の cadence）。
            val blockSec = BLOCK * STEPS_PER_BAR * secondsPerStep(bpmOverride ?: era.bpm)
            era.seconds += blockSec
            // もう 1 句足すより、いま終えるほうが目安の長さに近い。
            val phrase = era.seconds / (era.blocksPlayed + 1) * PHRASE_BLOCKS
            val due = if (wander) era.seconds + phrase / 2 >= WANDER_SECONDS else era.blocksLeft <= 1
            val finalPhrase = if (wander) era.seconds + blockSec + phrase / 2 >= WANDER_SECONDS else era.blocksLeft <= 2
            val endsEra = phraseBlock == CODA_BLOCK && due
            era.closed = endsEra
            if (endsEra && wander) {
                val (planned, isDj) = planNextWanderEra(era)
                pendingEra = planned
                djClosing = isDj
            } else {
                pendingEra = null
                djClosing = false
            }
            val djBridgeTarget = if (endsEra && wander && djClosing) pendingEra?.key else null
            val long = era.mainProgression.long
            val isChorus = section == SongBuilder.Section.CHORUS
            val turns = isChorus && !long && !(endsEra && djBridgeTarget == null)
            val finalChorus = turns && phraseBlock == TURN_BLOCK && era.blocksPlayed >= PHRASE_BLOCKS && finalPhrase
            era.blocksLeft--
            era.blocksPlayed++

            val recipe = era.recipe
            // サビだけ、ある確率で近い調へ一時的に転調する。ただし終止形で場面を
            // 締めくくる最終ブロックは元の調・元の進行へ戻して着地させる。
            // 12 小節のブルースのような長い型は、転でも離れずに、そのまま回り続ける。
            val key = when {
                !turns -> era.key
                finalChorus -> era.key.lifted(recipe.lift + 1).also { era.lastChorusKey = it }
                phraseBlock > 0 && era.phraseForm.sections[phraseBlock - 1] == SongBuilder.Section.CHORUS && era.lastChorusKey != null -> era.lastChorusKey!!
                recipe.lift > 0 -> era.key.lifted(recipe.lift).also { era.lastChorusKey = it }
                phraseBlock == 0 -> era.key.also { era.lastChorusKey = it }
                else -> modulationKeyFor(era.key).also { era.lastChorusKey = it }
            }
            // 句の中の [block] 番目で使う進行。場面を終わらせるサビだけは、元の進行へ戻って着地する。
            fun progressionAt(block: Int): ProgressionTemplate = when (era.phraseForm.sections[block]) {
                SongBuilder.Section.CHORUS -> era.turnProgression
                SongBuilder.Section.B_MELODY -> era.bridgeProgression ?: era.mainProgression
                else -> era.mainProgression
            }
            val progression = if (long || isChorus && !turns) era.mainProgression else progressionAt(phraseBlock)
            latest = progression
            val soundingKey = progression.keyFor(key)
            soundingKeys += soundingKey
            recipes += recipe
            val dressed = Harmony.dress(progression, key, recipe.seventhChance, random)
            // カノン進行のように 2 ブロックで 1 周する型は、同じ役割の並びで前半・後半を割り当てる。
            val sameKindBefore = (0 until phraseBlock).count { progressionAt(it) == progression }
            val from = when {
                long -> (era.blocksPlayed - 1) * BLOCK % dressed.chords.size
                dressed.chords.size <= BLOCK -> 0
                phraseBlock == CODA_BLOCK && !turns -> BLOCK
                else -> (sameKindBefore * BLOCK) % dressed.chords.size
            }
            val chords = List(BLOCK) { dressed.chords[(from + it) % dressed.chords.size] }.toMutableList()
            // 次のブロックで進行が替わるなら、行き先を待つ和音を最後に残さない。
            // 句の終わりでは、次の句が別の進行から始まる。
            val changesProgressionNext = phraseBlock == CODA_BLOCK || progressionAt(phraseBlock + 1) != progression
            if (!long && changesProgressionNext) {
                chords[BLOCK - 1] = Harmony.settled(chords.last(), soundingKey)
            }
            val cadence = if (endsEra && djBridgeTarget == null) pickCadence(era.homeKey) else null
            // 曲が続く（同じジャンルのまま場面だけ移る）ときは、短調を明るく終わらせない。
            if (cadence != null) {
                land(chords, era.homeKey, cadence, if (wander) cadence.landing(era.homeKey) else era.homeKey.diatonicChords()[0])
            } else if (djBridgeTarget != null) {
                val (second, fifth) = leadingTo(djBridgeTarget)
                chords[BLOCK - 2] = second
                chords[BLOCK - 1] = fifth
            }

            val style = recipe.pickRhythm(random)
            val generated = PatternGenerator.generate(style, random, blockName(mutablePatterns.size))
            var pattern = generated
                .withBarCount(BLOCK)
                .withRhythmAt(BLOCK - 1, PatternGenerator.fill(generated, random))

            // 小節の途中で和音が変わるかどうかを、旋律より先に決めておく。
            // 旋律も同じ切り替えを見て書けるようにするため（下の generateBars）。
            // 進行そのものが途中で変わる小節には、それ以上足さない。
            val own = List(BLOCK) { bar ->
                val moves = dressed.changes[(from + bar) % dressed.changes.size]
                when {
                    cadence != null && bar == BLOCK - 2 -> cadence.approach(era.homeKey).drop(1)
                    djBridgeTarget != null && bar == BLOCK - 2 -> hangingOver(djBridgeTarget)
                    endsEra && bar == BLOCK - 1 -> emptyList()
                    // 終止の手前に、行き先を失う借用和音を残さない。
                    endsEra && bar == BLOCK - 3 -> moves.filterNot { Harmony.borrowed(it.chord, soundingKey) }
                    else -> moves
                }
            }
            val movements = if (endsEra) own else {
                // 頭の和音へ戻す動きは、次のブロックも同じところから始まるときだけ。
                val wraps = dressed.chords.size <= BLOCK && !changesProgressionNext
                val others = Harmony.substitutes(chords, chords[0].takeIf { wraps && !long }, soundingKey, recipe.substituteChance, random)
                pickMidBarMovements(chords, wraps, random).mapIndexed { bar, move ->
                    own[bar].ifEmpty { listOfNotNull(others[bar] ?: move) }
                }
            }
            movements.forEachIndexed { bar, moves -> pattern = pattern.withChangesAt(bar, moves) }
            pattern = recipe.arranged(pattern, section, random)

            val leads = MelodyGenerator.generateBars(
                chords = chords,
                key = soundingKey,
                random = random,
                density = recipe.melodyDensity,
                previous = previousLead,
                chordChanges = movements,
            )
            pattern = recipe.sung(pattern.withLeads(leads), section)
            // ジャンルが替わる前は、終止形または DJ 風のビルドアップでつなぐ。
            if (cadence != null && wander) {
                val rest = BLOCK - ENDING_BARS
                finale(pattern, era.homeKey, cadence, recipe).toList().forEachIndexed { i, bar ->
                    pattern = pattern.withGrid(rest + i, bar.gridAt(0))
                        .withLeadsAt(rest + i, bar.leadBars.first())
                }
            } else if (djBridgeTarget != null) {
                val rest = BLOCK - ENDING_BARS
                val (b1, b2) = djBridge(djBridgeTarget, own[rest])
                pattern = pattern
                    .withGrid(rest, b1.gridAt(0)).withLeadsAt(rest, b1.leadBars.first())
                    .withGrid(rest + 1, b2.gridAt(0)).withLeadsAt(rest + 1, b2.leadBars.first())
            }
            previousLead = leads.lastOrNull()

            val index = mutablePatterns.size
            mutablePatterns += pattern
            for (i in 0 until BLOCK) {
                mutableBars += Bar(patternIndex = index, chord = chords[i], patternBar = i)
            }
        }

        /**
         * [block] 番目のブロックを途中で切り上げて、曲を終わらせる [ENDING_BARS] 小節。
         * 聴きながらジャンルを変えるとき、断ち切らずに次へ渡すために使う。
         *
         * 1 小節目は [Cadence] のどれかで主和音へ向かい、2 小節目は頭で全員が 1 度だけ
         * 鳴らして伸ばす。続き（[BLOCK] 小節に足りないぶん）は空の小節で埋めてある。
         */
        fun ending(block: Int): PlaybackPlan {
            val key = soundingKeys[block]
            val cadence = pickCadence(key)
            val (going, held) = finale(mutablePatterns[block], key, cadence, recipes[block])
            val first = cadence.approach(key).first().chord
            val tonic = cadence.landing(key)
            return PlaybackPlan(
                listOf(going, held, Pattern("休み")),
                List(BLOCK) { Bar(patternIndex = it.coerceAtMost(ENDING_BARS), chord = if (it == 0) first else tonic, patternBar = 0) },
            )
        }

        /**
         * 手でジャンルを替えるとき、[ending] の代わりに、[to] の調で始まる次の曲へ拍を止めずに渡す [ENDING_BARS] 小節。
         * おまかせで替わるときの、DJ 風のつなぎと同じもの。続きは [ending] と同じく、空の小節で埋めてある。
         */
        fun bridge(to: MusicKey): PlaybackPlan {
            val (rising, dropping) = djBridge(to, hangingOver(to))
            val (second, fifth) = leadingTo(to)
            return PlaybackPlan(
                listOf(rising, dropping, Pattern("休み")),
                List(BLOCK) { Bar(patternIndex = it.coerceAtMost(ENDING_BARS), chord = if (it == 0) second else fifth, patternBar = 0) },
            )
        }

        /** [key] での終わり方を選ぶ。 */
        private fun pickCadence(key: MusicKey): Cadence =
            Cadence.choicesFor(key).filter { it != lastCadence }.random(random).also { lastCadence = it }

        /** [bars] のリズムと旋律の続きになる、[cadence] で曲を終わらせる 2 小節の打ち込み。 */
        private fun finale(bars: Pattern, key: MusicKey, cadence: Cadence, recipe: GenreRecipe): Pair<Pattern, Pattern> {
            val minor = Cadence.isMinor(key)
            val melody = cadence.melody?.let { if (minor) it.second else it.first }
                ?: key.diatonicChords().map { it.root }.let { scale -> List(4) { (scale[CADENCE_DOMINANT_DEGREE - it] - key.tonic).mod(12) } }
            val end = if (minor) cadence.last.second else cadence.last.first
            // 直前の旋律に近い高さの主音を、行き先の目安にする。
            val near = (0 until BLOCK).flatMap { bar -> List(STEPS_PER_BAR) { bars.leadAt(bar, it) } }.filter(Pattern::isNote)
                .let { if (it.isEmpty()) LEAD_MIDDLE else it.average().toInt() }
            val reach = melody + end + 0
            val home = (MelodyGenerator.LOWEST_MIDI - reach.min()..MelodyGenerator.HIGHEST_MIDI - reach.max())
                .filter { it.mod(12) == key.tonic.mod(12) }.minBy { abs(it - near) }
            // 2 拍ずつの旋律は、次の音の手前まで伸ばす。
            val each = STEPS_PER_BAR / melody.size
            val line = List(STEPS_PER_BAR) { step ->
                if (step % each == 0) home + melody[step / each] else if (each > 4 && step % each < each - 2) Pattern.TIE else Pattern.REST
            }
            val last = List(STEPS_PER_BAR) { if (it == 0) home + end else if (it < LAST_NOTE_STEPS) Pattern.TIE else Pattern.REST }

            val moves = cadence.approach(key)
            val rhythm = if (cadence.still) Pattern("終止").toggle(Voice.KICK.ordinal, 0)
            else PatternGenerator.fill(bars.at(0), random).copy(name = "終止", chords = emptyList())
            val going = rhythm.set(ROW_CHORD, 0, true).set(ROW_BASS, 0, true)
                .withChangesAt(0, moves.drop(1)).withLeads(listOf(line))
            var held = Pattern("終止").withLeads(listOf(last))
            for (row in listOf(Voice.KICK.ordinal, Voice.OPEN_HAT.ordinal, ROW_CHORD, ROW_BASS)) held = held.toggle(row, 0)
            return recipe.finished(going, held)
        }

        /** そのブロックのパターンに付ける、見分けが付けばいいだけの名前。 */
        private fun blockName(index: Int): String = "#${index + 1}"

        /**
         * ブロックの中の小節を、ときどき半分だけ差し替えるかどうかを決める。
         * 決めるだけで、パターン・旋律のどちらにもまだ触らない
         * （呼び出し側で両方に同じ決定を反映する。[MelodyGenerator.ChordChange]）。
         *
         * パターン側は「打ち込みにコードを置く」と同じ仕組み
         * （[Pattern.withChordAt]）にそのまま乗るので、鳴らす側は普段の
         * 打ち込みと区別せずに引ける。旋律側も同じ切り替えを見て、後半は
         * 差し替え先の和音の構成音に着地するので、コードと旋律が食い違って
         * ぶつかることはない。
         */
        private fun pickMidBarMovements(
            chords: List<Chord>,
            wraps: Boolean,
            random: Random,
        ): List<MelodyGenerator.ChordChange?> {
            val movements = MutableList<MelodyGenerator.ChordChange?>(BLOCK) { null }
            for (bar in 0 until BLOCK - 1) {
                val next = chords[bar + 1]
                if (chords[bar] == next) continue
                if (random.nextDouble() < MID_BAR_CHANCE) {
                    movements[bar] = MelodyGenerator.ChordChange(next, MID_BAR_STEPS.random(random))
                }
            }
            // 最後の小節だけは「次」が無い（次のブロックの頭は、乱数の並びを
            // 崩さずには先読みできない）。差し替え先はそのブロック最初の和音へ
            // 一度だけ戻す形にする。句の起がまた同じところから始まる感覚に近い。
            val last = BLOCK - 1
            if (wraps && chords[last] != chords[0] && random.nextDouble() < LAST_BAR_WRAP_CHANCE) {
                movements[last] = MelodyGenerator.ChordChange(chords[0], MID_BAR_STEPS.random(random))
            }
            return movements
        }

        /**
         * 転のときだけ、ある確率で [from] の近い調（属調・下属調・平行調）
         * へ寄り道する。外れたとき・寄り道先が無いときは [from] のまま。
         */
        private fun modulationKeyFor(from: MusicKey): MusicKey {
            if (random.nextDouble() >= MODULATION_CHANCE) return from
            val candidates = buildList {
                add(MusicKey((from.tonic + 7).mod(12), from.scale)) // 属調（5 度上）
                add(MusicKey((from.tonic + 5).mod(12), from.scale)) // 下属調（4 度上）
                when (from.scale) {
                    Scale.MAJOR -> add(MusicKey((from.tonic + 9).mod(12), Scale.NATURAL_MINOR)) // 平行短調
                    Scale.NATURAL_MINOR -> add(MusicKey((from.tonic + 3).mod(12), Scale.MAJOR)) // 平行長調
                    else -> Unit
                }
            }
            return candidates.random(random)
        }

        /**
         * 場面の最後の 2 小節を、[cadence] で [tonic] に着地する形に差し替える。
         * 1 小節目の途中で変わる和音は、呼び出し側で置く。
         *
         * 次のブロックから別のジャンル・調・テンポへ切り替わるので、進行が
         * 中途半端なところで断ち切られると、そこだけ曲が途切れたように聞こえる。
         * 7th・sus4 の色付けより後にここで上書きすることで、色付けの結果に
         * 関係なく必ずしっかり着地させる。
         */
        private fun land(chords: MutableList<Chord>, key: MusicKey, cadence: Cadence, tonic: Chord) {
            chords[chords.lastIndex] = tonic
            chords[chords.lastIndex - 1] = cadence.approach(key).first().chord
            // 主和音へ向かわない借用和音が手前に残っていると、行き先を失う。
            // ♭VI-♭VII のように借用が続くときは、つながっているぶんをまとめて戻す。
            for (bar in chords.lastIndex - 2 downTo 0) {
                if (!Harmony.borrowed(chords[bar], key)) break
                chords[bar] = Harmony.settled(chords[bar], key)
            }
        }

        /** テンポが近いジャンルがあれば、近親調＋BPM 近接で DJ 風につなぐ次の場面を決める。 */
        private fun planNextWanderEra(current: Era): Pair<Era, Boolean> {
            val curBpm = bpmOverride ?: current.bpm
            val others = Genre.entries.filter { it != current.genre }
            val near = nearby(others, scene, curBpm, random)
            if (near.isNotEmpty() && random.nextDouble() < DJ_CHANCE) {
                val (nextGenre, nextScene, bpmBand) = near.random(random)
                val nextBpm = bpmBand.random(random)
                val nextKey = harmonicKeyFor(current.key, random)
                return newEra(nextGenre, nextKey, nextScene, forcedBpm = nextBpm, alignKey = true) to true
            }
            return newEra(others.random(random), null, scene) to false
        }

        /** 次のジャンルへ拍を止めずに渡す 2 小節のビルドアップ＆ドロップ前ブレイク。 */
        private fun djBridge(toKey: MusicKey, bar1Moves: List<MelodyGenerator.ChordChange>): Pair<Pattern, Pattern> {
            // 1 小節目: キック 4 つ打ち＋8 分スネア（後半で強まる）、ベースは前半で抜く。
            var b1 = Pattern("つなぎ").withChangesAt(0, bar1Moves)
            for (s in listOf(0, 4, 8, 12)) {
                b1 = b1.set(Voice.KICK.ordinal, s, true).set(ROW_CHORD, s, true)
            }
            for (s in listOf(0, 4)) b1 = b1.set(ROW_BASS, s, true)
            for (s in 0 until STEPS_PER_BAR step 2) {
                b1 = b1.set(Voice.CLOSED_HAT.ordinal, s, true)
                    .set(Voice.SNARE.ordinal, s, true)
                    .withLevel(Voice.SNARE.ordinal, s, if (s < 8) Pattern.Level.GHOST else Pattern.Level.NORMAL)
            }

            // 2 小節目: スネア 8 分 → 3 拍目で 16 分ロール → 4 拍目でブレイク＋OH ピックアップ。
            var b2 = Pattern("つなぎ")
            for (s in listOf(0, 4)) b2 = b2.set(Voice.KICK.ordinal, s, true)
            for (s in listOf(0, 4, 8)) {
                b2 = b2.set(ROW_CHORD, s, true)
                    .withLevel(ROW_CHORD, s, if (s == 8) Pattern.Level.ACCENT else Pattern.Level.NORMAL)
            }
            for (s in listOf(0, 2, 4, 6)) b2 = b2.set(Voice.SNARE.ordinal, s, true)
            for (s in 8..11) {
                b2 = b2.set(Voice.SNARE.ordinal, s, true)
                    .withLevel(Voice.SNARE.ordinal, s, if (s >= 10) Pattern.Level.ACCENT else Pattern.Level.NORMAL)
            }
            b2 = b2.set(Voice.OPEN_HAT.ordinal, 14, true)

            // リード: 1 小節目で音階を上っていき、2 小節目の頭で張ってからブレイクで抜く。
            val scale = toKey.scale.intervals
            val fifth = (toKey.tonic + 7).mod(12)
            val rise = listOf(0, 2, 4, 6).map { idx ->
                val oct = idx / scale.size
                val pitch = toKey.tonic + scale[idx % scale.size] + oct * 12
                val base = MelodyGenerator.LOWEST_MIDI + (pitch - MelodyGenerator.LOWEST_MIDI).mod(12)
                (base + if (idx >= 4 && base + 12 <= MelodyGenerator.HIGHEST_MIDI) 12 else 0).coerceIn(
                    MelodyGenerator.LOWEST_MIDI, MelodyGenerator.HIGHEST_MIDI,
                )
            }.sorted()
            val lead1 = List(STEPS_PER_BAR) { s ->
                when (s % 4) {
                    0 -> rise[s / 4]
                    1, 2 -> Pattern.TIE
                    else -> Pattern.REST
                }
            }
            val peak = (MelodyGenerator.LOWEST_MIDI + (fifth - MelodyGenerator.LOWEST_MIDI).mod(12) + 12)
                .coerceAtMost(MelodyGenerator.HIGHEST_MIDI)
            val lead2 = List(STEPS_PER_BAR) { s ->
                when {
                    s == 0 -> peak
                    s in 1..6 -> Pattern.TIE
                    else -> Pattern.REST
                }
            }
            return b1.withLeads(listOf(lead1)) to b2.withLeads(listOf(lead2))
        }

        /** ジャンルと場面の位置に合わせて、4 ブロックの並び方を選ぶ。 */
        private fun pickPhraseForm(genre: Genre, firstPhrase: Boolean, finalPhrase: Boolean): PhraseForm {
            val roll = random.nextDouble()
            return when {
                finalPhrase -> if (roll < 0.60) PhraseForm.STANDARD else PhraseForm.DOUBLE_CHORUS
                genre == Genre.DANCE || genre == Genre.DIGITAL ->
                    if (roll < 0.60) PhraseForm.STANDARD else PhraseForm.DOUBLE_CHORUS
                genre == Genre.BALLAD -> if (firstPhrase) {
                    if (roll < 0.65) PhraseForm.STANDARD else PhraseForm.DOUBLE_CHORUS
                } else {
                    when {
                        roll < 0.40 -> PhraseForm.STANDARD
                        roll < 0.65 -> PhraseForm.DOUBLE_CHORUS
                        else -> PhraseForm.SLOW_BUILD
                    }
                }
                firstPhrase -> when {
                    roll < 0.45 -> PhraseForm.STANDARD
                    roll < 0.70 -> PhraseForm.CHORUS_FIRST
                    else -> PhraseForm.DOUBLE_CHORUS
                }
                else -> when {
                    roll < 0.35 -> PhraseForm.STANDARD
                    roll < 0.55 -> PhraseForm.CHORUS_FIRST
                    roll < 0.80 -> PhraseForm.DOUBLE_CHORUS
                    else -> PhraseForm.SLOW_BUILD
                }
            }
        }

        /** 新しい場面を用意する。null を渡した軸はここでおまかせに決める。 */
        /**
         * [recipe] の型から、[used] に無いものを 1 つ。全部使い切っていたら、いまの進行とサビ（[now]）以外から選び直す。
         * ほかのジャンルの型は借りない（借りるのは 1 曲に 1 つまでで、場面の始めに決めてある）。
         */
        private fun freshProgression(
            recipe: GenreRecipe,
            used: Set<ProgressionTemplate>,
            now: Set<ProgressionTemplate?>,
            fits: (ProgressionTemplate) -> Boolean = { true },
        ): ProgressionTemplate? {
            val choices = recipe.progressions.filter { !it.long && fits(it) }
            return choices.filter { it !in used }.ifEmpty { choices.filter { it !in now } }.randomOrNull(random)
        }

        private fun newEra(
            genre: Genre?,
            key: MusicKey?,
            scene: GameScene?,
            forcedBpm: Int? = null,
            alignKey: Boolean = key == null,
        ): Era {
            // 起点の場面は好きなものを選べるが、以降の場面転換は毎回すべておまかせ。
            // ずっと固定の軸を持たせると「移り変わる」にならないため。
            val resolvedGenre = genre ?: Genre.entries.random(random)
            val drawnKey = key ?: MusicKey(random.nextInt(12), KEY_SCALES.random(random))
            // 場面を持つジャンルは、選ばれていなければ 1 つ引く。
            val resolvedScene =
                if (resolvedGenre.scenes.isEmpty()) null else scene ?: resolvedGenre.scenes.random(random)
            val baseRecipe = SongEditor.recipeFor(resolvedGenre, resolvedScene, random)
            val recipe = if (resolvedGenre in HUM_GENRES && random.nextDouble() < HUM_CHANCE) {
                baseRecipe.copy(fmLead = ToneSynth.LeadVoice.VOCAL_HUM)
            } else {
                baseRecipe
            }
            // たまに、サビかそれ以外のどちらか片方だけ、ほかのジャンルの型を借りる。
            val guest = recipe.guest(random)
            val leads = guest != null && random.nextBoolean()
            val main = guest?.takeIf { leads } ?: recipe.pickProgression(random)
            // 転は別の型を選ぶ。候補が 1 つしか無いジャンルは仕方なく同じになる。
            val turn = guest?.takeIf { !leads && !main.long } ?: recipe.progressions.filter { it != main && !it.long }.randomOrNull(random) ?: main
            val drift = DRIFT_BLOCKS.random(random)
            val resolvedBpm = forcedBpm ?: recipe.pickBpm(random)
            val phraseSec = BLOCK * STEPS_PER_BAR * secondsPerStep(bpmOverride ?: resolvedBpm) * PHRASE_BLOCKS
            val singlePhrase = wander && phraseSec * 1.5 >= WANDER_SECONDS
            // 遅い曲は 90 秒に 1、2 句しか入らないので、B メロにも別の進行を付ける。2 ブロックで 1 周する型は、半分で切れるので選ばない。
            val bridge = if (main.long || phraseSec < SLOW_PHRASE_SECONDS) null
            else freshProgression(recipe, setOf(main, turn), setOf(main, turn)) { it.degrees.size <= BLOCK }
            return Era(
                resolvedGenre,
                // おまかせの調は、進行の中心の音で呼ぶ。選んだ調の名前は変えない（鳴る音は同じ）。
                if (alignKey) main.keyFor(drawnKey) else drawnKey,
                recipe,
                resolvedBpm,
                blocksLeft = drift,
                plannedBlocks = ((drift + PHRASE_BLOCKS - 1) / PHRASE_BLOCKS) * PHRASE_BLOCKS,
                mainProgression = main,
                turnProgression = turn,
                bridgeProgression = bridge,
                scene = resolvedScene,
                phraseForm = pickPhraseForm(resolvedGenre, firstPhrase = true, finalPhrase = singlePhrase),
            )
        }
    }
}
