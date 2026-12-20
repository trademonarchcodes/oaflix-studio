package com.devlyon.oaflixstudio

import org.junit.Assert.*
import org.junit.Test

class PromoPlannerTest {
    @Test fun doubleSourceRangesAndOrder() {
        val output = PromoPlanner.parse("2: 1.5-5\n1: 2-6", listOf(10000L, 8000L))
        assertEquals(listOf(PromoPlanner.Clip(1, 1500, 5000), PromoPlanner.Clip(0, 2000, 6000)), output)
    }
    @Test fun invalidRangesRejected() {
        for (input in listOf("1: 0-NaN", "1: Infinity-5", "2: 0-5", "1: 0-11", "1: 1-1.1", "1: 5-1", "1: 0-0.5")) {
            assertTrue(input, runCatching { PromoPlanner.parse(input, listOf(10000L)) }.isFailure)
        }
    }
    @Test fun suggestionsPreferDifferentVideosAndNeverOverlap() {
        val clips = PromoPlanner.suggest(listOf(
            PromoPlanner.Candidate(0, 1000, 5000, 10.0),
            PromoPlanner.Candidate(0, 2000, 6000, 9.0),
            PromoPlanner.Candidate(0, 6000, 10000, 8.0),
            PromoPlanner.Candidate(1, 0, 4000, 1.0)
        ), 10000)
        assertEquals(setOf(0, 1), clips.map { it.source }.toSet())
        assertEquals(10000L, clips.sumOf { it.end - it.start })
        assertTrue(clips.zipWithNext().all { (a, b) -> a.source != b.source || a.end <= b.start })
    }
    @Test fun groupsSeriesAndMoviePartsWithTheirRoots() {
        fun row(id: String, type: String, parent: String = "", movieId: String = "", path: String = "", season: Int = 0, episode: Int = 0, part: Int = 0) =
            PromoPlanner.Source(id, id, type, parent, movieId, season, episode, part, path, "synopsis")
        val groups = PromoPlanner.groups(listOf(row("show", "series", movieId = "published-show"),
            row("ep2", "episode", "published-show", path = "two", season = 1, episode = 2),
            row("ep1", "episode", "show", path = "one", season = 1, episode = 1),
            row("film", "movie", movieId = "published-film", path = "movie"),
            row("part2", "movie_part", "published-film", path = "part", part = 2)))
        assertEquals(listOf("ep1", "ep2"), groups.first { it.title == "show" }.videos.map { it.id })
        assertEquals(listOf("film", "part2"), groups.first { it.title == "film" }.videos.map { it.id })
    }
}
