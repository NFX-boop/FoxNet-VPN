package com.foxnet.app.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp
import com.foxnet.app.R

/** Keep the XML backgrounds and dimensions intact when using the default palette. */
internal fun FoxPalette.backgroundModifier(id: Int): Modifier? {
    if (this == FoxPalettes.classic) return null
    val card = RoundedCornerShape(20.dp)
    return when (id) {
        R.drawable.application_background -> Modifier.background(background)
        R.drawable.round_settings_back_white10_20 -> Modifier.background(panel, card)
        R.drawable.round_back_secondary_100 -> Modifier.background(accent, RoundedCornerShape(100.dp))
        R.drawable.round_back_secondary_cancel_100 -> Modifier.background(muted, RoundedCornerShape(100.dp))
        R.drawable.spinner_background_up, R.drawable.spinner_background_down -> {
            val edge = if (light) detail else accent
            val arrow = if (light) accent else detail
            Modifier.background(panel, card)
                .border(.75.dp, edge.copy(alpha = if (light) .58f else .26f), card)
                .drawBehind {
                    val x = size.width - 22.dp.toPx()
                    val y = size.height / 2f
                    val dy = if (id == R.drawable.spinner_background_up) -3.dp.toPx() else 3.dp.toPx()
                    for (dx in listOf(-6, 6)) {
                        drawLine(arrow, Offset(x + dx.dp.toPx(), y - dy),
                            Offset(x, y + dy), 1.8.dp.toPx(), StrokeCap.Round)
                    }
                }
        }
        else -> null
    }
}

// Preserve the original artwork and the contrast of its white lettering.
@Composable
internal fun Modifier.logoBacking(): Modifier = if (LocalPalette.current.light) {
    background(FoxPalettes.classic.background, RoundedCornerShape(12.dp)).padding(6.dp)
} else this

// Only draw behind the original transparent PNG. The ring and mascot are never tinted.
@Composable
internal fun Modifier.connectionBackdrop(): Modifier {
    val palette = LocalPalette.current
    if (!palette.light) return this
    val cool = palette.code == "#K1MN"
    return drawWithCache {
        val center = if (cool) Color(0xFFA5C9DA) else Color(0xFFDBB8C2)
        val edge = if (cool) Color(0xFF6488A9) else Color(0xFF9B7C98)
        val outer = if (cool) Color(0x2E637AA5) else Color(0x2EA08098)
        val shadow = Brush.radialGradient(
            .18f to center, .79f to edge, .81f to edge,
            .85f to outer, .97f to outer.copy(alpha = 0f),
            radius = size.minDimension.coerceAtLeast(1f) / 2f,
        )
        onDrawBehind { drawRect(shadow, alpha = .25f) }
    }
}
