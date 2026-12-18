package com.devlyon.oaflixstudio

import java.util.Locale

internal object StudioGenreText {
    fun parse(raw: String): List<String> = unique(raw.split(',', '\n', '\r'))
    fun unique(values: List<String>): List<String> = values
        .map { it.trim().replace(Regex("\\s+"), " ") }
        .filter { it.isNotBlank() }
        .distinctBy { it.lowercase(Locale.ROOT) }
}
