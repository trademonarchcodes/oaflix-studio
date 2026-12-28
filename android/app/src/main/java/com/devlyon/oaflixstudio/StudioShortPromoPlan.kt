package com.devlyon.oaflixstudio

/** Deterministic, spoiler-conscious starting points; not semantic AI analysis. */
object StudioShortPromoPlan {
    data class Clip(val source: Int, val startMs: Long, val endMs: Long)
    private const val MAX_CLIPS = 12
    fun suggest(durations: List<Long>): List<Clip> {
        require(durations.isNotEmpty() && durations.all { it >= 1000 }) { "Choose playable videos at least one second long." }
        val count = if (durations.size == 1) minOf(4, (durations[0] / 1000).toInt()) else minOf(MAX_CLIPS, durations.size)
        val length = minOf(6500L, 48000L / count)
        return (0 until count).map { slot ->
            val source = if (durations.size == 1) 0 else if (count == 1) 0 else slot * (durations.size - 1) / (count - 1)
            val duration = durations[source]
            val fraction = if (durations.size == 1) 0.12 + 0.14 * slot else 0.25
            val start = (duration * fraction).toLong().coerceIn(0L, (duration - minOf(length, duration)).coerceAtLeast(0))
            Clip(source, start, minOf(duration, start + length))
        }
    }

    fun format(clips: List<Clip>): String = clips.joinToString("\n") {
        "${it.source + 1}: ${seconds(it.startMs)}-${seconds(it.endMs)}"
    }

    private fun seconds(ms: Long): String = java.lang.String.format(java.util.Locale.US, "%.3f", ms / 1000.0)

    fun parse(text: String, durations: List<Long>): List<Clip> {
        val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        require(lines.size in 1..MAX_CLIPS) { "Choose 1–12 clips." }
        val pattern = Regex("""(\d+)\s*:\s*(\d+(?:\.\d+)?)\s*-\s*(\d+(?:\.\d+)?)""")
        val clips = lines.map { line ->
            val match = pattern.matchEntire(line) ?: error("Use source: start-end (seconds) on each line.")
            val source = (match.groupValues[1].toIntOrNull() ?: 0) - 1
            require(source in durations.indices) { "Unknown source number." }
            fun ms(index: Int): Long {
                val number = match.groupValues[index].toDoubleOrNull() ?: error("Invalid time.")
                require(number.isFinite() && number <= 86400) { "Invalid time." }
                return kotlin.math.round(number * 1000).toLong()
            }
            val start = ms(2)
            val end = ms(3)
            require(end - start >= 500 && end <= durations[source]) { "Each clip must last at least 0.5 seconds and fit inside its source." }
            Clip(source, start, end)
        }
        require(clips.sumOf { it.endMs - it.startMs } in 1000L..90000L) { "Keep the Short between 1 and 90 seconds." }
        return clips
    }

    fun narration(title: String, synopsis: String, clipMs: Long): String {
        val name = title.trim().ifBlank { "this story" }
        val clean = synopsis.trim().replace(Regex("""\s+"""), " ")
        val wordBudget = (clipMs / 500).toInt().coerceIn(4, 90)
        val opening = "Discover $name on Manifest Cinema."
        val remaining = (wordBudget - opening.split(' ').size).coerceAtLeast(0)
        // Use only a complete first synopsis sentence, no invented story facts.
        val first = clean.split(Regex("""(?<=[.!?])\s+"""), limit = 2).firstOrNull().orEmpty()
        return if (first.isNotBlank() && first.split(' ').size <= remaining) "$opening $first" else opening
    }
}
