package com.foxnet.app.ui.theme

import android.content.Context
import com.foxnet.app.R
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private const val SCHEME_KEY = "palette_code"

@Composable
fun FptnTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current.applicationContext
    val preferences = remember(context) {
        context.getSharedPreferences("foxnet_appearance", Context.MODE_PRIVATE)
    }
    var selected by remember(preferences) {
        mutableStateOf(FoxPalettes.resolve(preferences.getString(SCHEME_KEY, null)))
    }
    val select: (FoxPalette) -> Unit = remember(preferences) {
        { next ->
            selected = next
            preferences.edit().putString(SCHEME_KEY, next.code).apply()
        }
    }
    val palette = selected
    val colors = remember(palette) {
        if (palette == FoxPalettes.classic) {
            darkColorScheme(
                primary = palette.accent, onPrimary = Color.Black,
                background = palette.background, surface = palette.background,
                onBackground = Color.White, onSurface = Color.White,
            )
        } else {
            val base = if (palette.light) lightColorScheme() else darkColorScheme()
            base.copy(
                primary = palette.accent, onPrimary = palette.background,
                secondary = palette.accent, onSecondary = palette.background,
                background = palette.background, onBackground = palette.text,
                surface = palette.panel, onSurface = palette.text,
                surfaceVariant = palette.panel, onSurfaceVariant = palette.muted,
                surfaceContainer = palette.panel, surfaceContainerHigh = palette.panel,
                surfaceContainerHighest = palette.panel, outline = palette.muted,
            )
        }
    }
    CompositionLocalProvider(LocalPalette provides palette, LocalSelectPalette provides select) {
        MaterialTheme(colorScheme = colors, content = content)
    }
}

@Composable
internal fun connectionButtonResource(connected: Boolean): Int = LocalPalette.current.buttonResource(connected)

internal fun FoxPalette.buttonResource(connected: Boolean): Int = when {
    banana -> if (connected) R.drawable.banana_on else R.drawable.banana_off
    connected -> R.drawable.toggle_button_on
    else -> R.drawable.toggle_button_off
}
