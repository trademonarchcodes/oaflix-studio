package com.devlyon.oaflixstudio

import java.util.Locale

/** Small UTF-8 subtitle documents are normalized before they reach private storage. */
internal object StudioSubtitleText {
    const val MAX_BYTES = 2 * 1024 * 1024
    val languages = linkedMapOf("en" to "English", "fr" to "French", "yo" to "Yoruba", "es" to "Spanish")

    fun languageCode(language: String): String {
        val base = language.trim().lowercase(Locale.ROOT).replace('_', '-').substringBefore('-')
        return when (base) {
            "english", "eng" -> "en"
            "french", "fra", "fre" -> "fr"
            "yoruba", "yor", "yorùbá" -> "yo"
            "spanish", "spa" -> "es"
            else -> base
        }
    }

    private val timePattern = """(?:(\d{2,}):)?([0-5]\d):([0-5]\d)[,.](\d{3})"""
    private val timing = Regex("""(?m)^[ \t]*$timePattern[ \t]+-->[ \t]+$timePattern(?:[ \t]+([^\n]*))?[ \t]*$""")

    fun toWebVtt(source: String): String {
        val normalized = source.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n').trim()
        val firstLine = normalized.lineSequence().firstOrNull().orEmpty()
        val isVtt = firstLine == "WEBVTT" || firstLine.startsWith("WEBVTT ") || firstLine.startsWith("WEBVTT\t")
        val matches = timing.findAll(normalized).toList()
        require(matches.isNotEmpty()) { "No valid timed subtitle cues were found." }
        fun millis(match: MatchResult, offset: Int): Long {
            val hours = match.groupValues[offset].toLongOrNull() ?: 0L
            val minutes = match.groupValues[offset + 1].toLong()
            val seconds = match.groupValues[offset + 2].toLong()
            return ((hours * 60 + minutes) * 60 + seconds) * 1000 + match.groupValues[offset + 3].toLong()
        }
        require(matches.any { millis(it, 5) > millis(it, 1) }) { "No subtitle cue has a valid time range." }
        val converted = timing.replace(normalized) { match ->
            fun timestamp(offset: Int): String {
                val h = match.groupValues[offset].ifBlank { "00" }
                return h + ":" + match.groupValues[offset + 1] + ":" + match.groupValues[offset + 2] + "." + match.groupValues[offset + 3]
            }
            val settings = if (isVtt) match.groupValues[9].trim().takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty() else ""
            timestamp(1) + " --> " + timestamp(5) + settings
        }
        return if (isVtt) converted + "\n" else "WEBVTT\n\n" + converted + "\n"
    }
}
