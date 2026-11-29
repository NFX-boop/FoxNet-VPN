package com.foxnet.app.ui.common

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * The pill-shaped, all-caps-off text button used across the legacy screens
 * (`round_back_secondary_100` / `round_back_secondary_cancel_100`), reproduced as a plain
 * clickable+background composable rather than a Material `Button`, so the exact shape and
 * padding of the original XML background drawable is preserved instead of Material's own
 * shape/elevation defaults.
 */
@Composable
fun LegacyPillButton(
    text: String,
    @DrawableRes backgroundDrawable: Int,
    textColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    bold: Boolean = false,
    contentPadding: Dp = 8.dp,
    enabled: Boolean = true,
    uniformActionSize: Boolean = false,
) {
    // Opt in only on the token and backup screens. All legacy callers retain their layout.
    if (uniformActionSize) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .alpha(if (enabled) 1f else 0.5f)
                .legacyDrawableBackground(backgroundDrawable)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            BasicText(
                text = text,
                style = TextStyle(
                    color = textColor,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                ),
            )
        }
        return
    }
    BasicText(
        text = text,
        modifier = modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .alpha(if (enabled) 1f else 0.5f)
            .legacyDrawableBackground(backgroundDrawable)
            .padding(contentPadding),
        style = TextStyle(
            color = textColor,
            fontSize = 16.sp,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
            textAlign = TextAlign.Center,
        ),
    )
}
