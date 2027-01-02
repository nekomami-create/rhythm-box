package com.example.rhythmbox.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tanh

/**
 * コード / ベース / リード用の音程を持つ音づくり。
 *
 * ドラムと違って音の高さも長さも決まらないため、波形を作り置きせず
 * 倍音を足し合わせながらその場で鳴らす（加算合成）。
 * サイン波はテーブル引き + 線形補間で求める。
 */
object ToneSynth {

    /** 倍音 1 本ぶんの指定。[harmonic] は基音の何倍か。 */
    data class Partial(val harmonic: Int, val gain: Float)

    /**
     * 波形の作り方。
     *
     * [Additive] は倍音を足し合わせる従来の方式。それ以外は波形を直接作る。
     *
     * 足し合わせでチップ音源のパルス波を出すことはできない。倍音ごとの位相を
     * 持てないので、どのデューティ比を指定しても 50%（ただの矩形波）になってしまう。
     * 実測でも、12.5% を狙って倍音を 16 本足しても波形が上にいる割合は 50% のまま。
     * 直接作れば正確なうえ、正弦テーブルを 6 回引くより軽い。
     */
    sealed interface Waveform {
        /** 1 音あたりの音量の補正。直接作る波形は倍音の山が高く、そのままだと大きい。 */
        val levelTrim: Float

        /** 倍音を足し合わせる（今までの音）。 */
        data object Additive : Waveform {
            override val levelTrim = 1.0f
        }

        /**
         * パルス波。[duty] は 1 周期のうち上にいる割合。
         * 0.5 で矩形波、細くするほど鼻にかかった音になる。
         */
        data class Pulse(val duty: Float) : Waveform {
            override val levelTrim = 0.55f
        }

        /**
         * ファミコンの三角波。4 bit・16 段の階段になっている。
         * 段差の濁りがあの音の芯なので、なめらかに均さずそのまま出す。
         */
        data object ChipTriangle : Waveform {
            override val levelTrim = 0.75f
        }

        /**
         * LFSR（線形帰還シフトレジスタ）のノイズ。
         * [shortPeriod] を立てると 93 段で 1 周し、音程のある金属質な音になる。
         */
        data class Noise(val shortPeriod: Boolean = false) : Waveform {
            override val levelTrim = 0.45f
        }

        /**
         * 歪ませたノコギリ波。エレキギターのオーバードライブ/ディストーションの
         * ような、倍音の多い荒れた音。[drive] が大きいほど歪みが深くなる
         * （[distort] 参照）。歪みで音圧が上がるので、素通しの波形より控えめに
         * 音量を落としてある。
         */
        data class Distortion(val drive: Float = 6f) : Waveform {
            override val levelTrim = 0.5f
        }

        /**
         * 1 音を丸ごと、その場で計算する音（FM 音源・弦・ギター）。音量の動きも音色が持っているので、
         * [Timbre] の立ち上がりや減衰は目安でしかない。[stretch] は「音の伸び」の倍率。
         */
        sealed interface Live : Waveform {
            val stretch: Double
            override val levelTrim get() = 1.0f

            /** 音色の通し番号（FM 音源、弦、ギターの順）。 */
            val patch: Int

            fun stretched(factor: Double): Live
        }

        /** FM 音源（[FmVoice]）。 */
        data class Fm(
            val sound: FmSound,
            val knobs: FmKnobs = sound.knobs,
            override val stretch: Double = 1.0,
        ) : Live {
            override val patch get() = sound.ordinal
            override fun stretched(factor: Double) = copy(stretch = factor)
        }

        /** はじく弦（[StringVoice]）。 */
        data class Strings(
            val sound: StringSound,
            val knobs: StringKnobs = sound.knobs,
            override val stretch: Double = 1.0,
        ) : Live {
            override val patch get() = FmSound.entries.size + sound.ordinal
            override fun stretched(factor: Double) = copy(stretch = factor)
        }

        /** 歪んだギターと、一緒に弾くベース（[GuitarVoice]）。[bass] は、ベースの元になる FM 音源のつまみ。 */
        data class Guitar(
            val sound: GuitarSound,
            val bass: FmKnobs = FmSound.BASS.knobs,
            val knobs: GuitarKnobs = sound.knobs,
            override val stretch: Double = 1.0,
        ) : Live {
            override val patch get() = FmSound.entries.size + StringSound.entries.size + sound.ordinal
            override fun stretched(factor: Double) = copy(stretch = factor)
        }

        /** EDM の重ねたノコギリ波（[EdmVoice]）。[pluck] は、弱く弾いたときの、はじく音のつまみ。 */
        data class Edm(
            val sound: EdmSound,
            val knobs: EdmKnobs = sound.knobs,
            val pluck: EdmKnobs = EdmSound.PLUCK.knobs,
            override val stretch: Double = 1.0,
        ) : Live {
            override val patch get() = FmSound.entries.size + StringSound.entries.size + GuitarSound.entries.size + sound.ordinal
            override fun stretched(factor: Double) = copy(stretch = factor)
        }

        /** 弓で弾くストリングス（[BowedVoice]）。 */
        data class Bowed(override val stretch: Double = 1.0) : Live {
            override val patch get() = FmSound.entries.size + StringSound.entries.size + GuitarSound.entries.size + EdmSound.entries.size
            override fun stretched(factor: Double) = copy(stretch = factor)
        }

        /** 人の声・コーラス（[VocalVoice]）。 */
        data class Vocal(val sound: VocalSound, override val stretch: Double = 1.0) : Live {
            override val patch get() = FmSound.entries.size + StringSound.entries.size + GuitarSound.entries.size + EdmSound.entries.size + 1 + sound.ordinal
            override fun stretched(factor: Double) = copy(stretch = factor)
        }
    }

    /**
     * 1/60 秒ごとに音を動かす設定。
     *
     * チップ音源の「動き」はほぼ全部ここから来ている。実機は 1 フレーム
     * （1/60 秒）ごとに音程やパルス幅を書き換えていて、その速さが
     * そのまま音色の一部になっている。テンポには連動しない。
     */
    data class Modulation(
        /** 音の高さを揺らす速さ（Hz）。0 なら揺らさない。 */
        val vibratoHz: Double = 0.0,
        /** 揺らす幅（半音）。 */
        val vibratoDepth: Double = 0.0,
        /** 揺らし始めるまでの間（秒）。出だしから揺れると不自然に聞こえる。 */
        val vibratoDelay: Double = 0.0,
        /** パルス幅を順に切り替える表。空なら固定。 */
        val dutyTable: List<Float> = emptyList(),
        /** 表を 1 つ進める間隔（1/60 秒を 1 とする）。 */
        val dutyTicks: Int = 8,
    ) {
        /** 何かしら動かすものがあるか。無ければ再生側は変調の計算ごと飛ばす。 */
        val active: Boolean
            get() = (vibratoHz > 0.0 && vibratoDepth > 0.0) || dutyTable.isNotEmpty()
    }

    /**
     * 音色の設定。時間の単位は秒。
     * [sustain] は減衰後に保つ音量の割合、[gain] は 1 音あたりの音量。
     */
    data class Timbre(
        val partials: List<Partial>,
        val attack: Double,
        val decay: Double,
        val sustain: Float,
        val release: Double,
        val gain: Float,
        /** 音の長さの上限（ステップ数）。コードは小節いっぱい伸ばす。 */
        val maxGateSteps: Int,
        /** 波形の作り方。既定は今までの加算合成なので、既存の音は変わらない。 */
        val wave: Waveform = Waveform.Additive,
        /** 発音中に音を動かす設定。既定は何も動かさない。 */
        val modulation: Modulation = Modulation(),
    )

    private val CHORD = Timbre(
        // ドローバーオルガン風に、整数倍の倍音を薄く重ねる。
        partials = listOf(
            Partial(1, 1.0f),
            Partial(2, 0.5f),
            Partial(3, 0.26f),
            Partial(4, 0.16f),
            Partial(8, 0.09f),
        ),
        attack = 0.020,
        decay = 0.30,
        sustain = 0.78f,
        release = 0.34,
        gain = 0.21f, // 3〜4 音を同時に鳴らすので 1 音は控えめに
        maxGateSteps = STEPS_PER_BAR,
    )

    private val BASS = Timbre(
        partials = listOf(
            Partial(1, 1.0f),
            Partial(2, 0.42f),
            Partial(3, 0.18f),
            Partial(4, 0.07f),
        ),
        attack = 0.005,
        decay = 0.26,
        sustain = 0.55f,
        release = 0.09,
        gain = 0.55f,
        maxGateSteps = 4,
    )

    private val LEAD = Timbre(
        // 奇数倍音だけを使って矩形波寄りの音にする。
        partials = listOf(
            Partial(1, 1.0f),
            Partial(3, 0.33f),
            Partial(5, 0.20f),
            Partial(7, 0.13f),
        ),
        attack = 0.008,
        decay = 0.18,
        sustain = 0.62f,
        release = 0.13,
        gain = 0.34f,
        maxGateSteps = 4,
    )

    /**
     * 「音の伸び」つまみを反映した音色。
     *
     * [hold] は 0〜1 で、[DEFAULT_HOLD]（0.5）が元の音。
     * 小さくすると減衰が速くて短く切れる音（プラック）、
     * 大きくすると減衰が遅くて伸び続ける音（パッド）になる。
     */
    fun Timbre.withHold(hold: Float): Timbre {
        if (abs(hold - DEFAULT_HOLD) < 1e-3f) return this
        // 0 で 1/4 倍、0.5 で等倍、1 で 4 倍。
        val factor = 4.0.pow(2.0 * hold.coerceIn(0f, 1f) - 1.0)
        return copy(
            decay = decay * factor,
            release = release * factor,
            // 減衰後に残る音量。上げすぎるとオルガンのように鳴りっぱなしになる。
            sustain = (sustain * factor).toFloat().coerceIn(0f, 0.95f),
            // 次の音が無いときに切る長さも一緒に伸ばす。
            maxGateSteps = (maxGateSteps * factor).roundToInt().coerceIn(1, STEPS_PER_BAR),
            wave = if (wave is Waveform.Live) wave.stretched(factor) else wave,
        )
    }

    /** つまみの真ん中。ここが今までの音。 */
    const val DEFAULT_HOLD = 0.5f

    /**
     * 「揺れ」つまみを反映した音色。[amount] は 0〜1 で、0 が揺らさない（既定）。
     *
     * 深さを半音より大きくすると、揺れではなく音痴に聞こえる。
     */
    fun Timbre.withVibrato(amount: Float): Timbre {
        val level = amount.coerceIn(0f, 1f)
        if (level <= 0f) return this
        return copy(
            modulation = modulation.copy(
                vibratoDepth = MAX_VIBRATO_DEPTH * level,
                vibratoHz = VIBRATO_HZ,
                vibratoDelay = VIBRATO_DELAY,
            ),
        )
    }

    /** 揺れの上限（半音）。 */
    private const val MAX_VIBRATO_DEPTH = 0.18

    /** 揺れの速さ（Hz）と、掛かり始めるまでの間（秒）。 */
    private const val VIBRATO_HZ = 4.5
    private const val VIBRATO_DELAY = 0.12

    /** 揺れが最大の幅になるまでの時間（秒）。いきなり最大だと不自然。 */
    private const val VIBRATO_RAMP = 0.18

    /**
     * リードの音色。
     *
     * 倍音の組み合わせで音の芯が決まり、包絡線の伸び縮みで弾き方の感じが決まる。
     * 同じ倍音でも、すぐ減衰すれば弾いた音、長く残ればふくらむ音に聞こえる。
     */
    @kotlinx.serialization.Serializable
    enum class LeadVoice(
        val label: String,
        internal val partials: List<Partial>,
        /** 立ち上がりの遅さ。1.0 で基準どおり。 */
        internal val attackScale: Double = 1.0,
        /** 減衰の遅さ。 */
        internal val decayScale: Double = 1.0,
        /** 減衰後に残る音量の割合。 */
        internal val sustainScale: Float = 1.0f,
        /** 波形の作り方。チップ音色だけがここを使う。 */
        internal val wave: Waveform = Waveform.Additive,
        /** 発音中に音を動かす設定。 */
        internal val modulation: Modulation = Modulation(),
    ) {
        // FM 音源の音。倍音の並びは、FM 音源を鳴らせないときの代わり。
        FM_BELL(
            "FM ベル",
            listOf(Partial(1, 1.0f), Partial(3, 0.45f), Partial(6, 0.30f), Partial(9, 0.14f)),
            wave = Waveform.Fm(FmSound.BELL),
        ),
        FM_BRASS(
            "FM ブラス",
            listOf(Partial(1, 1.0f), Partial(2, 0.7f), Partial(3, 0.5f), Partial(4, 0.3f), Partial(5, 0.18f)),
            wave = Waveform.Fm(FmSound.BRASS),
        ),
        FM_EPIANO(
            "FM エレピ",
            listOf(Partial(1, 1.0f), Partial(2, 0.22f), Partial(3, 0.08f)),
            wave = Waveform.Fm(FmSound.EPIANO),
        ),

        // 弦の音。倍音の並びは、弦の音を鳴らせないときの代わり。
        STRING_GUITAR(
            "弦 ギター",
            listOf(Partial(1, 1.0f), Partial(2, 0.6f), Partial(3, 0.4f), Partial(4, 0.2f), Partial(5, 0.1f)),
            wave = Waveform.Strings(StringSound.GUITAR),
        ),
        STRING_KOTO(
            "弦 琴",
            listOf(Partial(1, 1.0f), Partial(2, 0.8f), Partial(3, 0.6f), Partial(4, 0.4f), Partial(5, 0.3f)),
            wave = Waveform.Strings(StringSound.KOTO),
        ),
        STRING_HARP(
            "弦 ハープ",
            listOf(Partial(1, 1.0f), Partial(2, 0.3f), Partial(3, 0.1f)),
            wave = Waveform.Strings(StringSound.HARP),
        ),

        // 歪んだギター。倍音の並びは、鳴らせないときの代わり。
        ROCK_GUITAR(
            "ロックギター",
            listOf(Partial(1, 1.0f), Partial(2, 0.7f), Partial(3, 0.6f), Partial(4, 0.45f), Partial(5, 0.35f)),
            wave = Waveform.Guitar(GuitarSound.LEAD),
        ),

        // EDM の音。倍音の並びは、鳴らせないときの代わり。
        EDM_LEAD(
            "EDM リード",
            listOf(Partial(1, 1.0f), Partial(2, 0.50f), Partial(3, 0.33f), Partial(4, 0.25f), Partial(5, 0.20f)),
            wave = Waveform.Edm(EdmSound.LEAD),
        ),
        EDM_PLUCK(
            "EDM プラック",
            listOf(Partial(1, 1.0f), Partial(2, 0.40f), Partial(3, 0.20f), Partial(4, 0.10f)),
            wave = Waveform.Edm(EdmSound.PLUCK),
        ),

        // 人の声・コーラス。倍音の並びは、鳴らせないときの代わり。
        VOCAL_HUM(
            "ハミング",
            listOf(Partial(1, 1.0f), Partial(2, 0.25f), Partial(3, 0.06f)),
            wave = Waveform.Vocal(VocalSound.HUM),
        ),
        VOCAL_CHORUS(
            "コーラス（うー）",
            listOf(Partial(1, 1.0f), Partial(2, 0.35f), Partial(3, 0.12f)),
            wave = Waveform.Vocal(VocalSound.CHORUS),
        ),
        VOCAL_CHOIR(
            "クワイア（あー）",
            listOf(Partial(1, 1.0f), Partial(2, 0.55f), Partial(3, 0.25f)),
            wave = Waveform.Vocal(VocalSound.CHOIR),
        ),
        VOCAL_SYNTH(
            "シンセボイス",
            listOf(Partial(1, 1.0f), Partial(2, 0.62f), Partial(3, 0.42f), Partial(4, 0.24f)),
            wave = Waveform.Vocal(VocalSound.SYNTH_VOICE),
        ),
        SQUARE(
            "スクエア",
            listOf(Partial(1, 1.0f), Partial(3, 0.33f), Partial(5, 0.20f), Partial(7, 0.13f)),
        ),
        SAW(
            "ノコギリ",
            listOf(Partial(1, 1.0f), Partial(2, 0.50f), Partial(3, 0.33f), Partial(4, 0.25f), Partial(5, 0.20f)),
        ),
        SOFT(
            "やわらか",
            listOf(Partial(1, 1.0f), Partial(2, 0.22f), Partial(3, 0.08f)),
        ),
        BELL(
            "ベル",
            listOf(Partial(1, 1.0f), Partial(3, 0.45f), Partial(6, 0.30f), Partial(9, 0.14f)),
            decayScale = 2.2,
            sustainScale = 0.45f,
        ),
        TRIANGLE(
            // 奇数倍音が急に小さくなる。三角波に近く、細くて澄んだ音。
            "トライアングル",
            listOf(Partial(1, 1.0f), Partial(3, 0.11f), Partial(5, 0.04f), Partial(7, 0.02f)),
        ),
        PLUCK(
            // すぐ落ちて残らない。弦をはじいたような歯切れ。
            "プラック",
            listOf(Partial(1, 1.0f), Partial(2, 0.45f), Partial(3, 0.28f), Partial(4, 0.16f)),
            decayScale = 0.45,
            sustainScale = 0.12f,
        ),
        ORGAN(
            // 整数倍音を薄く重ねて、減衰せずに伸ばす。
            "オルガン",
            listOf(Partial(1, 1.0f), Partial(2, 0.5f), Partial(3, 0.26f), Partial(4, 0.16f), Partial(8, 0.09f)),
            decayScale = 1.8,
            sustainScale = 1.45f,
        ),
        BRASS(
            // 低い倍音が厚く、立ち上がりが少し遅い。吹き込む感じ。
            "ブラス",
            listOf(Partial(1, 1.0f), Partial(2, 0.7f), Partial(3, 0.5f), Partial(4, 0.3f), Partial(5, 0.18f)),
            attackScale = 4.0,
            sustainScale = 1.3f,
        ),
        FLUTE(
            // ほぼ基音だけ。ゆっくり立ち上げると息を吹き込んだように聞こえる。
            "フルート",
            listOf(Partial(1, 1.0f), Partial(2, 0.12f)),
            attackScale = 6.0,
            sustainScale = 1.4f,
        ),
        GLASS(
            // 高いところに倍音を飛ばして、短く切る。硬くて澄んだ音。
            "グラス",
            listOf(Partial(1, 1.0f), Partial(4, 0.35f), Partial(7, 0.22f), Partial(11, 0.12f)),
            decayScale = 0.7,
            sustainScale = 0.3f,
        ),
        DISTORTION(
            // ノコギリ波を歪ませる。加算合成の倍音だけでは出せない、
            // エレキギターのオーバードライブのような荒れた鳴り。
            "ディストーション",
            listOf(Partial(1, 1.0f)), // 波形を直接作るので中身は使われない
            attackScale = 0.5,
            decayScale = 2.0,
            sustainScale = 1.3f,
            wave = Waveform.Distortion(drive = 6f),
        ),

        // ここから下はチップ音源（ファミコン / ゲームボーイ）の音。
        // 実機のチャンネルは押している間ずっと同じ音量で鳴るので、
        // 減衰をほとんどさせず、立ち上がりも即座にしてある。
        PULSE_12(
            // いちばん細いパルス。鼻にかかった、ゲームの主旋律の音。
            "チップ 12.5%",
            listOf(Partial(1, 1.0f)), // 波形を直接作るので中身は使われない
            attackScale = 0.3,
            decayScale = 3.0,
            sustainScale = 1.5f,
            wave = Waveform.Pulse(0.125f),
        ),
        PULSE_25(
            // ファミコンでいちばんよく使われる幅。太さと細さの中間。
            "チップ 25%",
            listOf(Partial(1, 1.0f)), // 波形を直接作るので中身は使われない
            attackScale = 0.3,
            decayScale = 3.0,
            sustainScale = 1.5f,
            wave = Waveform.Pulse(0.25f),
        ),
        PULSE_50(
            // 矩形波。丸くて素直な音で、ハモりや対旋律に向く。
            "チップ 50%",
            listOf(Partial(1, 1.0f)), // 波形を直接作るので中身は使われない
            attackScale = 0.3,
            decayScale = 3.0,
            sustainScale = 1.5f,
            wave = Waveform.Pulse(0.5f),
        ),
        CHIP_TRIANGLE(
            // ファミコンの三角波。16 段の階段のざらつきがそのまま音色になる。
            "チップ三角",
            listOf(Partial(1, 1.0f)), // 波形を直接作るので中身は使われない
            attackScale = 0.3,
            decayScale = 3.0,
            sustainScale = 1.5f,
            wave = Waveform.ChipTriangle,
        ),
        PULSE_SWEEP(
            // パルス幅を順に切り替えると音がうねる。1 声部でも厚く聞こえる。
            "チップ うねり",
            listOf(Partial(1, 1.0f)), // 波形を直接作るので中身は使われない
            attackScale = 0.3,
            decayScale = 3.0,
            sustainScale = 1.5f,
            wave = Waveform.Pulse(0.125f),
            modulation = Modulation(dutyTable = listOf(0.125f, 0.25f, 0.5f, 0.25f), dutyTicks = 6),
        ),
        CHIP_NOISE(
            // 短周期のノイズ。音程が付くので、効果音めいた旋律が書ける。
            "チップノイズ",
            listOf(Partial(1, 1.0f)), // 波形を直接作るので中身は使われない
            attackScale = 0.3,
            decayScale = 2.0,
            sustainScale = 1.2f,
            wave = Waveform.Noise(shortPeriod = true),
        ),
    }


    /**
     * チップ音源のコード。
     *
     * 細いパルスのほうが粒は立つが、高速アルペジオで回すと耳に刺さる。
     * きらめきはアルペジオ側が出してくれるので、音そのものは丸くしておく。
     */
    private val CHIP_CHORD = CHORD.copy(
        // 矩形波。細いパルスは倍音が高いところまで伸びていて、
        // アルペジオで回すと側波帯まで一緒に立ち上がって刺さる。
        wave = Waveform.Pulse(0.5f),
        attack = 0.002,
        decay = 0.60,
        // 実機のチャンネルは押している間ずっと同じ音量なので、ほぼ減衰させない。
        sustain = 0.90f,
        release = 0.05,
        gain = 0.24f,
    )

    /** チップ音源のベース。ファミコンで低音を受け持っていたのが三角波チャンネル。 */
    private val CHIP_BASS = BASS.copy(
        wave = Waveform.ChipTriangle,
        attack = 0.002,
        decay = 0.50,
        sustain = 0.90f,
        release = 0.04,
        gain = 0.62f,
    )

    fun timbre(
        instrument: Instrument,
        lead: LeadVoice = LeadVoice.SQUARE,
        set: SoundSet = SoundSet.NORMAL,
        /** FM 音源のつまみの位置（[Song.fm]）。 */
        fm: Map<FmSound, FmKnobs> = emptyMap(),
        /** 弦のつまみの位置（[Song.strings]）。 */
        strings: Map<StringSound, StringKnobs> = emptyMap(),
        /** ロックの楽器のつまみの位置（[Song.guitars]）。 */
        guitars: Map<GuitarSound, GuitarKnobs> = emptyMap(),
        /** EDM の楽器のつまみの位置（[Song.edm]）。 */
        edm: Map<EdmSound, EdmKnobs> = emptyMap(),
    ): Timbre = when (instrument) {
        Instrument.CHORD -> when (set) {
            SoundSet.FM, SoundSet.BALLAD -> CHORD.fm(FmSound.EPIANO, fm)
            SoundSet.STRINGS, SoundSet.POP, SoundSet.CITY -> CHORD.strings(StringSound.GUITAR, strings)
            SoundSet.GUITAR, SoundSet.VOCALOID, SoundSet.DANMAKU -> CHORD.guitar(GuitarSound.POWER, guitars)
            SoundSet.HEAVY -> CHORD.guitar(GuitarSound.HEAVY, guitars)
            SoundSet.EDM, SoundSet.DIGITAL -> CHORD.edm(EdmSound.CHORD, edm)
            SoundSet.CHORUS -> CHORD.vocal(VocalSound.CHORUS)
            SoundSet.CHOIR -> CHORD.vocal(VocalSound.CHOIR)
            SoundSet.NORMAL -> CHORD
            SoundSet.CHIP -> CHIP_CHORD
        }
        Instrument.BASS -> when (set) {
            SoundSet.FM, SoundSet.CITY, SoundSet.BALLAD, SoundSet.CHORUS, SoundSet.CHOIR -> BASS.fm(FmSound.BASS, fm)
            SoundSet.STRINGS, SoundSet.POP -> BASS.strings(StringSound.BASS, strings)
            SoundSet.GUITAR, SoundSet.HEAVY, SoundSet.VOCALOID, SoundSet.DANMAKU -> BASS.copy(wave = Waveform.Guitar(GuitarSound.BASS, fm.of(FmSound.BASS), guitars.of(GuitarSound.BASS)))
            SoundSet.EDM, SoundSet.DIGITAL -> BASS.edm(EdmSound.BASS, edm)
            SoundSet.NORMAL -> BASS
            SoundSet.CHIP -> CHIP_BASS
        }
        Instrument.LEAD -> if (lead.wave is Waveform.Fm) {
            LEAD.copy(partials = lead.partials).fm(lead.wave.sound, fm)
        } else if (lead.wave is Waveform.Strings) {
            LEAD.copy(partials = lead.partials).strings(lead.wave.sound, strings)
        } else if (lead.wave is Waveform.Guitar) {
            // 次の音が無くても、しばらく伸ばす。歪んだギターは、弾いたあとも音が減らない。
            LEAD.copy(partials = lead.partials, maxGateSteps = 12).guitar(lead.wave.sound, guitars)
        } else if (lead.wave is Waveform.Edm) {
            LEAD.copy(partials = lead.partials).edm(lead.wave.sound, edm)
        } else if (lead.wave is Waveform.Vocal) {
            LEAD.copy(partials = lead.partials, maxGateSteps = 12).vocal(lead.wave.sound)
        } else {
            LEAD.copy(
                partials = lead.partials,
                attack = LEAD.attack * lead.attackScale,
                decay = LEAD.decay * lead.decayScale,
                // 伸ばし続ける音色は 1 を超えないように止める。
                sustain = (LEAD.sustain * lead.sustainScale).coerceIn(0f, 0.95f),
                wave = lead.wave,
                modulation = lead.modulation,
            )
        }
    }

    private fun Timbre.fm(sound: FmSound, settings: Map<FmSound, FmKnobs>): Timbre {
        val knobs = settings.of(sound)
        val shape = FmShape().apply { set(knobs) }
        return copy(
            attack = shape.attack,
            decay = sound.decay * shape.ring,
            sustain = sound.sustain.toFloat(),
            release = sound.release * shape.ring,
            gain = sound.gain.toFloat(),
            wave = Waveform.Fm(sound, knobs),
        )
    }

    private fun Timbre.strings(sound: StringSound, settings: Map<StringSound, StringKnobs>): Timbre = copy(
        attack = 0.002,
        decay = sound.ring / 7,
        sustain = 0f,
        release = sound.release,
        gain = sound.gain.toFloat(),
        wave = Waveform.Strings(sound, settings.of(sound)),
    )

    private fun Timbre.guitar(sound: GuitarSound, settings: Map<GuitarSound, GuitarKnobs>): Timbre = copy(
        attack = 0.001,
        decay = 1.0,
        sustain = 0.95f,
        release = GuitarVoice.RELEASE,
        gain = sound.gain.toFloat(),
        wave = Waveform.Guitar(sound, knobs = settings.of(sound)),
    )

    private fun Timbre.edm(sound: EdmSound, settings: Map<EdmSound, EdmKnobs>): Timbre = copy(
        attack = 0.002,
        decay = 1.0,
        sustain = 0.95f,
        release = 0.05,
        gain = sound.gain.toFloat(),
        wave = Waveform.Edm(sound, settings.of(sound), settings.of(EdmSound.PLUCK)),
    )

    private fun Timbre.vocal(sound: VocalSound): Timbre = copy(
        attack = sound.attack,
        decay = 0.2,
        sustain = 0.95f,
        release = sound.release,
        gain = sound.gain.toFloat(),
        wave = Waveform.Vocal(sound),
    )

    /**
     * 打ち込みの [level] で弾くときの、音色と強さ。EDM の音では、強弱が弾き方を表す（[EdmBand.strength]）。
     * メロディは、弱く弾くと、はじく音になる。[busy] は [EdmBand.busy]。
     */
    fun Timbre.struck(level: Pattern.Level, bar: Int, step: Int, busy: Boolean): Pair<Timbre, Float> {
        val edm = wave as? Waveform.Edm ?: return this to level.gain
        return when (edm.sound) {
            EdmSound.BASS -> this to level.gain
            EdmSound.CHORD -> this to EdmBand.strength(level, bar, step, busy)
            else -> (if (level == Pattern.Level.GHOST) plucked(edm) else this) to EdmBand.strength(level, bar, step, busy = true)
        }
    }

    /** ひとりでに付く伴奏（[Accompaniment]）の音色。 */
    fun addedTimbre(kind: AddedKind, fm: Map<FmSound, FmKnobs> = emptyMap(), edm: Map<EdmSound, EdmKnobs> = emptyMap()): Timbre = when (kind) {
        AddedKind.PLUCK -> CHORD.edm(EdmSound.PLUCK, edm)
        AddedKind.EPIANO -> CHORD.fm(FmSound.EPIANO, fm)
        AddedKind.PAD -> CHORD.edm(EdmSound.CHORD, edm)
        AddedKind.STRINGS -> CHORD.copy(attack = 0.26, decay = 1.0, sustain = 0.95f, release = 0.70, gain = 1.0f, wave = Waveform.Bowed())
        AddedKind.CHORUS -> CHORD.vocal(VocalSound.CHORUS)
        AddedKind.CHOIR -> CHORD.vocal(VocalSound.CHOIR)
    }

    private fun Timbre.plucked(edm: Waveform.Edm): Timbre = copy(wave = Waveform.Edm(EdmSound.PLUCK, edm.pluck, edm.pluck, edm.stretch))

    /** MIDI ノート番号 -> 周波数 (Hz)。A4 = 69 = 440Hz。 */
    fun frequency(midi: Int): Double = 440.0 * 2.0.pow((midi - 69) / 12.0)

    // --- 直接作る波形 -------------------------------------------------------
    //
    // どれも状態を持たない。位相（と LFSR の中身）を渡せば答えが決まるので、
    // 再生を通さずにそのまま測れる。

    /**
     * パルス波 1 サンプル。[duty] は 1 周期のうち上にいる割合。
     *
     * 上がるところと下がるところの 2 か所に段差があるので、その前後 1 サンプルだけ
     * [blep] で丸める（PolyBLEP）。丸めないと高い音で、実機には無い
     * 金属質なうなり（折り返し）が乗る。[phaseStep] は 1 サンプルで進む位相。
     */
    fun pulse(phase: Double, duty: Float, phaseStep: Double): Float {
        val t = phase - floor(phase)
        var value = if (t < duty) 1f else -1f
        value += blep(t, phaseStep)
        value -= blep((t - duty + 1.0).mod(1.0), phaseStep)
        return value
    }

    /** 段差を多項式で丸める。段差から離れたところでは 0 を返す。 */
    fun blep(t: Double, phaseStep: Double): Float {
        if (phaseStep <= 0.0) return 0f
        return when {
            t < phaseStep -> {
                val x = t / phaseStep
                (x + x - x * x - 1.0).toFloat()
            }
            t > 1.0 - phaseStep -> {
                val x = (t - 1.0) / phaseStep
                (x * x + x + x + 1.0).toFloat()
            }
            else -> 0f
        }
    }

    /**
     * ノコギリ波 1 サンプル。1 周期に 1 つだけ段差があるので、そこだけ
     * [blep] で丸める（[pulse] と同じ考え方）。[Waveform.Distortion] の
     * 素材になる波形で、単体では明るく硬い音。
     */
    fun sawtooth(phase: Double, phaseStep: Double): Float {
        val t = phase - floor(phase)
        var value = (t + t - 1.0).toFloat()
        value -= blep(t, phaseStep)
        return value
    }

    /**
     * 歪みのソフトクリップ。[drive] が大きいほど深く歪む
     * （エレキギターのオーバードライブ/ディストーションのような掛かり方）。
     * tanh で丸めるので出力は必ず -1..1 に収まり、歪ませたぶんだけ
     * 倍音が増えて音が潰れて伸びる。
     */
    fun distort(x: Float, drive: Float): Float {
        val d = drive.coerceAtLeast(0.01f)
        return tanh(d * x) / tanh(d)
    }

    /**
     * ファミコンの三角波 1 サンプル。[TRIANGLE_LEVELS] 段の階段を上って下りる。
     * なめらかに均すとあの濁りが消えてしまうので、段差はそのまま出す。
     */
    fun chipTriangle(phase: Double): Float {
        val t = phase - floor(phase)
        val slot = (t * TRIANGLE_SLOTS).toInt().coerceIn(0, TRIANGLE_SLOTS - 1)
        val step = if (slot < TRIANGLE_LEVELS) TRIANGLE_LEVELS - 1 - slot else slot - TRIANGLE_LEVELS
        return step / ((TRIANGLE_LEVELS - 1) / 2f) - 1f
    }

    /**
     * LFSR（線形帰還シフトレジスタ）を 1 段進める。
     * [shortPeriod] を立てると帰還を取る位置が変わり、93 段で 1 周して
     * 音程のある金属音になる。立てなければ 32767 段で、ざらついた雑音。
     */
    fun nextLfsr(state: Int, shortPeriod: Boolean): Int {
        val tap = if (shortPeriod) SHORT_TAP else LONG_TAP
        val feedback = (state and 1) xor ((state shr tap) and 1)
        return (state shr 1) or (feedback shl (LFSR_BITS - 1))
    }

    /** LFSR の今の出力。実機と同じく最下位ビットが 0 のときに上を向く。 */
    fun lfsrOutput(state: Int): Float = if (state and 1 == 0) 1f else -1f

    // --- 1/60 秒ごとの変調 --------------------------------------------------

    /** [tick] 番目（1/60 秒刻み）での音程のずれ（半音）。 */
    fun semitoneOffset(modulation: Modulation, tick: Int): Double {
        if (modulation.vibratoHz <= 0.0 || modulation.vibratoDepth <= 0.0) return 0.0
        val seconds = tick / TICKS_PER_SECOND - modulation.vibratoDelay
        if (seconds <= 0.0) return 0.0
        val ramp = (seconds / VIBRATO_RAMP).coerceAtMost(1.0)
        return modulation.vibratoDepth * ramp * sin(2 * PI * modulation.vibratoHz * seconds)
    }

    /** [tick] 番目でのパルス幅。表を持っていなければ [fallback] のまま。 */
    fun dutyAt(modulation: Modulation, tick: Int, fallback: Float): Float {
        val table = modulation.dutyTable
        if (table.isEmpty()) return fallback
        return table[(tick / modulation.dutyTicks.coerceAtLeast(1)).mod(table.size)]
    }

    /**
     * [tick] 番目に鳴らす、和音の何番目の音か。
     * [count] 個を [ticks] 刻みごとに順に回すだけ。回り終わったら頭に戻る。
     */
    fun arpeggioIndex(tick: Int, count: Int, ticks: Int = ARPEGGIO_TICKS): Int =
        if (count <= 0) 0 else (tick / ticks.coerceAtLeast(1)).mod(count)

    /** 変調の刻み。実機の 1 フレームに合わせてある。 */
    const val TICKS_PER_SECOND = 60.0

    /** 高速アルペジオが音を 1 つ進める間隔の既定（1/60 秒を 1 とする）。 */
    const val ARPEGGIO_TICKS = 2

    /** 三角波の段数と、1 周期ぶんの枠（上り 16 + 下り 16）。 */
    const val TRIANGLE_LEVELS = 16
    const val TRIANGLE_SLOTS = TRIANGLE_LEVELS * 2

    /** LFSR の桁数と、帰還を取る位置。0 以外なら何を種にしてもよい。 */
    const val LFSR_BITS = 15
    const val LFSR_SEED = 1
    private const val LONG_TAP = 1
    private const val SHORT_TAP = 6

    // --- サイン波テーブル ---------------------------------------------------

    private const val TABLE_SIZE = 4096
    private val table = FloatArray(TABLE_SIZE + 1) { sin(2 * PI * it / TABLE_SIZE).toFloat() }

    /** [phase] は「周期の何周目か」（1.0 で 1 周）。範囲外の値もそのまま渡してよい。 */
    fun sine(phase: Double): Float {
        val wrapped = phase - floor(phase)
        val position = wrapped * TABLE_SIZE
        val index = position.toInt()
        val fraction = (position - index).toFloat()
        val a = table[index]
        return a + (table[index + 1] - a) * fraction
    }
}
