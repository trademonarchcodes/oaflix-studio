package com.devlyon.oaflixstudio

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StudioDraftReviewPolicyTest {
    @Test fun artworkOnlyEpisodeCannotEnterReview() {
        assertEquals(listOf("main video"), StudioDraftReviewPolicy.missingMedia("episode") { it != "video_path" })
    }
    @Test fun completedEpisodeAndArtworkOnlySeriesCanEnterReview() {
        assertTrue(StudioDraftReviewPolicy.missingMedia("episode") { true }.isEmpty())
        assertTrue(StudioDraftReviewPolicy.missingMedia("series") { it != "video_path" }.isEmpty())
    }
    @Test fun newSubmissionPickerMustNotOfferTomorrowAsAValidRelease() {
        val now = Instant.parse("2026-12-20T23:15:00Z")
        assertFalse(StudioDraftReviewPolicy.releaseAllowed("2026-12-22T12:00:00+01:00", now))
        assertFalse(StudioDraftReviewPolicy.releaseAllowed("2026-12-27T12:00:00+01:00", now))
        assertTrue(StudioDraftReviewPolicy.releaseAllowed("2026-12-29T12:00:00+01:00", now))
    }
    @Test fun releaseMatchesSevenDayServerRule() {
        val now = Instant.parse("2026-12-18T12:00:00Z")
        assertFalse(StudioDraftReviewPolicy.releaseAllowed("", now))
        assertFalse(StudioDraftReviewPolicy.releaseAllowed("2026-12-25T12:59:59+01:00", now))
        assertTrue(StudioDraftReviewPolicy.releaseAllowed("2026-12-25T13:00:00+01:00", now))
    }
}
