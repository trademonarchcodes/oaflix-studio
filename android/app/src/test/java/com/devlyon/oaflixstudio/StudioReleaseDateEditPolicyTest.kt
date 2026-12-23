package com.devlyon.oaflixstudio

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class StudioReleaseDateEditPolicyTest {
    private val now = Instant.parse("2026-12-23T11:00:00Z")
    @Test fun adminCanRescheduleApprovedContentTomorrow() {
        assertEquals(1L, StudioReleaseDateEditPolicy.minimumPickerDays(true, true))
        assertTrue(StudioReleaseDateEditPolicy.allowed("2026-12-24T12:00:00+01:00", now, true, true))
        assertFalse(StudioReleaseDateEditPolicy.allowed("2026-12-23T12:00:00+01:00", now, true, true))
    }
    @Test fun preferredAndCreatorDatesKeepSevenDayWindow() {
        for ((catalogue, admin) in listOf(false to false, false to true, true to false)) {
            assertEquals(8L, StudioReleaseDateEditPolicy.minimumPickerDays(catalogue, admin))
            assertFalse(StudioReleaseDateEditPolicy.allowed("2026-12-24T12:00:00+01:00", now, catalogue, admin))
            assertTrue(StudioReleaseDateEditPolicy.allowed("2026-12-30T12:00:00+01:00", now, catalogue, admin))
        }
    }
    @Test fun localNoonAndEquivalentOffsets() {
        val date = LocalDate.of(2026, 12, 31)
        val zone = ZoneId.of("Africa/Lagos")
        val selected = StudioReleaseDateEditPolicy.atNoon(date, zone)
        assertEquals(date, StudioReleaseDateEditPolicy.localDate(selected, zone))
        assertFalse(StudioReleaseDateEditPolicy.changed("2026-12-31T11:00:00Z", selected))
        assertTrue(StudioReleaseDateEditPolicy.changed("", selected))
        assertFalse(StudioReleaseDateEditPolicy.changed("", ""))
    }
}
