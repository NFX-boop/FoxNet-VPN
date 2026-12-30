package com.foxnet.app.ui.home

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.sin

/**
 * Keep the original localized text and its layout (including all three trailing dots).
 * Only the draw phase changes during the animation, never the status or its measured size.
 */
@Composable
internal fun AnimatedConnectionStatus(
    text: String,
    color: Color,
    animate: Boolean,
    modifier: Modifier = Modifier,
) {
    if (!animate || !text.endsWith("...")) {
        Text(text = text, color = color, fontWeight = FontWeight.Bold, modifier = modifier)
        return
    }

    val dotStart = text.length - 3
    val styled = remember(text) {
        buildAnnotatedString {
            append(text.substring(0, dotStart))
            withStyle(SpanStyle(color = Color.Transparent)) { append("...") }
        }
    }
    var layout by remember(text) { mutableStateOf<TextLayoutResult?>(null) }
    val transition = rememberInfiniteTransition(label = "connection dots")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 1200, easing = LinearEasing)),
        label = "dot wave",
    )

    Text(
        text = styled,
        fontWeight = FontWeight.Bold,
        color = color,
        onTextLayout = { layout = it },
        modifier = modifier.drawWithContent {
            drawContent()
            val measured = layout ?: return@drawWithContent
            for (i in 0..2) {
                val offset = dotStart + i
                val bounds = measured.getBoundingBox(offset)
                val baseline = measured.getLineBaseline(measured.getLineForOffset(offset))
                val radius = minOf(bounds.width * 0.26f, bounds.height * 0.055f)
                if (radius <= 0f) continue
                // Each dot follows a 480 ms smooth arc, staggered by 150 ms.
                val progress = (phase - i * 0.125f) / 0.4f
                val rise = if (progress in 0f..1f) (sin(progress * PI).toFloat() * 3.dp.toPx()) else 0f
                drawCircle(
                    color = color,
                    radius = radius,
                    center = Offset(bounds.center.x, baseline - radius - rise),
                )
            }
        },
    )
}
