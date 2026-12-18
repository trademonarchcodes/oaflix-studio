package com.devlyon.oaflixstudio

import java.time.OffsetDateTime

/** Server publication status takes precedence over the device's wall clock. */
internal enum class StudioPublicationPolicy(val statusLabel: String, val actionLabel: String) {
    UNPUBLISHED("UNPUBLISHED TITLE", "PUBLISH NOW"),
    SCHEDULED("SCHEDULED TITLE", "PUBLISH NOW"),
    PUBLISHED("PUBLISHED TITLE", "UNPUBLISH");

    companion object {
        fun state(isPublished: Boolean, status: String, releaseAt: String?, serverTimeMillis: Long?): StudioPublicationPolicy {
            if (!isPublished) return UNPUBLISHED
            if (status.equals("released", ignoreCase = true) || releaseAt.isNullOrBlank()) return PUBLISHED
            val releaseMillis = runCatching { OffsetDateTime.parse(releaseAt).toInstant().toEpochMilli() }.getOrNull()
            return if (releaseMillis != null && serverTimeMillis != null && releaseMillis <= serverTimeMillis) {
                PUBLISHED
            } else {
                SCHEDULED
            }
        }
    }
}
