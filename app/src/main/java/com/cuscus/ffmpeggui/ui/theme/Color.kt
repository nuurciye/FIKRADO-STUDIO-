package com.cuscus.ffmpeggui.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/*
 * The app's own colours, used when the wallpaper's are not (dynamic colour
 * off, or Android before 12): the Material tonal-spot scheme of the icon's
 * teal, #00897B, generated with material-color-utilities (SchemeTonalSpot,
 * standard contrast), as Android builds a wallpaper's.
 */

/*
 * FIKRADO Studio's colours: Ink Navy #10172B, Cream #F5EBDD, Ember Orange #FF7A18 as the one accent,
 * Sand for secondary text, Teal as the supporting dark accent. The names stay
 * Teal* for the code that refers to them; the colours are FIKRADO's.
 */
internal val TealLightColorScheme = lightColorScheme(
    primary = Color(0xFFB8540A),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFFDCC4),
    onPrimaryContainer = Color(0xFF5A2600),
    inversePrimary = Color(0xFFFF7A18),
    secondary = Color(0xFF6B5A3E),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFF1E0C0),
    onSecondaryContainer = Color(0xFF3A2D16),
    tertiary = Color(0xFF1F4E5F),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFBFE6F5),
    onTertiaryContainer = Color(0xFF0B3240),
    background = Color(0xFFF5EBDD),
    onBackground = Color(0xFF10172B),
    surface = Color(0xFFF5EBDD),
    onSurface = Color(0xFF10172B),
    surfaceVariant = Color(0xFFE6DACA),
    onSurfaceVariant = Color(0xFF4D4639),
    surfaceTint = Color(0xFFB8540A),
    inverseSurface = Color(0xFF10172B),
    inverseOnSurface = Color(0xFFF5EBDD),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF93000A),
    outline = Color(0xFF7E7666),
    outlineVariant = Color(0xFFD0C4B2),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFF8F1E6),
    surfaceContainer = Color(0xFFEDE2D1),
    surfaceContainerHigh = Color(0xFFE7DCCA),
    surfaceContainerHighest = Color(0xFFE1D5C3),
    surfaceContainerLow = Color(0xFFF1E7D8),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFDDD2C1),
)

internal val TealDarkColorScheme = darkColorScheme(
    primary = Color(0xFFFF7A18),
    onPrimary = Color(0xFF10172B),
    primaryContainer = Color(0xFF7A3A08),
    onPrimaryContainer = Color(0xFFFFDBCD),
    inversePrimary = Color(0xFFB8540A),
    secondary = Color(0xFFC9B18A),
    onSecondary = Color(0xFF2E2414),
    secondaryContainer = Color(0xFF453923),
    onSecondaryContainer = Color(0xFFF1E0C0),
    tertiary = Color(0xFF8FC6D9),
    onTertiary = Color(0xFF0B3240),
    tertiaryContainer = Color(0xFF1F4E5F),
    onTertiaryContainer = Color(0xFFBFE6F5),
    background = Color(0xFF10172B),
    onBackground = Color(0xFFF5EBDD),
    surface = Color(0xFF10172B),
    onSurface = Color(0xFFF5EBDD),
    surfaceVariant = Color(0xFF283048),
    onSurfaceVariant = Color(0xFFC9B18A),
    surfaceTint = Color(0xFFFF7A18),
    inverseSurface = Color(0xFFF5EBDD),
    inverseOnSurface = Color(0xFF10172B),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    outline = Color(0xFF8C8475),
    outlineVariant = Color(0xFF353D57),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF333C5A),
    surfaceContainer = Color(0xFF18203A),
    surfaceContainerHigh = Color(0xFF212A46),
    surfaceContainerHighest = Color(0xFF2B3452),
    surfaceContainerLow = Color(0xFF141B32),
    surfaceContainerLowest = Color(0xFF0A0F1E),
    surfaceDim = Color(0xFF10172B),
)

/*
 * Monochrome: greys only, for those who would rather not see colour while they
 * work. Built as Material's monochrome scheme is (the neutral palette alone):
 * the accent roles are near black in light and near white in dark, so that what
 * matters stands out by contrast rather than by hue, and the tool families
 * (picture, overlay, sound) keep apart by tone: primary the strongest,
 * secondary and tertiary a step lighter (or darker) each. Errors stay red: a
 * deletion or a failure must still read as one.
 */

internal val MonochromeLightColorScheme = lightColorScheme(
    primary = Color(0xFF1B1B1B),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD4D4D4),
    onPrimaryContainer = Color(0xFF1B1B1B),
    inversePrimary = Color(0xFFC6C6C6),
    secondary = Color(0xFF474747),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE3E3E3),
    onSecondaryContainer = Color(0xFF1B1B1B),
    tertiary = Color(0xFF5E5E5E),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFC6C6C6),
    onTertiaryContainer = Color(0xFF1B1B1B),
    background = Color(0xFFF9F9F9),
    onBackground = Color(0xFF1B1B1B),
    surface = Color(0xFFF9F9F9),
    onSurface = Color(0xFF1B1B1B),
    surfaceVariant = Color(0xFFE2E2E2),
    onSurfaceVariant = Color(0xFF474747),
    surfaceTint = Color(0xFF1B1B1B),
    inverseSurface = Color(0xFF303030),
    inverseOnSurface = Color(0xFFF1F1F1),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF93000A),
    outline = Color(0xFF777777),
    outlineVariant = Color(0xFFC6C6C6),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFF9F9F9),
    surfaceContainer = Color(0xFFEEEEEE),
    surfaceContainerHigh = Color(0xFFE8E8E8),
    surfaceContainerHighest = Color(0xFFE2E2E2),
    surfaceContainerLow = Color(0xFFF3F3F3),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFDADADA),
)

internal val MonochromeDarkColorScheme = darkColorScheme(
    primary = Color(0xFFF1F1F1),
    onPrimary = Color(0xFF1B1B1B),
    primaryContainer = Color(0xFF474747),
    onPrimaryContainer = Color(0xFFF1F1F1),
    inversePrimary = Color(0xFF474747),
    secondary = Color(0xFFC6C6C6),
    onSecondary = Color(0xFF303030),
    secondaryContainer = Color(0xFF3B3B3B),
    onSecondaryContainer = Color(0xFFE2E2E2),
    tertiary = Color(0xFFABABAB),
    onTertiary = Color(0xFF1B1B1B),
    tertiaryContainer = Color(0xFF5E5E5E),
    onTertiaryContainer = Color(0xFFF1F1F1),
    background = Color(0xFF131313),
    onBackground = Color(0xFFE2E2E2),
    surface = Color(0xFF131313),
    onSurface = Color(0xFFE2E2E2),
    surfaceVariant = Color(0xFF474747),
    onSurfaceVariant = Color(0xFFC6C6C6),
    surfaceTint = Color(0xFFF1F1F1),
    inverseSurface = Color(0xFFE2E2E2),
    inverseOnSurface = Color(0xFF303030),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    outline = Color(0xFF919191),
    outlineVariant = Color(0xFF474747),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF393939),
    surfaceContainer = Color(0xFF1F1F1F),
    surfaceContainerHigh = Color(0xFF2A2A2A),
    surfaceContainerHighest = Color(0xFF353535),
    surfaceContainerLow = Color(0xFF1B1B1B),
    surfaceContainerLowest = Color(0xFF0E0E0E),
    surfaceDim = Color(0xFF131313),
)
