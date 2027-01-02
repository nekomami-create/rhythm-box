package com.example.rhythmbox.web

import com.example.rhythmbox.core.BassStyle
import com.example.rhythmbox.core.ChordQuality
import com.example.rhythmbox.core.ChordStyle
import com.example.rhythmbox.core.DRUM_COUNT
import com.example.rhythmbox.core.ExportScope
import com.example.rhythmbox.core.GameScene
import com.example.rhythmbox.core.Genre
import com.example.rhythmbox.core.Instrument
import com.example.rhythmbox.core.RhythmStyle
import com.example.rhythmbox.core.Scale
import com.example.rhythmbox.core.Voice
import kotlinx.browser.window
import org.w3c.dom.HTMLButtonElement
import org.w3c.dom.HTMLElement

/**
 * 画面に出す言葉。略号（BD・CHD など）や音楽の用語は、知らなくても分かる言い方にする。
 * 本家（core）の呼び名は変えず、Web 版で出すときだけ、ここを通す。
 */
object Words {
    /** 音ひとつの呼び名（狭い所にも入る長さ）と、どんな音か。 */
    class Sound(val name: String, val about: String)

    private val drums = mapOf(
        Voice.KICK to Sound("キック", "ドン"),
        Voice.SNARE to Sound("スネア", "タン"),
        Voice.CLOSED_HAT to Sound("ハット", "チッ"),
        Voice.OPEN_HAT to Sound("オープン", "チー（ハット）"),
        Voice.CLAP to Sound("クラップ", "パン（手拍子）"),
        Voice.RIM to Sound("リム", "カッ"),
        Voice.TOM to Sound("タム", "トン"),
        Voice.WOODBLOCK to Sound("ウッド", "ポク（木の音）"),
    )

    private val melodic = mapOf(
        Instrument.CHORD to Sound("コード", "和音"),
        Instrument.BASS to Sound("ベース", "低い音"),
        Instrument.LEAD to Sound("リード", "メロディ"),
    )

    /** [track] はトラックの番号（ドラムのあとにコード・ベース・リード）。 */
    fun sound(track: Int): Sound =
        if (track < DRUM_COUNT) drums.getValue(Voice.entries[track])
        else melodic.getValue(Instrument.entries[track - DRUM_COUNT])

    fun of(scale: Scale): String = when (scale) {
        Scale.MAJOR -> "メジャー（明るい）"
        Scale.NATURAL_MINOR -> "マイナー（暗い）"
        else -> scale.label
    }

    fun of(style: BassStyle): String = when (style) {
        BassStyle.ROOT -> "同じ高さで鳴らす"
        BassStyle.FIFTH -> "ときどき高くする"
        BassStyle.WALK -> "次のコードへつなぐ"
    }

    fun of(scope: ExportScope): String = when (scope) {
        ExportScope.SONG -> "曲構成どおりに 1 回"
        ExportScope.CHAIN -> "音が入っているパターンを順番に"
        ExportScope.PATTERN -> "開いているパターンだけ"
    }

    fun of(style: ChordStyle): String = when (style) {
        ChordStyle.BLOCK -> "いっせいに"
        ChordStyle.UP -> "低い音から順に"
        ChordStyle.DOWN -> "高い音から順に"
        ChordStyle.UP_DOWN -> "上がって下がる"
        ChordStyle.CHIP_ARPEGGIO -> "とても速く順に"
    }

    fun about(genre: Genre): String = when (genre) {
        Genre.ROCK -> "歪んだギターと生ドラムの、まっすぐな曲"
        Genre.HARD_ROCK -> "もっと重いギターの、速くて暗めの曲"
        Genre.JPOP -> "歯切れのよいギターとピアノ、動き回るベースの曲"
        Genre.BALLAD -> "ピアノから始まり、ベースと生ドラム・ストリングスが広がる曲"
        Genre.CITY_POP -> "カッティングギターと跳ねるベース、エレピの曲"
        Genre.DANCE -> "静かに始まり、だんだん溜めて、一気に盛り上がる曲"
        Genre.DIGITAL -> "速くて、ベースが細かく動く電子音楽"
        Genre.GAME -> "昔のゲーム機のような音。場面を選べます"
        Genre.VOCALOID -> "シンセボイスと歪んだギター、跳ねるピアノの曲"
    }

    fun about(style: RhythmStyle): String = when (style) {
        RhythmStyle.EIGHT_BEAT -> "キックとスネアが交互に鳴る、基本の形"
        RhythmStyle.FOUR_ON_FLOOR -> "キックが 1 拍ごとに鳴る、ダンスの形"
        RhythmStyle.BREAKBEAT -> "キックを拍からずらし、ハットを細かく"
        RhythmStyle.HIPHOP -> "キックを拍からずらし、音は少なめに"
        RhythmStyle.LATIN -> "リムの「カッ」という音が主役"
        RhythmStyle.CHIP_DRIVE -> "ゲーム向け。キックもベースも休まない"
        RhythmStyle.HARD_ROCK -> "コードとベースを休まず刻む"
        RhythmStyle.DIGITAL -> "ベースがとても細かく動く、電子音楽の形"
    }

    fun about(scene: GameScene): String = when (scene) {
        GameScene.TITLE -> "堂々とした、明るい曲"
        GameScene.FIELD -> "少し速めの、冒険の曲"
        GameScene.TOWN -> "のんびりした、明るい曲"
        GameScene.DUNGEON -> "遅めの、暗い曲"
        GameScene.BOSS -> "とても速い、緊張感のある曲"
        GameScene.DANMAKU -> "ブラスと高速ピアノが駆け抜ける曲"
    }

    /** コードの種類が、どう聞こえるか。 */
    fun feel(quality: ChordQuality): String = when (quality) {
        ChordQuality.MAJOR -> "明るい"
        ChordQuality.MINOR -> "暗い、せつない"
        ChordQuality.SEVENTH -> "次へ進みたくなる"
        ChordQuality.MINOR_SEVENTH -> "暗めで、やわらかい"
        ChordQuality.MAJOR_SEVENTH -> "明るくて、おしゃれ"
        ChordQuality.SUS4, ChordQuality.SUS2 -> "宙に浮いた感じ"
        ChordQuality.SEVENTH_SUS4 -> "浮いたまま、次へ進みたくなる"
        ChordQuality.DIMINISHED -> "不安、緊張"
        ChordQuality.DIMINISHED_SEVENTH -> "張りつめて、次へ引っぱられる"
        ChordQuality.AUGMENTED -> "ふしぎ、落ち着かない"
        ChordQuality.SIXTH -> "明るくて、なつかしい"
        ChordQuality.MINOR_SIXTH -> "暗くて、あやしい"
        ChordQuality.ADD_NINTH -> "明るくて、すきとおる"
        ChordQuality.HALF_DIMINISHED -> "せつなくて、不安定"
        ChordQuality.NINTH -> "はなやかで、次へ進みたくなる"
        ChordQuality.MAJOR_NINTH -> "明るくて、広がる"
        ChordQuality.MINOR_NINTH -> "暗めで、大人っぽい"
    }
}

/**
 * 初めて開いた画面に出す、ひとことの案内。「OK」を押すと、次からは出ない。
 * 同じことは「使い方」にも書いてあるので、消しても困らない。
 */
object Tips {
    private const val KEY = "breakbox.tips."

    private val texts = mapOf(
        "song" to "パターンを並べて、1 曲にする画面です。並べたパターンが、上から順に鳴ります。",
        "pattern" to "ドラム・コード・ベースを並べる画面です。マスを押すと音が入り、左から右へ順に鳴ります。",
        "lead" to "メロディを作る画面です。上のマスほど高い音です。青緑のマスは、コードに合う音です。",
    )

    fun init() {
        byId<HTMLButtonElement>("tip-close").onclick = {
            // 保存できないブラウザでは、開き直すとまた出るだけ。
            try {
                window.localStorage.setItem(KEY + currentScreen, "1")
            } catch (_: Throwable) {
            }
            byId<HTMLElement>("tip").classList.add("hidden")
        }
    }

    fun redraw() {
        val text = texts[currentScreen]?.takeUnless { Tutorial.running || read(currentScreen) }
        byId<HTMLElement>("tip").classList.toggle("hidden", text == null)
        byId<HTMLElement>("tip-text").textContent = text ?: ""
    }

    private fun read(screen: String): Boolean = try {
        window.localStorage.getItem(KEY + screen) != null
    } catch (_: Throwable) {
        false
    }
}
