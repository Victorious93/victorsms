package com.victorious.sms.ui.theme

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** The built-in theme follows the fleet palette: #0B0F1A base, #00E5FF and #FF2BD6 accents, nothing light behind content, readable text. */
class FleetThemeColorsTest {
    private val scheme = schemeFor(FleetPalette.NONE)

    private fun lin(c: Float) = if (c <= 0.03928f) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
    private fun lum(c: Color) = 0.2126 * lin(c.red) + 0.7152 * lin(c.green) + 0.0722 * lin(c.blue)
    private fun contrast(a: Color, b: Color): Double {
        val x = lum(a); val y = lum(b)
        return (max(x, y) + 0.05) / (min(x, y) + 0.05)
    }
    private fun rgb(c: Color) = Triple(Math.round(c.red * 255), Math.round(c.green * 255), Math.round(c.blue * 255))

    @Test fun baseAndAccentsAreTheFleetColours() {
        assertEquals(Triple(0x0B, 0x0F, 0x1A), rgb(scheme.background))
        assertEquals(Triple(0x00, 0xE5, 0xFF), rgb(scheme.primary))
        assertEquals(Triple(0xFF, 0x2B, 0xD6), rgb(scheme.secondary))
        assertEquals("tertiary is an accent too, not a default purple", rgb(scheme.secondary), rgb(scheme.tertiary))
        assertEquals(scheme.background, Charcoal)
    }

    @Test fun noBackgroundOrSurfaceRoleIsLight() {
        val roles = mapOf(
            "background" to scheme.background, "surface" to scheme.surface, "surfaceVariant" to scheme.surfaceVariant,
            "container" to scheme.surfaceContainer, "containerLowest" to scheme.surfaceContainerLowest, "containerLow" to scheme.surfaceContainerLow,
            "containerHigh" to scheme.surfaceContainerHigh, "containerHighest" to scheme.surfaceContainerHighest,
            "primaryContainer" to scheme.primaryContainer, "secondaryContainer" to scheme.secondaryContainer,
        )
        for ((name, c) in roles) assertTrue("$name must stay dark (luminance " + lum(c) + ")", lum(c) < 0.05)
    }

    @Test fun surfacesAreLiftedFromTheBaseInOrder() {
        val order = listOf(scheme.surfaceContainerLowest, scheme.surfaceContainerLow, scheme.surfaceContainer, scheme.surfaceContainerHigh, scheme.surfaceContainerHighest)
        for (i in 1 until order.size) assertTrue("level " + i + " is lighter than " + (i - 1), lum(order[i]) > lum(order[i - 1]))
        assertTrue("cards are distinguishable from the background", contrast(scheme.surfaceContainerHighest, scheme.background) >= 1.2)
    }

    @Test fun textIsReadableOnEverySurface() {
        val surfaces = listOf(scheme.background, scheme.surface, scheme.surfaceContainerLow, scheme.surfaceContainer, scheme.surfaceContainerHigh, scheme.surfaceContainerHighest)
        for (s in surfaces) {
            assertTrue("body text", contrast(scheme.onSurface, s) >= 7.0)
            assertTrue("muted text", contrast(scheme.onSurfaceVariant, s) >= 4.5)
            assertTrue("cyan on surface", contrast(scheme.primary, s) >= 4.5)
            assertTrue("magenta on surface", contrast(scheme.secondary, s) >= 4.5)
        }
        assertTrue("button label on cyan", contrast(scheme.onPrimary, scheme.primary) >= 7.0)
        assertTrue("button label on magenta", contrast(scheme.onSecondary, scheme.secondary) >= 4.5)
        assertTrue(contrast(scheme.onPrimaryContainer, scheme.primaryContainer) >= 7.0)
        assertTrue(contrast(scheme.onSecondaryContainer, scheme.secondaryContainer) >= 7.0)
        assertTrue("outlines are visible", contrast(scheme.outline, scheme.surface) >= 1.8)
    }

    @Test fun aFleetPaletteStillOverridesPerKeyAndKeepsTheRest() {
        val p = FleetPalette(background = 0xFF010203, primary = 0xFF112233)
        val s = schemeFor(p)
        assertEquals(Triple(1, 2, 3), rgb(s.background))
        assertEquals(Triple(0x11, 0x22, 0x33), rgb(s.primary))
        assertEquals("secondary not sent: keeps the fleet magenta", rgb(Magenta), rgb(s.secondary))
        assertEquals("container levels follow the palette base", Triple(1, 2, 3), rgb(s.surfaceContainerLowest))
    }
}
