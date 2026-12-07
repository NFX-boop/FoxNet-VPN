package com.foxnet.app.update

import org.junit.Assert.*
import org.junit.Test

class UpdateOfferPolicyTest {
    @Test fun skipOnlyExactBuild() {
        assertTrue(UpdateOfferPolicy.show(1103056L, 0L))
        assertFalse(UpdateOfferPolicy.show(1103056L, 1103056L))
        assertTrue(UpdateOfferPolicy.show(1103057L, 1103056L))
        assertTrue(UpdateOfferPolicy.show(1104001L, 1103056L))
        assertTrue(UpdateOfferPolicy.show(1103056L, 0L))
    }
}
