package com.pik.web

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.pik.web.resources.Res
import com.pik.web.resources.inter_bold
import com.pik.web.resources.inter_medium
import com.pik.web.resources.inter_regular
import com.pik.web.resources.inter_semibold
import com.pik.web.resources.outfit_bold
import com.pik.web.resources.outfit_medium
import com.pik.web.resources.outfit_regular
import com.pik.web.resources.outfit_semibold
import org.jetbrains.compose.resources.Font

// The same colours, fonts and sizes as the Android app (ui/theme), so the web version looks like the phone.

object PikColors {
    val Background = Color(0xFF0B0D10)
    val Surface = Color(0xFF161A1F)
    val SurfaceRaised = Color(0xFF20262D)
    val TextPrimary = Color(0xFFF2F4F5)
    val TextSecondary = Color(0xFFA9B2BA)
    val Outline = Color(0xFF2E363E)

    val Lime = Color(0xFFC6F36B)
    val OnLime = Color(0xFF11150A)
    val Coral = Color(0xFFFF8F80)
    val Amber = Color(0xFFFFC857)
    val Blue = Color(0xFF84BDFF)

    val Income = Lime
    val Expense = Coral
}

object CategoryStyle {
    private val colors: Map<String, Color> = mapOf(
        "coral" to Color(0xFFFF8F80),
        "amber" to Color(0xFFFFC857),
        "lime" to Color(0xFFC6F36B),
        "blue" to Color(0xFF84BDFF),
        "mint" to Color(0xFF7FE3C0),
        "violet" to Color(0xFFB79CFF),
        "pink" to Color(0xFFFF9ACB),
        "orange" to Color(0xFFFFAA5C),
        "teal" to Color(0xFF5FD4E0),
        "slate" to Color(0xFF9DB0C2),
    )

    fun color(key: String?): Color = colors[key] ?: PikColors.TextSecondary
}

private val PikDarkColorScheme = darkColorScheme(
    primary = PikColors.Lime,
    onPrimary = PikColors.OnLime,
    primaryContainer = PikColors.SurfaceRaised,
    onPrimaryContainer = PikColors.TextPrimary,
    secondary = PikColors.Blue,
    onSecondary = PikColors.OnLime,
    secondaryContainer = PikColors.SurfaceRaised,
    onSecondaryContainer = PikColors.TextPrimary,
    tertiary = PikColors.Amber,
    onTertiary = PikColors.OnLime,
    background = PikColors.Background,
    onBackground = PikColors.TextPrimary,
    surface = PikColors.Surface,
    onSurface = PikColors.TextPrimary,
    surfaceVariant = PikColors.SurfaceRaised,
    onSurfaceVariant = PikColors.TextSecondary,
    surfaceTint = PikColors.Lime,
    surfaceContainerLowest = PikColors.Background,
    surfaceContainerLow = PikColors.Surface,
    surfaceContainer = PikColors.Surface,
    surfaceContainerHigh = PikColors.SurfaceRaised,
    surfaceContainerHighest = PikColors.SurfaceRaised,
    outline = PikColors.TextSecondary,
    outlineVariant = PikColors.Outline,
    error = PikColors.Coral,
    onError = PikColors.OnLime,
)

/**
 * Outfit for titles and numbers, Inter for text: the fonts of the phone app, loaded from the page's resources. The
 * phone uses variable fonts; the browser gets one static, Latin-only file per weight (see web/tools/make_fonts.py).
 */
@Composable
private fun pikFonts(): Pair<FontFamily, FontFamily> {
    val outfit = FontFamily(
        Font(Res.font.outfit_regular, FontWeight.Normal),
        Font(Res.font.outfit_medium, FontWeight.Medium),
        Font(Res.font.outfit_semibold, FontWeight.SemiBold),
        Font(Res.font.outfit_bold, FontWeight.Bold),
    )
    val inter = FontFamily(
        Font(Res.font.inter_regular, FontWeight.Normal),
        Font(Res.font.inter_medium, FontWeight.Medium),
        Font(Res.font.inter_semibold, FontWeight.SemiBold),
        Font(Res.font.inter_bold, FontWeight.Bold),
    )
    return outfit to inter
}

@Composable
fun PikTheme(content: @Composable () -> Unit) {
    val (outfit, inter) = pikFonts()
    val typography = remember(outfit, inter) { pikTypography(outfit, inter) }
    CompositionLocalProvider(LocalOutfit provides outfit) {
        MaterialTheme(colorScheme = PikDarkColorScheme, typography = typography) {
            Surface(color = PikColors.Background, contentColor = PikColors.TextPrimary, content = content)
        }
    }
}

private fun pikTypography(outfit: FontFamily, inter: FontFamily) = Typography(
    displayLarge = TextStyle(fontFamily = outfit, fontWeight = FontWeight.Bold, fontSize = 48.sp, lineHeight = 56.sp),
    displayMedium = TextStyle(fontFamily = outfit, fontWeight = FontWeight.Bold, fontSize = 40.sp, lineHeight = 48.sp),
    displaySmall = TextStyle(fontFamily = outfit, fontWeight = FontWeight.SemiBold, fontSize = 32.sp, lineHeight = 40.sp),
    headlineLarge = TextStyle(fontFamily = outfit, fontWeight = FontWeight.Bold, fontSize = 30.sp, lineHeight = 38.sp),
    headlineMedium = TextStyle(fontFamily = outfit, fontWeight = FontWeight.SemiBold, fontSize = 26.sp, lineHeight = 34.sp),
    headlineSmall = TextStyle(fontFamily = outfit, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 30.sp),
    titleLarge = TextStyle(fontFamily = outfit, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 28.sp),
    titleMedium = TextStyle(fontFamily = outfit, fontWeight = FontWeight.Medium, fontSize = 16.sp, lineHeight = 24.sp),
    titleSmall = TextStyle(fontFamily = outfit, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp),
    bodyLarge = TextStyle(fontFamily = inter, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontFamily = inter, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontFamily = inter, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontFamily = inter, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp),
    labelMedium = TextStyle(fontFamily = inter, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp),
    labelSmall = TextStyle(fontFamily = inter, fontWeight = FontWeight.Medium, fontSize = 11.sp, lineHeight = 16.sp),
)

private val LocalOutfit = staticCompositionLocalOf<FontFamily> { FontFamily.Default }

/** Big numbers (amounts), like the phone's PikNumberStyles. */
object PikNumbers {
    val Hero: TextStyle @Composable get() = TextStyle(fontFamily = LocalOutfit.current, fontWeight = FontWeight.Bold, fontSize = 40.sp, lineHeight = 48.sp)
    val Large: TextStyle @Composable get() = TextStyle(fontFamily = LocalOutfit.current, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 28.sp)
    val Medium: TextStyle @Composable get() = TextStyle(fontFamily = LocalOutfit.current, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 22.sp)
}
