package com.foxnet.app.ui.common

import org.junit.Assert.assertEquals
import org.junit.Test

class ServerDisplayNameTest {
    @Test fun premiumSuffixIsPresentationOnly() {
        assertEquals(ServerDisplayName("Finland", true), ServerDisplayName.from("Finland-Premium"))
        assertEquals(ServerDisplayName("Sweden - 1", true), ServerDisplayName.from("Sweden - 1 - PREMIUM"))
        assertEquals(ServerDisplayName("Latvia - 1", false), ServerDisplayName.from("Latvia - 1"))
        assertEquals(ServerDisplayName("Auto", false), ServerDisplayName.from("Auto"))
        assertEquals(ServerDisplayName("Premium", true), ServerDisplayName.from("Premium"))
    }
}
