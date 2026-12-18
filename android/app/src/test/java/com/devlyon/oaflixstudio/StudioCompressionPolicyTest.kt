package com.devlyon.oaflixstudio

import org.junit.Assert.*
import org.junit.Test

class StudioCompressionPolicyTest {
    @Test fun smallLandscapeIsNotReencoded() {
        val plan = StudioCompressionPolicy.plan(StudioVideoInfo(1920, 1080, 60_000), 40_000_000, true, true, false)
        assertTrue(plan.passthrough)
    }
    @Test fun largeMovieUsesBoundedResolutionOnConstrainedPhone() {
        val plan = StudioCompressionPolicy.plan(StudioVideoInfo(3840, 2160, 60_000), 200_000_000, true, true, false)
        assertFalse(plan.passthrough)
        assertEquals(1280, plan.width)
        assertEquals(720, plan.height)
        assertTrue(plan.videoBitrate <= 4_000_000)
    }
    @Test fun compatibilityRetryIsSmallerEvenForHighResolutionInput() {
        val plan = StudioCompressionPolicy.plan(StudioVideoInfo(3840, 2160, 60_000), 200_000_000, true, false, true)
        assertFalse(plan.passthrough)
        assertTrue(plan.width <= 854)
        assertTrue(plan.height <= 480)
        assertTrue(plan.videoBitrate <= 1_400_000)
    }
    @Test fun landscapeFitPadsPortraitInsteadOfCropping() {
        val plan = StudioCompressionPolicy.plan(StudioVideoInfo(1080, 1920, 60_000), 40_000_000, true, true, true)
        assertFalse(plan.passthrough)
        assertTrue(plan.resize)
        assertEquals(854, plan.width)
        assertEquals(480, plan.height)
    }
    @Test fun portraitWithoutLandscapeFitStaysPortrait() {
        val plan = StudioCompressionPolicy.plan(StudioVideoInfo(2160, 3840, 60_000), 200_000_000, false, false, true)
        assertTrue(plan.width < plan.height)
        assertTrue(plan.width <= 480)
    }
    @Test fun unknownProviderSizeDoesNotBypassCompression() {
        val plan = StudioCompressionPolicy.plan(StudioVideoInfo(1920, 1080, 60_000), -1, true, true, false)
        assertFalse(plan.passthrough)
    }
}
