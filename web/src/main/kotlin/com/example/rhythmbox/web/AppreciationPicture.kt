package com.example.rhythmbox.web

import com.example.rhythmbox.core.Appreciation
import com.example.rhythmbox.core.Chord
import com.example.rhythmbox.core.ChordQuality
import com.example.rhythmbox.core.NoteRole
import com.example.rhythmbox.core.STEPS_PER_BAR
import com.example.rhythmbox.core.SongBuilder
import com.example.rhythmbox.core.Voice
import com.example.rhythmbox.core.midiName
import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.CanvasRenderingContext2D
import org.w3c.dom.HTMLCanvasElement
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * 鑑賞モードの絵。景色が右から左へ流れ、鳴っている音がそのまま景色になる。
 * 時刻と天気は [AppreciationWeather] が移していく。
 *
 * - 和音 … 空の色と光の帯。構成音ごとに 1 つ光り、和音が変わると溶けるように移る
 * - ベース … 木の立つ手前の丘の高さ
 * - リード … 空を流れる光の帯。色は本家と同じく、和音の音・音階の音・それ以外で分ける。
 *   「今」に来た音は粒を散らし、音名が付く。これから鳴る音は薄く見える
 * - 拍 … 光の粒のたぬき（[LightTanuki]）が、丘の上を 1 拍で 1 周の足取りで歩く。
 *   歩幅を伸び縮みさせて、前へ出たり後ろへ下がったりする。ジャンルが替わるあいだは、
 *   光の粒にほどけている
 * - キック … 月や太陽が脈打つ。スネア・クラップ … 丘から火花。ハット … 星がまたたく
 *
 * 音を鳴らす処理と取り合わないよう、軽く描く。
 * - にじんだ光は、あらかじめ描いた小さな絵を重ねて出す（影のぼかしは重い）
 * - 空はぼんやりしているので、後ろの粗いキャンバス [sky] に、間を空けて描く
 * - 追いつかない機械では、細かさとコマ数を落とす（[ease]）
 */
class AppreciationPicture(private val sky: HTMLCanvasElement, private val canvas: HTMLCanvasElement) {
    private val front = canvas.getContext("2d") as CanvasRenderingContext2D
    private val back = sky.getContext("2d") as CanvasRenderingContext2D

    /** いま描いている先。 */
    private var ctx = front

    /** 手前の絵の細かさ（1 点を何画素で描くか）の上限と、何コマに 1 回描くか。 */
    private var detail = 2.0
    private var every = 1
    private var frames = 0

    /** コマの間隔をならしたもの（秒）と、最後に加減してからの秒数。 */
    private var pace = 1.0 / 60
    private var sinceEased = 0.0
    private val random = Random(7)
    private val calm = window.matchMedia("(prefers-reduced-motion: reduce)").matches

    private val tanuki = LightTanuki(calm)
    private val cub = LightTanuki(calm, cub = true)
    private val weather = AppreciationWeather(calm)
    private val constellations = Constellations(calm)

    /** おいもを食べている（追いかけている）ところ。 */
    private var snack: PotatoSnack? = null

    /** こだぬきを迎えに行っている（連れて歩いている）ところ。 */
    private var visit: CubVisit? = null

    /** こだぬきが旋律の帯を渡っているところ。始めるかどうかは、機会ごとに 1 回だけ決める。 */
    private var hop: CubHop? = null
    private var hopAsked = -1

    /** 最後に見たブロックの始まり。句が替わったところで天気を進める。 */
    private var lastBlock = 0

    private class Star(val x: Double, val y: Double, val size: Double, val phase: Double) {
        var flash = 0.0
    }

    private class Spark(var x: Double, var y: Double, var vx: Double, var vy: Double, val size: Double, val hue: Double) {
        var life = 1.0
    }

    private class Ring(val step: Int, val y: Double, val hue: Double) {
        var age = 0.0
    }

    private val stars = List(STARS) {
        Star(random.nextDouble(), random.nextDouble().pow(1.4), 0.6 + random.nextDouble() * 1.1, random.nextDouble() * 2 * PI)
    }
    private val sparks = ArrayDeque<Spark>()
    private val rings = ArrayDeque<Ring>()

    /** 12 の音それぞれの、空の光の強さ。 */
    private val glows = DoubleArray(12)
    private val sprites = HashMap<Int, HTMLCanvasElement>()

    private var width = 0.0
    private var height = 0.0
    private var hue = MIDDLE_HUE
    private var energy = 0.3
    private var moon = 0.0

    /** 曲調の替わり目で、丘の形がどこまで新しいほうへ移ったか（0〜1）。 */
    private var turned = 1.0
    private var turnsSeen = 0
    private var chordHit = 0.0
    private var clock = 0.0
    private var lastTime: Double? = null

    /** 最後に反応したステップ。打点を 1 回ずつ拾うため。 */
    private var lastStep = -1

    /** 始める前の、止まった景色。 */
    fun still() {
        lastTime = null
        lastStep = -1
        lastBlock = 0
        tanuki.gather()
        tanuki.manner = null
        cub.gather()
        cub.manner = null
        snack = null
        visit = null
        hop = null
        hopAsked = -1
        sparks.clear()
        rings.clear()
        moon = 0.0
        turned = 1.0
        turnsSeen = 0
        chordHit = 0.0
        for (pitch in 0 until 12) glows[pitch] = if (pitch in STILL_CHORD) 0.8 else 0.0
        hue = hueOf(0)
        energy = 0.3
        fit()
        paint(null, 0.0, withSky = true)
    }

    /** [timestamp]（ミリ秒）の 1 コマ。 */
    fun frame(live: LiveAppreciation, timestamp: Double) {
        val dt = ((timestamp - (lastTime ?: timestamp)) / 1000).coerceIn(0.0, 0.1)
        lastTime = timestamp
        clock += dt
        ease(dt)
        frames++
        val at = live.heardStep()
        if (at != null) follow(live, at, dt)
        if (frames % every != 0) return
        fit()
        paint(live, at ?: BEFORE_FIRST, withSky = frames % (every * SKY_EVERY) == 0)
    }

    /** コマが遅れ続けていれば、一段ずつ軽くする。 */
    private fun ease(dt: Double) {
        pace += (dt - pace) * 0.05
        sinceEased += dt
        if (sinceEased < EASE_SECONDS || pace < SLOW_PACE) return
        sinceEased = 0.0
        if (detail > 1) detail -= 0.5 else if (every < MAX_EVERY) every++
    }

    private fun fit() {
        width = canvas.clientWidth.toDouble()
        height = canvas.clientHeight.toDouble()
        fit(canvas, front, min(window.devicePixelRatio, detail))
        fit(sky, back, SKY_DETAIL)
    }

    private fun fit(target: HTMLCanvasElement, pen: CanvasRenderingContext2D, ratio: Double) {
        val w = (width * ratio).toInt()
        val h = (height * ratio).toInt()
        if (target.width != w || target.height != h) {
            target.width = w
            target.height = h
        }
        pen.setTransform(ratio, 0.0, 0.0, ratio, 0.0, 0.0)
    }

    // --- 音に合わせて変わるもの ---------------------------------------------

    private fun follow(live: LiveAppreciation, at: Double, dt: Double) {
        val step = floor(at).toInt()
        if (live.turns != turnsSeen) {
            turnsSeen = live.turns
            turned = 0.0
        }
        turned = min(1.0, turned + dt / TURN_SECONDS)
        // 画面を離れていたあいだのぶんは、まとめて反応させない。
        for (passed in max(lastStep + 1, step - 2)..step) react(live, passed)
        lastStep = max(lastStep, step)

        val block = live.seenAt(step) ?: return
        if (block.startStep != lastBlock) {
            if ((block.status.blocksIntoEra - 1) % Appreciation.PHRASE_BLOCKS == 0) weather.advance()
            lastBlock = block.startStep
        }
        weather.follow(dt)
        // ジャンルを選び直したときと、おまかせで次のジャンルへ移る少し前からほどける。
        tanuki.scattered = (live.turnStep > at && live.turnStep - at < SCATTER_STEPS) || live.seenAt(step + SCATTER_STEPS)?.let { it.status.label != block.status.label } == true
        cub.scattered = tanuki.scattered
        if (!calm) {
            tanuki.manner = null
            followSnack(live, at, block.status.label)
            followVisit(live, at, block.status.label)
            followHop(live, at, block.status)
        }
        val chord = block.chords[step - block.startStep]
        val tones = chord.voicing().map { it.mod(12) }
        val slow = 1 - exp(-dt * 2.2)
        for (pitch in 0 until 12) glows[pitch] += ((if (pitch in tones) 1.0 else 0.0) - glows[pitch]) * slow
        hue += (hueOf(chord.root) - hue) * slow
        energy += (energyOf(block.status.section, chord) - energy) * slow
        moon *= exp(-dt * 6)
        chordHit *= exp(-dt * 3)

        for (star in stars) star.flash *= exp(-dt * 7)
        val flow = stepWidth() * (dt / STEP_SECONDS)
        for (spark in sparks) {
            spark.life -= dt * 1.1
            spark.x += spark.vx * dt - flow * 0.5
            spark.y += spark.vy * dt
            spark.vy += 60 * dt
        }
        while (sparks.firstOrNull()?.let { it.life <= 0 } == true) sparks.removeFirst()
        for (ring in rings) ring.age += dt
        while (rings.firstOrNull()?.let { it.age > RING_SECONDS } == true) rings.removeFirst()
    }

    /** おいもを落とし、走る足元と、かじった口元から粒を散らす。 */
    private fun followSnack(live: LiveAppreciation, at: Double, genre: String) {
        val step = floor(at).toInt()
        snack?.let { if (at - it.start !in 0.0..PotatoSnack.LENGTH_STEPS.toDouble()) snack = null }
        if (snack == null && visit == null && hop == null && PotatoSnack.begins(step) && !live.changing &&
            live.seenAt(step + PotatoSnack.LENGTH_STEPS)?.let { it.status.label != genre } != true
        ) {
            snack = PotatoSnack(step, ::stroll, ::strollPace)
        }
        val now = snack ?: return
        tanuki.manner = now.manner(at)
        val unit = stepWidth() * TANUKI_SIZE
        val x = nowX() + now.ahead(at) * stepWidth()
        val y = ground(live, at + now.ahead(at))
        if (now.running(at) && random.nextDouble() < 0.3) burst(1, x - 18 * unit, y, 42.0, spread = 30.0, rise = 26.0)
        if (now.bites(at) > now.bitten) {
            now.bitten = now.bites(at)
            burst(8, x + PotatoSnack.MOUTH * unit, y - 12 * unit, 46.0, spread = 36.0, rise = 34.0)
        }
    }

    /** こだぬきを迎えに行かせ、走っていくこだぬきの足元から粒を散らす。 */
    private fun followVisit(live: LiveAppreciation, at: Double, genre: String) {
        val step = floor(at).toInt()
        visit?.let { if (at - it.start !in 0.0..CubVisit.LENGTH_STEPS.toDouble()) visit = null }
        if (visit == null && snack == null && hop == null && CubVisit.begins(step) && !live.changing &&
            live.seenAt(step + CubVisit.LENGTH_STEPS)?.let { it.status.label != genre } != true
        ) {
            visit = CubVisit(step, ::stroll, ::strollPace)
        }
        val now = visit ?: return
        tanuki.manner = now.manner(at)
        cub.manner = now.cubManner(at)
        val spot = now.cub(at) ?: return
        if (now.leaving(at) && random.nextDouble() < 0.25) burst(1, nowX() + (spot - 1) * stepWidth(), ground(live, at + spot), 42.0, spread = 24.0, rise = 22.0)
    }

    /** ノリのいい曲で、ごくたまに、こだぬきを旋律の帯に乗せる。 */
    private fun followHop(live: LiveAppreciation, at: Double, status: Appreciation.Status) {
        val step = floor(at).toInt()
        if (hop?.over(at) == true) hop = null
        if (CubHop.mayBegin(step) && step - hopAsked > 1) {
            hopAsked = step
            if (hop == null && visit == null && snack == null && !live.changing && CubHop.suits(status.bpm) && Random.nextDouble() < CubHop.CHANCE) {
                hop = CubHop(step, status.bpm)
            }
        }
        val now = hop ?: return
        now.look(at, (step..step + CubHop.LOOK).mapNotNull { live.seenAt(it) }.distinct().flatMap { block -> block.lead.filter { it.step in step..step + CubHop.LOOK } })
        tanuki.manner = now.watching(at)
        cub.manner = now.manner(at)
    }

    /** [step] で鳴り始めた音に、景色が応える。 */
    private fun react(live: LiveAppreciation, step: Int) {
        val block = live.seenAt(step) ?: return
        val drums = block.drums[step - block.startStep]
        fun hit(vararg voices: Voice) = voices.any { drums shr it.ordinal and 1 == 1 }
        if (hit(Voice.KICK)) moon = 1.0
        if (hit(Voice.SNARE, Voice.CLAP, Voice.RIM)) {
            val x = nowX()
            burst(if (calm) 3 else 9, x, ground(live, step.toDouble()), hue + 40, spread = 90.0, rise = 95.0)
        }
        if (hit(Voice.CLOSED_HAT, Voice.OPEN_HAT, Voice.WOODBLOCK)) {
            repeat(if (hit(Voice.OPEN_HAT)) 9 else 4) { stars[random.nextInt(stars.size)].flash = 1.0 }
            // 雨の日は、ハットに合わせて地面で雨がはねる。
            if (weather.rain > 0.5 && !calm) repeat(3) {
                val x = random.nextDouble() * width
                burst(2, x, ground(live, step + (x - nowX()) / stepWidth()), 205.0, spread = 26.0, rise = 34.0)
            }
        }
        if (step in block.chordHits) chordHit = 1.0
        for (note in block.lead) if (note.step == step) {
            val y = leadY(note.midi)
            rings.addLast(Ring(step, y, hueOf(note.role)))
            burst(if (calm) 2 else 7, nowX(), y, hueOf(note.role), spread = 55.0, rise = 25.0)
        }
    }

    private fun burst(count: Int, x: Double, y: Double, hue: Double, spread: Double, rise: Double) {
        repeat(count) {
            sparks.addLast(
                Spark(
                    x, y, (random.nextDouble() - 0.5) * 2 * spread, -random.nextDouble() * rise - 8,
                    1.0 + random.nextDouble() * 1.8, hue,
                ),
            )
        }
        while (sparks.size > MAX_SPARKS) sparks.removeFirst()
    }

    // --- 描く ---------------------------------------------------------------

    private fun paint(live: LiveAppreciation?, at: Double, withSky: Boolean) {
        if (width <= 0 || height <= 0) return
        if (withSky) {
            ctx = back
            paintSky()
            ctx = front
        }
        ctx.clearRect(0.0, 0.0, width, height)
        paintStars(at)
        constellations.paint(ctx, width, height, at.coerceAtLeast(0.0) * STAR_FLOW, clock, weather.night * (1 - weather.overcast), if (live == null) null else at / STEPS_PER_BEAT)
        paintMoon()
        paintSun()
        weather.paintClouds(ctx, width, height, at, clock)
        weather.paintBirds(ctx, width, height, at / STEPS_PER_BEAT, clock)
        paintHills(live, at)
        paintTanuki(live, at)
        weather.paintRain(ctx, width, height, clock)
        if (live != null) {
            paintLead(live, at)
            hop?.let { paintHop(live, it, at) }
        }
        paintSparks()
    }

    private fun paintSky() {
        val sky = ctx.createLinearGradient(0.0, 0.0, 0.0, height * HORIZON)
        // 昼と夕方も、和音に合わせて少し色が動く。
        val sway = (hue - MIDDLE_HUE) * 0.22
        fun stop(at: Double, night: Tint, day: Tint, dusk: Tint, grey: Tint) =
            sky.addColorStop(at, weather.blend(night, day, dusk, grey, 0.85).css())
        stop(
            0.0, Tint.of(hue - 14, 50.0, 7.0), Tint.of(DAY_HUE + sway, 62.0, 35.0 + 4 * energy),
            Tint.of(262 + sway, 40.0, 24.0), Tint.of(216 + sway, 15.0, 36.0),
        )
        stop(
            0.55, Tint.of(hue, 48.0, 11 + 7 * energy), Tint.of(DAY_HUE - 6 + sway, 62.0, 46.0 + 7 * energy),
            Tint.of(328 + sway, 42.0, 38 + 6 * energy), Tint.of(212 + sway, 14.0, 46.0 + 4 * energy),
        )
        stop(
            1.0, Tint.of(hue + 46, 50.0, 24 + 17 * energy), Tint.of(DAY_HUE - 14 + sway, 66.0, 68.0 + 8 * energy),
            Tint.of(24 + sway * 0.5, 80.0, 58 + 8 * energy), Tint.of(206 + sway, 16.0, 60.0 + 6 * energy),
        )
        ctx.fillStyle = sky
        ctx.fillRect(0.0, 0.0, width, height)

        // ここから先は光なので、重なるほど明るくなる。
        ctx.asDynamic().globalCompositeOperation = "lighter"
        for (pitch in 0 until 12) {
            val level = glows[pitch]
            if (level < 0.02) continue
            // 高さの近い音どうしが離れて見えるよう、五度の並びで横に置く。
            val place = (pitch * 7).mod(12)
            val drift = if (calm) 0.0 else sin(clock * 0.23 + place)
            val x = width * ((place + 0.5) / 12) + drift * width * 0.05
            val y = height * (0.26 + 0.10 * sin(place * 1.7) + 0.02 * sin(clock * 0.31 + pitch))
            glow(spriteHue(hueOf(pitch)), x, y, width * 0.30 + 40, height * 0.27, level * (0.20 + 0.10 * energy + 0.12 * chordHit) * (1 - 0.45 * weather.bright))
        }
        ctx.asDynamic().globalCompositeOperation = "source-over"
    }

    private fun paintStars(at: Double) {
        val dark = weather.night * (1 - weather.overcast)
        for (star in stars) {
            val twinkle = if (calm) 0.0 else 0.18 * sin(clock * 1.3 + star.phase)
            val x = (star.x * width - at * STAR_FLOW).mod(width)
            val size = star.size * (1 + star.flash * 1.3)
            ctx.fillStyle = "rgba(255,255,255,${((0.34 + twinkle) * dark + star.flash * (0.45 + 0.15 * dark)).coerceIn(0.0, 1.0)})"
            ctx.fillRect(x, star.y * height * HORIZON * 0.8, size, size)
        }
    }

    private fun paintSun() {
        val shown = (1 - weather.night * 1.6).coerceAtLeast(0.0) * (1 - 0.88 * weather.overcast)
        if (shown < 0.02) return
        val x = width * SKY_X
        // 夕方は沈みかける。
        val y = height * (SKY_Y + 0.27 * weather.dusk + 0.4 * weather.night)
        val warm = 46 - 24 * weather.dusk
        val radius = min(width, height) * 0.07 * (1 + 0.10 * moon)
        glowRound(30, x, y, radius * (4.2 + 1.6 * moon), (0.45 + 0.30 * moon) * shown)
        ctx.globalAlpha = shown
        val face = ctx.createRadialGradient(x, y, radius * 0.1, x, y, radius)
        face.addColorStop(0.0, hsl(warm + 6, 100, 94))
        face.addColorStop(0.75, hsl(warm, 100, 80 - 8 * weather.dusk))
        face.addColorStop(1.0, hsl(warm - 4, 96, 70 - 8 * weather.dusk))
        ctx.fillStyle = face
        circle(x, y, radius)
        ctx.globalAlpha = 1.0
    }

    private fun paintMoon() {
        val shown = ((weather.night - 0.35) / 0.65).coerceAtLeast(0.0) * (1 - 0.88 * weather.overcast)
        if (shown < 0.02) return
        val x = width * SKY_X
        val y = height * (SKY_Y + 0.30 * (1 - weather.night))
        val radius = min(width, height) * 0.095 * (1 + 0.06 * moon)
        glowRound(spriteHue(hue + 20), x, y, radius * (3.6 + 1.4 * moon), (0.40 + 0.30 * moon) * shown)
        ctx.globalAlpha = shown
        val face = MoonFace.canvas
        if (face != null) {
            ctx.asDynamic().imageSmoothingQuality = "high"
            ctx.drawImage(face, x - radius, y - radius, radius * 2, radius * 2)
        } else {
            ctx.fillStyle = hsl(45.0, 10, 78)
            circle(x, y, radius)
        }
        // 空の色が、うっすら映る。
        ctx.fillStyle = hsl(hue + 20, 70, 72, 0.12)
        circle(x, y, radius)
        ctx.globalAlpha = 1.0
    }

    private fun paintHills(live: LiveAppreciation?, at: Double) {
        // 奥の山ほどゆっくり流れる。形は、周期の合わない波を重ねただけ。
        for (layer in 0..1) {
            val base = height * (HORIZON + 0.02 + layer * 0.055)
            val tall = height * (0.10 - layer * 0.03)
            val shift = at * (1.1 + layer * 1.6)
            ctx.fillStyle = weather.blend(
                Tint.of(hue + 22 - layer * 12, 36.0, 19 + 5 * energy - layer * 6),
                Tint.of(172.0 - layer * 26, 30.0, 47.0 - layer * 9 + 4 * energy),
                Tint.of(318.0 - layer * 22, 30.0, 34.0 - layer * 8),
                Tint.of(200.0, 12.0, 40.0 - layer * 7), 0.6,
            ).css()
            ridge { x ->
                val u = (x + shift) / 70 + layer * 40
                base - tall * (0.5 + 0.30 * sin(u) + 0.16 * sin(u * 2.3 + 1) + 0.08 * sin(u * 5.1))
            }
        }
        val near = ctx.createLinearGradient(0.0, height * 0.78, 0.0, height)
        val soil = Tint.of(160.0, 14.0, 24.0)
        near.addColorStop(
            0.0, weather.blend(Tint.of(hue - 6, 42.0, 11.0), Tint.of(122.0, 36.0, 28.0), Tint.of(286.0, 32.0, 17.0), soil, 0.5).css(),
        )
        near.addColorStop(
            1.0, weather.blend(Tint.of(hue - 6, 45.0, 4.0), Tint.of(134.0, 42.0, 13.0), Tint.of(280.0, 34.0, 7.0), soil, 0.3).css(),
        )
        ctx.fillStyle = near
        paintTrees(live, at)
        val top = ridge { x -> ground(live, at + (x - nowX()) / stepWidth()) }
        ctx.strokeStyle = hsl(hue + 30, 75, 70, 0.35 + 0.35 * moon)
        ctx.lineWidth = 1.5
        ctx.beginPath()
        top.forEachIndexed { index, y -> if (index == 0) ctx.moveTo(0.0, y) else ctx.lineTo(index * RIDGE_STEP, y) }
        ctx.stroke()
    }

    /**
     * たぬきが「今」から何ステップ前へ出ているか。周期の合わない波を 2 つ重ね、前へ出たり
     * 後ろへ下がったりする。[at] で微分したものが [strollPace]。
     */
    private fun stroll(at: Double): Double {
        val u = at * STROLL_TURN
        return STROLL * (0.8 * sin(u) + 0.2 * sin(u * 2.3))
    }

    private fun strollPace(at: Double): Double {
        val u = at * STROLL_TURN
        return STROLL * STROLL_TURN * (0.8 * cos(u) + 0.46 * cos(u * 2.3))
    }

    /** 「今」のまわりを歩く。足は地面に対して進むぶんだけ運ぶので、滑って見えない。 */
    private fun paintTanuki(live: LiveAppreciation?, at: Double) {
        val unit = stepWidth() * TANUKI_SIZE
        val walking = live != null && at >= 0
        val snack = snack?.takeIf { walking }
        val visit = visit?.takeIf { walking }
        val ahead = if (walking && !calm) snack?.ahead(at) ?: visit?.ahead(at) ?: stroll(at) else 0.0
        val pace = if (walking && !calm) 1 + strollPace(at) else 1.0
        val place = at + ahead
        val here = ground(live, place)
        // 光はたぬきの後ろに。前に置くと、顔がかすむ。
        val potato = snack?.potato(at, sky = height / unit)
        if (potato != null) glowRound(30, nowX() + potato.offset * stepWidth(), ground(live, at + potato.offset) - potato.height * unit, 26 * unit, 0.5)
        val stride = stepWidth() * STEPS_PER_BEAT / 2 / unit
        val facing = visit?.facing(at) ?: 1.0
        val front = if (facing < 0) -1 else 1
        tanuki.draw(
            ctx, nowX() + ahead * stepWidth(), here, unit, clock,
            walk = when {
                !walking || snack?.standing(at) == true -> null
                else -> snack?.walk(at, stride) ?: visit?.walk(at, stride) ?: LightTanuki.Walk(at / STEPS_PER_BEAT, pace * stride)
            },
            facing = facing,
            floor = { far -> (here - ground(live, place + front * far * unit / stepWidth())) / unit },
        )
        visit?.cub(at)?.let { spot -> paintCub(live, visit, at, spot, unit * CubVisit.SIZE, stride) }
        if (potato == null) return
        val spot = at + potato.offset
        val x = nowX() + potato.offset * stepWidth()
        val y = ground(live, spot) - potato.height * unit
        val lean = atan((ground(live, spot + 1) - ground(live, spot - 1)) / (2 * stepWidth()))
        PotatoSnack.paint(ctx, potato, x, y, unit, lean)
    }

    private fun paintCub(live: LiveAppreciation?, visit: CubVisit, at: Double, ahead: Double, unit: Double, stride: Double) {
        val place = at + ahead
        val here = ground(live, place)
        cub.draw(
            ctx, nowX() + ahead * stepWidth(), here, unit, clock,
            walk = visit.cubWalk(at, stride),
            floor = { far -> (here - ground(live, place + far * unit / stepWidth())) / unit },
        )
    }

    /** 旋律の帯に乗ったこだぬき。帯は動かないので、足元は平ら。 */
    private fun paintHop(live: LiveAppreciation, hop: CubHop, at: Double) {
        val unit = stepWidth() * TANUKI_SIZE * CubVisit.SIZE
        val ahead = hop.ahead(at)
        val place = at + ahead
        val spot = hop.spot(at)
        fun foot(midi: Int?) = if (midi == null) ground(live, place) else leadY(midi) - THICK / 2
        val arc = 4 * spot.turn * (1 - spot.turn) * stepWidth() * (0.9 + 0.4 * spot.steps)
        val y = foot(spot.from) + (foot(spot.to) - foot(spot.from)) * spot.turn - arc
        val grounded = !spot.flying && spot.from == null
        cub.draw(
            ctx, nowX() + ahead * stepWidth(), y, unit, clock,
            walk = hop.walk(at, stepWidth() * STEPS_PER_BEAT / 2 / (stepWidth() * TANUKI_SIZE)),
            floor = { far -> if (grounded) (y - ground(live, place + far * unit / stepWidth())) / unit else 0.0 },
        )
    }

    /**
     * [step] の位置で、次の場面・ジャンルまでの進み具合（0〜1）と、
     * 切り替わり直前のひらけた草原（[clearing]）かどうか。
     */
    private fun floraStage(live: LiveAppreciation?, at: Double, step: Double): Pair<Double, Boolean> {
        if (live == null) return 0.45 to false
        if (step < 0.0) return 0.0 to false
        val block = live.seenAt(floor(step).toInt()) ?: live.seenAt(floor(at).toInt()) ?: return 0.45 to false
        val blockSteps = Appreciation.BLOCK * STEPS_PER_BAR
        val endingStep = (block.status.ending || block.status.djTransition) && (step - block.startStep) >= (Appreciation.BLOCK - Appreciation.ENDING_BARS) * STEPS_PER_BAR
        val closingStep = block.status.progression == Appreciation.ENDING || block.status.progression == Appreciation.BRIDGE
        val into = (block.status.blocksIntoEra - 1) + ((step - block.startStep) / blockSteps).coerceIn(0.0, 1.0)
        val progress = (into / block.status.eraBlocks.coerceAtLeast(1)).coerceIn(0.0, 1.0)
        return progress to (endingStep || closingStep)
    }

    /** 手前の丘に立つ木と草。場所と形は番号から決まり、進み具合に合わせて草原から森へ移る。 */
    private fun paintTrees(live: LiveAppreciation?, at: Double) {
        val unit = stepWidth()
        val first = floor((at - nowX() / unit) / FLORA_STEPS).toInt() - 1
        val last = ceil((at + (width - nowX()) / unit) / FLORA_STEPS).toInt() + 1
        ctx.beginPath()
        for (index in first..last) {
            val dice = Random(index * 7919 + 11)
            val step = (index + dice.nextDouble() * 0.75) * FLORA_STEPS
            val x = nowX() + (step - at) * unit
            val (progress, clearing) = floraStage(live, at, step)
            val treeChance = if (clearing) 0.0 else 0.06 + 0.74 * (progress * 0.65 + progress * progress * 0.35)
            val roll = dice.nextDouble()
            if (roll < treeChance) {
                val foot = ground(live, step) + 4
                val growth = 0.65 + 0.50 * progress
                val tall = height * (0.042 + 0.052 * dice.nextDouble()) * growth
                val half = tall * 0.24
                val lean = if (calm) 0.0 else sin(clock * 0.9 + index) * tall * 0.02
                for (tier in 0..2) {
                    val bottom = foot - tall * (0.08 + tier * 0.26)
                    val spread = half * (1 - tier * 0.26)
                    ctx.moveTo(x - spread, bottom)
                    ctx.lineTo(x + lean * (tier + 1), bottom - tall * 0.42)
                    ctx.lineTo(x + spread, bottom)
                }
                ctx.rect(x - tall * 0.03, foot - tall * 0.1, tall * 0.06, tall * 0.12)
            } else {
                val grassChance = if (clearing) 0.80 else (0.72 - 0.35 * progress)
                if (dice.nextDouble() < grassChance) {
                    val foot = ground(live, step) + 3
                    val blades = 3 + dice.nextInt(3)
                    val bladeWidth = (unit * 0.11).coerceIn(1.2, 2.4)
                    val spread = unit * 0.55
                    for (blade in 0 until blades) {
                        val frac = if (blades <= 1) 0.0 else blade.toDouble() / (blades - 1) * 2 - 1
                        val baseX = x + frac * spread * 0.45
                        val bladeTall = height * (0.015 + 0.018 * dice.nextDouble())
                        val sway = if (calm) 0.0 else sin(clock * 1.6 + index + blade) * bladeTall * 0.18
                        val tipX = baseX + frac * spread + sway
                        ctx.moveTo(baseX - bladeWidth, foot)
                        ctx.lineTo(tipX, foot - bladeTall)
                        ctx.lineTo(baseX + bladeWidth, foot)
                    }
                }
            }
        }
        ctx.fill()
    }

    /** 上の縁が [top] の山を塗り、縁の高さを返す。 */
    private fun ridge(top: (Double) -> Double): List<Double> {
        val edge = List(ceil(width / RIDGE_STEP).toInt() + 1) { top(it * RIDGE_STEP) }
        ctx.beginPath()
        ctx.moveTo(0.0, height)
        edge.forEachIndexed { index, y -> ctx.lineTo(index * RIDGE_STEP, y) }
        ctx.lineTo((edge.size - 1) * RIDGE_STEP, height)
        ctx.closePath()
        ctx.fill()
        return edge
    }

    /** [at] ステップ目の、手前の丘の高さ。ベースの高さをならしたもの。 */
    private fun ground(live: LiveAppreciation?, at: Double): Double {
        val swell = 0.012 * sin(at * 0.21) + 0.006 * sin(at * 0.53 + 2)
        val from = floor(at / GROUND_STEPS)
        val t = at / GROUND_STEPS - from
        val ease = t * t * (3 - 2 * t)
        val here = bassAt(live, (from * GROUND_STEPS).toInt())
        val next = bassAt(live, ((from + 1) * GROUND_STEPS).toInt())
        return height * (0.945 - 0.075 * (here + (next - here) * ease) - swell)
    }

    /** [step] で鳴っているベースの高さ（0〜1）。 */
    private fun bassAt(live: LiveAppreciation?, step: Int): Double {
        if (live == null || step < 0) return 0.4
        val now = bassIn(live.seenAt(step), step)
        // 曲調が替わったところは、前の丘から少しずつ移す。急に変わると、段が付いて見える。
        return if (turned >= 1) now else bassIn(live.formerAt(step), step).let { it + (now - it) * turned }
    }

    private fun bassIn(block: SeenBlock?, step: Int): Double {
        if (block == null) return 0.4
        val note = block.bass.lastOrNull { it.step <= step } ?: block.bass.firstOrNull() ?: return 0.4
        return ((note.midi - BASS_LOW).toDouble() / (BASS_HIGH - BASS_LOW)).coerceIn(0.0, 1.0)
    }

    private fun paintLead(live: LiveAppreciation, at: Double) {
        val unit = stepWidth()
        val nowX = nowX()
        val first = floor(at - nowX / unit).toInt() - STEPS_PER_BAR
        val last = ceil(at + (width - nowX) / unit).toInt()
        val notes = generateSequence(max(first, 0)) { it + 1 }.takeWhile { it <= last }
            .mapNotNull { live.seenAt(it) }.distinct()
            // 曲調が替わったら、前の曲調の続きは鳴らない。
            .flatMap { block -> block.lead.filter { it.step in first..last && live.seenAt(it.step) === block } }.toList()
        fun x(step: Double) = nowX + (step - at) * unit
        // 左の端では、溶けるように消える。
        fun fade(x: Double) = (x / (width * 0.16)).coerceIn(0.0, 1.0)

        // 明るい空では、光の帯が埋もれないよう、濃くして縁を付ける。
        val bright = weather.bright

        // 旋律のつながり。間が空いたところは切る。
        ctx.asDynamic().lineCap = "round"
        ctx.lineWidth = 1.5
        for ((a, b) in notes.zipWithNext()) {
            val end = x(min(a.step + a.length, b.step.toDouble()))
            val start = x(b.step.toDouble())
            if (b.step - a.step - a.length > JOIN_STEPS || start < 0) continue
            val alpha = (if (b.step > at) 0.16 + 0.24 * bright else 0.42 + 0.3 * bright) * fade(end)
            if (alpha <= 0) continue
            ctx.strokeStyle = hsl(hueOf(b.role), 80, 74 + 10 * bright, alpha)
            ctx.beginPath()
            ctx.moveTo(end, leadY(a.midi))
            val middle = (end + start) / 2
            ctx.bezierCurveTo(middle, leadY(a.midi), middle, leadY(b.midi), start, leadY(b.midi))
            ctx.stroke()
        }

        var labelled = Double.NEGATIVE_INFINITY
        ctx.font = "600 11px system-ui, sans-serif"
        for (note in notes) {
            val left = x(note.step.toDouble())
            val right = max(x(note.step + note.length), left + THICK)
            if (right < 0) continue
            val y = leadY(note.midi)
            val color = hueOf(note.role)
            val sounding = at >= note.step && at < note.step + note.length
            val alpha = (if (note.step > at) 0.26 + 0.3 * bright else if (sounding) 1.0 else 0.72) * fade((left + right) / 2)
            if (note.step <= at) {
                ctx.asDynamic().globalCompositeOperation = "lighter"
                // 鳴り終わったところまでを光らせる。
                val lit = min(right, max(nowX, left + THICK))
                glow(spriteHue(color), (left + lit) / 2, y, (lit - left) / 2 + 22, 24.0, alpha * (if (sounding) 0.75 else 0.34))
                ctx.asDynamic().globalCompositeOperation = "source-over"
            }
            if (bright > 0.05) {
                ctx.fillStyle = "rgba(10,24,58,${0.5 * bright * alpha})"
                pill(left - 2.5, y - THICK / 2 - 2.5, right - left + 5, THICK + 5)
            }
            ctx.fillStyle = hsl(color, 82, if (sounding) 84 + 4 * bright else 70 + 4 * bright, alpha)
            pill(left, y - THICK / 2, right - left, THICK)
            if (note.step <= at && left - labelled >= LABEL_SPACING) {
                labelled = left
                if (bright > 0.05) {
                    ctx.strokeStyle = "rgba(10,24,58,${0.55 * bright * alpha})"
                    ctx.lineWidth = 2.6
                    ctx.strokeText(midiName(note.midi), left, y - THICK)
                }
                ctx.fillStyle = "rgba(255,255,255,${0.85 * alpha})"
                ctx.fillText(midiName(note.midi), left, y - THICK)
            }
        }
        for (ring in rings) {
            val t = ring.age / RING_SECONDS
            ctx.strokeStyle = hsl(ring.hue, 85, 80, (1 - t) * 0.7)
            ctx.lineWidth = 2 * (1 - t) + 0.5
            ctx.beginPath()
            ctx.arc(x(ring.step.toDouble()), ring.y, 6 + 26 * (1 - (1 - t) * (1 - t)), 0.0, 2 * PI)
            ctx.stroke()
        }
    }

    private fun paintSparks() {
        for (spark in sparks) {
            if (spark.life <= 0) continue
            ctx.fillStyle = hsl(spark.hue, 90, 80, spark.life * 0.9)
            ctx.fillRect(spark.x, spark.y, spark.size, spark.size)
        }
    }

    // --- 場所と色 -----------------------------------------------------------

    private fun nowX(): Double = width * NOW

    private fun stepWidth(): Double = (width / SHOWN_STEPS).coerceIn(9.0, 22.0)

    private fun leadY(midi: Int): Double {
        val t = ((midi - LEAD_LOW).toDouble() / (LEAD_HIGH - LEAD_LOW)).coerceIn(0.0, 1.0)
        return height * (LEAD_BOTTOM - (LEAD_BOTTOM - LEAD_TOP) * t)
    }

    /**
     * 五度で隣り合う（よく続く）和音ほど、近い色になる。
     * 夜空で濁って見える黄や茶は通らず、青緑から桃色までのあいだを行き来する。
     */
    private fun hueOf(root: Int): Double = MIDDLE_HUE + HUE_SWING * sin((root * 7).mod(12) * PI / 6 - PI / 6)

    private fun hueOf(role: NoteRole): Double = when (role) {
        NoteRole.CHORD_TONE -> 158.0
        NoteRole.SCALE_TONE -> 205.0
        NoteRole.OUTSIDE -> 320.0
    }

    /** サビは明るく、短調の和音は少し沈む。 */
    private fun energyOf(section: SongBuilder.Section, chord: Chord): Double {
        val base = when (section) {
            SongBuilder.Section.CHORUS -> 1.0
            SongBuilder.Section.B_MELODY -> 0.55
            else -> 0.35
        }
        return if (chord.quality == ChordQuality.MINOR) base * 0.75 else base
    }

    private fun hsl(hue: Double, saturation: Number, light: Number, alpha: Double = 1.0): String =
        "hsla(${hue.toInt()},$saturation%,$light%,$alpha)"

    private fun circle(x: Double, y: Double, radius: Double) {
        ctx.beginPath()
        ctx.arc(x, y, radius, 0.0, 2 * PI)
        ctx.fill()
    }

    private fun pill(x: Double, y: Double, w: Double, h: Double) {
        val r = min(h, w) / 2
        ctx.beginPath()
        ctx.moveTo(x + r, y)
        ctx.arcTo(x + w, y, x + w, y + h, r)
        ctx.arcTo(x + w, y + h, x, y + h, r)
        ctx.arcTo(x, y + h, x, y, r)
        ctx.arcTo(x, y, x + w, y, r)
        ctx.closePath()
        ctx.fill()
    }

    private fun spriteHue(hue: Double): Int = (hue.mod(360.0) / 30).toInt() * 30

    private fun glowRound(hue: Int, x: Double, y: Double, radius: Double, alpha: Double) = glow(hue, x, y, radius, radius, alpha)

    /** にじんだ光を、幅と高さを決めて置く。 */
    private fun glow(hue: Int, x: Double, y: Double, halfWidth: Double, halfHeight: Double, alpha: Double) {
        ctx.globalAlpha = alpha.coerceIn(0.0, 1.0)
        ctx.drawImage(sprite(hue), x - halfWidth, y - halfHeight, halfWidth * 2, halfHeight * 2)
        ctx.globalAlpha = 1.0
    }

    private fun sprite(hue: Int): HTMLCanvasElement = sprites.getOrPut(hue) {
        val made = document.createElement("canvas") as HTMLCanvasElement
        made.width = SPRITE
        made.height = SPRITE
        val pen = made.getContext("2d") as CanvasRenderingContext2D
        val half = SPRITE / 2.0
        val light = pen.createRadialGradient(half, half, 0.0, half, half, half)
        light.addColorStop(0.0, hsl(hue.toDouble(), 85, 66, 1.0))
        light.addColorStop(0.35, hsl(hue.toDouble(), 85, 58, 0.42))
        light.addColorStop(1.0, hsl(hue.toDouble(), 85, 50, 0.0))
        pen.fillStyle = light
        pen.fillRect(0.0, 0.0, SPRITE.toDouble(), SPRITE.toDouble())
        made
    }

    private companion object {
        /** まだ何も聞こえていないときの位置。最初の音も「これから」に見せる。 */
        const val BEFORE_FIRST = -0.5

        const val STARS = 90

        /** 星が 1 ステップに流れる長さ（画素）。 */
        const val STAR_FLOW = 0.35

        /** 空の細かさ（1 点あたりの画素）と、手前を何回描くごとに描くか。 */
        const val SKY_DETAIL = 0.25
        const val SKY_EVERY = 3

        /** これより間が空き続けたら軽くする（秒）。加減は [EASE_SECONDS] に一度だけ。 */
        const val SLOW_PACE = 0.024
        const val EASE_SECONDS = 1.5
        const val MAX_EVERY = 3
        const val MAX_SPARKS = 90
        const val SPRITE = 128

        /** 画面の幅に見えるステップ数（2 小節強）と、「今」の位置。 */
        const val SHOWN_STEPS = 36.0
        const val NOW = 0.5

        const val HORIZON = 0.80

        /** 月と太陽の位置。左上にはコードの名前、右上には進行の名前が出る。 */
        const val SKY_X = 0.27
        const val SKY_Y = 0.32
        const val DAY_HUE = 210.0

        /** ジャンルが替わる何ステップ前から、たぬきが光にほどけるか。 */
        const val SCATTER_STEPS = 10
        const val RIDGE_STEP = 6.0

        /** 丘は半拍ごとの高さをつないで作る。 */
        const val GROUND_STEPS = 2

        const val BASS_LOW = 28
        const val BASS_HIGH = 52

        /** リードの実際の音域（C4〜C6）と、それを描く上下の端。上は文字のぶんを空ける。 */
        const val LEAD_LOW = 60
        const val LEAD_HIGH = 84
        const val LEAD_TOP = 0.27
        const val LEAD_BOTTOM = 0.74
        const val THICK = 9.0

        /** 旋律の線をつなぐ、音の間の上限（ステップ）。 */
        const val JOIN_STEPS = 3.0
        const val LABEL_SPACING = 32.0
        const val RING_SECONDS = 0.7

        /** 粒を流す速さの目安（1 ステップの秒数）。 */
        const val STEP_SECONDS = 0.125

        /** たぬきの大きさ（1 ステップの幅に対する、座標 1 の長さ）。 */
        const val TANUKI_SIZE = PotatoSnack.UNIT
        const val STEPS_PER_BEAT = 4

        /** たぬきが前後に動く幅（ステップ）と、行って戻るまで（8 小節）の速さ。 */
        const val STROLL = 8.0
        const val STROLL_TURN = 2 * PI / 128

        /** 曲調の替わり目で、丘の形を移す時間（秒）。 */
        const val TURN_SECONDS = 0.9

        const val MIDDLE_HUE = 250.0
        const val HUE_SWING = 78.0
        /** 木や草の間隔の目安（ステップ）。 */
        const val FLORA_STEPS = 2.4

        val STILL_CHORD = setOf(0, 4, 7)
    }
}
