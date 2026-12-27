package com.ikoude.cnb2api.net

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {
    @Test fun newerPatchIsDetected() {
        assertTrue(UpdateChecker.isNewer("v0.4.5", "0.4.4"))
        assertTrue(UpdateChecker.isNewer("0.5.0", "0.4.9"))
    }

    @Test fun sameOrOlderIsNotNewer() {
        assertFalse(UpdateChecker.isNewer("v0.4.4", "0.4.4"))
        assertFalse(UpdateChecker.isNewer("0.4.3", "0.4.4"))
        assertFalse(UpdateChecker.isNewer("0.4.4-beta", "0.4.4"))
    }
}
