package app.unwalled.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Ultraviolet, same design language as the Linux app: lavender light,
 * violet-black night, one violet accent, lowercase labels.
 * Hex values are sRGB approximations of the oklch tokens in
 * source-full/src/tokens.css.
 */
object Ultraviolet {
    val accent = Color(0xFF7C3AED)
    val accentDark = Color(0xFF9D6BFF)

    val light = lightColorScheme(
        primary = accent,
        onPrimary = Color(0xFFFBF9FF),
        primaryContainer = Color(0xFFDDD0F5),
        onPrimaryContainer = Color(0xFF2A1650),
        background = Color(0xFFF4F1FA),
        onBackground = Color(0xFF23202E),
        surface = Color(0xFFF4F1FA),
        onSurface = Color(0xFF23202E),
        surfaceVariant = Color(0xFFEBE6F5),
        onSurfaceVariant = Color(0xFF6B6480),
        outline = Color(0xFFD8D0E8),
        error = Color(0xFFB3261E),
    )

    val dark = darkColorScheme(
        primary = accentDark,
        onPrimary = Color(0xFF1B0F33),
        primaryContainer = Color(0xFF3A2A5E),
        onPrimaryContainer = Color(0xFFE7DEFF),
        background = Color(0xFF16121F),
        onBackground = Color(0xFFEDE9F7),
        surface = Color(0xFF16121F),
        onSurface = Color(0xFFEDE9F7),
        surfaceVariant = Color(0xFF1E1930),
        onSurfaceVariant = Color(0xFFA79FC0),
        outline = Color(0xFF352C4F),
        error = Color(0xFFF2B8B5),
    )
}

/** Accent presets; ultraviolet is the house colour, rest are guests. */
val ACCENTS: List<Pair<String, Color>> = listOf(
    "ultraviolet" to Color(0xFF7C3AED),
    "teal" to Color(0xFF0D9488),
    "rose" to Color(0xFFE11D48),
    "amber" to Color(0xFFD97706),
    "green" to Color(0xFF16A34A),
    "blue" to Color(0xFF2563EB),
    "pink" to Color(0xFFDB2777),
)

private fun mix(a: Color, b: Color, fraction: Float): Color = Color(
    red = a.red + (b.red - a.red) * fraction,
    green = a.green + (b.green - a.green) * fraction,
    blue = a.blue + (b.blue - a.blue) * fraction,
)

private fun schemeWithAccent(
    base: androidx.compose.material3.ColorScheme,
    accent: Color,
    dark: Boolean,
): androidx.compose.material3.ColorScheme {
    if (accent == Ultraviolet.accent) return base
    return if (dark) {
        val bright = mix(accent, Color.White, 0.35f)
        base.copy(
            primary = bright,
            onPrimary = mix(accent, Color.Black, 0.75f),
            primaryContainer = mix(accent, Color.Black, 0.55f),
            onPrimaryContainer = mix(accent, Color.White, 0.85f),
        )
    } else {
        base.copy(
            primary = accent,
            onPrimary = Color.White,
            primaryContainer = mix(accent, Color.White, 0.78f),
            onPrimaryContainer = mix(accent, Color.Black, 0.65f),
        )
    }
}

@Composable
fun UnwalledTheme(
    darkOverride: Boolean? = null,
    accentName: String = "ultraviolet",
    content: @Composable () -> Unit,
) {
    val dark = darkOverride ?: isSystemInDarkTheme()
    val typography = Typography(
        headlineMedium = TextStyle(
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Medium,
            fontSize = 28.sp,
            letterSpacing = (-0.5).sp,
        ),
        titleLarge = TextStyle(
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Medium,
            fontSize = 22.sp,
            letterSpacing = (-0.3).sp,
        ),
        titleMedium = TextStyle(
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Medium,
            fontSize = 16.sp,
        ),
        bodyMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 14.sp),
        bodySmall = TextStyle(fontFamily = FontFamily.SansSerif, fontSize = 12.sp),
        labelMedium = TextStyle(
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Medium,
            fontSize = 12.sp,
        ),
    )
    val accent = ACCENTS.firstOrNull { it.first == accentName }?.second
        ?: Ultraviolet.accent
    MaterialTheme(
        colorScheme = schemeWithAccent(
            if (dark) Ultraviolet.dark else Ultraviolet.light, accent, dark,
        ),
        typography = typography,
        content = content,
    )
}
