package com.example.rhythmbox.web

/**
 * いま鳴らしている画面を 1 か所で覚え、画面を暗くしないこと（[ScreenLock]）と、
 * 画面を隠しても鳴らし続けること（[BackgroundPlay]）に伝える。
 */
object NowPlaying {
    /** 鳴らせる画面。[title] は、スマホのロック画面に出す名前。 */
    class Player(val title: () -> String, val start: () -> Unit, val stop: () -> Unit)

    private val players = mutableSetOf<Player>()

    /** [player] が鳴り始めた・止まった。音の許しを得るため、鳴らすボタンを押したその場で呼ぶ。 */
    fun set(player: Player, playing: Boolean) {
        if (!(if (playing) players.add(player) else players.remove(player))) return
        ScreenLock.keep(players.isNotEmpty())
        BackgroundPlay.follow(players.lastOrNull())
    }
}
