package com.devlyon.oaflixstudio

import org.junit.Assert.*
import org.junit.Test

class DatabaseUsageTest {
    @Test fun quotaUnknownIsNotZero() { assertNull(DatabaseUsage.percent(18200000,null)) }
    @Test fun overBudgetIsVisible() { assertEquals(120.0,DatabaseUsage.percent(120,100)!!,0.001) }
    @Test fun separateReferenceOnly() {
        assertFalse(DatabaseUsage.validRef("ucmjkynbsuwvaqtfzrcq"))
        assertFalse(DatabaseUsage.validRef("https://example.com"))
        assertTrue(DatabaseUsage.validRef("abcdefghijklmnopqrst"))
    }
    @Test fun decimalUnits() { assertEquals("18.2 MB",DatabaseUsage.bytes(18200000)) }
}
