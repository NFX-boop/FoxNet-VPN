package com.foxnet.app.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

internal data class FoxPalette(
    val code: String,
    val background: Color,
    val panel: Color,
    val accent: Color,
    val detail: Color,
    val text: Color,
    val muted: Color,
    val light: Boolean = false,
    val banana: Boolean = false,
    val timer: Color = Color.White,
    val upload: Color = detail,
)

internal object FoxPalettes {
    // The bundled XML drawables still supply the original scheme.
    val classic = FoxPalette("FoxNet", Color(0xFF0C1523), Color(0xFF242C39), Color(0xFF31F4EC),
        Color(0xFF38BDF8), Color(0xFFE2E8F0), Color(0xFF94A3B8))

    val all = listOf(
        classic,
        FoxPalette("#4MRD", Color(0xFF101C2A), Color(0xFF23354A), Color(0xFF86CCFC),
            Color(0xFFEF6066), Color(0xFFE5F2FF), Color(0xFFA8BACC)),
        FoxPalette("#3UGN", Color(0xFF0B1424), Color(0xFF192D49), Color(0xFF4FA5FF),
            Color(0xFFFF812F), Color(0xFFF3F6FF), Color(0xFFA6BAD3)),
        FoxPalette("#MG7A", Color(0xFF1C1221), Color(0xFF362339), Color(0xFFF18AD5),
            Color(0xFFFFD25C), Color(0xFFFCEEF9), Color(0xFFC7ABC6), banana = true),
        FoxPalette("#R4SK", Color(0xFF241518), Color(0xFF412327), Color(0xFFFF7775),
            Color(0xFFF1C0A3), Color(0xFFFFEBDB), Color(0xFFD6B8B8)),
        FoxPalette("#K1MN", Color(0xFFD6E4ED), Color(0xFFF4F8FA), Color(0xFF702096),
            Color(0xFF18BCD7), Color(0xFF142942), Color(0xFF475E75), light = true,
            timer = Color(0xFF182740), upload = Color(0xFF00748C)),
        FoxPalette("#5PRT", Color(0xFF211B18), Color(0xFF3A3028), Color(0xFFF5BF67),
            Color(0xFF79AAF2), Color(0xFFFFF2DC), Color(0xFFCBBDB1)),
        FoxPalette("#H1NR", Color(0xFF171C23), Color(0xFF293344), Color(0xFF9DBBDC),
            Color(0xFFC996A8), Color(0xFFE4EAF3), Color(0xFFB0BBCD)),
        FoxPalette("#PR1N", Color(0xFF071C24), Color(0xFF103340), Color(0xFF45D8D1),
            Color(0xFF92CA73), Color(0xFFE0F7F6), Color(0xFF9AC1C4)),
        FoxPalette("#R3X0", Color(0xFFE8DCE2), Color(0xFFFAF3F4), Color(0xFF9B103C),
            Color(0xFF7C57B0), Color(0xFF311D32), Color(0xFF725D72), light = true,
            timer = Color(0xFF32182D), upload = Color(0xFF6743A3)),
        FoxPalette("#ST1X", Color(0xFF201B1E), Color(0xFF382E32), Color(0xFFF58B91),
            Color(0xFFE1DDE0), Color(0xFFF8ECED), Color(0xFFCCB9BE)),
        FoxPalette("#HU8X", Color(0xFF120E1C), Color(0xFF271C36), Color(0xFFD19FFF),
            Color(0xFFFFB443), Color(0xFFF6EFFF), Color(0xFFC0ADC9)),
        FoxPalette("#5CRW", Color(0xFF13152B), Color(0xFF282A48), Color(0xFFC7A7EF),
            Color(0xFFD36CA4), Color(0xFFF1EAFA), Color(0xFFB8B7D4)),
    )

    fun resolve(code: String?): FoxPalette = all.firstOrNull { it.code == code } ?: classic
}

internal val LocalPalette = staticCompositionLocalOf { FoxPalettes.classic }
internal val LocalSelectPalette = staticCompositionLocalOf<(FoxPalette) -> Unit> { {} }

// Keep the existing semantic names at call sites. Read the colors during composition.
val Primary: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.background
val Secondary: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.accent
val White: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.text
val Black = Color.Black
val Hint: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.muted
val Gray: Color @Composable @ReadOnlyComposable get() = Hint
val Yellow: Color @Composable @ReadOnlyComposable get() = TealAccent
val TealAccent: Color @Composable @ReadOnlyComposable get() {
    val palette = LocalPalette.current
    return if (palette == FoxPalettes.classic) palette.detail else palette.accent
}
internal val Panel: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.panel

internal val PanelDivider: Color @Composable @ReadOnlyComposable get() {
    val palette = LocalPalette.current
    return if (palette == FoxPalettes.classic) Color(0xFF354052) else palette.muted.copy(alpha = .25f)
}
