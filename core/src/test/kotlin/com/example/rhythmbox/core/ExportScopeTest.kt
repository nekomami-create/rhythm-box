package com.example.rhythmbox.core

import org.junit.Assert.assertEquals
import org.junit.Test

class ExportScopeTest {

    private val empty = Song.newSong("e", "e", 1L).let { song ->
        song.patterns.indices.fold(song.copy(arrangement = emptyList())) { acc, i -> acc.withPattern(i, Pattern.empty(acc.pattern(i).name)) }
    }
    private val song = empty
        .withPattern(1, empty.pattern(1).withBarCount(2).toggle(0, 0))
        .withPattern(3, empty.pattern(3).toggle(0, 0))
        .copy(arrangement = listOf(ArrangementStep(3, 5)))

    private fun ExportScope.bars(song: Song, open: Int, repeats: Int) =
        plan(song, open, repeats).bars.map { it.patternIndex to it.patternBar }

    @Test
    fun `each scope plays what its name says`() {
        assertEquals(List(5) { 3 to it }, ExportScope.SONG.bars(song, 1, 3))
        val once = listOf(1 to 0, 1 to 1, 3 to 0)
        assertEquals(once + once, ExportScope.CHAIN.bars(song, 0, 2))
        assertEquals(listOf(1 to 0, 1 to 1, 1 to 0, 1 to 1), ExportScope.PATTERN.bars(song, 1, 2))
    }

    @Test
    fun `with nothing written the chain is the open pattern`() {
        assertEquals(listOf(2 to 0), ExportScope.CHAIN.bars(empty, 2, 1))
        assertEquals("0 小節", ExportScope.lengthLabel(empty, ExportScope.SONG.plan(empty, 2, 1)))
    }

    @Test
    fun `a long chain is shortened`() {
        assertEquals("B→D", SongEditor.chainLabel(song, listOf(1, 3)))
        assertEquals("A→B→C→D→E", SongEditor.chainLabel(song, (0..4).toList()))
        assertEquals("A→B→C→D→…", SongEditor.chainLabel(song, (0..5).toList()))
    }
}
