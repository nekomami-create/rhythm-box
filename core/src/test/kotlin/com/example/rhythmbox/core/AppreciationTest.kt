package com.example.rhythmbox.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** 鑑賞モード：終わりなく続きを作っていく [Appreciation.Stream]。 */
class AppreciationTest {

    @Test
    fun `starts with one block already made`() {
        val stream = Appreciation.Stream(Genre.JPOP, MusicKey(0, Scale.MAJOR), random = Random(1))
        assertEquals(Appreciation.BLOCK, stream.barCount)
        val plan = stream.plan()
        assertEquals(Appreciation.BLOCK, plan.barCount)
    }

    @Test
    fun `every grow adds exactly one block`() {
        val stream = Appreciation.Stream(Genre.ROCK, MusicKey(0, Scale.MAJOR), random = Random(2))
        val before = stream.barCount
        repeat(20) { i ->
            stream.grow()
            assertEquals(before + (i + 1) * Appreciation.BLOCK, stream.barCount)
        }
    }

    @Test
    fun `the plan is always playable end to end`() {
        // patternAt / chordAt が全小節ぶん引けること（範囲外や null で落ちない）。
        val stream = Appreciation.Stream(Genre.CITY_POP, MusicKey(0, Scale.MAJOR), random = Random(3))
        repeat(30) { stream.grow() }
        val plan = stream.plan()
        assertEquals(stream.barCount, plan.barCount)
        for (bar in 0 until plan.barCount) {
            assertNotNull(plan.chordAt(bar))
            assertNotNull(plan.patternAt(bar))
        }
    }

    @Test
    fun `past blocks never change once made`() {
        // これが本題。パターンをスロットで使い回す作りだと、あとのブロックが
        // 同じ場所を上書きしたとき、もう鳴らし終えたはずの昔の小節まで
        // 中身が変わって見えてしまっていた。増やしっぱなしにして直した。
        val stream = Appreciation.Stream(Genre.DANCE, MusicKey(0, Scale.MAJOR), random = Random(4))
        stream.grow() // bar 4 も読める数（8 小節）まで先に伸ばしておく
        val first = stream.plan()
        val chord0 = first.chordAt(0)
        val lead00 = first.patternAt(0).leadAt(0, 0)
        val chord4 = first.chordAt(4)

        repeat(300) { stream.grow() } // 十分な回数、スロット使い回しなら何周も上書きされる量

        val later = stream.plan()
        assertEquals(chord0, later.chordAt(0))
        assertEquals(lead00, later.patternAt(0).leadAt(0, 0))
        assertEquals(chord4, later.chordAt(4))
    }

    @Test
    fun `the same seed always gives the same music, even across a scene change`() {
        // ジャンルは始まってから変わらないので、「場面が変わった」は
        // blocksIntoEra が 1 に戻ることで見分ける。
        val a = Appreciation.Stream(null, null, random = Random(55))
        val b = Appreciation.Stream(null, null, random = Random(55))
        var sawSceneChange = false
        repeat(200) {
            a.grow()
            b.grow()
            if (a.status.blocksIntoEra == 1) sawSceneChange = true
        }
        assertTrue("200 ブロックのうちに一度も場面が変わらなかった", sawSceneChange)
        val planA = a.plan()
        val planB = b.plan()
        assertEquals(planA.barCount, planB.barCount)
        for (bar in 0 until planA.barCount) {
            assertEquals("bar $bar", planA.chordAt(bar), planB.chordAt(bar))
        }
        assertEquals(a.status, b.status)
    }

    @Test
    fun `a chosen genre never changes, and a chosen key holds until the next scene`() {
        val stream = Appreciation.Stream(Genre.HARD_ROCK, MusicKey(9, Scale.NATURAL_MINOR), random = Random(6))
        assertEquals(Genre.HARD_ROCK, stream.status.genre)
        assertEquals(MusicKey(9, Scale.NATURAL_MINOR), stream.status.key)
        var previous = stream.status
        repeat(200) {
            stream.grow()
            val now = stream.status
            assertEquals("ジャンルは始まってから変わらない", Genre.HARD_ROCK, now.genre)
            if (now.blocksIntoEra != 1) {
                assertEquals("同じ場面の間は調も変わらない", previous.key, now.key)
            }
            previous = now
        }
    }

    @Test
    fun `a bar that moves mid-way anticipates the next bar's chord`() {
        // 1 小節に 1 和音のままだと進行がずっと同じ速さでしか動かない。
        // ときどき後半だけ次の小節の和音を先取りすることを確かめる。
        // 動く位置そのものにも幅を持たせたので、真ん中固定ではなく
        // 実際に切り替わったステップを都度 nextChangeStepAt で読む。
        val stream = Appreciation.Stream(Genre.JPOP, MusicKey(0, Scale.MAJOR), random = Random(3))
        val blocks = mutableListOf(stream.status)
        repeat(31) { stream.grow(); blocks += stream.status }
        val plan = stream.plan()
        var sawMovement = false
        // 途中で変わることが決まっている進行（SG進行など）の小節は、先取りではないので除く。
        for (bar in 0 until plan.barCount - Appreciation.BLOCK) {
            val block = bar / Appreciation.BLOCK
            if (blocks[block].progression.passing.isNotEmpty()) continue
            // 場面の最後は、終止形で和音が動く。
            if (blocks[block + 1].blocksIntoEra == 1 && bar % Appreciation.BLOCK == Appreciation.BLOCK - 2) continue
            // ブロック最後の小節は「次の小節」ではなく「ブロック最初」に戻る、
            // 別の仕組み（下の別テストで確認する）。ここでは対象外にする。
            if ((bar + 1) % Appreciation.BLOCK == 0) continue
            val changeStep = plan.nextChangeStepAt(bar, 0)
            if (changeStep == STEPS_PER_BAR) continue
            val afterChange = plan.chordAt(bar, changeStep)
            val next = plan.chordAt(bar + 1, 0)
            // 裏コード（次の和音の半音上の 7th）は先取りではなくドミナントの差し替え。
            if (changeStep == STEPS_PER_BAR / 2 && afterChange == Chord((next.root + 1).mod(12), ChordQuality.SEVENTH)) continue
            sawMovement = true
            assertTrue("後半でだけ動く (step=$changeStep)", changeStep >= STEPS_PER_BAR / 2)
            assertEquals("後半は次の小節の和音を先取りする", next, afterChange)
        }
        assertTrue("30 ブロックのうちに一度も小節内で和音が動かなかった", sawMovement)
    }

    @Test
    fun `when a bar moves mid-way, the lead follows the chord instead of clashing with it`() {
        // 和音だけ先取りして旋律をそのままにすると、切り替わり以降は旧い和音の
        // ために選んだ音が新しい和音の上で鳴ってぶつかる。旋律も同じ
        // 切り替えを見て書くようになったことを、実際の生成結果で確かめる。
        var sawMovement = false
        for (seed in 0 until 40) {
            val stream = Appreciation.Stream(Genre.JPOP, MusicKey(0, Scale.MAJOR), random = Random(seed))
            repeat(20) { stream.grow() }
            val plan = stream.plan()
            for (bar in 0 until plan.barCount) {
                val pattern = plan.patternAt(bar)
                val patternBar = plan.patternBarAt(bar)
                val changeStep = plan.nextChangeStepAt(bar, 0)
                if (changeStep == STEPS_PER_BAR) continue
                sawMovement = true
                // 切り替わり以降の強拍（4 の倍数）の音は、新しい和音の構成音に着地する。
                for (step in (0 until STEPS_PER_BAR step 4).filter { it >= changeStep }) {
                    val newChord = plan.chordAt(bar, step)
                    val newTones = newChord.voicing().map { it.mod(12) }.toSet()
                    val midi = pattern.soundingLead(patternBar, step)
                    if (Pattern.isNote(midi)) {
                        assertTrue(
                            "bar=$bar step=$step ${midiName(midi)} は ${newChord.name} の構成音ではない",
                            midi.mod(12) in newTones,
                        )
                    }
                }
                // 切り替わりの瞬間をまたいで音が伸び続けている（旧い和音のための
                // 音が新しい和音の上でまだ鳴っている）ことも無い。
                assertTrue(
                    "bar=$bar: 切り替わりをまたいで音が伸びている",
                    pattern.leadAt(patternBar, changeStep) != Pattern.TIE,
                )
            }
        }
        assertTrue("一度も小節内で和音が動かなかった", sawMovement)
    }

    @Test
    fun `the last bar of a block can also move mid-way, wrapping back to the block's own first chord`() {
        // 最後の小節だけは次のブロックの頭を先読みできないので、
        // 差し替え先はそのブロック最初の和音に戻る形にしてある。
        // 進行そのものが小節の途中で変わる型があるジャンルでは、見分けが付かない。
        val stream = Appreciation.Stream(Genre.CITY_POP, MusicKey(0, Scale.MAJOR), random = Random(5))
        val statuses = mutableListOf(stream.status)
        repeat(200) { stream.grow(); statuses += stream.status }
        val plan = stream.plan()
        var sawWrap = false
        var blockStart = 0
        while (blockStart + Appreciation.BLOCK <= plan.barCount) {
            val lastBar = blockStart + Appreciation.BLOCK - 1
            val head = plan.chordAt(blockStart, 0)
            val changeStep = plan.nextChangeStepAt(lastBar, 0)
            // 裏コードは、戻る手前に挟まるもの。
            val substitute = changeStep != STEPS_PER_BAR &&
                plan.chordAt(lastBar, changeStep) == Chord((plan.chordAt(lastBar, 0).root + 6).mod(12), ChordQuality.SEVENTH)
            // 進行そのものが最後の小節で動く型も、戻る動きではない。
            val own = statuses[blockStart / Appreciation.BLOCK].progression.passing.any { it.bar % Appreciation.BLOCK == Appreciation.BLOCK - 1 }
            if (changeStep != STEPS_PER_BAR && !substitute && !own) {
                sawWrap = true
                assertTrue("後半でだけ動く (step=$changeStep)", changeStep >= STEPS_PER_BAR / 2)
                assertEquals("最後の小節の後半はブロック最初の和音に戻る", head, plan.chordAt(lastBar, changeStep))
            }
            blockStart += Appreciation.BLOCK
        }
        assertTrue("200 ブロックのうちに一度も最後の小節が半分で動かなかった", sawWrap)
    }

    @Test
    fun `the mid-bar movement doesn't always land on the exact same step`() {
        // タイミングそのものにも幅を持たせたので、同じステップに固定
        // されていないことを確かめる。
        val steps = mutableSetOf<Int>()
        val stream = Appreciation.Stream(Genre.JPOP, MusicKey(0, Scale.MAJOR), random = Random(3))
        repeat(200) { stream.grow() }
        val plan = stream.plan()
        for (bar in 0 until plan.barCount) {
            val changeStep = plan.nextChangeStepAt(bar, 0)
            if (changeStep != STEPS_PER_BAR) steps += changeStep
        }
        assertTrue("切り替わりのタイミングがいつも同じ ($steps)", steps.size > 1)
    }

    @Test
    fun `turn sometimes visits a nearby key, but 起承結 always stay in the scene's key`() {
        // サビだけ、ある確率で属調・下属調・平行調へ寄り道する。サビ以外の幕は
        // 常に場面の調のまま（度数がその調の音階から外れない）ことを確かめる。
        var sawForeignRoot = false
        for (seed in 1..20) {
            val stream = Appreciation.Stream(Genre.JPOP, MusicKey(0, Scale.MAJOR), random = Random(seed.toLong()))
            val homeKey = stream.status.key
            var blockIndex = 0
            while (stream.status.key == homeKey && blockIndex < 20) {
                val section = stream.status.section
                val phraseBlock = blockIndex % Appreciation.PHRASE_BLOCKS
                val plan = stream.plan()
                val firstBar = blockIndex * Appreciation.BLOCK
                if (firstBar + Appreciation.BLOCK <= plan.barCount) {
                    for (i in 0 until Appreciation.BLOCK) {
                        val chord = plan.chordAt(firstBar + i, 0)
                        // IV から V へ半音で上がる途中の ♯IVdim だけは、音階の外でも元の調の動き。
                        val rising = chord == Chord((homeKey.tonic + 6).mod(12), ChordQuality.DIMINISHED)
                        // 場面の最後の結は、♭VI から始まる終止形で終わることがある。
                        val closing = phraseBlock == 3 && i == Appreciation.BLOCK - 2 &&
                            Cadence.entries.any { it.approach(homeKey).first().chord == chord }
                        val diatonic = rising || closing || homeKey.degreeOf(chord) != null
                        if (section == SongBuilder.Section.CHORUS) {
                            if (!diatonic) sawForeignRoot = true
                        } else {
                            assertTrue(
                                "サビ以外は元の調のまま (seed=$seed block=$blockIndex bar=$i section=$section)",
                                diatonic,
                            )
                        }
                    }
                }
                blockIndex++
                stream.grow()
            }
        }
        assertTrue("20 系列も回したのに一度もサビで調から外れなかった", sawForeignRoot)
    }

    @Test
    fun `a scene only changes at a phrase boundary, landing on a cadence first`() {
        // 場面転換がブロックの途中で起きると、進行が終止しないまま
        // 断ち切られたように聞こえる。起承転結の区切り（4 ブロックごと）
        // でしか変わらず、しかもその最後の 2 小節が終止形で着地することを確かめる。
        val stream = Appreciation.Stream(Genre.HARD_ROCK, MusicKey(9, Scale.NATURAL_MINOR), random = Random(6))
        val startKey = stream.status.key
        // ジャンルは変わらないので、場面転換は blocksIntoEra が 1 に戻ることで見分ける。
        var blocksGrown = 0
        while (true) {
            stream.grow()
            blocksGrown++
            if (stream.status.blocksIntoEra == 1) break
        }
        assertEquals("句（4 ブロック）の区切りでしか変わらない", 0, blocksGrown % 4)

        val plan = stream.plan()
        val lastBar = blocksGrown * Appreciation.BLOCK - 1
        val sounding = startKey.diatonicChords()[0]
        assertEquals("結の最後はトニックに着地する", sounding, plan.chordAt(lastBar))
        val before = listOf(0, 8).map { plan.chordAt(lastBar - 1, it) }
        assertTrue(
            "その 1 小節前は、どれかの終止形 $before",
            Cadence.entries.any { cadence ->
                val moves = cadence.approach(startKey)
                before == listOf(moves.first().chord, moves.last().chord)
            },
        )
    }

    @Test
    fun `each 16-bar phrase keeps non-chorus blocks on one progression and chorus blocks on another`() {
        // ブロックごとに進行をまるごと引き直すと、コードが毎回よそへ飛んでしまう。
        // 非サビは mainProgression、サビは turnProgression で揃っていることを確かめる。
        val stream = Appreciation.Stream(Genre.JPOP, MusicKey(0, Scale.MAJOR), random = Random(11))
        val statuses = mutableListOf(stream.status)
        repeat(3) { stream.grow(); statuses += stream.status } // init の 1 回とあわせて 1 句（4 ブロック）

        val nonChorus = statuses.filter { it.section != SongBuilder.Section.CHORUS }
        val chorus = statuses.filter { it.section == SongBuilder.Section.CHORUS }
        assertTrue("非サビとサビが両方ある", nonChorus.isNotEmpty() && chorus.isNotEmpty())
        assertEquals("非サビは同じ進行", 1, nonChorus.map { it.progression }.distinct().size)
        assertEquals("サビは同じ進行", 1, chorus.map { it.progression }.distinct().size)
        assertTrue("サビは別の進行になる", nonChorus.first().progression != chorus.first().progression)

        val plan = stream.plan()
        fun rootsOf(block: Int): List<Int> =
            (0 until Appreciation.BLOCK).map { plan.chordAt(block * Appreciation.BLOCK + it).root }

        val nonChorusIndices = statuses.indices.filter { statuses[it].section != SongBuilder.Section.CHORUS }
        val chorusIndices = statuses.indices.filter { statuses[it].section == SongBuilder.Section.CHORUS }
        if (nonChorus.first().progression.degrees.size <= Appreciation.BLOCK && nonChorusIndices.size >= 2) {
            val base = rootsOf(nonChorusIndices.first())
            nonChorusIndices.drop(1).forEach { idx ->
                assertEquals("非サビどうしは同じ根音並び", base, rootsOf(idx))
            }
        }
        assertTrue("サビは非サビと別の根音並びになる", rootsOf(nonChorusIndices.first()) != rootsOf(chorusIndices.first()))
    }

    @Test
    fun `ninety seconds of one genre moves through at least three progressions`() {
        for (genre in Genre.entries) for (seed in 0 until 60) {
            val stream = Appreciation.Stream(genre, MusicKey(0), random = Random(seed), wander = true)
            val era = mutableListOf(stream.status)
            while (!stream.status.ending && !stream.status.djTransition) { stream.grow(); era += stream.status }
            // ブルースは、12 小節を回り続けるのが持ち味なので替えない。
            if (era.first { it.section != SongBuilder.Section.CHORUS }.progression.long) continue
            val kinds = era.map { it.progression }.distinct()
            assertTrue("${genre.label} $seed ${kinds.map { it.name }}", kinds.size >= 3)
            // サビは最後まで同じ。終わりの着地だけは、サビの番でも元の進行に戻る。
            val chorus = era.dropLast(1).filter { it.section == SongBuilder.Section.CHORUS }.map { it.progression }.distinct()
            assertTrue("${genre.label} $seed サビ ${chorus.map { it.name }}", chorus.size <= 1)
            // 続けて 2 句、同じ進行にはならない。
            era.chunked(Appreciation.PHRASE_BLOCKS).map { phrase -> phrase.first { it.section == SongBuilder.Section.A_MELODY }.progression }
                .zipWithNext { before, after -> assertTrue("${genre.label} $seed", before != after) }
        }
    }

    @Test
    fun `the status shows a valid 4-block phrase form and varies across seeds`() {
        val validForms = Appreciation.PhraseForm.entries.map { it.sections }.toSet()
        val seen = mutableSetOf<List<SongBuilder.Section>>()
        for (seed in 0 until 20) {
            val stream = Appreciation.Stream(Genre.JPOP, MusicKey(0, Scale.MAJOR), random = Random(seed))
            val statuses = mutableListOf(stream.status)
            repeat(11) { stream.grow(); statuses += stream.status }
            var i = 0
            while (i + Appreciation.PHRASE_BLOCKS <= statuses.size) {
                val slice = statuses.subList(i, i + Appreciation.PHRASE_BLOCKS)
                if (slice.all { it.recipe === slice.first().recipe }) {
                    val sections = slice.map { it.section }
                    assertTrue("seed=$seed i=$i 不明な並び $sections", sections in validForms)
                    seen += sections
                }
                i += Appreciation.PHRASE_BLOCKS
            }
        }
        assertTrue("複数の型が出る ($seen)", seen.size >= 3)
    }

    @Test
    fun `phrase forms respect genre restrictions and DOUBLE_CHORUS era endings land on tonic`() {
        val validForms = Appreciation.PhraseForm.entries.associateBy { it.sections }
        val jpopForms = mutableSetOf<Appreciation.PhraseForm>()
        var sawDoubleChorusEnding = false

        for (genre in listOf(Genre.JPOP, Genre.DANCE, Genre.DIGITAL, Genre.BALLAD)) {
            for (seed in 0 until 30) {
                val stream = Appreciation.Stream(genre, MusicKey(0, Scale.MAJOR), random = Random(seed))
                val eraKey = stream.status.key
                val statuses = mutableListOf(stream.status)
                while (statuses.size < 40) {
                    stream.grow()
                    val now = stream.status
                    if (now.blocksIntoEra == 1) break
                    statuses += now
                }
                var i = 0
                while (i + Appreciation.PHRASE_BLOCKS <= statuses.size) {
                    val form = validForms[statuses.subList(i, i + Appreciation.PHRASE_BLOCKS).map { it.section }]
                    assertNotNull("genre=$genre seed=$seed i=$i", form)
                    if (genre == Genre.JPOP) jpopForms += form!!
                    if (genre == Genre.DANCE || genre == Genre.DIGITAL) {
                        assertTrue(
                            "$genre で $form は使わない",
                            form == Appreciation.PhraseForm.STANDARD || form == Appreciation.PhraseForm.DOUBLE_CHORUS,
                        )
                    }
                    if (genre == Genre.BALLAD) {
                        assertTrue("バラードで頭サビは使わない", form != Appreciation.PhraseForm.CHORUS_FIRST)
                    }
                    i += Appreciation.PHRASE_BLOCKS
                }
                if (statuses.size >= Appreciation.PHRASE_BLOCKS &&
                    statuses.size % Appreciation.PHRASE_BLOCKS == 0 &&
                    statuses.last().section == SongBuilder.Section.CHORUS
                ) {
                    val plan = stream.plan()
                    val lastBar = statuses.size * Appreciation.BLOCK - 1
                    // 途中で進行が替わっても、帰るのは始まりの進行の調。
                    val soundingKey = statuses.first { it.section == SongBuilder.Section.A_MELODY }.progression.keyFor(eraKey)
                    assertEquals(
                        "DOUBLE_CHORUS の終わりも主和音に着地 ($genre seed=$seed)",
                        soundingKey.diatonicChords()[0],
                        plan.chordAt(lastBar),
                    )
                    sawDoubleChorusEnding = true
                }
            }
        }
        assertEquals("J-POP は 4 型すべてが出る", Appreciation.PhraseForm.entries.toSet(), jpopForms)
        assertTrue("DOUBLE_CHORUS で場面が終わる例も確認", sawDoubleChorusEnding)
    }

    @Test
    fun `blocksIntoEra counts up and resets when the scene changes`() {
        // 次の場面がたまたま同じ調を引くこともあるので、場面ごとに作り直すレシピで見分ける。
        val stream = Appreciation.Stream(null, null, random = Random(8))
        var previous = stream.status
        assertEquals(1, previous.blocksIntoEra)
        repeat(150) {
            stream.grow()
            val now = stream.status
            if (now.recipe === previous.recipe) {
                assertEquals(previous.blocksIntoEra + 1, now.blocksIntoEra)
            } else {
                assertEquals(1, now.blocksIntoEra)
            }
            previous = now
        }
    }

    @Test
    fun `wandering changes the genre about every ninety seconds, always after a cadence`() {
        val endings = mutableSetOf<List<Pair<Int, ChordQuality>>>()
        var cadenceCount = 0
        var djCount = 0
        for (seed in 0 until 12) {
            val stream = Appreciation.Stream(null, null, random = Random(seed), wander = true)
            var status = stream.status
            var seconds = 0.0
            var changes = 0
            var lastEnding: List<Pair<Int, ChordQuality>>? = null
            repeat(200) {
                seconds += Appreciation.BLOCK * STEPS_PER_BAR * secondsPerStep(status.bpm)
                val bars = stream.barCount
                val played = status.blocksIntoEra
                stream.grow()
                val now = stream.status
                if (now.blocksIntoEra == 1) {
                    changes++
                    assertTrue("同じジャンルは続かない", now.genre != status.genre)
                    assertEquals("句の区切りで替わる", 0, played % 4)
                    assertTrue("$seed: ${status.genre} が $seconds 秒", seconds in 60.0..126.0)
                    val plan = stream.plan()
                    assertTrue(
                        "替わる前のブロックだけが、終わりか DJ つなぎを名乗る",
                        (status.ending || status.djTransition) && !now.ending && !now.djTransition,
                    )
                    assertTrue("終止と DJ つなぎは同時にならない", !(status.ending && status.djTransition))
                    if (status.ending) {
                        cadenceCount++
                        assertEquals("主和音に着地してから替わる", status.key.tonic, plan.chordAt(bars - 1).root)
                        val last = plan.patternAt(bars - 1)
                        for (row in 0 until STEP_ROW_COUNT) for (step in 1 until STEPS_PER_BAR) {
                            assertTrue("締めは頭の 1 度だけ", !last.isOn(row, step))
                        }
                        assertTrue("コードとベースは鳴らす", last.isOn(ROW_CHORD, 0) && last.isOn(ROW_BASS, 0))
                        val melody = (bars - 2 until bars).flatMap { bar -> List(STEPS_PER_BAR) { plan.patternAt(bar).leadAt(plan.patternBarAt(bar), it) } }.filter(Pattern::isNote)
                        assertTrue("旋律は 2 つか 4 つ動いて着く", melody.size in listOf(3, 5))
                        assertTrue("着いた音は、締めの和音の中", (melody.last() - status.key.tonic).mod(12) in plan.chordAt(bars - 1).quality.intervals)
                        val ending = List(2) { plan.chordAt(bars - 2, it * 8).let { c -> (c.root - status.key.tonic).mod(12) to c.quality } }
                        assertTrue("$seed: 同じ終わり方を続けない", ending != lastEnding)
                        lastEnding = ending
                        endings += ending
                    } else {
                        djCount++
                        val fromMaj = (status.key.tonic + status.key.scale.relativeMajorOffset).mod(12)
                        val toMaj = (now.key.tonic + now.key.scale.relativeMajorOffset).mod(12)
                        assertTrue(
                            "DJ つなぎは五度圏の近親調 (${status.key.displayName} -> ${now.key.displayName})",
                            (toMaj - fromMaj).mod(12) in setOf(0, 5, 7),
                        )
                        assertTrue(
                            "DJ つなぎはテンポ差が小さい (${status.bpm} -> ${now.bpm})",
                            kotlin.math.abs(now.bpm - status.bpm) <= 28,
                        )
                        val last = plan.patternAt(bars - 1).at(plan.patternBarAt(bars - 1))
                        for (s in 8..11) {
                            assertTrue("3 拍目はスネア 16 分ロール", last.isOn(Voice.SNARE.ordinal, s))
                        }
                        for (s in 0 until STEPS_PER_BAR) {
                            assertTrue("ドロップ前はベースを抜く", !last.isOn(ROW_BASS, s))
                        }
                    }
                    seconds = 0.0
                } else {
                    assertEquals(status.genre, now.genre)
                    assertTrue(!status.ending && !status.djTransition)
                }
                status = now
            }
            assertTrue(changes >= 5)
        }
        assertTrue("終止形と DJ つなぎの両方が出る (cadence=$cadenceCount dj=$djCount)", cadenceCount > 0 && djCount > 0)
        assertTrue("終わり方は 5 通り以上 $endings", endings.size >= 5)
    }

    @Test
    fun `途中で切り上げると、どれかの終止形で終わり、最後は休む`() {
        val seen = mutableSetOf<String>()
        for (genre in Genre.entries) for (seed in 1..6) {
            val stream = Appreciation.Stream(genre, null, random = Random(seed))
            repeat(6) { stream.grow() }
            for (block in 0..6) {
                val before = stream.plan()
                val plan = stream.ending(block)
                val where = "${genre.label} $seed $block"
                assertEquals(where, Appreciation.BLOCK, plan.barCount)
                val tonic = plan.chordAt(1)
                assertTrue("$where $tonic", tonic.quality == ChordQuality.MAJOR || tonic.quality == ChordQuality.MINOR)
                val line = List(STEPS_PER_BAR) { plan.patternAt(0).leadAt(0, it) }
                val going = line.filter(Pattern::isNote)
                val last = plan.patternAt(1).leadAt(0, 0)
                assertTrue(where, (going + last).all { it in MelodyGenerator.LOWEST_MIDI..MelodyGenerator.HIGHEST_MIDI })
                assertTrue("$where 着いた音は和音の中", (last - tonic.root).mod(12) in tonic.quality.intervals)
                assertTrue("$where 最後は近くへ動く", kotlin.math.abs(going.last() - last) in 1..3)
                for (half in listOf(0, 8)) {
                    val chord = plan.chordAt(0, half)
                    assertTrue("$where 和音が変わるところは必ず鳴らす", plan.patternAt(0).isOn(ROW_CHORD, half) || chord == plan.chordAt(0, 0))
                    seen += "${(chord.root - tonic.root).mod(12)}${chord.quality.suffix}"
                }
                for (row in 0 until STEP_ROW_COUNT) for (step in 0 until STEPS_PER_BAR) {
                    if (step > 0) assertTrue("$where 締めは頭の 1 度だけ", !plan.patternAt(1).isOn(row, step))
                    assertTrue("$where あとは休み", !plan.patternAt(2).isOn(row, step) && !plan.patternAt(3).isOn(row, step))
                }
                assertEquals("作ってある曲は変わらない", before.bars, stream.plan().bars)
            }
        }
        assertTrue("$seen", seen.containsAll(listOf("77", "2m7", "2m7-5", "5", "5m", "8", "10", "77sus4")))
    }

    @Test
    fun `終止形は、どの調でも決めたとおりの和音になる`() {
        fun names(cadence: Cadence, key: MusicKey) = (cadence.approach(key).map { it.chord } + cadence.landing(key)).joinToString(" ") { it.name }
        val major = MusicKey(0, Scale.MAJOR)
        val minor = MusicKey(9, Scale.NATURAL_MINOR)
        assertEquals(
            listOf("G7 C", "Dm7 G7 C", "F G C", "F Fm C", "G# A# C", "G7sus4 G7 C"), Cadence.entries.map { names(it, major) },
        )
        assertEquals(
            listOf("E7 Am", "Bm7-5 E7 Am", "Dm E Am", "Dm A", "F G Am", "E7sus4 E7 Am"), Cadence.entries.map { names(it, minor) },
        )
        // V が減三和音になる音階では、V を通らない。
        assertEquals(listOf("F Em", "Am E", "C D Em"), Cadence.choicesFor(MusicKey(4, Scale.PHRYGIAN)).map { names(it, MusicKey(4, Scale.PHRYGIAN)) })
    }

    @Test
    fun `setBpm overrides the tempo and it survives a scene change`() {
        val stream = Appreciation.Stream(Genre.JPOP, MusicKey(0, Scale.MAJOR), random = Random(13))
        stream.setBpm(200)
        assertEquals(200, stream.status.bpm)
        var sawSceneChange = false
        repeat(100) {
            stream.grow()
            if (stream.status.blocksIntoEra == 1) sawSceneChange = true
            assertEquals("場面が変わってもテンポの指定は残る", 200, stream.status.bpm)
        }
        assertTrue("場面が変わらないと、引き継がれる確認にならない", sawSceneChange)
    }

    @Test
    fun `setBpm clamps to the valid range`() {
        val stream = Appreciation.Stream(Genre.JPOP, MusicKey(0, Scale.MAJOR), random = Random(14))
        stream.setBpm(10000)
        assertEquals(Song.MAX_BPM, stream.status.bpm)
        stream.setBpm(-5)
        assertEquals(Song.MIN_BPM, stream.status.bpm)
    }

    @Test
    fun `every genre can start a stream without blowing up`() {
        // GAME はジャンル自体に場面（GameScene）の選択が挟まる特殊な形なので、
        // ここで解決に失敗しないことを確かめる。
        for (genre in Genre.entries) {
            val stream = Appreciation.Stream(genre, MusicKey(0, Scale.MAJOR), random = Random(genre.ordinal.toLong()))
            repeat(5) { stream.grow() }
            assertEquals(genre, stream.status.genre)
            // GAME は場面（GameScene）ごとに別のテンポ帯を持つので、ジャンル自体の
            // bpmRange とは合わないことがある。場面を持たないジャンルだけ確かめる。
            if (genre.scenes.isEmpty()) {
                assertTrue("${genre.label} ${stream.status.bpm}", stream.status.bpm in genre.bpmRange)
            }
        }
    }

    @Test
    fun `omitting genre and key still produces something playable`() {
        repeat(20) { seed ->
            val stream = Appreciation.Stream(null, null, random = Random(seed.toLong()))
            repeat(3) { stream.grow() }
            val plan = stream.plan()
            assertTrue(plan.barCount > 0)
            assertNotNull(plan.chordAt(0))
        }
    }

    @Test
    fun `a chosen game scene stays, and an open choice moves on`() {
        val town = Appreciation.Stream(Genre.GAME, null, GameScene.TOWN, random = Random(4))
        assertEquals("ゲーム（街）", town.status.label)
        repeat(120) {
            town.grow()
            assertEquals(GameScene.TOWN, town.status.scene)
            assertEquals(GameScene.TOWN.recipe(), town.status.recipe)
        }
        val open = Appreciation.Stream(Genre.GAME, null, random = Random(4))
        val seen = buildSet { repeat(200) { open.grow(); add(open.status.scene) } }
        assertTrue("$seen", seen.size > 1 && null !in seen)
        assertEquals("ロック", Appreciation.Stream(Genre.ROCK, null, random = Random(1)).status.label)
    }

    @Test
    fun `eraBlocks is a multiple of BLOCK and matches blocksIntoEra when the era ends`() {
        for (wander in listOf(false, true)) {
            for (seed in 0 until 6) {
                val stream = Appreciation.Stream(if (wander) null else Genre.JPOP, null, random = Random(seed), wander = wander)
                var prev = stream.status
                var checked = 0
                repeat(80) {
                    assertTrue("wander=$wander seed=$seed eraBlocks=${prev.eraBlocks}", prev.eraBlocks > 0 && prev.eraBlocks % Appreciation.BLOCK == 0)
                    stream.grow()
                    val now = stream.status
                    val eraEnded = if (wander) (prev.ending || prev.djTransition) else now.blocksIntoEra == 1
                    if (eraEnded) {
                        assertEquals("wander=$wander seed=$seed", prev.blocksIntoEra, prev.eraBlocks)
                        checked++
                    }
                    prev = now
                }
                assertTrue("wander=$wander seed=$seed saw no era end", checked > 0)
            }
        }
    }

    @Test
    fun `nameIn and displayName spell flat keys and tritone substitutes with flats`() {
        val cMajor = MusicKey(0, Scale.MAJOR)
        assertEquals("C", cMajor.displayName)
        assertEquals("D♭7", Chord(1, ChordQuality.SEVENTH).nameIn(cMajor))
        assertEquals("B♭7", Chord(10, ChordQuality.SEVENTH).nameIn(cMajor))
        assertEquals("F#dim", Chord(6, ChordQuality.DIMINISHED).nameIn(cMajor))
        assertEquals("C#", Chord(1, ChordQuality.SEVENTH).name.take(2))

        val fMajor = MusicKey(5, Scale.MAJOR)
        assertEquals("F", fMajor.displayName)
        assertEquals("B♭", Chord(10, ChordQuality.MAJOR).nameIn(fMajor))

        val bbMajor = MusicKey(10, Scale.MAJOR)
        assertEquals("B♭", bbMajor.displayName)
        assertEquals("E♭M7", Chord(3, ChordQuality.MAJOR_SEVENTH).nameIn(bbMajor))

        val gMinor = MusicKey(7, Scale.NATURAL_MINOR)
        assertEquals("Gm", gMinor.displayName)
        assertEquals("E♭", Chord(3, ChordQuality.MAJOR).nameIn(gMinor))
        assertEquals("D/F#", Chord(2, ChordQuality.MAJOR, bass = 6).nameIn(gMinor))

        val dMajor = MusicKey(2, Scale.MAJOR)
        assertEquals("D", dMajor.displayName)
        assertEquals("F#m", Chord(6, ChordQuality.MINOR).nameIn(dMajor))

        val aMajor = MusicKey(9, Scale.MAJOR)
        assertEquals("A", aMajor.displayName)
        assertEquals("C#m", Chord(1, ChordQuality.MINOR).nameIn(aMajor))
    }

    @Test
    fun `the final chorus of a multi-phrase era lifts one extra semitone`() {
        var checked = 0
        for (seed in 0 until 20) {
            val stream = Appreciation.Stream(Genre.DIGITAL, MusicKey(0, Scale.MAJOR), random = Random(seed))
            val eraKey = stream.status.key
            val lift = stream.status.recipe.lift
            val statuses = mutableListOf(stream.status)
            while (statuses.size < 40) {
                stream.grow()
                val now = stream.status
                if (now.blocksIntoEra == 1 && statuses.size >= 8) break
                statuses += now
            }
            if (statuses.size >= 8 && statuses.last().section in setOf(SongBuilder.Section.C_MELODY, SongBuilder.Section.CHORUS)) {
                // 最後の句の 転（サビ）は、直前のブロック（end - 1）
                val finalChorusIdx = statuses.lastIndex - 1
                assertEquals(SongBuilder.Section.CHORUS, statuses[finalChorusIdx].section)
                val plan = stream.plan()
                val chorusFirst = plan.chordAt(finalChorusIdx * Appreciation.BLOCK, 0)
                val expectedKey = statuses[finalChorusIdx].progression.keyFor(eraKey.lifted(lift + 1))
                // ♭VI から始まる型のように、調の外から始まるものもある。
                val written = statuses[finalChorusIdx].progression.chords(eraKey.lifted(lift + 1)).map { it.root }
                // 進行の先頭のルートが +1 半音上がった調に一致する
                assertTrue(
                    "seed=$seed chorus=$chorusFirst expectedKey=$expectedKey",
                    expectedKey.degreeOf(chorusFirst) != null || chorusFirst.root in written ||
                        chorusFirst == Chord((expectedKey.tonic + 6).mod(12), ChordQuality.DIMINISHED),
                )
                checked++
            }
        }
        assertTrue("一度も最後のサビを確認できなかった", checked > 0)
    }
}
