package com.yarmiplaytv.ui.mobile

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.yarmiplaytv.AppContainer
import com.yarmiplaytv.DeviceKind
import com.yarmiplaytv.ui.theme.AppTheme
import com.yarmiplaytv.ui.theme.LocalClassicChrome
import com.yarmiplaytv.ui.theme.LocalClassicDark
import com.yarmiplaytv.ui.theme.LocalIconLabels
import com.yarmiplaytv.ui.theme.LocalPalette
import com.yarmiplaytv.ui.theme.Palette
import com.yarmiplaytv.ui.theme.Palettes

/** Material's colours from [palette] (by default the one already in use), which [content] also draws with. */
@Composable
fun MobileTheme(
    palette: Palette = LocalPalette.current,
    iconLabels: Boolean = LocalIconLabels.current,
    content: @Composable () -> Unit,
) {
    val scheme = with(palette) {
        if (isLight) {
            lightColorScheme(
                primary = accent, onPrimary = onAccent, primaryContainer = surfaceHigh, onPrimaryContainer = text,
                secondary = secondary, onSecondary = onSecondary, secondaryContainer = surfaceHigh, onSecondaryContainer = text,
                background = background, onBackground = text, surface = background, onSurface = text,
                surfaceVariant = surfaceHigh, onSurfaceVariant = textDim,
                surfaceContainer = surface, surfaceContainerLow = surface, surfaceContainerHigh = surfaceHigh, surfaceContainerHighest = surfaceHigh,
                outline = textDim, error = error,
            )
        } else {
            darkColorScheme(
                primary = accent, onPrimary = onAccent, primaryContainer = surfaceHigh, onPrimaryContainer = text,
                secondary = secondary, onSecondary = onSecondary, secondaryContainer = surfaceHigh, onSecondaryContainer = text,
                background = background, onBackground = text, surface = background, onSurface = text,
                surfaceVariant = surfaceHigh, onSurfaceVariant = textDim,
                surfaceContainer = surface, surfaceContainerLow = surface, surfaceContainerHigh = surfaceHigh, surfaceContainerHighest = surfaceHigh,
                outline = textDim, error = error,
            )
        }
    }
    val classic = palette == Palettes.Classic || palette == Palettes.ClassicDark
    CompositionLocalProvider(
        LocalPalette provides palette,
        LocalIconLabels provides iconLabels,
        LocalClassicChrome provides classic,
        LocalClassicDark provides (palette == Palettes.ClassicDark),
    ) {
        // One MaterialTheme call so switching to Classic keeps the screen's state. Other themes pass Material's own
        // shapes and type, the same values MaterialTheme would use when those arguments are left out.
        MaterialTheme(
            colorScheme = scheme,
            shapes = if (classic) ClassicShapes else MaterialTheme.shapes,
            typography = if (classic) ClassicTypography else MaterialTheme.typography,
            content = content,
        )
    }
}

/** The palette the Theme setting picks; "Match the system" follows the device's dark mode as it changes. */
@Composable
fun appPalette(container: AppContainer): Palette {
    val settings by container.settings.collectAsStateWithLifecycle()
    val theme = AppTheme.of(settings.theme)
    // Classic is a desktop reskin. A saved key on a phone, tablet or TV still draws Lilac.
    val shown = if (theme.desktopOnly && container.deviceKind != DeviceKind.DESKTOP) AppTheme.LILAC else theme
    return shown.palette(systemDark = isSystemInDarkTheme())
}

/** Qt Fusion's small corner radius, so buttons and fields read as desktop controls rather than Material cards. */
private val ClassicShapes = Shapes(
    extraSmall = RoundedCornerShape(2.dp),
    small = RoundedCornerShape(2.dp),
    medium = RoundedCornerShape(2.dp),
    large = RoundedCornerShape(2.dp),
    extraLarge = RoundedCornerShape(2.dp),
)

private fun qtType(size: Int, weight: FontWeight = FontWeight.Normal) =
    TextStyle(fontSize = size.sp, lineHeight = (size + 5).sp, fontWeight = weight)

/** About the size of Qt's default font (the one Syncplay's window uses). */
private val ClassicTypography = Typography(
    displayLarge = qtType(22),
    displayMedium = qtType(20),
    displaySmall = qtType(18),
    headlineLarge = qtType(18),
    headlineMedium = qtType(16),
    headlineSmall = qtType(15),
    titleLarge = qtType(15),
    titleMedium = qtType(13, FontWeight.Bold),
    titleSmall = qtType(13, FontWeight.Medium),
    bodyLarge = qtType(13),
    bodyMedium = qtType(13),
    bodySmall = qtType(12),
    labelLarge = qtType(13, FontWeight.Medium),
    labelMedium = qtType(12),
    labelSmall = qtType(11),
)
