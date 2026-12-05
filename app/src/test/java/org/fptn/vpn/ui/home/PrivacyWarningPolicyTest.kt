package com.foxnet.app.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PrivacyWarningPolicyTest {
    @Test fun cleanProfilesRemainSilent() {
        val policy = PrivacyWarningPolicy()
        assertNull(policy.mode(0, false))
        assertNull(policy.mode(3, false))
    }

    @Test fun firstThreeAcceptedSessionsAreDetailedAndLaterSessionsCompact() {
        var count = 0
        repeat(3) {
            val session = PrivacyWarningPolicy()
            assertEquals(PrivacyWarningPolicy.Mode.DETAILED, session.mode(count, true))
            count = session.accept(count)
            assertNull(session.mode(count, true))
        }
        val next = PrivacyWarningPolicy()
        assertEquals(PrivacyWarningPolicy.Mode.COMPACT, next.mode(count, true))
        assertEquals(3, next.accept(count))
        assertNull(next.mode(count, true))
        assertEquals(3000L, PrivacyWarningPolicy.COMPACT_DELAY_MS)
    }

    @Test fun dismissalDoesNotAccept() {
        val policy = PrivacyWarningPolicy()
        assertEquals(PrivacyWarningPolicy.Mode.COMPACT, policy.mode(3, true))
        assertEquals(PrivacyWarningPolicy.Mode.COMPACT, policy.mode(3, true))
    }
}
