package com.foxnet.app.ui.theme

import com.foxnet.app.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class FoxPaletteTest {
    @Test
    fun preferenceRoundTripAndFallback() {
        assertSame(FoxPalettes.classic, FoxPalettes.resolve(null))
        assertSame(FoxPalettes.classic, FoxPalettes.resolve("removed"))
        assertEquals(13, FoxPalettes.all.size)
        FoxPalettes.all.forEach { assertSame(it, FoxPalettes.resolve(it.code)) }
    }

    @Test
    fun onlyOnePaletteChangesTheTwoStaticImages() {
        assertEquals(listOf("#MG7A"), FoxPalettes.all.filter { it.banana }.map { it.code })
        for (palette in FoxPalettes.all) {
            val off = if (palette.banana) R.drawable.banana_off else R.drawable.toggle_button_off
            val on = if (palette.banana) R.drawable.banana_on else R.drawable.toggle_button_on
            assertEquals(off, palette.buttonResource(false))
            assertEquals(on, palette.buttonResource(true))
        }
    }
}
