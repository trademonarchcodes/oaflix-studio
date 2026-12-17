package com.devlyon.oaflixstudio

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StudioUpdateDeferralPolicyTest {
    @Test fun fewerThanThreeDeferralsStayOptional() {
        for (count in 0..2) assertFalse(StudioUpdateDeferralPolicy.requiresMandatoryUpdate(count, "1.0.224", "1.0.225"))
    }
    @Test fun sameDeferredVersionStaysOptional() = assertFalse(StudioUpdateDeferralPolicy.requiresMandatoryUpdate(3, "1.0.225", "1.0.225"))
    @Test fun nextVersionIsMandatoryAfterThreeDeferrals() = assertTrue(StudioUpdateDeferralPolicy.requiresMandatoryUpdate(3, "1.0.225", "1.0.226"))
    @Test fun blankPreviousVersionDoesNotForce() {
        assertFalse(StudioUpdateDeferralPolicy.requiresMandatoryUpdate(3, null, "1.0.226"))
        assertFalse(StudioUpdateDeferralPolicy.requiresMandatoryUpdate(3, "", "1.0.226"))
    }
}
