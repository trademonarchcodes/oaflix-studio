package com.devlyon.oaflixstudio

import org.junit.Assert.assertEquals
import org.junit.Test

class StudioDocumentInfoTest {
    @Test fun largeVideoUsesLongMetadataOnly() {
        assertEquals("film.mp4 • 200.0 MB", StudioDocumentInfo.describe("Selected file") { "film.mp4" to 200L * 1024 * 1024 })
        assertEquals("film.mp4 • 3072.0 MB", StudioDocumentInfo.describe("Selected file") { "film.mp4" to 3L * 1024 * 1024 * 1024 })
    }

    @Test fun missingSizeAndNameStillAllowSelection() {
        assertEquals("Selected file", StudioDocumentInfo.describe("Selected file") { null to null })
        assertEquals("film.mp4", StudioDocumentInfo.describe("Selected file") { "film.mp4" to -1L })
    }

    @Test fun deniedOrBrokenProviderDoesNotCrashPicker() {
        assertEquals("Selected file", StudioDocumentInfo.describe("Selected file") { throw SecurityException("Permission expired") })
        assertEquals("Selected file", StudioDocumentInfo.describe("Selected file") { throw IllegalArgumentException("Unsupported projection") })
    }
}
