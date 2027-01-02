package com.wittrplayer.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import com.wittrplayer.app.data.settings.AppColour
import org.junit.Assert.assertEquals
import org.junit.Test

/** WCAG AA: 4.5 to 1 for text, 3 to 1 for what is not text. */
class ThemeContrastTest {

    private fun contrast(a: Color, b: Color): Float {
        val (dark, light) = listOf(a.luminance(), b.luminance()).sorted()
        return (light + 0.05f) / (dark + 0.05f)
    }

    private fun tooLow(minimum: Float, vararg pairs: Triple<String, Color, Color>) =
        pairs.filter { (_, front, back) -> contrast(front, back) < minimum }.map { (name, front, back) -> "$name: ${contrast(front, back)}" }

    private fun check(c: ColorScheme, frame: FrameColors, what: String = "") {
        val surfaces = listOf(
            "background" to c.background, "surface" to c.surface, "surfaceVariant" to c.surfaceVariant, "low" to c.surfaceContainerLow,
            "container" to c.surfaceContainer, "high" to c.surfaceContainerHigh, "highest" to c.surfaceContainerHighest, "panel" to frame.panel
        )
        val texts = listOf(
            "onSurface" to c.onSurface, "onSurfaceVariant" to c.onSurfaceVariant, "primary" to c.primary, "secondary" to c.secondary, "error" to c.error
        )
        val onSurfaces = surfaces.flatMap { (back, b) -> texts.map { (front, f) -> Triple("$front on $back", f, b) } }
        assertEquals(
            what, emptyList<String>(),
            tooLow(
                4.5f, *onSurfaces.toTypedArray(),
                Triple("onPrimary", c.onPrimary, c.primary), Triple("onPrimaryContainer", c.onPrimaryContainer, c.primaryContainer),
                Triple("onSecondary", c.onSecondary, c.secondary), Triple("onSecondaryContainer", c.onSecondaryContainer, c.secondaryContainer),
                Triple("onSurface on secondaryContainer", c.onSurface, c.secondaryContainer),
                Triple("onSurfaceVariant on secondaryContainer", c.onSurfaceVariant, c.secondaryContainer),
                Triple("onTertiary", c.onTertiary, c.tertiary), Triple("onTertiaryContainer", c.onTertiaryContainer, c.tertiaryContainer),
                Triple("onError", c.onError, c.error), Triple("message", c.inverseOnSurface, c.inverseSurface),
                Triple("button in message", c.inversePrimary, c.inverseSurface), Triple("title bar", frame.onDark, frame.bar),
                Triple("player", frame.onDark, frame.dock), Triple("player, second line", frame.onDarkMuted, frame.dock),
                Triple("number on Up next", Color(0xFF1C2526), Color.White)
            )
        )
        assertEquals(
            what, emptyList<String>(),
            tooLow(
                3f, Triple("new", EpisodeNew, c.surface), Triple("in progress", EpisodeInProgress, c.surface),
                Triple("downloaded", c.tertiary, c.surface), Triple("outline", c.outline, c.surface),
                Triple("progress in player", frame.dockProgress, frame.dock)
            )
        )
    }

    @Test fun `text can be read in light`() = check(LightColors, LightFrame)

    @Test fun `text can be read in dark`() = check(DarkColors, DarkFrame)

    private fun check(colour: AppColour, phoneAccent: Int? = null) = listOf(false, true).forEach { isDark ->
        val palette = Brand.palette(colour, isDark, phoneAccent)
        check(palette.scheme, palette.frame, "${colour.title}${phoneAccent?.let { " from #%08X".format(it) }.orEmpty()}, ${if (isDark) "dark" else "light"}")
    }

    @Test
    fun `text can be read in every colour, light and dark`() = AppColour.entries.forEach { check(it) }

    /** "My phone's colours" takes the accent colour of the phone, which can be any colour, also grey, very light or very dark. */
    @Test
    fun `text can be read with any accent colour of a phone`() {
        for (hue in 0 until 360 step 4) for (saturation in listOf(0f, 0.25f, 0.6f, 1f)) for (value in listOf(0.15f, 0.55f, 0.95f)) {
            check(AppColour.PHONE, Color.hsv(hue.toFloat(), saturation, value).toArgb())
        }
        check(AppColour.PHONE, 0xFFFFFFFF.toInt())
        check(AppColour.PHONE, 0xFF000000.toInt())
    }

    @Test
    fun `teal is as drawn, and a phone without an accent colour has the default`() {
        for (isDark in listOf(false, true)) {
            val drawn = if (isDark) DarkColors else LightColors
            assertEquals(drawn.primary, Brand.palette(AppColour.TEAL, isDark).scheme.primary)
            assertEquals(Brand.palette(AppColour.DEFAULT, isDark).scheme.surface, Brand.palette(AppColour.PHONE, isDark, phoneAccent = null).scheme.surface)
            assertEquals(isDark, Brand.palette(AppColour.BLUE, isDark).frame.isDark)
        }
    }

    @Test
    fun `amber and blue are as light as teal, so their contrast is the same`() {
        for (colour in listOf(AppColour.AMBER, AppColour.BLUE)) for (isDark in listOf(false, true)) {
            val drawn = Brand.palette(AppColour.TEAL, isDark)
            val made = Brand.palette(colour, isDark)
            for ((name, pick) in listOf<Pair<String, (Palette) -> Color>>(
                "primary" to { it.scheme.primary }, "surface" to { it.scheme.surface }, "onSurfaceVariant" to { it.scheme.onSurfaceVariant },
                "primaryContainer" to { it.scheme.primaryContainer }, "bar" to { it.frame.bar }, "dock" to { it.frame.dock }
            )) assertEquals("${colour.title} $name", pick(drawn).luminance(), pick(made).luminance(), 0.004f)
            assertEquals("errors stay red", drawn.scheme.error, made.scheme.error)
        }
    }

    @Test
    fun `the colours can be told apart`() {
        val swatches = (AppColour.entries - AppColour.PHONE).map { Brand.swatch(it) }
        assertEquals(swatches.size, swatches.toSet().size)
        // Each has the hue of its name: amber is more red than blue, the others are more blue than red. Teal has much green in it, and
        // purple more red than green
        fun Color.name() = when {
            red > blue * 1.5f                          -> "amber"
            blue > red * 1.5f && green > blue * 0.75f  -> "teal"
            red > green                                -> "purple"
            else                                       -> "blue"
        }
        assertEquals(listOf("purple", "teal", "amber", "blue"), swatches.map { it.name() })
    }

    /** The owner decided these values. */
    @Test
    fun `purple has the colours of the brand`() {
        val light = Brand.palette(AppColour.PURPLE, isDark = false)
        val dark = Brand.palette(AppColour.PURPLE, isDark = true)
        assertEquals(listOf(Color(0xFF5A3FC0), Color(0xFFD8CEFF)), listOf(light.scheme.primary, light.scheme.secondaryContainer))
        assertEquals(listOf(Color(0xFF23183E), Color(0xFFAE95F8)), listOf(light.frame.dock, light.frame.dockProgress))
        assertEquals(listOf(Color(0xFFAE95F8), Color(0xFF23183E)), listOf(dark.scheme.primary, dark.frame.bar))
        for (palette in listOf(light, dark)) assertEquals(
            "a name or a button on a selected row", emptyList<String>(),
            tooLow(4.5f, Triple("primary on secondaryContainer", palette.scheme.primary, palette.scheme.secondaryContainer))
        )
    }

    @Test
    fun `purple is the default and comes first, whoever had plum gets it, and a chosen teal stays`() {
        assertEquals(listOf("Purple", "Teal", "Amber", "Blue", "My phone's colours"), AppColour.available(37).map { it.title })
        assertEquals(AppColour.PURPLE, AppColour.DEFAULT)
        assertEquals(AppColour.PURPLE, AppColour.of("PLUM", 26))
        assertEquals(AppColour.TEAL, AppColour.of("TEAL", 26))
    }

    /** The widgets and the notifications take their colours from the choice too. */
    @Test
    fun `text on a widget can be read in every colour`() {
        val all = AppColour.entries.map { ShownColours.of(it, phoneAccent = 0xFF7A5C00.toInt()) }
        assertEquals("each choice has its own colours", all.size, all.toSet().size)
        for (colours in all) {
            val widget = Color(colours.widget)
            assertEquals(
                emptyList<String>(),
                tooLow(
                    4.5f, Triple("title on a widget", Color.White, widget), Triple("second line on a widget", Color(colours.widgetMuted), widget),
                    Triple("heading on a widget", Color(colours.widgetAccent), widget)
                )
            )
            assertEquals(emptyList<String>(), tooLow(3f, Triple("colour of a notification", Color(colours.notification), Color.White)))
        }
    }

    @Test
    fun `a phone before Android 12 has no colours of its own, and a stored choice from a newer phone falls back`() {
        assertEquals(AppColour.entries - AppColour.PHONE, AppColour.available(30))
        assertEquals(AppColour.entries.toList(), AppColour.available(31))
        assertEquals(AppColour.DEFAULT, AppColour.of("PHONE", 30))
        assertEquals(AppColour.PHONE, AppColour.of("PHONE", 31))
        assertEquals(AppColour.DEFAULT, AppColour.of(null, 37))
        assertEquals(AppColour.DEFAULT, AppColour.of("MAUVE", 37))
    }
}
