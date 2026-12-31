package com.vitrinapos.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/** Colores extra que Material no trae: acción de cobrar, estados de stock. */
@Immutable
data class ExtraColors(
    val cta: Color,
    val onCta: Color,
    val warn: Color,
    val warnSoft: Color,
    val danger: Color,
    val dangerSoft: Color,
    val ok: Color,
    val okSoft: Color,
    val ink: Color,
    val muted: Color,
    val line: Color,
    /** Modo oscuro (2.5): algunas piezas cambian de forma, no solo de color (tarjeta de Inicio, productos sin foto). */
    val isDark: Boolean = false,
)

private val LightExtra = ExtraColors(
    cta = Color(0xFFF26B3A), onCta = Color.White,
    warn = Color(0xFFB27306), warnSoft = Color(0xFFFFF3D9),
    danger = Color(0xFFC2412D), dangerSoft = Color(0xFFFDE8E4),
    ok = Color(0xFF0A5E4E), okSoft = Color(0xFFE0F3ED),
    ink = Color(0xFF13201C), muted = Color(0xFF6B7873), line = Color(0xFFE3E9E6),
)

private val DarkExtra = ExtraColors(
    cta = Color(0xFFFF8A5C), onCta = Color(0xFF2B1006),
    warn = Color(0xFFF2B649), warnSoft = Color(0xFF332A17),
    danger = Color(0xFFFF8D7A), dangerSoft = Color(0xFF3A221E),
    ok = Color(0xFF6FD8B9), okSoft = Color(0xFF1F3A32),
    ink = Color(0xFFECEFEE), muted = Color(0xFF9BA4A1), line = Color(0xFF303533),
    isDark = true,
)

private val LightScheme = lightColorScheme(
    primary = Color(0xFF0E7C66),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE0F3ED),
    onPrimaryContainer = Color(0xFF0A5E4E),
    secondary = Color(0xFF0A5E4E),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD7EDE6),
    onSecondaryContainer = Color(0xFF0A3B31),
    tertiary = Color(0xFFF26B3A),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFE4D6),
    onTertiaryContainer = Color(0xFF5A1D05),
    background = Color(0xFFF6F8F7),
    onBackground = Color(0xFF13201C),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF13201C),
    surfaceVariant = Color(0xFFEEF2F0),
    onSurfaceVariant = Color(0xFF5B6863),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF9FBFA),
    surfaceContainer = Color(0xFFF2F5F4),
    surfaceContainerHigh = Color(0xFFECF0EE),
    surfaceContainerHighest = Color(0xFFE6EBE9),
    outline = Color(0xFFC9D3CF),
    outlineVariant = Color(0xFFE3E9E6),
    error = Color(0xFFC2412D),
)

// Modo oscuro de verdad (2.5): grises neutros con un leve toque de claridad; el verde queda para detalles.
private val DarkScheme = darkColorScheme(
    primary = Color(0xFF4CC9A8),
    onPrimary = Color(0xFF00382D),
    primaryContainer = Color(0xFF1F2A27),
    onPrimaryContainer = Color(0xFFBFEDE0),
    secondary = Color(0xFF8FD9C3),
    onSecondary = Color(0xFF00382D),
    secondaryContainer = Color(0xFF242B29),
    onSecondaryContainer = Color(0xFFCDEDE3),
    tertiary = Color(0xFFFF8A5C),
    onTertiary = Color(0xFF2B1006),
    tertiaryContainer = Color(0xFF3B2A22),
    onTertiaryContainer = Color(0xFFFFDBCC),
    background = Color(0xFF121413),
    onBackground = Color(0xFFECEFEE),
    surface = Color(0xFF1A1D1C),
    onSurface = Color(0xFFECEFEE),
    surfaceVariant = Color(0xFF232726),
    onSurfaceVariant = Color(0xFF9BA4A1),
    surfaceContainerLowest = Color(0xFF0E100F),
    surfaceContainerLow = Color(0xFF161918),
    surfaceContainer = Color(0xFF202423),
    surfaceContainerHigh = Color(0xFF262A29),
    surfaceContainerHighest = Color(0xFF2C3130),
    outline = Color(0xFF3A403E),
    outlineVariant = Color(0xFF303533),
    error = Color(0xFFFF8D7A),
)

val LocalExtraColors = staticCompositionLocalOf { LightExtra }

object AppTheme {
    val extra: ExtraColors @Composable get() = LocalExtraColors.current
}

private val base = Typography()

/** Cada texto centrado en su línea (sin el aire de arriba y de abajo del primer y el último renglón). */
private val centered = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both)

/**
 * El alto de línea en proporción a la letra (em) y no fijo: un texto de 12 o 13 que hereda el estilo base llevaba líneas de 24
 * (las del texto de 16), así que en los círculos con número, las etiquetas y los botones quedaba más abajo del centro, y las
 * tarjetas salían más gruesas. [ratio]: el de cada estilo (el mismo que Material) salvo el base, un poco más junto.
 */
private fun TextStyle.even(ratio: Float = lineHeight.value / fontSize.value): TextStyle = copy(lineHeight = ratio.em, lineHeightStyle = centered)

private val AppTypography = Typography(
    displayLarge = base.displayLarge.even(),
    displayMedium = base.displayMedium.even(),
    displaySmall = base.displaySmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp).even(),
    headlineLarge = base.headlineLarge.even(),
    headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp).even(),
    headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp).even(),
    titleLarge = base.titleLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp).even(),
    titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold).even(),
    titleSmall = base.titleSmall.copy(fontWeight = FontWeight.SemiBold).even(),
    // El estilo base de todos los textos (y de lo que se escribe en los campos).
    bodyLarge = base.bodyLarge.even(1.4f),
    bodyMedium = base.bodyMedium.even(),
    bodySmall = base.bodySmall.even(),
    labelLarge = base.labelLarge.copy(fontWeight = FontWeight.SemiBold).even(),
    labelMedium = base.labelMedium.copy(fontWeight = FontWeight.SemiBold).even(),
    labelSmall = base.labelSmall.even(),
)

val MoneyStyle = TextStyle(fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun VitrinaTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    // Al cambiar de claro a oscuro (o al revés) los colores pasan suavemente, como en Windows.
    val extra = animated(if (dark) DarkExtra else LightExtra)
    CompositionLocalProvider(LocalExtraColors provides extra) {
        MaterialTheme(
            colorScheme = animated(if (dark) DarkScheme else LightScheme),
            typography = AppTypography,
            shapes = AppShapes,
            content = content,
        )
    }
}

private val fade = androidx.compose.animation.core.tween<Color>(durationMillis = 350)

@Composable
private fun Color.anim(): Color = androidx.compose.animation.animateColorAsState(this, fade, label = "tema").value

@Composable
private fun animated(c: androidx.compose.material3.ColorScheme) = c.copy(
    primary = c.primary.anim(), onPrimary = c.onPrimary.anim(), primaryContainer = c.primaryContainer.anim(), onPrimaryContainer = c.onPrimaryContainer.anim(),
    secondary = c.secondary.anim(), onSecondary = c.onSecondary.anim(), secondaryContainer = c.secondaryContainer.anim(), onSecondaryContainer = c.onSecondaryContainer.anim(),
    tertiary = c.tertiary.anim(), onTertiary = c.onTertiary.anim(), tertiaryContainer = c.tertiaryContainer.anim(), onTertiaryContainer = c.onTertiaryContainer.anim(),
    background = c.background.anim(), onBackground = c.onBackground.anim(), surface = c.surface.anim(), onSurface = c.onSurface.anim(),
    surfaceVariant = c.surfaceVariant.anim(), onSurfaceVariant = c.onSurfaceVariant.anim(),
    surfaceContainerLowest = c.surfaceContainerLowest.anim(), surfaceContainerLow = c.surfaceContainerLow.anim(), surfaceContainer = c.surfaceContainer.anim(),
    surfaceContainerHigh = c.surfaceContainerHigh.anim(), surfaceContainerHighest = c.surfaceContainerHighest.anim(),
    outline = c.outline.anim(), outlineVariant = c.outlineVariant.anim(), error = c.error.anim(),
)

@Composable
private fun animated(e: ExtraColors) = e.copy(
    cta = e.cta.anim(), onCta = e.onCta.anim(), warn = e.warn.anim(), warnSoft = e.warnSoft.anim(), danger = e.danger.anim(),
    dangerSoft = e.dangerSoft.anim(), ok = e.ok.anim(), okSoft = e.okSoft.anim(), ink = e.ink.anim(), muted = e.muted.anim(), line = e.line.anim(),
)

/** Paleta para categorías y para el fondo de productos sin foto. */
// CategoryPalette está en el núcleo (core/ui/theme/Palette.kt): la usan también los datos de ejemplo.
