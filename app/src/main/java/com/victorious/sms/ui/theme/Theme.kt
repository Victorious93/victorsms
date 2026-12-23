package com.victorious.sms.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

// Fleet theme (dark base #0B0F1A, accents #00E5FF and #FF2BD6). The names keep the old "Charcoal" wording; the value is the fleet navy-black.
// Every surface is derived from the base by lifting it a little, so cards stay readable and nothing is white.
val Charcoal = Color(0xFF0B0F1A)
val CharcoalSurface = Color(0xFF141B2D)
val Cyan = Color(0xFF00E5FF)
val Magenta = Color(0xFFFF2BD6)
val OnCharcoal = Color(0xFFE6E8EB)
private val SurfaceLow = Color(0xFF101624)
private val SurfaceHigh = Color(0xFF171F35)
private val SurfaceHighest = Color(0xFF1B2540)
private val Muted = Color(0xFFAAB4C8)
private val Outline = Color(0xFF44506E)
private val OutlineVariant = Color(0xFF2A3350)

val AccentGradient: Brush = Brush.linearGradient(listOf(Cyan, Magenta))

private val NeonColors = darkColorScheme(
    primary = Cyan,
    secondary = Magenta,
    tertiary = Magenta,
    background = Charcoal,
    surface = CharcoalSurface,
    surfaceVariant = SurfaceHigh,
    surfaceContainerLowest = Charcoal,
    surfaceContainerLow = SurfaceLow,
    surfaceContainer = CharcoalSurface,
    surfaceContainerHigh = SurfaceHigh,
    surfaceContainerHighest = SurfaceHighest,
    primaryContainer = Color(0xFF003C47),
    onPrimaryContainer = Color(0xFFB8F5FF),
    secondaryContainer = Color(0xFF4D0F41),
    onSecondaryContainer = Color(0xFFFFD0F4),
    onPrimary = Charcoal,
    onSecondary = Charcoal,
    onTertiary = Charcoal,
    onBackground = OnCharcoal,
    onSurface = OnCharcoal,
    onSurfaceVariant = Muted,
    outline = Outline,
    outlineVariant = OutlineVariant,
)

/** Maps palette keys to M3 roles per FLEET_THEME.md; a null key keeps the neon default for its roles. */
internal fun schemeFor(p: FleetPalette): ColorScheme {
    if (p == FleetPalette.NONE) return NeonColors
    val d = NeonColors
    fun Long?.or(def: Color) = if (this == null) def else Color(this.toInt())
    return d.copy(
        background = p.background.or(d.background),
        onPrimary = p.background.or(d.onPrimary),
        onSecondary = p.background.or(d.onSecondary),
        onError = p.background.or(d.onError),
        surface = p.surface.or(d.surface),
        surfaceContainer = p.surface.or(d.surfaceContainer),
        surfaceContainerLow = p.surface.or(d.surfaceContainerLow),
        surfaceContainerLowest = p.background.or(d.surfaceContainerLowest),
        surfaceContainerHigh = p.tile.or(d.surfaceContainerHigh),
        surfaceContainerHighest = p.tile.or(d.surfaceContainerHighest),
        primary = p.primary.or(d.primary),
        secondary = p.secondary.or(d.secondary),
        onBackground = p.onBackground.or(d.onBackground),
        onSurface = p.onBackground.or(d.onSurface),
        onSurfaceVariant = p.muted.or(d.onSurfaceVariant),
        outline = p.muted.or(d.outline),
        error = p.danger.or(d.error),
        surfaceVariant = p.tile.or(d.surfaceVariant),
    )
}

/** Applies the VictorLaunch fleet palette live (StateFlow), else the built-in neon charcoal theme. */
@Composable
fun VictorSMSTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { FleetThemeClient.start(context) }
    val palette by FleetThemeClient.palette.collectAsState()
    MaterialTheme(colorScheme = schemeFor(palette)) {
        // Incognito keyboard (roadmap 9c): every VictorSMS screen uses this theme, so every text box is covered.
        com.victorious.sms.lock.IncognitoKeyboard.Scope(content)
    }
}
