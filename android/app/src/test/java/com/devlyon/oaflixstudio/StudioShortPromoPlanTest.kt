package com.devlyon.oaflixstudio

import org.junit.Assert.*
import org.junit.Test

class StudioShortPromoPlanTest {
    @Test fun singleMovieSuggestsMultipleOrderedClips() {
        val plan = StudioShortPromoPlan.suggest(listOf(120000L))
        assertEquals(4, plan.size)
        assertEquals(listOf(0,0,0,0), plan.map { it.source })
        assertEquals(plan, StudioShortPromoPlan.parse(StudioShortPromoPlan.format(plan), listOf(120000L)))
        assertTrue(plan.zipWithNext().all { (first, next) -> first.startMs < next.startMs })
    }

    @Test fun multipleVideosContributeClips() {
        val durations = List(6) { 240000L }
        val plan = StudioShortPromoPlan.suggest(durations)
        assertEquals((0..5).toList(), plan.map { it.source })
        assertTrue(plan.sumOf { it.endMs - it.startMs } <= 90000L)
    }

    @Test fun longSeriesSpansFirstAndLastSource() {
        val plan = StudioShortPromoPlan.suggest(List(20) { 240000L })
        assertEquals(12, plan.size)
        assertEquals(0, plan.first().source)
        assertEquals(19, plan.last().source)
    }

    @Test fun invalidClipsAndExcessDurationRejected() {
        val bad = listOf("0: 1-2", "2: 1-2", "1: 5-3", "1: 1-1000", "1: 0-95", "1: NaN-3")
        bad.forEach { value ->
            assertTrue(value, runCatching { StudioShortPromoPlan.parse(value, listOf(100000L)) }.isFailure)
        }
    }

    @Test fun synopsisNarrationDoesNotInventFacts() {
        val script = StudioShortPromoPlan.narration("The River", "A family returns home. A secret is revealed.", 30000L)
        assertTrue(script.contains("A family returns home."))
        assertFalse(script.contains("A secret is revealed."))
    }
}
