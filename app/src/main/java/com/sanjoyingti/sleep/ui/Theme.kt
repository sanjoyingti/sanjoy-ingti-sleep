package com.sanjoyingti.sleep.ui

import android.app.Activity
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

/** The colours of one time of day. */
data class Palette(
    val skyTop: Color,
    val skyBottom: Color,
    val disc: Color,
    val ground: Color,
    val raised: Color,
    val text: Color,
    val quiet: Color,
    val line: Color,
    val accent: Color,
    val onAccent: Color,
    val warn: Color,
)

/** Everyone can reach you, phone in light mode. */
private val Day = Palette(
    skyTop = Color(0xFFA6CDDF),
    skyBottom = Color(0xFFE3EEEA),
    disc = Color(0xFFF7C64F),
    ground = Color(0xFFF6F9F8),
    raised = Color(0xFFE8EFEF),
    text = Color(0xFF12252E),
    quiet = Color(0xFF465C66),
    line = Color(0xFFD5DFE1),
    accent = Color(0xFF1C5A70),
    onAccent = Color(0xFFFFFFFF),
    warn = Color(0xFF8A4B00),
)

/** Partly cut off, or everyone can reach you with the phone in dark mode. */
private val Dusk = Palette(
    skyTop = Color(0xFF1E3B48),
    skyBottom = Color(0xFF3B5964),
    disc = Color(0xFFF3D48A),
    ground = Color(0xFF12222A),
    raised = Color(0xFF1D313B),
    text = Color(0xFFEAF0F0),
    quiet = Color(0xFFA9BAC0),
    line = Color(0xFF273C46),
    accent = Color(0xFF8FCADB),
    onAccent = Color(0xFF0B2630),
    warn = Color(0xFFF2B872),
)

/** Nobody can call. */
private val Night = Palette(
    skyTop = Color(0xFF08131A),
    skyBottom = Color(0xFF15303C),
    disc = Color(0xFFF3EBD0),
    ground = Color(0xFF0C181F),
    raised = Color(0xFF172830),
    text = Color(0xFFEEF2F0),
    quiet = Color(0xFF9FB1B8),
    line = Color(0xFF1E3039),
    accent = Color(0xFFE8D9A4),
    onAccent = Color(0xFF201B08),
    warn = Color(0xFFF2B872),
)

val LocalPalette = staticCompositionLocalOf { Day }

/** How much is switched on. The whole app darkens with it. */
enum class Quietness { NONE, PARTLY, FULLY }

@Composable
fun SleepTheme(quietness: Quietness, content: @Composable () -> Unit) {
    val target = when {
        quietness == Quietness.FULLY -> Night
        quietness == Quietness.PARTLY || isSystemInDarkTheme() -> Dusk
        else -> Day
    }
    val lightBars = target === Day
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = lightBars
                isAppearanceLightNavigationBars = lightBars
            }
        }
    }

    val palette = target.animated()
    val scheme = (if (lightBars) lightColorScheme() else darkColorScheme()).copy(
        primary = palette.accent,
        onPrimary = palette.onAccent,
        secondaryContainer = palette.raised,
        onSecondaryContainer = palette.text,
        background = palette.ground,
        onBackground = palette.text,
        surface = palette.ground,
        onSurface = palette.text,
        surfaceVariant = palette.raised,
        onSurfaceVariant = palette.quiet,
        surfaceContainerHigh = palette.raised,
        surfaceContainerHighest = palette.raised,
        outline = palette.quiet,
        outlineVariant = palette.line,
        error = palette.warn,
    )
    CompositionLocalProvider(LocalPalette provides palette) {
        MaterialTheme(colorScheme = scheme) {
            CompositionLocalProvider(LocalTextStyle provides Type.body, content = content)
        }
    }
}

@Composable
private fun Palette.animated(): Palette {
    @Composable
    fun Color.eased(name: String): Color {
        val value by animateColorAsState(this, tween(700), label = name)
        return value
    }
    return Palette(
        skyTop = skyTop.eased("skyTop"),
        skyBottom = skyBottom.eased("skyBottom"),
        disc = disc.eased("disc"),
        ground = ground.eased("ground"),
        raised = raised.eased("raised"),
        text = text.eased("text"),
        quiet = quiet.eased("quiet"),
        line = line.eased("line"),
        accent = accent.eased("accent"),
        onAccent = onAccent.eased("onAccent"),
        warn = warn.eased("warn"),
    )
}

/** The phone's own font, so the app follows whatever the user picked in settings. */
object Type {
    val headline = TextStyle(fontSize = 31.sp, lineHeight = 37.sp, fontWeight = FontWeight.SemiBold)
    val title = TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold)
    val body = TextStyle(fontSize = 16.sp, lineHeight = 23.sp)
    val strong = TextStyle(fontSize = 16.sp, lineHeight = 23.sp, fontWeight = FontWeight.Medium)
    val small = TextStyle(fontSize = 14.sp, lineHeight = 20.sp)
}
