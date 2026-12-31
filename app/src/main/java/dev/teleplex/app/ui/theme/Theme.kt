package dev.teleplex.app.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme

/**
 * Pitch black, lit by one red. Garnet marks what's chosen or the main action; a pale blush
 * ring means one thing only: the remote is here. To try another signature color, change Garnet and Spot.
 */
object TvColors {
    val Night = Color(0xFF000000)
    val Dusk = Color(0xFF141112)
    val Haze = Color(0xFF2B2527)
    /** Placeholder icons. */
    val Ash = Color(0xFF574D50)
    /** Large panels beside the black. */
    val Panel = Color(0xFF000000)
    /** Where the remote is, a blush to garnet what cream is to white: a fill on buttons and rows, a ring on pictures. */
    val Spot = Color(0xFFF6D3DA)
    /** Behind the words of a picture card that has the ring. */
    val Focus = Color(0xFF221B1D)
    /** Garnet for thin lines, which need more light. */
    val GarnetBright = Color(0xFFE5294F)
    val Garnet = Color(0xFFC2183A)
    val Lamp = Color(0xFFF7F0EC)
    val Ink = Color(0xFF1A1214)
    val Text = Color(0xFFF5F0EE)
    val TextQuiet = Color(0xFFABA2A2)
    /** Problems, and small text that needs to stand out. */
    val Rose = Color(0xFFFF7D92)
}

/** The app theme. [largeText] scales every text size for viewing from further away. */
@Composable
fun TeleplexTheme(largeText: Boolean = false, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = TvColors.Garnet,
            onPrimary = TvColors.Text,
            background = TvColors.Night,
            onBackground = TvColors.Text,
            surface = TvColors.Dusk,
            onSurface = TvColors.Text,
            surfaceVariant = TvColors.Haze,
            onSurfaceVariant = TvColors.Text,
            error = TvColors.Rose,
            onError = TvColors.Ink,
        ),
        typography = TeleplexTypography,
    ) {
        CompositionLocalProvider(
            LocalContentColor provides TvColors.Text,
            LocalDensity provides Density(density.density, density.fontScale * if (largeText) 1.2f else 1f),
            content = content,
        )
    }
}
