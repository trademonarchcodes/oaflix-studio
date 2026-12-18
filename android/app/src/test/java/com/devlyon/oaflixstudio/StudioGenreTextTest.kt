package com.devlyon.oaflixstudio

import org.junit.Assert.assertEquals
import org.junit.Test

class StudioGenreTextTest {
    @Test fun freeTextGenresArePreservedAndDeduplicated() {
        assertEquals(listOf("Faith-based", "Drama", "Science Fiction", "Nollywood"), StudioGenreText.parse(" Faith-based, Drama, drama, , Science  Fiction\nNollywood"))
    }
    @Test fun remembersFirstSpellingWithoutInventingGenres() {
        assertEquals(listOf("Action", "Romance"), StudioGenreText.unique(listOf("Action", "action", " Romance ", "")))
        assertEquals(emptyList<String>(), StudioGenreText.parse("  , "))
    }
}
