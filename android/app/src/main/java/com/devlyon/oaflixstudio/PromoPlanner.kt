package com.devlyon.oaflixstudio

import kotlin.math.roundToLong

/** Pure, deterministic planning. Scores are visual change, not story interpretation. */
internal object PromoPlanner {
    data class Source(val id: String, val title: String, val type: String, val parent: String,
                      val movieId: String, val season: Int, val episode: Int, val part: Int,
                      val path: String, val synopsis: String)
    data class Group(val title: String, val synopsis: String, val videos: List<Source>)
    data class Candidate(val source: Int, val start: Long, val end: Long, val score: Double)
    data class Clip(val source: Int, val start: Long, val end: Long)
    fun groups(rows: List<Source>): List<Group> {
        val roots = rows.filter { it.type == "movie" || it.type == "series" }
        val byId = mutableMapOf<String, Source>()
        roots.forEach { byId[it.id] = it; if (it.movieId.isNotBlank()) byId[it.movieId] = it }
        return rows.filter { it.path.isNotBlank() }.groupBy { row ->
            if (row.type in listOf("episode", "movie_part")) {
                byId[row.parent]?.id ?: row.parent.ifBlank { row.id }
            } else row.id
        }.map { (id, items) ->
            val root = byId[id]
            Group(root?.title ?: items.first().title, root?.synopsis ?: items.first().synopsis,
                items.sortedWith(compareBy<Source> { it.season }.thenBy { it.episode }.thenBy { it.part }.thenBy { it.title }))
        }.sortedBy { it.title.lowercase() }
    }
    fun suggest(candidates: List<Candidate>, targetMs: Long): List<Clip> {
        require(targetMs in 1000L..90000L)
        val result = mutableListOf<Clip>()
        var remaining = targetMs
        // Prefer a moment from each selected source, then fill with stronger moments.
        val sorted = candidates.filter { it.end > it.start && it.start >= 0 && it.score.isFinite() }
            .sortedByDescending { it.score }
        val preferred = sorted.groupBy { it.source }.values.map { it.first() }
        for (candidate in preferred + sorted) {
            if (result.size >= 12 || remaining < 500) break
            val end = minOf(candidate.end, candidate.start + remaining)
            if (end - candidate.start < 500 || result.any {
                it.source == candidate.source && it.start < end && candidate.start < it.end
            }) continue
            result += Clip(candidate.source, candidate.start, end)
            remaining -= end - candidate.start
        }
        return result.sortedWith(compareBy<Clip> { it.source }.thenBy { it.start })
    }
    fun parse(raw: String, durations: List<Long>): List<Clip> {
        val clips = raw.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.map { line ->
            val pieces = line.split(':', '-')
            require(pieces.size == 3) { "Use source: start-end seconds, one clip per line." }
            val index = (pieces[0].trim().toIntOrNull() ?: 0) - 1
            require(index in durations.indices) { "Unknown video number." }
            fun ms(s: String): Long {
                val number = s.trim().toDoubleOrNull()
                require(number != null && number.isFinite() && number >= 0 && number <= durations[index] / 1000.0) {
                    "Clip times must fit inside the selected video."
                }
                return (number * 1000).roundToLong()
            }
            val start = ms(pieces[1]); val end = ms(pieces[2])
            require(end - start >= 500 && end <= durations[index]) { "Each clip must last at least half a second." }
            Clip(index, start, end)
        }.toList()
        require(clips.size in 1..12) { "Select 1–12 clips." }
        require(clips.sumOf { it.end - it.start } in 1000L..90000L) { "Total duration must be 1–90 seconds." }
        return clips
    }
}
