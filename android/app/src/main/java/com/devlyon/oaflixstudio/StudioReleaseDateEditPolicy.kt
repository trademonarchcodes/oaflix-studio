package com.devlyon.oaflixstudio

import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Keep existing dates unchanged unless the editor explicitly chooses another date. */
internal object StudioReleaseDateEditPolicy {
    private fun instant(value: String): Instant? =
        runCatching { OffsetDateTime.parse(value).toInstant() }.getOrNull()

    fun minimumPickerDays(catalogue: Boolean, admin: Boolean): Long =
        if (catalogue && admin) 1L else 8L

    fun localDate(value: String, zone: ZoneId = ZoneId.systemDefault()): LocalDate? =
        instant(value)?.atZone(zone)?.toLocalDate()

    fun atNoon(date: LocalDate, zone: ZoneId = ZoneId.systemDefault()): String =
        date.atTime(12, 0).atZone(zone).toOffsetDateTime().format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)

    fun display(value: String, zone: ZoneId = ZoneId.systemDefault()): String =
        instant(value)?.atZone(zone)?.format(DateTimeFormatter.ofPattern("EEE, d MMM yyyy · HH:mm z", Locale.getDefault()))
            ?: value.takeIf { it.isNotBlank() && it != "null" } ?: "No release date selected"

    fun changed(original: String, selected: String): Boolean {
        val originalInstant = instant(original)
        val selectedInstant = instant(selected)
        return if (originalInstant != null && selectedInstant != null) originalInstant != selectedInstant else original != selected
    }

    fun allowed(value: String, now: Instant, catalogue: Boolean, admin: Boolean): Boolean =
        if (catalogue && admin) instant(value)?.isAfter(now) == true
        else StudioDraftReviewPolicy.releaseAllowed(value, now)
}
