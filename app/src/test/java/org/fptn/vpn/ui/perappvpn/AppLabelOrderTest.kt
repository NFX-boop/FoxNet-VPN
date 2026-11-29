package com.foxnet.app.ui.perappvpn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLabelOrderTest {
    @Test fun cyrillicBeforeLatinAndOther() {
        val labels = listOf("Telegram", "Яндекс", "Авито", "Accord", "2ГИС", "Ёлка", "Банк")
        val sorted = labels.sortedWith { a, b -> AppLabelOrder.compare(a, a, b, b) }
        assertEquals(listOf("Авито", "Банк", "Ёлка", "Яндекс", "Accord", "Telegram", "2ГИС"), sorted)
    }

    @Test fun sameLabelUsesPackageAsStableTieBreaker() {
        assertTrue(AppLabelOrder.compare("Авито", "a.package", "Авито", "b.package") < 0)
    }
}
