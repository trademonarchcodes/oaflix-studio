package com.devlyon.oaflixstudio

import org.junit.Assert.*
import org.junit.Test

class StudioSubtitleTextTest {
    @Test fun srtBOMCrLfAndCommaTimestampsBecomeWebVtt() {
        val input = "\uFEFF1\r\n00:00:01,100 --> 00:00:02,500\r\nHello!\r\n\r\n2\r\n00:00:03,000 --> 00:00:04,000\r\nGoodbye."
        val result = StudioSubtitleText.toWebVtt(input)
        assertTrue(result.startsWith("WEBVTT\n\n"))
        assertTrue(result.contains("00:00:01.100 --> 00:00:02.500\nHello!"))
        assertTrue(result.contains("00:00:03.000 --> 00:00:04.000\nGoodbye."))
        assertFalse(result.contains('\r'))
    }

    @Test fun vttKeepsCaptionSettingsAndNormalizesShortTimestamps() {
        val result = StudioSubtitleText.toWebVtt("WEBVTT\n\n00:01.000 --> 00:04.000 align:start\nẸ káàárọ̀")
        assertEquals("WEBVTT\n\n00:00:01.000 --> 00:00:04.000 align:start\nẸ káàárọ̀\n", result)
    }

    @Test fun invalidOrZeroLengthCuesAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { StudioSubtitleText.toWebVtt("WEBVTT\n\nNot a caption") }
        assertThrows(IllegalArgumentException::class.java) { StudioSubtitleText.toWebVtt("1\n00:00:01,000 --> 00:00:01,000\nNo duration") }
    }

    @Test fun languagesUseStandardCodes() {
        assertEquals("en", StudioSubtitleText.languageCode("English"))
        assertEquals("fr", StudioSubtitleText.languageCode("French"))
        assertEquals("yo", StudioSubtitleText.languageCode("Yoruba"))
        assertEquals("es", StudioSubtitleText.languageCode("Spanish"))
    }
}
