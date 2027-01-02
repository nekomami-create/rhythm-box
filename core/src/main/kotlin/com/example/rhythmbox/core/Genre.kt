package com.example.rhythmbox.core

import kotlin.random.Random

/**
 * よく使われるコード進行の型。
 *
 * [degrees] は調の中での度数（0 = I）。[qualities] を指定した位置だけ、
 * 調のままの和音ではなくその種類に置き換える（丸サ進行の III7 など）。
 */
data class ProgressionTemplate(
    val name: String,
    val degrees: List<Int>,
    val qualities: List<ChordQuality?> = emptyList(),
    /**
     * この型が前提にしている音階。null なら曲の調のまま解決する。
     *
     * 度数は音階の中の位置なので、前提が違うと同じ番号でも別の和音になる。
     * たとえば 3 度は、ドリアンでは長三和音の IV、ナチュラルマイナーでは
     * 短三和音の iv。型ごとに持たせないと、静かに違う響きになってしまう。
     */
    val scale: Scale? = null,
    /** 小節の途中で変わる和音。1 拍ごとに変わる進行もここで表す。 */
    val passing: List<Passing> = emptyList(),
    /**
     * ルートを音階の音から半音いくつずらすか。[degrees] と対応し、無ければ 0。
     * 長調の ♭VI や ♯IV のように、音階に無い音から積む和音に使う。
     */
    val shifts: List<Int> = emptyList(),
    /** どの和音でも、ベースは主音から動かない（D/E のような分数コードになる）。 */
    val pedal: Boolean = false,
    /** 小節の頭の和音のベース。ルートからの半音で、null ならルートのまま。[degrees] と対応する。 */
    val basses: List<Int?> = emptyList(),
) {
    /** [bar] 小節目（0 始まり）の [step] から、[degree] 度の和音に変わる。[quality] が null なら音階どおりの響き。[bassOffset] はルートからの半音。 */
    data class Passing(
        val bar: Int,
        val step: Int,
        val degree: Int,
        val quality: ChordQuality? = null,
        val bassOffset: Int? = null,
        /** ルートを音階の音から半音いくつずらすか。[shifts] の、小節の途中ぶん。 */
        val shift: Int = 0,
    )

    /**
     * 2 ブロックに収まらない、長い型か（12 小節のブルース）。途中で切ると別の進行に
     * なってしまうので、ほかの型と混ぜず、曲全体をこの型の繰り返しで作る。
     */
    val long: Boolean get() = degrees.size > SongBuilder.BLOCK * 2

    /** [key] での実際の和音。1 小節に 1 つ（小節の頭のぶん）。 */
    fun chords(key: MusicKey): List<Chord> {
        val diatonic = keyFor(key).diatonicChords()
        return degrees.mapIndexed { index, degree ->
            val chord = diatonic[degree.coerceIn(diatonic.indices)]
            val quality = qualities.getOrNull(index)
            val root = (chord.root + (shifts.getOrNull(index) ?: 0)).mod(12)
            chord.copy(
                root = root,
                quality = quality ?: chord.quality,
                bass = basses.getOrNull(index)?.let { offset -> (root + offset).mod(12) },
            ).over(key)
        }
    }

    /** [pedal] なら、主音の上に載せる。 */
    private fun Chord.over(key: MusicKey): Chord {
        val tonic = keyFor(key).tonic.mod(12)
        return if (pedal && root.mod(12) != tonic) copy(bass = tonic) else this
    }

    /** [key] での、小節の途中で変わる和音。[degrees] と同じ数だけ、小節ごとに並ぶ。 */
    fun changes(key: MusicKey): List<List<MelodyGenerator.ChordChange>> {
        val diatonic = keyFor(key).diatonicChords()
        return degrees.indices.map { bar ->
            passing.filter { it.bar == bar }.sortedBy { it.step }
                .map {
                    val chord = diatonic[it.degree]
                    val root = (chord.root + it.shift).mod(12)
                    val built = chord.copy(
                        root = root,
                        quality = it.quality ?: chord.quality,
                        bass = it.bassOffset?.let { offset -> (root + offset).mod(12) },
                    ).over(key)
                    MelodyGenerator.ChordChange(built, it.step)
                }
        }
    }

    /**
     * この型を当てるときの調。使う音は曲の調と同じまま、中心の音だけを型に合わせる。
     *
     * 主音を残して音階を入れ替えると、ハ長調の曲にハ短調の和音が混ざる。
     * 同じ曲の中で型を替えるたびに調が飛んで聞こえるので、ハ長調の曲に短調の型を
     * 当てるときはイ短調で解決する。
     */
    fun keyFor(key: MusicKey): MusicKey =
        if (scale == null || scale == key.scale) key
        else MusicKey((key.tonic + key.scale.relativeMajorOffset - scale.relativeMajorOffset).mod(12), scale)

    /** [bars] 小節ぶんに敷き詰める（足りなければ繰り返し、多ければ切る）。 */
    fun fill(key: MusicKey, bars: Int): List<Chord> {
        if (bars <= 0) return emptyList()
        val base = chords(key)
        return List(bars) { base[it % base.size] }
    }

    companion object {
        /** I - V - vi - IV。ロックやポップスの定番。 */
        val POP_PUNK = ProgressionTemplate("I-V-vi-IV", listOf(0, 4, 5, 3), scale = Scale.MAJOR)

        /** 王道進行 IV - V - iii - vi。J-POP でいちばんよく聞く形。 */
        val ROYAL_ROAD = ProgressionTemplate("王道進行", listOf(3, 4, 2, 5), scale = Scale.MAJOR)

        /** 小室進行 vi - IV - V - I。 */
        val KOMURO = ProgressionTemplate("小室進行", listOf(5, 3, 4, 0), scale = Scale.MAJOR)

        /** カノン進行。8 小節で 1 周する。 */
        val CANON = ProgressionTemplate("カノン進行", listOf(0, 4, 5, 2, 3, 0, 3, 4), scale = Scale.MAJOR)

        /** 50 年代進行 I - vi - IV - V。バラードに合う。 */
        val FIFTIES = ProgressionTemplate("50年代進行", listOf(0, 5, 3, 4), scale = Scale.MAJOR)

        /**
         * 丸サ進行 IVM7 - III7 - vi7 - vi7。シティポップの手触り。
         * III7 は vi へ向かうセカンダリードミナント（V/vi）で、
         * ここが調の外へ一瞬だけ出る。この型の色はほぼこれで決まる。
         *
         * 長調の型なので音階を持たせてある（ほかの長調の型も同じ）。持たせないと、
         * 短調の曲に当てたときに DM7 - C7 - Fm7 のような別物になる（種類だけ
         * 強制して、土台の音階は曲のまま解決してしまうため）。
         */
        val CITY = ProgressionTemplate(
            "丸サ進行",
            listOf(3, 2, 5, 5),
            listOf(
                ChordQuality.MAJOR_SEVENTH,
                ChordQuality.SEVENTH,
                ChordQuality.MINOR_SEVENTH,
                ChordQuality.MINOR_SEVENTH,
            ),
            scale = Scale.MAJOR,
        )

        /** vi - IV - I - V。ダンス系でよく回す形。 */
        val DANCE_LOOP = ProgressionTemplate("vi-IV-I-V", listOf(5, 3, 0, 4), scale = Scale.MAJOR)

        // ゲーム音楽の進行。♭III / ♭VI / ♭VII はナチュラルマイナーの中の和音なので、
        // 調外のものを持ち込む必要はない。音階を切り替えるだけで出てくる。

        /** i - ♭VII - ♭VI - ♭VII。フィールドや街の、歩き続ける感じ。 */
        val GAME_FIELD = ProgressionTemplate(
            "i-♭VII-♭VI-♭VII",
            listOf(0, 6, 5, 6),
            scale = Scale.NATURAL_MINOR,
        )

        /** ♭VI - ♭VII - i。上がって着地する、戦闘曲の定番。 */
        val GAME_BOSS = ProgressionTemplate(
            "♭VI-♭VII-i",
            listOf(5, 6, 0, 0),
            scale = Scale.NATURAL_MINOR,
        )

        /** i - ♭VI - ♭III - ♭VII。落ちていく感じ。洞窟や夜。 */
        val GAME_DUNGEON = ProgressionTemplate(
            "i-♭VI-♭III-♭VII",
            listOf(0, 5, 2, 6),
            scale = Scale.NATURAL_MINOR,
        )

        /**
         * i - ♭III - IV - ♭VII。ドリアンなので 4 度が長三和音になり、
         * 暗いのに開けて聞こえる。冒険の出だしの音。
         */
        val GAME_QUEST = ProgressionTemplate(
            "i-♭III-IV-♭VII",
            listOf(0, 2, 3, 6),
            scale = Scale.DORIAN,
        )

        /**
         * I - ♭VII - IV - I。ミクソリディアンなので長調のまま ♭VII が入る。
         * 明るいのにどこか素朴で、街や村の音。
         */
        val GAME_TOWN = ProgressionTemplate(
            "I-♭VII-IV-I",
            listOf(0, 6, 3, 0),
            scale = Scale.MIXOLYDIAN,
        )

        /**
         * i - ♭II - ♭VII - i。フリジアンの ♭II が独特の緊張を作る。
         * 洞窟や地下の、落ち着かない感じ。
         */
        val GAME_CAVERN = ProgressionTemplate(
            "i-♭II-♭VII-i",
            listOf(0, 1, 6, 0),
            scale = Scale.PHRYGIAN,
        )

        /**
         * ii7 - V7 - IM7。ジャズ寄りの落ち着いた響き。
         * 丸サ進行と同じ理由で長調の型として持たせる。持たせないと
         * 短調の曲で主和音が長三和音（AM7）になってしまう。
         */
        val TWO_FIVE_ONE = ProgressionTemplate(
            "ツーファイブワン",
            listOf(1, 4, 0, 0),
            listOf(
                ChordQuality.MINOR_SEVENTH,
                ChordQuality.SEVENTH,
                ChordQuality.MAJOR_SEVENTH,
                ChordQuality.MAJOR_SEVENTH,
            ),
            scale = Scale.MAJOR,
        )

        /**
         * 短調のツーファイブワン iim7-5 - V7 - i。
         *
         * v は本来 短三和音だが、ここだけ長三和音（V7）にすると
         * 導音が立って、主和音への戻りがはっきりする。和声的短音階の
         * 使い方そのもの。短調のバラードやボス戦の芯になる。
         */
        val MINOR_TWO_FIVE = ProgressionTemplate(
            "短調のツーファイブワン",
            listOf(1, 4, 0, 0),
            listOf(
                ChordQuality.HALF_DIMINISHED,
                ChordQuality.SEVENTH,
                ChordQuality.MINOR,
                ChordQuality.MINOR,
            ),
            scale = Scale.NATURAL_MINOR,
        )

        /**
         * 循環進行 I - VI7 - ii7 - V7。
         *
         * VI7 は ii へ向かうセカンダリードミナント（V/ii）。本来の vi は
         * 短三和音なので、長三和音にした瞬間だけ調の外へ出て、次の ii へ
         * 強く落ちる。4 小節で頭に戻るので、いくらでも回せる。
         */
        val TURNAROUND = ProgressionTemplate(
            "循環進行",
            listOf(0, 5, 1, 4),
            listOf(
                null,
                ChordQuality.SEVENTH,
                ChordQuality.MINOR_SEVENTH,
                ChordQuality.SEVENTH,
            ),
            scale = Scale.MAJOR,
        )

        /**
         * i - ♭VII - ♭VI - V。下がっていって、最後の V だけが持ち上げる。
         *
         * 肝は V を長三和音（7th）にすること。ナチュラルマイナーのままだと
         * v は短三和音で、i へ落ちる力が出ない。ここだけ和声的短音階の
         * 導音を借りている。イ短調なら Am - G - F - E7。
         *
         * ハードロックやヴィジュアル系がいちばんよく使う形。下降と、
         * 最後に張り詰める V の組み合わせがそのまま曲の性格になる。
         */
        val ANDALUSIAN = ProgressionTemplate(
            "アンダルシア進行",
            listOf(0, 6, 5, 4),
            listOf(null, null, null, ChordQuality.SEVENTH),
            scale = Scale.NATURAL_MINOR,
        )

        /**
         * I - IV - II7 - V。II7 は V へ向かうセカンダリードミナント（V/V）。
         *
         * ii が長三和音になって、そのまま V へ落ちる。ロックやブルースで
         * 昔から使われている形で、7th を重ねなくても効く。
         */
        val DOUBLE_DOMINANT = ProgressionTemplate(
            "I-IV-II7-V",
            listOf(0, 3, 1, 4),
            listOf(null, null, ChordQuality.SEVENTH, null),
            scale = Scale.MAJOR,
        )

        // ここから下は、2020 年代のヒット曲でよく聞く形。

        /**
         * IV - V - III7 - vi。王道進行の iii を III7 に替えたもの。
         * vi へ落ちる力が強くなり、サビで畳み掛ける曲によく出てくる。
         */
        val ROYAL_ROAD_DOMINANT = ProgressionTemplate(
            "IV-V-III7-vi",
            listOf(3, 4, 2, 5),
            listOf(null, null, ChordQuality.SEVENTH, null),
            scale = Scale.MAJOR,
        )

        /**
         * IVM7 - III7 - vi7 - I7。丸サ進行の最後を I7 にして、頭の IV へ
         * 落ちるようにしたもの。丸サ進行より回り続ける感じが強い。
         */
        val CITY_LOOP = ProgressionTemplate(
            "IVM7-III7-vi7-I7",
            listOf(3, 2, 5, 0),
            listOf(
                ChordQuality.MAJOR_SEVENTH,
                ChordQuality.SEVENTH,
                ChordQuality.MINOR_SEVENTH,
                ChordQuality.SEVENTH,
            ),
            scale = Scale.MAJOR,
        )

        /**
         * IV - iv - iii - vi。同じ根音のまま長から短へ陰る。
         * iv は同主短調から借りた和音で、切ない所に置かれる。
         */
        val MINOR_SUBDOMINANT = ProgressionTemplate(
            "IV-iv-iii-vi",
            listOf(3, 3, 2, 5),
            listOf(null, ChordQuality.MINOR, null, null),
            scale = Scale.MAJOR,
        )

        /** vi - iii - IV - I。暗く始まって、開けて終わる。 */
        val RISING = ProgressionTemplate("vi-iii-IV-I", listOf(5, 2, 3, 0), scale = Scale.MAJOR)

        /** I - vi - ii - V。循環進行の VI7 を短三和音のままにした、柔らかいほう。 */
        val SOFT_TURNAROUND = ProgressionTemplate("I-vi-ii-V", listOf(0, 5, 1, 4), scale = Scale.MAJOR)

        /** vi - ii - iii - vi。主和音に一度も着地しない。速い曲で押し続けるとき。 */
        val RESTLESS = ProgressionTemplate("vi-ii-iii-vi", listOf(5, 1, 2, 5), scale = Scale.MAJOR)

        // ここから下は、小節の途中でも和音が変わる形。

        /** vi V - IV - V - I。1 小節目の裏で V を挟み、IV-V-I へ駆け抜ける形。 */
        val GET_WILD = ProgressionTemplate(
            "GW進行",
            listOf(5, 3, 4, 0),
            scale = Scale.MAJOR,
            passing = listOf(Passing(0, 8, 4)),
        )

        /**
         * i ♭VII - ♭VI v - iv v ♭VI ♭VII - i。
         * 2 拍ずつ下りてきて、3 小節目だけ 1 拍ずつ上がって帰る。
         */
        val YUKI_INTRO = ProgressionTemplate(
            "SG進行（前奏）",
            listOf(0, 5, 3, 0),
            scale = Scale.NATURAL_MINOR,
            passing = listOf(Passing(0, 8, 6), Passing(1, 8, 4), Passing(2, 4, 4), Passing(2, 8, 5), Passing(2, 12, 6)),
        )

        /** IV V - vi - IV V - I。同じ上がり方で、暗いほうと明るいほうへ着く。 */
        val YUKI_CHORUS = ProgressionTemplate(
            "SG進行（サビ）",
            listOf(3, 5, 3, 0),
            scale = Scale.MAJOR,
            passing = listOf(Passing(0, 8, 4), Passing(2, 8, 4)),
        )

        /**
         * ♭VI - ♭VII - ♭III - V - ♭VI - ♭VII - i - ♭VII。
         * V から i へ落ちると見せて ♭VI へ戻り、2 周目で i に着く。
         */
        val RUSTY_NAIL = ProgressionTemplate(
            "RN進行",
            listOf(5, 6, 2, 4, 5, 6, 0, 6),
            listOf(null, null, null, ChordQuality.MAJOR, null, null, null, null),
            scale = Scale.NATURAL_MINOR,
        )

        /**
         * iv7 - ♭VII - V - i。
         * 明るいほうへ開きそうな iv-♭VII から、V を挟んで i へ落ちる。
         */
        val HANA = ProgressionTemplate(
            "HN進行",
            listOf(3, 6, 4, 0),
            listOf(ChordQuality.MINOR_SEVENTH, null, ChordQuality.MAJOR, null),
            scale = Scale.NATURAL_MINOR,
        )

        /**
         * i7 isus2 - ♭VIIsus2 ♭VI - i7 isus2 - iv i。ベースは主音のまま動かない。
         * 上の和音だけが入れ替わり続け、張り詰めたままになる形。
         */
        val SEYMOUR_LOOP = ProgressionTemplate(
            "SB進行（ループ）",
            listOf(0, 6, 0, 3),
            listOf(ChordQuality.MINOR_SEVENTH, ChordQuality.SUS2, ChordQuality.MINOR_SEVENTH, null),
            scale = Scale.NATURAL_MINOR,
            passing = listOf(
                Passing(0, 8, 0, ChordQuality.SUS2), Passing(1, 8, 5), Passing(2, 8, 0, ChordQuality.SUS2), Passing(3, 8, 0),
            ),
            pedal = true,
        )

        /** i7 ♭VII - ♭VI6 ♭VI - iv v - ♭VI ♭VII。ベースが動きだして、頭の i へ駆け上がる展開の形。 */
        val SEYMOUR_BREAK = ProgressionTemplate(
            "SB進行（展開）",
            listOf(0, 5, 3, 5),
            listOf(ChordQuality.MINOR_SEVENTH, ChordQuality.SIXTH, null, null),
            scale = Scale.NATURAL_MINOR,
            passing = listOf(Passing(0, 8, 6), Passing(1, 8, 5), Passing(2, 8, 4), Passing(3, 8, 6)),
        )

        /** i - ♭VI - iv - V7。静かに沈んで、V7 だけが頭へ引き戻す形。 */
        val ANCIENTS_LOOP = ProgressionTemplate(
            "IU進行（ループ）",
            listOf(0, 5, 3, 4),
            listOf(null, null, null, ChordQuality.SEVENTH),
            scale = Scale.NATURAL_MINOR,
        )

        /**
         * i - V7 - ♭IIIM7 - I7 - iv - ♭III - ii - V7。展開の形。
         * ♭III で明るくなりかけ、I7 から iv へ落ちて、長いほうの 6 度を含む ii を通って帰る。
         */
        val ANCIENTS_BREAK = ProgressionTemplate(
            "IU進行（展開）",
            listOf(0, 4, 2, 0, 3, 2, 1, 4),
            listOf(
                null, ChordQuality.SEVENTH, ChordQuality.MAJOR_SEVENTH, ChordQuality.SEVENTH,
                null, null, ChordQuality.MINOR, ChordQuality.SEVENTH,
            ),
            scale = Scale.NATURAL_MINOR,
        )

        /** IV - V6 - vi - V6 - IV - V - iii III/♯V - vi V。分数コードの半音上行で切なさを出す導入の形。 */
        val PS_INTRO = ProgressionTemplate(
            "PS進行（前奏）",
            listOf(3, 4, 5, 4, 3, 4, 2, 5),
            listOf(null, ChordQuality.SIXTH, null, ChordQuality.SIXTH, null, null, null, null),
            scale = Scale.MAJOR,
            passing = listOf(Passing(6, 8, 2, ChordQuality.MAJOR, bassOffset = 4), Passing(7, 8, 4)),
        )

        /** IV - V - vi - IM7。前へ進みながら、終わりを IM7 で柔らかく受ける形。 */
        val PS_A = ProgressionTemplate(
            "PS進行（Aメロ）",
            listOf(3, 4, 5, 0),
            listOf(null, null, null, ChordQuality.MAJOR_SEVENTH),
            scale = Scale.MAJOR,
        )

        /** ii7 - iii7 - IV - V - ii7 - iii7 - IV V - iii7。順次上行を繰り返して、最後に iii7 へ抜ける形。 */
        val PS_B = ProgressionTemplate(
            "PS進行（Bメロ）",
            listOf(1, 2, 3, 4, 1, 2, 3, 2),
            listOf(
                ChordQuality.MINOR_SEVENTH, ChordQuality.MINOR_SEVENTH, null, null,
                ChordQuality.MINOR_SEVENTH, ChordQuality.MINOR_SEVENTH, null, ChordQuality.MINOR_SEVENTH,
            ),
            scale = Scale.MAJOR,
            passing = listOf(Passing(6, 8, 4)),
        )

        /** vi V - IV I - IV I - viiø III7。平行短調の響きからセカンダリードミナントで引き戻す形。 */
        val LM_A = ProgressionTemplate(
            "LM進行（Aメロ）",
            listOf(5, 3, 3, 6),
            listOf(null, null, null, ChordQuality.HALF_DIMINISHED),
            scale = Scale.MAJOR,
            passing = listOf(
                Passing(0, 8, 4),
                Passing(1, 8, 0),
                Passing(2, 8, 0),
                Passing(3, 8, 2, ChordQuality.SEVENTH),
            ),
        )

        /** ii7 vi - V I - ii7 IV - V I。順次進行で高まりながら主和音へ着地する形。 */
        val LM_B = ProgressionTemplate(
            "LM進行（Bメロ）",
            listOf(1, 4, 1, 4),
            listOf(ChordQuality.MINOR_SEVENTH, null, ChordQuality.MINOR_SEVENTH, null),
            scale = Scale.MAJOR,
            passing = listOf(
                Passing(0, 8, 5),
                Passing(1, 8, 0),
                Passing(2, 8, 3),
                Passing(3, 8, 0),
            ),
        )

        /** IV I - V vi - IV I - V III7 - IV I - viiø III7 vi - ii vi - IV V I。8 小節で大きくうねる長調の形。 */
        val LM_CHORUS = ProgressionTemplate(
            "LM進行（サビ）",
            listOf(3, 4, 3, 4, 3, 6, 1, 3),
            listOf(null, null, null, null, null, ChordQuality.HALF_DIMINISHED, null, null),
            scale = Scale.MAJOR,
            passing = listOf(
                Passing(0, 8, 0),
                Passing(1, 8, 5),
                Passing(2, 8, 0),
                Passing(3, 8, 2, ChordQuality.SEVENTH),
                Passing(4, 8, 0),
                Passing(5, 4, 2, ChordQuality.SEVENTH),
                Passing(5, 8, 5),
                Passing(6, 8, 5),
                Passing(7, 4, 4),
                Passing(7, 8, 0),
            ),
        )

        /** vi IV - V I - IV I - V I。平行短調の頭から明るい IV - V - I の往復へ開く形。 */
        val LM_C = ProgressionTemplate(
            "LM進行（Cメロ）",
            listOf(5, 4, 3, 4),
            scale = Scale.MAJOR,
            passing = listOf(
                Passing(0, 8, 3),
                Passing(1, 8, 0),
                Passing(2, 8, 0),
                Passing(3, 8, 0),
            ),
        )

        /** i ♭VII - i ♭VII - iv - ♭VII。短調の 2 度下との往復から iv を挟む反復の形。 */
        val SL_INTRO = ProgressionTemplate(
            "SL進行（前奏）",
            listOf(0, 0, 3, 6),
            scale = Scale.NATURAL_MINOR,
            passing = listOf(Passing(0, 8, 6), Passing(1, 8, 6)),
        )

        /** i - ♭VII - i - iv - ♭III - ♭VII - ♭VI - ♭VII。自然短音階のまま 8 小節かけて往復する形。 */
        val SL_VERSE = ProgressionTemplate(
            "SL進行（展開）",
            listOf(0, 6, 0, 3, 2, 6, 5, 6),
            scale = Scale.NATURAL_MINOR,
        )

        /** i7 - ♭VIM7 - ♭VII - ♭IIIM7 ♭VII。メジャー 7th の浮遊感を残して回り続ける形。 */
        val SL_LOOP = ProgressionTemplate(
            "SL進行（ループ）",
            listOf(0, 5, 6, 2),
            listOf(ChordQuality.MINOR_SEVENTH, ChordQuality.MAJOR_SEVENTH, null, ChordQuality.MAJOR_SEVENTH),
            scale = Scale.NATURAL_MINOR,
            passing = listOf(Passing(3, 8, 6)),
        )

        /**
         * iv7 - ♭VII7 - ♭IIIM7 - ♭VIM7 - iiø - V7 - i - i。
         * 5 度ずつ下り続けて、8 小節かけて短調へ着く。
         */
        val AUTUMN_LEAVES = ProgressionTemplate(
            "枯葉進行",
            listOf(3, 6, 2, 5, 1, 4, 0, 0),
            listOf(
                ChordQuality.MINOR_SEVENTH, ChordQuality.SEVENTH, ChordQuality.MAJOR_SEVENTH, ChordQuality.MAJOR_SEVENTH,
                ChordQuality.HALF_DIMINISHED, ChordQuality.SEVENTH, null, null,
            ),
            scale = Scale.NATURAL_MINOR,
        )

        /** ♭VI - ♭VII - I。短調から借りた 2 つで助走して、長調で開ける。 */
        val FANFARE = ProgressionTemplate(
            "♭VI-♭VII-I",
            listOf(5, 6, 0, 0),
            listOf(ChordQuality.MAJOR, ChordQuality.MAJOR, null, null),
            scale = Scale.MAJOR,
            shifts = listOf(-1, -1, 0, 0),
        )

        /** IV - ♯IVdim - V - vi。ベースが半音ずつ上がって、vi まで押し上げる。 */
        val CHROMATIC_RISE = ProgressionTemplate(
            "IV-♯IVdim-V-vi",
            listOf(3, 3, 4, 5),
            listOf(null, ChordQuality.DIMINISHED, null, null),
            scale = Scale.MAJOR,
            shifts = listOf(0, 1, 0, 0),
        )

        /** I - III - IV - iv。明るく持ち上げてから、最後の iv で陰る。 */
        val MAJOR_TO_MINOR = ProgressionTemplate(
            "I-III-IV-iv",
            listOf(0, 2, 3, 3),
            listOf(null, ChordQuality.MAJOR, null, ChordQuality.MINOR),
            scale = Scale.MAJOR,
        )

        /** IVM7 - iii7 - ii7 - IM7。階段を 1 段ずつ下りる。 */
        val STAIRS = ProgressionTemplate(
            "IVM7-iii7-ii7-IM7",
            listOf(3, 2, 1, 0),
            listOf(
                ChordQuality.MAJOR_SEVENTH, ChordQuality.MINOR_SEVENTH, ChordQuality.MINOR_SEVENTH, ChordQuality.MAJOR_SEVENTH,
            ),
            scale = Scale.MAJOR,
        )

        /**
         * 12 小節のブルース。I7・IV7・V7 だけで一周する。
         * どの和音も 7th のまま落ち着くので、行き先を待つ和音としては扱わない（[long]）。
         */
        val BLUES = ProgressionTemplate(
            "ブルース進行",
            listOf(0, 3, 0, 0, 3, 3, 0, 0, 4, 3, 0, 4),
            List(12) { ChordQuality.SEVENTH },
            scale = Scale.MAJOR,
        )

        /**
         * I Iaug - I6 I7 - IV iv - I V。真ん中の 1 音だけが半音ずつ上がり（ソ・ソ♯・ラ・シ♭）、
         * IV へ抜けて、iv で陰ってから帰る。
         */
        val CLICHE = ProgressionTemplate(
            "クリシェ進行",
            listOf(0, 0, 3, 0),
            listOf(null, ChordQuality.SIXTH, null, null),
            scale = Scale.MAJOR,
            passing = listOf(
                Passing(0, 8, 0, ChordQuality.AUGMENTED),
                Passing(1, 8, 0, ChordQuality.SEVENTH),
                Passing(2, 8, 3, ChordQuality.MINOR),
                Passing(3, 8, 4),
            ),
        )

        /** i7 - IV7。解決せずに 2 つを行き来する。明るい IV を持つドリアンの響き。 */
        val GROOVE = ProgressionTemplate(
            "i7-IV7",
            listOf(0, 3, 0, 3),
            listOf(ChordQuality.MINOR_SEVENTH, ChordQuality.SEVENTH, ChordQuality.MINOR_SEVENTH, ChordQuality.SEVENTH),
            scale = Scale.DORIAN,
        )

        /** vi - IV - I - ii iii IV V。最後の小節だけ、1 拍ずつ駆け上がって頭へ戻る。 */
        val CLIMB = ProgressionTemplate(
            "vi-IV-I-ii-iii-IV-V",
            listOf(5, 3, 0, 1),
            scale = Scale.MAJOR,
            passing = listOf(Passing(3, 4, 2), Passing(3, 8, 3), Passing(3, 12, 4)),
        )

        /** I - V - vi - IV iii ii V。最後の小節だけ、1 拍ずつ下りてから V で折り返す。 */
        val DESCENT = ProgressionTemplate(
            "I-V-vi-IV-iii-ii-V",
            listOf(0, 4, 5, 3),
            scale = Scale.MAJOR,
            passing = listOf(Passing(3, 4, 2), Passing(3, 8, 1), Passing(3, 12, 4)),
        )

        /** リディアンの F - G/F。ベースは動かず、上の和音だけが浮き上がる。 */
        val LYDIAN_FLOAT = ProgressionTemplate("リディアン進行", listOf(0, 1, 0, 1), scale = Scale.LYDIAN, pedal = true)

        /** I V/3 - vi I/5 - IV I/3 - ii7 V。ベースが音階を 1 段ずつ下りる。 */
        val WALK_DOWN = ProgressionTemplate(
            "下りるベース進行",
            listOf(0, 5, 3, 1),
            listOf(null, null, null, ChordQuality.MINOR_SEVENTH),
            scale = Scale.MAJOR,
            passing = listOf(
                Passing(0, 8, 4, bassOffset = 4),
                Passing(1, 8, 0, bassOffset = 7),
                Passing(2, 8, 0, bassOffset = 4),
                Passing(3, 8, 4),
            ),
        )

        /** I - ♭III - IV - ♭VI。全部を長三和音で動かす、明るいとも暗いとも言えない形。 */
        val RAW_ROCK = ProgressionTemplate(
            "I-♭III-IV-♭VI",
            listOf(0, 2, 3, 5),
            listOf(null, ChordQuality.MAJOR, null, ChordQuality.MAJOR),
            scale = Scale.MAJOR,
            shifts = listOf(0, -1, 0, -1),
        )

        /** i - iv - ♭II - V7。♭II（ナポリの和音）で急に陰る。 */
        val NEAPOLITAN = ProgressionTemplate(
            "ナポリ進行",
            listOf(0, 3, 1, 4),
            listOf(null, null, ChordQuality.MAJOR, ChordQuality.SEVENTH),
            scale = Scale.NATURAL_MINOR,
            shifts = listOf(0, 0, -1, 0),
        )

        /** IVM7 - ♭VII7 - IM7 - vi7。V を通らずに、横から主和音へ帰る。 */
        val BACKDOOR = ProgressionTemplate(
            "バックドア進行",
            listOf(3, 6, 0, 5),
            listOf(
                ChordQuality.MAJOR_SEVENTH, ChordQuality.SEVENTH, ChordQuality.MAJOR_SEVENTH, ChordQuality.MINOR_SEVENTH,
            ),
            scale = Scale.MAJOR,
            shifts = listOf(0, -1, 0, 0),
        )

        /** IVM7 - ♯ivm7-5 VII7 - iii7 VI7 - ii7 V7。ツーファイブを続けて、1 段ずつ下りる。 */
        val FALLING_TWO_FIVES = ProgressionTemplate(
            "下りるツーファイブ進行",
            listOf(3, 3, 2, 1),
            listOf(
                ChordQuality.MAJOR_SEVENTH, ChordQuality.HALF_DIMINISHED, ChordQuality.MINOR_SEVENTH, ChordQuality.MINOR_SEVENTH,
            ),
            scale = Scale.MAJOR,
            shifts = listOf(0, 1, 0, 0),
            passing = listOf(
                Passing(1, 8, 6, ChordQuality.SEVENTH),
                Passing(2, 8, 5, ChordQuality.SEVENTH),
                Passing(3, 8, 4, ChordQuality.SEVENTH),
            ),
        )

        /** I - ♯Idim - ii7 - V7。I と ii のすき間を半音で埋める。 */
        val RETRO = ProgressionTemplate(
            "I-♯Idim-ii7-V7",
            listOf(0, 0, 1, 4),
            listOf(null, ChordQuality.DIMINISHED, ChordQuality.MINOR_SEVENTH, ChordQuality.SEVENTH),
            scale = Scale.MAJOR,
            shifts = listOf(0, 1, 0, 0),
        )

        /**
         * 五音音階（ドレミソラ）の音だけで積んだ和音。3 度の代わりに 2 度を使って、ひらけた響きにする。
         * 音階を五音にしてあるので、旋律も同じ 5 音で動く。
         */
        val CHINESE_FESTIVAL = ProgressionTemplate(
            "中華風進行（祭り）",
            listOf(0, 1, 5, 4),
            listOf(null, ChordQuality.SUS2, ChordQuality.MINOR_SEVENTH, ChordQuality.SUS2),
            scale = Scale.MAJOR_PENTATONIC,
        )

        /** i7 - ♭VIadd9 - ♭VIIsus4 ♭VII - v7。同じ 5 音の旋律を、短調の側から支える。 */
        val CHINESE_LANDSCAPE = ProgressionTemplate(
            "中華風進行（山水）",
            listOf(0, 5, 6, 4),
            listOf(ChordQuality.MINOR_SEVENTH, ChordQuality.ADD_NINTH, ChordQuality.SUS4, ChordQuality.MINOR_SEVENTH),
            scale = Scale.MINOR_PENTATONIC,
            passing = listOf(Passing(2, 8, 6)),
        )

        /** V で始まり、ベースだけが 3 度まで上がって i へ入る。最後も V/3 で、頭へ戻る。 */
        val NM_INTRO = ProgressionTemplate(
            "NM進行（前奏）",
            listOf(4, 0, 5, 4),
            listOf(ChordQuality.MAJOR, null, ChordQuality.MAJOR_SEVENTH, ChordQuality.MAJOR),
            scale = Scale.NATURAL_MINOR,
            basses = listOf(null, null, null, 4),
            passing = listOf(
                Passing(0, 8, 4, ChordQuality.MAJOR, 2),
                Passing(0, 12, 4, ChordQuality.MAJOR, 4),
                Passing(1, 8, 4, ChordQuality.MINOR, 3),
                Passing(2, 8, 3, ChordQuality.MAJOR, 4),
            ),
        )

        /** i ♭VII - ♭VI ♯viidim - i - iv7 ivdim7 - i - ♭VI ♭VII - iv V7 - i。減和音で 2 度、i へ引き戻す。 */
        val NM_A = ProgressionTemplate(
            "NM進行（Aメロ）",
            listOf(0, 5, 0, 3, 0, 5, 3, 0),
            listOf(null, null, null, ChordQuality.MINOR_SEVENTH),
            scale = Scale.NATURAL_MINOR,
            passing = listOf(
                Passing(0, 8, 6),
                Passing(1, 8, 6, ChordQuality.DIMINISHED, shift = 1),
                Passing(3, 8, 3, ChordQuality.DIMINISHED_SEVENTH),
                Passing(5, 8, 6),
                Passing(6, 8, 4, ChordQuality.SEVENTH),
            ),
        )

        /** i - i/7 - ♭VI - IV/V V - i i/7 - iv7 - V7 - i ♭VII。ベースが下りて、V の上で待つ。 */
        val NM_BREAK = ProgressionTemplate(
            "NM進行（展開）",
            listOf(0, 0, 5, 3, 0, 3, 4, 0),
            listOf(null, null, null, ChordQuality.MAJOR, null, ChordQuality.MINOR_SEVENTH, ChordQuality.SEVENTH, null),
            scale = Scale.NATURAL_MINOR,
            basses = listOf(null, 10, null, 2),
            passing = listOf(
                Passing(3, 8, 4, ChordQuality.MAJOR),
                Passing(4, 8, 0, bassOffset = 10),
                Passing(7, 8, 6),
            ),
        )

        /** ♭VI - v - iv7 - ♭III - ♭VI - ♭VII - iv ivdim7 - i。1 段ずつ下りて、もう一度上がる。 */
        val NM_STRINGS = ProgressionTemplate(
            "NM進行（間奏）",
            listOf(5, 4, 3, 2, 5, 6, 3, 0),
            listOf(null, null, ChordQuality.MINOR_SEVENTH),
            scale = Scale.NATURAL_MINOR,
            passing = listOf(Passing(6, 8, 3, ChordQuality.DIMINISHED_SEVENTH)),
        )
    }
}

/** 旋律の詰め込み具合。 */
enum class MelodyDensity { SPARSE, NORMAL, BUSY, VOCALOID }

/**
 * 当てはめる中身。ジャンルそのものからも、ゲームの場面からも作れる。
 *
 * ジャンルと場面で同じ形にしておくと、当てはめる側はどちらから来たかを
 * 気にせず済む。
 */
data class GenreRecipe(
    val bpmRange: IntRange,
    val rhythms: List<RhythmStyle>,
    val progressions: List<ProgressionTemplate>,
    val melodyDensity: MelodyDensity,
    /** チップ音源で鳴らすか。 */
    val chip: Boolean,
    /** チップで鳴らすときのリードの音色。 */
    val leadVoice: ToneSynth.LeadVoice = ToneSynth.LeadVoice.PULSE_25,
    /**
     * 三和音を 7th に色付けする濃さ。0 で足さない。
     *
     * ジャンルによって正解が違う。ロックやチップ音源は三和音の素っ気なさが
     * 芯なので 0 のまま、シティポップは 7th が付いていないほうが物足りない。
     */
    val seventhChance: Double = 0.0,
    /** ドミナントの後半を裏コードにする割合（[Harmony.substitutes]）。 */
    val substituteChance: Double = 0.0,
    /** ベースの動き方。 */
    val bassStyle: BassStyle = BassStyle.ROOT,
    /** FM 音源で鳴らすときのリードの音色。 */
    val fmLead: ToneSynth.LeadVoice = ToneSynth.LeadVoice.FM_EPIANO,
    /** 専用の音と弾き方があるジャンルなら、その音。リズムも専用の弾き方にする（[RockBand]・[EdmBand]・[DigitalBand]・[PopBand]・[CityBand]・[VocaloidBand]・[DanmakuBand]・[BalladBand]）。 */
    val band: SoundSet? = null,
    /** サビだけ、調を何半音上げるか。 */
    val lift: Int = 0,
    /** 1 曲のうちに、ほかのジャンルの型が 1 つ混ざる割合（[guest]）。 */
    val guestChance: Double = GUEST_CHANCE,
) {
    /** [set] で鳴らすときの、このジャンルに合うリードの音色。 */
    fun leadFor(set: SoundSet): ToneSynth.LeadVoice = when (set) {
        SoundSet.FM, SoundSet.STRINGS, SoundSet.POP, SoundSet.CITY, SoundSet.BALLAD, SoundSet.VOCALOID, SoundSet.DANMAKU -> fmLead
        SoundSet.GUITAR, SoundSet.HEAVY -> ToneSynth.LeadVoice.ROCK_GUITAR
        SoundSet.EDM, SoundSet.DIGITAL -> ToneSynth.LeadVoice.EDM_LEAD
        SoundSet.CHORUS, SoundSet.CHOIR -> ToneSynth.LeadVoice.VOCAL_HUM
        SoundSet.NORMAL -> ToneSynth.LeadVoice.SQUARE
        SoundSet.CHIP -> leadVoice
    }

    /** 音を選んでいないときに、このジャンルを鳴らす音。 */
    val soundSet: SoundSet get() = if (chip) SoundSet.CHIP else band ?: Song.DEFAULT_SOUND

    val drumKit: DrumKit
        get() = when {
            chip -> DrumKit.CHIP
            band == null -> DrumKit.NORMAL
            band.synth -> DrumKit.EDM
            else -> DrumKit.LIVE
        }

    /** [set] の音は、このジャンルの弾き方に合っているか。 */
    fun fits(set: SoundSet): Boolean = band != null && (band == set || band.guitar && set.guitar)

    /** 専用の弾き方があるジャンルなら、[pattern] のリズムを [section] の弾き方にする。ほかのジャンルでは、そのまま。 */
    fun arranged(pattern: Pattern, section: SongBuilder.Section, random: Random): Pattern = when (band) {
        null -> pattern
        SoundSet.EDM -> EdmBand.arrange(pattern, section)
        SoundSet.DIGITAL -> DigitalBand.arrange(pattern, section, random)
        SoundSet.POP -> PopBand.arrange(pattern, section, random)
        SoundSet.CITY -> CityBand.arrange(pattern, section, random)
        SoundSet.VOCALOID -> VocaloidBand.arrange(pattern, section, random)
        SoundSet.DANMAKU -> DanmakuBand.arrange(pattern, section, random)
        SoundSet.BALLAD -> BalladBand.arrange(pattern, section, random)
        else -> RockBand.arrange(pattern, section, hard = band == SoundSet.HEAVY, random = random)
    }

    /** [arranged] の、メロディのほう。 */
    fun sung(pattern: Pattern, section: SongBuilder.Section): Pattern =
        when (band) {
            SoundSet.EDM -> EdmBand.sing(pattern, section)
            SoundSet.POP -> PopBand.sing(pattern)
            SoundSet.CITY -> CityBand.sing(pattern)
            SoundSet.VOCALOID -> VocaloidBand.sing(pattern)
            SoundSet.DANMAKU -> DanmakuBand.sing(pattern)
            SoundSet.BALLAD -> BalladBand.sing(pattern, section)
            else -> pattern
        }

    /** 曲を終わらせる 2 小節を、専用の弾き方にする。 */
    fun finished(going: Pattern, held: Pattern): Pair<Pattern, Pattern> = when (band) {
        null -> going to held
        SoundSet.EDM, SoundSet.DIGITAL -> EdmBand.finish(going, held)
        SoundSet.POP -> PopBand.finish(going, held)
        SoundSet.CITY -> CityBand.finish(going, held)
        SoundSet.VOCALOID -> VocaloidBand.finish(going, held)
        SoundSet.DANMAKU -> DanmakuBand.finish(going, held)
        SoundSet.BALLAD -> BalladBand.finish(going, held)
        else -> RockBand.finish(going, held)
    }

    fun pickBpm(random: Random = Random.Default): Int =
        bpmRange.first + random.nextInt(bpmRange.last - bpmRange.first + 1)

    fun pickRhythm(random: Random = Random.Default): RhythmStyle = rhythms.random(random)

    fun pickProgression(random: Random = Random.Default): ProgressionTemplate =
        progressions.random(random)

    /**
     * たまに、ほかのジャンルの型を 1 つ借りる。借りないときは null。
     *
     * 1 曲に 1 つまで。サビもそれ以外も借りものにすると、そのジャンルに聞こえなくなる。
     * 曲全体を作り替えてしまう長い型（ブルース）は借りない。
     */
    fun guest(random: Random = Random.Default): ProgressionTemplate? =
        if (random.nextDouble() >= guestChance) null
        else EVERY_PROGRESSION.filter { it !in progressions && !it.long }.randomOrNull(random)

    companion object {
        /** [guestChance] のふだんの値。 */
        const val GUEST_CHANCE = 0.15

        /** どれかのジャンルか場面で使っている、全部の型。 */
        private val EVERY_PROGRESSION: List<ProgressionTemplate> by lazy {
            (Genre.entries.flatMap { it.progressions } + GameScene.entries.flatMap { it.recipe().progressions }).distinct()
        }
    }
}

/**
 * ゲーム音楽の場面。
 *
 * ゲーム音楽は 1 つの型ではなく、場面ごとに速さも明暗もまるで違う。
 * ジャンルを 5 つに割るとほかのジャンルと並びが釣り合わないので、
 * 「ゲーム」の中の選択肢として持たせている。
 */
enum class GameScene(
    val label: String,
    val description: String,
    private val bpmRange: IntRange,
    private val progressions: List<ProgressionTemplate>,
    private val melodyDensity: MelodyDensity,
    private val leadVoice: ToneSynth.LeadVoice,
    private val chip: Boolean = true,
    private val band: SoundSet? = null,
    private val fmLead: ToneSynth.LeadVoice = ToneSynth.LeadVoice.FM_EPIANO,
    private val rhythms: List<RhythmStyle> = listOf(RhythmStyle.CHIP_DRIVE),
    private val seventhChance: Double = 0.0,
    private val bassStyle: BassStyle = BassStyle.FIFTH,
) {
    TITLE(
        "タイトル",
        "堂々と。長調で開ける",
        104..124,
        listOf(ProgressionTemplate.CANON, ProgressionTemplate.POP_PUNK, ProgressionTemplate.FANFARE),
        MelodyDensity.NORMAL,
        // 丸い矩形波。飾らずに旋律を出す。
        ToneSynth.LeadVoice.PULSE_50,
    ),
    FIELD(
        "フィールド",
        "速め。歩き続ける進行",
        142..162,
        listOf(
            ProgressionTemplate.GAME_FIELD,
            ProgressionTemplate.GAME_QUEST,
            ProgressionTemplate.LYDIAN_FLOAT,
            ProgressionTemplate.NM_INTRO,
            ProgressionTemplate.NM_A,
            ProgressionTemplate.NM_BREAK,
            ProgressionTemplate.NM_STRINGS,
            ProgressionTemplate.CHINESE_LANDSCAPE,
        ),
        MelodyDensity.BUSY,
        ToneSynth.LeadVoice.PULSE_25,
    ),
    TOWN(
        "街",
        "のんびり。明るいのに素朴",
        108..126,
        listOf(
            ProgressionTemplate.GAME_TOWN,
            ProgressionTemplate.FIFTIES,
            ProgressionTemplate.WALK_DOWN,
            ProgressionTemplate.RETRO,
            ProgressionTemplate.CHINESE_FESTIVAL,
        ),
        MelodyDensity.NORMAL,
        // いちばん細いパルス。素朴で軽い音になる。
        ToneSynth.LeadVoice.PULSE_12,
    ),
    DUNGEON(
        "ダンジョン",
        "遅め。暗く落ちていく",
        92..112,
        listOf(
            ProgressionTemplate.GAME_DUNGEON,
            ProgressionTemplate.GAME_CAVERN,
            ProgressionTemplate.ANCIENTS_LOOP,
            ProgressionTemplate.ANCIENTS_BREAK,
        ),
        MelodyDensity.SPARSE,
        ToneSynth.LeadVoice.PULSE_50,
    ),
    BOSS(
        "ボス戦",
        "かなり速い。緊張した進行",
        168..186,
        listOf(
            ProgressionTemplate.GAME_BOSS,
            ProgressionTemplate.GAME_CAVERN,
            // 導音が立つので、戦闘曲の張り詰めた感じが出る。
            ProgressionTemplate.MINOR_TWO_FIVE,
            ProgressionTemplate.SEYMOUR_LOOP,
            ProgressionTemplate.SEYMOUR_BREAK,
            ProgressionTemplate.NEAPOLITAN,
        ),
        MelodyDensity.BUSY,
        ToneSynth.LeadVoice.PULSE_25,
    ),
    DANMAKU(
        "弾幕",
        "ブラスと高速ピアノが駆け抜ける",
        164..184,
        listOf(
            ProgressionTemplate.ANDALUSIAN,
            ProgressionTemplate.GAME_BOSS,
            ProgressionTemplate.MINOR_TWO_FIVE,
            ProgressionTemplate.DOUBLE_DOMINANT,
            ProgressionTemplate.TURNAROUND,
            ProgressionTemplate.YUKI_INTRO,
            ProgressionTemplate.SEYMOUR_LOOP,
            ProgressionTemplate.SEYMOUR_BREAK,
        ),
        MelodyDensity.BUSY,
        ToneSynth.LeadVoice.FM_BRASS,
        chip = false,
        band = SoundSet.DANMAKU,
        fmLead = ToneSynth.LeadVoice.FM_BRASS,
        rhythms = listOf(RhythmStyle.HARD_ROCK),
        seventhChance = 0.25,
        bassStyle = BassStyle.WALK,
    ),
    ;

    fun recipe(): GenreRecipe = GenreRecipe(
        bpmRange = bpmRange,
        rhythms = rhythms,
        progressions = progressions,
        melodyDensity = melodyDensity,
        chip = chip,
        leadVoice = leadVoice,
        seventhChance = seventhChance,
        bassStyle = bassStyle,
        fmLead = fmLead,
        band = band,
    )
}

/**
 * ジャンルのプリセット。
 *
 * ジャンルらしさはドラムだけでは出ないので、テンポ・リズムの型・
 * コード進行・旋律の密度をまとめて持たせている。
 */
enum class Genre(
    val label: String,
    val description: String,
    val bpmRange: IntRange,
    val rhythms: List<RhythmStyle>,
    val progressions: List<ProgressionTemplate>,
    val melodyDensity: MelodyDensity,
    /**
     * チップ音源で鳴らすジャンルか。
     * 立てておくと、当てたときに音色とドラムもチップのものに切り替わる。
     */
    val chip: Boolean = false,
    /**
     * 場面の選択肢。空でなければ、当てはめる前にどれかを選ぶ。
     * ゲーム音楽は場面ごとに速さも明暗もまるで違うので、1 つには畳めない。
     */
    val scenes: List<GameScene> = emptyList(),
    /** 三和音を 7th に色付けする濃さ。0 で足さない。 */
    val seventhChance: Double = 0.0,
    /** ベースの動き方。 */
    val bassStyle: BassStyle = BassStyle.ROOT,
) {
    ROCK(
        "ロック",
        "8ビート・速め。I-V-vi-IV 系",
        132..152,
        listOf(RhythmStyle.EIGHT_BEAT),
        listOf(
            ProgressionTemplate.POP_PUNK,
            ProgressionTemplate.KOMURO,
            ProgressionTemplate.RISING,
            // II7 から V へ落ちる形は、ロックでは 7th を重ねなくても効く。
            ProgressionTemplate.DOUBLE_DOMINANT,
            ProgressionTemplate.GET_WILD,
            ProgressionTemplate.CLIMB,
            ProgressionTemplate.RUSTY_NAIL,
            ProgressionTemplate.FANFARE,
            ProgressionTemplate.MAJOR_TO_MINOR,
            ProgressionTemplate.BLUES,
            ProgressionTemplate.SEYMOUR_BREAK,
            ProgressionTemplate.ANCIENTS_BREAK,
            ProgressionTemplate.PS_INTRO,
            ProgressionTemplate.PS_A,
            ProgressionTemplate.PS_B,
            ProgressionTemplate.RAW_ROCK,
        ),
        MelodyDensity.NORMAL,
        // ギターの下で、ルートを 8 分で弾き続ける。
        bassStyle = BassStyle.ROOT,
    ),
    HARD_ROCK(
        "ハードロック",
        "速い8ビート・短調で押す",
        150..176,
        listOf(RhythmStyle.HARD_ROCK),
        // どれも短調。i から下がって最後に持ち上げる形が芯になる。
        // ♭VI-♭VII-i と i-♭VII-♭VI-♭VII は、名前のとおり度数の型なので
        // ゲーム音楽と共用しているだけで、ハードロックの定番でもある。
        listOf(
            ProgressionTemplate.ANDALUSIAN,
            ProgressionTemplate.GAME_FIELD,
            ProgressionTemplate.GAME_BOSS,
            ProgressionTemplate.MINOR_TWO_FIVE,
            ProgressionTemplate.YUKI_INTRO,
            ProgressionTemplate.RUSTY_NAIL,
            ProgressionTemplate.BLUES,
            ProgressionTemplate.SEYMOUR_LOOP,
            ProgressionTemplate.SEYMOUR_BREAK,
            ProgressionTemplate.ANCIENTS_LOOP,
        ),
        MelodyDensity.NORMAL,
        // 7th は足さない。角が取れて、歪んだギターで押す感じが消える。
        // ベースもルートを押し続ける。5 度で動かすと軽くなってしまう。
        bassStyle = BassStyle.ROOT,
    ),
    JPOP(
        "J-POP",
        "4 つ打ちに、切れのよいギターと動くベース",
        112..142,
        listOf(RhythmStyle.EIGHT_BEAT),
        listOf(
            ProgressionTemplate.ROYAL_ROAD,
            ProgressionTemplate.KOMURO,
            ProgressionTemplate.CANON,
            ProgressionTemplate.TURNAROUND,
            ProgressionTemplate.ROYAL_ROAD_DOMINANT,
            ProgressionTemplate.CITY_LOOP,
            ProgressionTemplate.MINOR_SUBDOMINANT,
            ProgressionTemplate.RISING,
            ProgressionTemplate.GET_WILD,
            ProgressionTemplate.YUKI_INTRO,
            ProgressionTemplate.YUKI_CHORUS,
            ProgressionTemplate.CLIMB,
            ProgressionTemplate.DESCENT,
            ProgressionTemplate.RUSTY_NAIL,
            ProgressionTemplate.HANA,
            ProgressionTemplate.CHROMATIC_RISE,
            ProgressionTemplate.SEYMOUR_BREAK,
            ProgressionTemplate.ANCIENTS_LOOP,
            ProgressionTemplate.ANCIENTS_BREAK,
            ProgressionTemplate.PS_INTRO,
            ProgressionTemplate.PS_A,
            ProgressionTemplate.PS_B,
            ProgressionTemplate.LM_A,
            ProgressionTemplate.LM_B,
            ProgressionTemplate.LM_CHORUS,
            ProgressionTemplate.LM_C,
            ProgressionTemplate.SL_INTRO,
            ProgressionTemplate.SL_VERSE,
            ProgressionTemplate.SL_LOOP,
        ),
        MelodyDensity.NORMAL,
        seventhChance = 0.25,
        bassStyle = BassStyle.WALK,
    ),
    BALLAD(
        "バラード",
        "ピアノから始まり、ベースと生ドラム・ストリングスが広がる",
        62..80,
        listOf(RhythmStyle.EIGHT_BEAT),
        listOf(
            ProgressionTemplate.FIFTIES,
            ProgressionTemplate.CANON,
            ProgressionTemplate.MINOR_SUBDOMINANT,
            ProgressionTemplate.SOFT_TURNAROUND,
            // 短調のツーファイブ。ゆっくりだと導音の効き目がよく見える。
            ProgressionTemplate.MINOR_TWO_FIVE,
            ProgressionTemplate.DESCENT,
            ProgressionTemplate.AUTUMN_LEAVES,
            ProgressionTemplate.ANCIENTS_LOOP,
            ProgressionTemplate.ANCIENTS_BREAK,
            ProgressionTemplate.MAJOR_TO_MINOR,
            ProgressionTemplate.CLICHE,
            ProgressionTemplate.LM_A,
            ProgressionTemplate.LM_B,
            ProgressionTemplate.LM_CHORUS,
            ProgressionTemplate.LM_C,
            ProgressionTemplate.WALK_DOWN,
            ProgressionTemplate.NEAPOLITAN,
            ProgressionTemplate.NM_INTRO,
            ProgressionTemplate.NM_A,
            ProgressionTemplate.NM_BREAK,
            ProgressionTemplate.NM_STRINGS,
            ProgressionTemplate.CHINESE_LANDSCAPE,
        ),
        MelodyDensity.SPARSE,
        seventhChance = 0.45,
        bassStyle = BassStyle.WALK,
    ),
    CITY_POP(
        "シティポップ",
        "カッティングギターと跳ねるベース、エレピ",
        96..116,
        listOf(RhythmStyle.BREAKBEAT, RhythmStyle.HIPHOP),
        listOf(
            ProgressionTemplate.CITY,
            ProgressionTemplate.CITY_LOOP,
            ProgressionTemplate.SOFT_TURNAROUND,
            ProgressionTemplate.TWO_FIVE_ONE,
            ProgressionTemplate.TURNAROUND,
            ProgressionTemplate.HANA,
            ProgressionTemplate.AUTUMN_LEAVES,
            ProgressionTemplate.STAIRS,
            ProgressionTemplate.GROOVE,
            ProgressionTemplate.ANCIENTS_BREAK,
            ProgressionTemplate.BACKDOOR,
            ProgressionTemplate.FALLING_TWO_FIVES,
        ),
        MelodyDensity.BUSY,
        seventhChance = 0.7,
        bassStyle = BassStyle.WALK,
    ),
    DANCE(
        "EDM",
        "静かに溜めて、一気に落とす",
        122..130,
        listOf(RhythmStyle.FOUR_ON_FLOOR),
        listOf(
            ProgressionTemplate.DANCE_LOOP,
            ProgressionTemplate.KOMURO,
            ProgressionTemplate.FIFTIES,
            ProgressionTemplate.CITY_LOOP,
            ProgressionTemplate.GET_WILD,
            ProgressionTemplate.STAIRS,
            ProgressionTemplate.GROOVE,
            ProgressionTemplate.SEYMOUR_LOOP,
            ProgressionTemplate.SEYMOUR_BREAK,
            ProgressionTemplate.ANCIENTS_LOOP,
            ProgressionTemplate.SL_INTRO,
            ProgressionTemplate.SL_VERSE,
            ProgressionTemplate.SL_LOOP,
            ProgressionTemplate.LYDIAN_FLOAT,
        ),
        MelodyDensity.NORMAL,
        seventhChance = 0.15,
    ),
    DIGITAL(
        "打ち込み",
        "きらめく音と 16 分のベース・速い",
        150..172,
        listOf(RhythmStyle.DIGITAL),
        listOf(
            ProgressionTemplate.DANCE_LOOP,
            ProgressionTemplate.ROYAL_ROAD,
            ProgressionTemplate.ROYAL_ROAD_DOMINANT,
            ProgressionTemplate.KOMURO,
            // サビで持ち上げる形。長調の型に混ぜると、明暗の落差が付く。
            ProgressionTemplate.GAME_BOSS,
            ProgressionTemplate.GET_WILD,
            ProgressionTemplate.YUKI_INTRO,
            ProgressionTemplate.YUKI_CHORUS,
            ProgressionTemplate.CLIMB,
            ProgressionTemplate.FANFARE,
            ProgressionTemplate.SEYMOUR_LOOP,
            ProgressionTemplate.SEYMOUR_BREAK,
            ProgressionTemplate.ANCIENTS_LOOP,
            ProgressionTemplate.PS_A,
            ProgressionTemplate.PS_B,
            ProgressionTemplate.SL_INTRO,
            ProgressionTemplate.SL_VERSE,
            ProgressionTemplate.SL_LOOP,
            ProgressionTemplate.CHINESE_FESTIVAL,
        ),
        MelodyDensity.BUSY,
        // 少しだけ色を付ける。素の三和音だと、速さのわりに平たく聞こえる。
        seventhChance = 0.30,
        // ルートだけを刻み、1 オクターブの跳ね上がり（[DigitalBand]）で動かす。
        bassStyle = BassStyle.ROOT,
    ),
    GAME(
        "ゲーム",
        "チップ音源。場面を選べます",
        92..186,
        listOf(RhythmStyle.CHIP_DRIVE),
        listOf(ProgressionTemplate.GAME_FIELD, ProgressionTemplate.GAME_QUEST),
        MelodyDensity.BUSY,
        chip = true,
        scenes = GameScene.entries,
        bassStyle = BassStyle.FIFTH,
    ),
    VOCALOID(
        "ボカロ",
        "シンセボイスと歪んだギター、跳ねるピアノと生ドラム",
        158..185,
        listOf(RhythmStyle.DIGITAL, RhythmStyle.HARD_ROCK),
        listOf(
            // 循環進行はセカンダリードミナントで回り続ける定番。
            ProgressionTemplate.TURNAROUND,
            // i-♭VII-♭VI-V の下降は、ボカロ・ヴィジュアル系が好む劇的な短調。
            ProgressionTemplate.ANDALUSIAN,
            ProgressionTemplate.DOUBLE_DOMINANT,
            ProgressionTemplate.KOMURO,
            ProgressionTemplate.ROYAL_ROAD_DOMINANT,
            ProgressionTemplate.RESTLESS,
            ProgressionTemplate.YUKI_INTRO,
            ProgressionTemplate.CLIMB,
            ProgressionTemplate.DESCENT,
            ProgressionTemplate.HANA,
            ProgressionTemplate.AUTUMN_LEAVES,
            ProgressionTemplate.CHROMATIC_RISE,
            ProgressionTemplate.SEYMOUR_LOOP,
            ProgressionTemplate.SEYMOUR_BREAK,
            ProgressionTemplate.ANCIENTS_LOOP,
            ProgressionTemplate.ANCIENTS_BREAK,
            ProgressionTemplate.PS_INTRO,
            ProgressionTemplate.PS_A,
            ProgressionTemplate.PS_B,
            ProgressionTemplate.LM_A,
            ProgressionTemplate.LM_B,
            ProgressionTemplate.LM_CHORUS,
            ProgressionTemplate.LM_C,
            ProgressionTemplate.SL_INTRO,
            ProgressionTemplate.SL_VERSE,
            ProgressionTemplate.SL_LOOP,
        ),
        MelodyDensity.VOCALOID,
        // 素の三和音だと速さに音の情報量が追いつかない。色を付けて密度を出す。
        seventhChance = 0.35,
        // ルート弾きっぱなしだと走り続ける感じが出ない。動き続けるベースで押す。
        bassStyle = BassStyle.WALK,
    );

    /** 場面を選ばなかったときの中身。 */
    fun recipe(): GenreRecipe = GenreRecipe(
        bpmRange = bpmRange,
        rhythms = rhythms,
        progressions = progressions,
        melodyDensity = melodyDensity,
        chip = chip,
        seventhChance = seventhChance,
        // 半音で滑る大人びた響きなので、コードに色を付けるジャンルにだけ。
        substituteChance = when (this) {
            CITY_POP -> 0.4
            // 裏コードに替えられない進行が多いので、高めにして、出る回数をほかと揃える。
            BALLAD -> 0.3
            VOCALOID, DANCE -> 0.2
            JPOP -> 0.15
            else -> 0.0
        },
        bassStyle = bassStyle,
        // 押しの強いジャンルは、伸びるブラス。ほかはエレピ。ベルは、高さの違う音が混じって旋律がぼやける。
        fmLead = when (this) {
            ROCK, HARD_ROCK, DANCE, DIGITAL -> ToneSynth.LeadVoice.FM_BRASS
            VOCALOID -> ToneSynth.LeadVoice.VOCAL_SYNTH
            else -> ToneSynth.LeadVoice.FM_EPIANO
        },
        band = when (this) {
            ROCK -> SoundSet.GUITAR
            HARD_ROCK -> SoundSet.HEAVY
            DANCE -> SoundSet.EDM
            DIGITAL -> SoundSet.DIGITAL
            JPOP -> SoundSet.POP
            CITY_POP -> SoundSet.CITY
            VOCALOID -> SoundSet.VOCALOID
            BALLAD -> SoundSet.BALLAD
            else -> null
        },
        // 打ち込みは短 3 度、ボカロは全音上げて、サビで一気に開ける。
        lift = when (this) {
            DIGITAL -> 3
            VOCALOID -> 2
            else -> 0
        },
    )

    fun pickBpm(random: Random = Random.Default): Int =
        bpmRange.first + random.nextInt(bpmRange.last - bpmRange.first + 1)

    fun pickRhythm(random: Random = Random.Default): RhythmStyle = rhythms.random(random)

    fun pickProgression(random: Random = Random.Default): ProgressionTemplate =
        progressions.random(random)
}
