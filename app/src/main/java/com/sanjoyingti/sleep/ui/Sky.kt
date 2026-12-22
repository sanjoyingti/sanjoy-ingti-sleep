package com.sanjoyingti.sleep.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/**
 * The top of the main screen: a disc in the sky that shows how reachable you are. Full means
 * everyone can reach you, half means one of the two switches is on, a thin crescent means both.
 */
@Composable
fun Sky(quietness: Quietness, headline: String, detail: String) {
    val palette = LocalPalette.current
    val statusBar = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val lit by animateFloatAsState(
        targetValue = when (quietness) {
            Quietness.NONE -> 1f
            Quietness.PARTLY -> 0.5f
            Quietness.FULLY -> 0.16f
        },
        animationSpec = tween(900),
        label = "lit",
    )

    Column(
        Modifier
            .fillMaxWidth()
            .drawBehind {
                drawRect(Brush.verticalGradient(listOf(palette.skyTop, palette.skyBottom)))
                val radius = 50.dp.toPx()
                val centre = Offset(size.width - 88.dp.toPx(), (statusBar + 86.dp).toPx())
                drawCircle(palette.disc.copy(alpha = 0.13f), radius, centre)
                // Tilted to match the app icon.
                rotate(146f, centre) { drawPath(moon(centre, radius, lit), palette.disc) }
                drawPath(hill(), palette.ground)
            }
            .padding(start = 24.dp, end = 24.dp),
    ) {
        Spacer(Modifier.height(statusBar + 152.dp))
        Text(
            headline,
            style = Type.headline,
            color = palette.text,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(6.dp))
        Text(detail, style = Type.body, color = palette.text.copy(alpha = 0.84f))
        Spacer(Modifier.height(66.dp))
    }
}

/** The lit part of the moon: the right edge, closed by the curve where light meets shadow. */
private fun moon(centre: Offset, radius: Float, lit: Float): Path {
    val outer = Rect(centre, radius)
    val bulge = (radius * abs(1f - 2f * lit)).coerceAtLeast(0.5f)
    val inner = Rect(centre.x - bulge, centre.y - radius, centre.x + bulge, centre.y + radius)
    return Path().apply {
        arcTo(outer, startAngleDegrees = -90f, sweepAngleDegrees = 180f, forceMoveTo = true)
        // Past half, the curve bulges to the dark side; before half, it cuts into the lit side.
        arcTo(
            inner,
            startAngleDegrees = 90f,
            sweepAngleDegrees = if (lit > 0.5f) 180f else -180f,
            forceMoveTo = false,
        )
        close()
    }
}

/** The ground the rest of the screen stands on. */
private fun DrawScope.hill(): Path {
    val low = size.height - 8.dp.toPx()
    val high = size.height - 44.dp.toPx()
    return Path().apply {
        moveTo(0f, low)
        cubicTo(size.width * 0.30f, high, size.width * 0.62f, high, size.width, low - 14.dp.toPx())
        lineTo(size.width, size.height + 1f)
        lineTo(0f, size.height + 1f)
        close()
    }
}
