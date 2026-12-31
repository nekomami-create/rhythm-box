package com.example.rhythmbox.web

import com.example.rhythmbox.core.BassStyle
import com.example.rhythmbox.core.ChordQuality
import com.example.rhythmbox.core.DRUM_COUNT
import com.example.rhythmbox.core.ExportScope
import com.example.rhythmbox.core.Instrument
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
        BassStyle.ROOT -> "同じ高さ"
        BassStyle.FIFTH -> "ときどき上へ"
        BassStyle.WALK -> "次のコードへ動く"
    }

    fun of(scope: ExportScope): String = when (scope) {
        ExportScope.CHAIN -> "パターンを続けて繰り返し"
        else -> scope.label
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
 * 初めて開いた画面に出す、ひとことの案内。「わかった」を押すと、次からは出ない。
 * 同じことは「使い方」にも書いてあるので、消しても困らない。
 */
object Tips {
    private const val KEY = "breakbox.tips."

    private val texts = mapOf(
        "song" to "作ったパターン（A〜H）を上から順に並べると、1 曲になります。",
        "pattern" to "左から右へ時間が進みます。マスを押すと音が入り、「再生」しながらでも変えられます。",
        "lead" to "メロディを書く所です。上ほど高い音で、青いマスを選ぶと外れにくくなります。",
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
