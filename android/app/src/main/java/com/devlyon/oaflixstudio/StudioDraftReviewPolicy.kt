package com.devlyon.oaflixstudio

import java.time.Instant
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit

internal object StudioDraftReviewPolicy {
    fun requiredPaths(type: String): List<Pair<String, String>> =
        listOf("poster_path" to "poster", "backdrop_path" to "featured backdrop") +
            if (type == "series") emptyList() else listOf("video_path" to "main video")

    fun missingMedia(type: String, present: (String) -> Boolean): List<String> =
        requiredPaths(type).filterNot { present(it.first) }.map { it.second }

    fun releaseAllowed(value: String, now: Instant): Boolean =
        runCatching { !OffsetDateTime.parse(value).toInstant().isBefore(now.plus(7, ChronoUnit.DAYS)) }.getOrDefault(false)
}
