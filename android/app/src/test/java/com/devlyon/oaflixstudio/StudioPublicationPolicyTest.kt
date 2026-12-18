package com.devlyon.oaflixstudio

import org.junit.Assert.assertEquals
import org.junit.Test

class StudioPublicationPolicyTest {
    private val release = "2026-12-18T14:48:04Z"
    private val releaseMillis = java.time.Instant.parse(release).toEpochMilli()

    @Test fun releasedTitleAlwaysShowsUnpublishEvenWithClockSkew() {
        val state = StudioPublicationPolicy.state(true, "released", release, releaseMillis - 3600000)
        assertEquals("UNPUBLISH", state.actionLabel)
        assertEquals(StudioPublicationPolicy.PUBLISHED, state)
    }

    @Test fun unpublishedTitleCanBePublishedAgainRegardlessOfOldReleaseDate() {
        assertEquals("PUBLISH NOW", StudioPublicationPolicy.state(false, "released", release, releaseMillis + 1000).actionLabel)
    }

    @Test fun upcomingTitleBecomesPublishedWhenServerReleaseTimeArrives() {
        assertEquals(StudioPublicationPolicy.SCHEDULED, StudioPublicationPolicy.state(true, "upcoming", release, releaseMillis - 1))
        assertEquals(StudioPublicationPolicy.PUBLISHED, StudioPublicationPolicy.state(true, "upcoming", release, releaseMillis))
    }

    @Test fun missingServerClockUsesConfirmedStatusNotDeviceTime() {
        assertEquals(StudioPublicationPolicy.PUBLISHED, StudioPublicationPolicy.state(true, "released", release, null))
        assertEquals(StudioPublicationPolicy.SCHEDULED, StudioPublicationPolicy.state(true, "upcoming", release, null))
        assertEquals(StudioPublicationPolicy.PUBLISHED, StudioPublicationPolicy.state(true, "upcoming", null, null))
    }
}
