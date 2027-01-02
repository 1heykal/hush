package dev.heykal.hush

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** "Hush": paper, ink, and three quiet inks (moss, clay, highlighter). One accent, used sparingly. */
@Immutable
class Pal(
    val dark: Boolean, val bg: Color, val surface: Color, val ink: Color, val muted: Color, val line: Color,
    val accent: Color, val onAccent: Color, val accentSoft: Color,
    val moss: Color, val mossSoft: Color, val clay: Color, val claySoft: Color, val sun: Color, val sunSoft: Color,
    val ice: Color, val iceSoft: Color,   // streak-freeze blue, Duolingo-style
    val sleep: Color, val sleepSoft: Color,   // night indigo, third graph series
    val style: Int = 0,                        // style axis, independent of mode (see STYLE_NAMES)
) {
    val wild: Boolean get() = style == 1       // Riso: misregistered two-ink print
    val sharp: Boolean get() = style == 2 || style == 4 || style == 5  // Bauhaus/Broadsheet/Swiss
    val flat: Boolean get() = style == 11      // Flat: cardless, content on the bg

    fun stroke(r: Int) = when (r) { 0 -> ink; 1 -> accent; 2 -> moss; 3 -> clay; 4 -> sun; else -> muted }
    fun fill(r: Int) = when (r) { 1 -> accentSoft; 2 -> mossSoft; 3 -> claySoft; 4 -> sunSoft; else -> Color.Transparent }
}

val LightPal = Pal(false, Color(0xFFF7F2E7), Color(0xFFFFFDF7), Color(0xFF211E19), Color(0xFF7A7366), Color(0xFFE7DFCE),
    Color(0xFF274690), Color.White, Color(0xFFE1E7F5),
    Color(0xFF4F8160), Color(0xFFE1EBDD), Color(0xFFC4553A), Color(0xFFF5DDD3), Color(0xFFD9A21B), Color(0xFFF6E9BF),
    Color(0xFF4A90C4), Color(0xFFDCEBF7), Color(0xFF6C5B9E), Color(0xFFE6E0F2))

val DarkPal = Pal(true, Color(0xFF171512), Color(0xFF221F1B), Color(0xFFF2ECDF), Color(0xFF9A9384), Color(0xFF38342D),
    Color(0xFFA9BDF0), Color(0xFF14192A), Color(0xFF26304A),
    Color(0xFF8FBE9F), Color(0xFF22332A), Color(0xFFE58C74), Color(0xFF40261F), Color(0xFFE8C25A), Color(0xFF3B3216),
    Color(0xFF7FB8E0), Color(0xFF1E3040), Color(0xFFB3A6E0), Color(0xFF2A2440))

/** Riso: two-ink print. Blue + orange on warm paper, misregistered layers. */
val WildPal = Pal(false, Color(0xFFF4EDE0), Color(0xFFFFFDF6), Color(0xFF232323), Color(0xFF6E675C), Color(0xFF232323),
    Color(0xFF2B4B9B), Color.White, Color(0xFFDCE4F5),
    Color(0xFF3E7C59), Color(0xFFDDEBDD), Color(0xFFE4572E), Color(0xFFFBE3D3), Color(0xFFF2C14E), Color(0xFFFBF0CE),
    Color(0xFF4A90C4), Color(0xFFDCEBF7), Color(0xFF6C5B9E), Color(0xFFE6E0F2), style = 1)

/** Riso after dark: ink-black paper, same two inks glowing. */
val WildDarkPal = Pal(true, Color(0xFF1E1B16), Color(0xFF2A251D), Color(0xFFF4EDE0), Color(0xFFB3A995), Color(0xFFF4EDE0),
    Color(0xFF7A9BEB), Color(0xFF141A2E), Color(0xFF2C3A5E),
    Color(0xFF8FBE9F), Color(0xFF22332A), Color(0xFFFF8A5C), Color(0xFF4A2A1A), Color(0xFFF2C14E), Color(0xFF453500),
    Color(0xFF7FB8E0), Color(0xFF1E3040), Color(0xFFB3A6E0), Color(0xFF2A2440), style = 1)

// ---- Bauhaus: primary geometry on warm paper ----
val BauhausPal = Pal(false, Color(0xFFF5F0E6), Color(0xFFFFFDF6), Color(0xFF111111), Color(0xFF6B665C), Color(0xFF111111),
    Color(0xFF1D4E9E), Color.White, Color(0xFFD9E4F5),
    Color(0xFF2E7D4F), Color(0xFFDDEBDD), Color(0xFFE30613), Color(0xFFFBD9DB), Color(0xFFF5C400), Color(0xFFFBF0C2),
    Color(0xFF4A90C4), Color(0xFFDCEBF7), Color(0xFF6C5B9E), Color(0xFFE6E0F2), style = 2)
val BauhausDarkPal = Pal(true, Color(0xFF141310), Color(0xFF201D18), Color(0xFFF5F0E6), Color(0xFFA39B8C), Color(0xFFF5F0E6),
    Color(0xFF6FA8F0), Color(0xFF0E1E38), Color(0xFF24344E),
    Color(0xFF7FBF97), Color(0xFF1E3328), Color(0xFFFF5A4E), Color(0xFF4A1E1A), Color(0xFFF5C400), Color(0xFF453A08),
    Color(0xFF7FB8E0), Color(0xFF1E3040), Color(0xFFB3A6E0), Color(0xFF2A2440), style = 2)

// ---- Garden: deep green, cream, gold ----
val GardenPal = Pal(false, Color(0xFFEDF2E4), Color(0xFFFBFDF6), Color(0xFF22392B), Color(0xFF6E7F6E), Color(0xFFD8E2CE),
    Color(0xFFA67C00), Color.White, Color(0xFFF3E8C8),
    Color(0xFF3E6B4F), Color(0xFFDDEBDD), Color(0xFFC4553A), Color(0xFFF5DDD3), Color(0xFFD9A21B), Color(0xFFF6E9BF),
    Color(0xFF4A90C4), Color(0xFFDCEBF7), Color(0xFF5E7A5E), Color(0xFFE2EBDD), style = 3)
val GardenDarkPal = Pal(true, Color(0xFF16241C), Color(0xFF1E3328), Color(0xFFF2ECDC), Color(0xFFA9BFA9), Color(0xFF2E4A3A),
    Color(0xFFE8C25A), Color(0xFF2A2008), Color(0xFF3D3418),
    Color(0xFF7FA886), Color(0xFF24382C), Color(0xFFE58C74), Color(0xFF40261F), Color(0xFFE8C25A), Color(0xFF3B3216),
    Color(0xFF7FB8E0), Color(0xFF1E3040), Color(0xFF9FBF9F), Color(0xFF24382C), style = 3)

// ---- Broadsheet: newspaper ink on newsprint ----
val BroadsheetPal = Pal(false, Color(0xFFFBF8F1), Color.White, Color(0xFF111111), Color(0xFF6E6A61), Color(0xFF111111),
    Color(0xFF111111), Color(0xFFFBF8F1), Color(0xFFEDE8DB),
    Color(0xFF3E6B4F), Color(0xFFDDEBDD), Color(0xFFB03A2E), Color(0xFFF5DDD3), Color(0xFFD9A21B), Color(0xFFF6E9BF),
    Color(0xFF4A90C4), Color(0xFFDCEBF7), Color(0xFF555555), Color(0xFFE8E4D8), style = 4)
val BroadsheetDarkPal = Pal(true, Color(0xFF161513), Color(0xFF201E1B), Color(0xFFF2EDE2), Color(0xFFA39B8C), Color(0xFFF2EDE2),
    Color(0xFFF2EDE2), Color(0xFF161513), Color(0xFF33302A),
    Color(0xFF8FBE9F), Color(0xFF22332A), Color(0xFFE58C74), Color(0xFF40261F), Color(0xFFE8C25A), Color(0xFF3B3216),
    Color(0xFF7FB8E0), Color(0xFF1E3040), Color(0xFFB3A6E0), Color(0xFF2A2440), style = 4)

// ---- Swiss: white, black, signal red ----
val SwissPal = Pal(false, Color(0xFFFAFAF7), Color.White, Color(0xFF111111), Color(0xFF666666), Color(0xFF111111),
    Color(0xFFE30613), Color.White, Color(0xFFFBD9DB),
    Color(0xFF2E7D4F), Color(0xFFDDEBDD), Color(0xFFE30613), Color(0xFFFBD9DB), Color(0xFFD9A21B), Color(0xFFF6E9BF),
    Color(0xFF4A90C4), Color(0xFFDCEBF7), Color(0xFF555555), Color(0xFFE8E8E4), style = 5)
val SwissDarkPal = Pal(true, Color(0xFF111111), Color(0xFF1C1C1C), Color(0xFFFAFAF7), Color(0xFF9A9A94), Color(0xFFFAFAF7),
    Color(0xFFFF3B30), Color.White, Color(0xFF4A1E1A),
    Color(0xFF7FBF97), Color(0xFF1E3328), Color(0xFFFF5A4E), Color(0xFF4A1E1A), Color(0xFFE8C25A), Color(0xFF3B3216),
    Color(0xFF7FB8E0), Color(0xFF1E3040), Color(0xFFB3A6E0), Color(0xFF2A2440), style = 5)

// ---- Dusk: violet evening, apricot glow ----
val DuskPal = Pal(false, Color(0xFFF3EAF2), Color.White, Color(0xFF34284A), Color(0xFF8A7A9E), Color(0xFFE4D8EC),
    Color(0xFFE07A3F), Color.White, Color(0xFFFBE3D3),
    Color(0xFF5E8C6A), Color(0xFFDDEBDD), Color(0xFFC4553A), Color(0xFFF5DDD3), Color(0xFFE8A25A), Color(0xFFFBEED3),
    Color(0xFF7A9BEB), Color(0xFFDCE4F5), Color(0xFF7B6BAE), Color(0xFFE6E0F2), style = 6)
val DuskDarkPal = Pal(true, Color(0xFF23204A), Color(0xFF322C5E), Color(0xFFFFFFFF), Color(0xFFC9C2E8), Color(0xFF453E78),
    Color(0xFFFFB37A), Color(0xFF3A2340), Color(0xFF4A3550),
    Color(0xFF8FBE9F), Color(0xFF2A3A44), Color(0xFFFF9A8A), Color(0xFF4A2A38), Color(0xFFFFC79A), Color(0xFF4A3A28),
    Color(0xFF8FC7E8), Color(0xFF2A3A5E), Color(0xFFB3A6E0), Color(0xFF38305E), style = 6)

// ---- Mono: terminal green on black ----
val MonoPal = Pal(false, Color(0xFFF4F4F0), Color.White, Color(0xFF141414), Color(0xFF6E6E66), Color(0xFFD8D8D0),
    Color(0xFF3E7C1F), Color.White, Color(0xFFDDEBD3),
    Color(0xFF3E7C1F), Color(0xFFDDEBD3), Color(0xFFB03A2E), Color(0xFFF5DDD3), Color(0xFFB8860B), Color(0xFFF6E9BF),
    Color(0xFF4A90C4), Color(0xFFDCEBF7), Color(0xFF555555), Color(0xFFE8E8E4), style = 7)
val MonoDarkPal = Pal(true, Color(0xFF101010), Color(0xFF1A1A1A), Color(0xFFE8E8E8), Color(0xFF888888), Color(0xFF2E2E2E),
    Color(0xFF9BE15D), Color(0xFF101010), Color(0xFF26331A),
    Color(0xFF9BE15D), Color(0xFF26331A), Color(0xFFFF7A6B), Color(0xFF3D201C), Color(0xFFE8C25A), Color(0xFF3B3216),
    Color(0xFF7FB8E0), Color(0xFF1E3040), Color(0xFF9BE15D), Color(0xFF26331A), style = 7)

// ---- Candy: pink, plum, bubblegum ----
val CandyPal = Pal(false, Color(0xFFFFF0F5), Color.White, Color(0xFF5B3A4A), Color(0xFFA37E90), Color(0xFFF5DCE6),
    Color(0xFFFF7BAC), Color.White, Color(0xFFFFE0EC),
    Color(0xFF4FB286), Color(0xFFD9F2E4), Color(0xFF7B61C9), Color(0xFFE6E0F5), Color(0xFFF2C14E), Color(0xFFFBF0CE),
    Color(0xFF6BB8D6), Color(0xFFDDF2FA), Color(0xFF9B7ED9), Color(0xFFEDE6FA), style = 8)
val CandyDarkPal = Pal(true, Color(0xFF2A1E28), Color(0xFF3A2A36), Color(0xFFFFE9F2), Color(0xFFC4A3B4), Color(0xFF4E3A48),
    Color(0xFFFF8FB8), Color(0xFF3A1424), Color(0xFF4E2A3E),
    Color(0xFF7FD6AE), Color(0xFF23402F), Color(0xFFB3A6F0), Color(0xFF38305E), Color(0xFFF2C14E), Color(0xFF453500),
    Color(0xFF8FD6EE), Color(0xFF1E3040), Color(0xFFC4B3F0), Color(0xFF38305E), style = 8)

// ---- Desert: sand, terracotta, dusk clay ----
val DesertPal = Pal(false, Color(0xFFF3DDB8), Color(0xFFFFF8EC), Color(0xFF5C3A21), Color(0xFF9E7B58), Color(0xFFEAD2AC),
    Color(0xFFC85A2E), Color.White, Color(0xFFFBE3D3),
    Color(0xFF7A8C4F), Color(0xFFE8EBD3), Color(0xFFA63D22), Color(0xFFF5D3C3), Color(0xFFE07A3F), Color(0xFFFBE3C8),
    Color(0xFF6BB8D6), Color(0xFFDDF2FA), Color(0xFF8C6BAE), Color(0xFFEBE0F2), style = 9)
val DesertDarkPal = Pal(true, Color(0xFF2E2015), Color(0xFF3D2C1C), Color(0xFFF7E3C3), Color(0xFFC4A37E), Color(0xFF54402A),
    Color(0xFFE88A4F), Color(0xFF331A0A), Color(0xFF4E3420),
    Color(0xFFAEC27F), Color(0xFF333A1E), Color(0xFFFF9A6B), Color(0xFF4A2A1A), Color(0xFFF2B25C), Color(0xFF453016),
    Color(0xFF8FD6EE), Color(0xFF1E3040), Color(0xFFC4B3F0), Color(0xFF38305E), style = 9)

// ---- Ocean: deep water, cyan light ----
val OceanPal = Pal(false, Color(0xFFE3F2F7), Color.White, Color(0xFF0B3B54), Color(0xFF5E8296), Color(0xFFC8E2EC),
    Color(0xFF0E7A94), Color.White, Color(0xFFD3EDF3),
    Color(0xFF2E8C6A), Color(0xFFD9F2E4), Color(0xFFC4553A), Color(0xFFF5DDD3), Color(0xFFE8A25A), Color(0xFFFBEED3),
    Color(0xFF39C2D7), Color(0xFFD3F2F8), Color(0xFF3E6BAE), Color(0xFFDCE8F5), style = 10)
val OceanDarkPal = Pal(true, Color(0xFF0A3049), Color(0xFF0F4258), Color(0xFFEFFAFF), Color(0xFF9CC4D6), Color(0xFF1C5674),
    Color(0xFF39C2D7), Color(0xFF06222F), Color(0xFF144A5E),
    Color(0xFF6BD6AE), Color(0xFF14402F), Color(0xFFFF9A8A), Color(0xFF4A2A38), Color(0xFFF2C25C), Color(0xFF453016),
    Color(0xFF6BD6EE), Color(0xFF144A5E), Color(0xFF8FB3E8), Color(0xFF1E3A5E), style = 10)

// ---- Flat: Classic inks, no cards (HCard goes transparent; surface kept for dialogs/overlay) ----
val FlatPal = Pal(false, Color(0xFFF3EFE6), Color(0xFFFBF9F3), Color(0xFF211E19), Color(0xFF7A7366), Color(0xFFE2DBCB),
    Color(0xFF2F4A87), Color.White, Color(0xFFE3E8F4),
    Color(0xFF4F8160), Color(0xFFE1EBDD), Color(0xFFC4553A), Color(0xFFF5DDD3), Color(0xFFD9A21B), Color(0xFFF6E9BF),
    Color(0xFF4A90C4), Color(0xFFDCEBF7), Color(0xFF6C5B9E), Color(0xFFE6E0F2), style = 11)
val FlatDarkPal = Pal(true, Color(0xFF171512), Color(0xFF201E1A), Color(0xFFEEE9DD), Color(0xFF9A9384), Color(0xFF38342D),
    Color(0xFFA9BDF0), Color(0xFF14192A), Color(0xFF26304A),
    Color(0xFF8FBE9F), Color(0xFF22332A), Color(0xFFE58C74), Color(0xFF40261F), Color(0xFFE8C25A), Color(0xFF3B3216),
    Color(0xFF7FB8E0), Color(0xFF1E3040), Color(0xFFB3A6E0), Color(0xFF2A2440), style = 11)

val STYLE_NAMES = listOf("Classic", "Riso", "Bauhaus", "Garden", "Broadsheet", "Swiss", "Dusk", "Mono", "Candy", "Desert", "Ocean", "Flat")

/** Style (0..11) x mode: every style has a light and a dark variant. */
fun palFor(style: Int, dark: Boolean): Pal = when (style) {
    1 -> if (dark) WildDarkPal else WildPal
    2 -> if (dark) BauhausDarkPal else BauhausPal
    3 -> if (dark) GardenDarkPal else GardenPal
    4 -> if (dark) BroadsheetDarkPal else BroadsheetPal
    5 -> if (dark) SwissDarkPal else SwissPal
    6 -> if (dark) DuskDarkPal else DuskPal
    7 -> if (dark) MonoDarkPal else MonoPal
    8 -> if (dark) CandyDarkPal else CandyPal
    9 -> if (dark) DesertDarkPal else DesertPal
    10 -> if (dark) OceanDarkPal else OceanPal
    11 -> if (dark) FlatDarkPal else FlatPal
    else -> if (dark) DarkPal else LightPal
}

val LocalPal = staticCompositionLocalOf { LightPal }

object H {
    val c: Pal @Composable @ReadOnlyComposable get() = LocalPal.current
}

/** Per-style type: Mono is monospace everywhere, print styles shout in sans, Dusk/Ocean whisper light. */
val Pal.displayStyle: TextStyle get() = when (style) {
    1, 4 -> T.display.copy(fontWeight = FontWeight.Bold)                       // Riso, Broadsheet
    2, 5 -> T.display.copy(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Black, letterSpacing = (-1).sp)
    6, 10 -> T.display.copy(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Light, letterSpacing = 0.sp)
    7 -> T.display.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 30.sp)
    8 -> T.display.copy(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.ExtraBold)
    else -> T.display                                                          // Classic, Garden, Desert serif
}
val Pal.bodyStyle: TextStyle get() = if (style == 7) T.body.copy(fontFamily = FontFamily.Monospace, fontSize = 14.sp) else T.body
val Pal.labelStyle: TextStyle get() = when (style) {
    7 -> T.label.copy(fontFamily = FontFamily.Monospace)
    2, 5 -> T.label.copy(fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
    8 -> T.label.copy(fontWeight = FontWeight.Bold)
    else -> T.label
}
val Pal.buttonStyle: TextStyle get() = when (style) {
    7 -> T.button.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold)
    1, 2, 5, 8 -> T.button.copy(fontWeight = FontWeight.Bold)
    else -> T.button
}
/** Case is part of the design: Swiss/Bauhaus shout, Mono types lowercase. */
fun Pal.cased(text: String): String = when (style) {
    2, 5 -> text.uppercase()
    7 -> text.lowercase()
    else -> text
}

object T {
    private val serif = FontFamily.Serif
    val num = TextStyle(fontFamily = serif, fontSize = 52.sp, lineHeight = 56.sp, letterSpacing = (-1).sp)
    val display = TextStyle(fontFamily = serif, fontSize = 34.sp, lineHeight = 40.sp, letterSpacing = (-0.5).sp)
    val title = TextStyle(fontFamily = serif, fontSize = 24.sp, lineHeight = 30.sp, letterSpacing = (-0.2).sp)
    val h = TextStyle(fontFamily = serif, fontSize = 18.sp, lineHeight = 24.sp)
    val body = TextStyle(fontSize = 15.sp, lineHeight = 22.sp)
    val small = TextStyle(fontSize = 13.sp, lineHeight = 18.sp)
    val label = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.5.sp)
    val button = TextStyle(fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
}

@Composable
fun isDark(theme: Int): Boolean = when (theme) { 1 -> false; 2 -> true; else -> isSystemInDarkTheme() }

@Composable
fun HushTheme(theme: Int, style: Int = 0, content: @Composable () -> Unit) {
    val dark = isDark(theme)
    val p = palFor(style, dark)
    val scheme = if (dark) darkColorScheme(
        primary = p.accent, onPrimary = p.onAccent, background = p.bg, onBackground = p.ink,
        surface = p.surface, onSurface = p.ink, surfaceVariant = p.line, onSurfaceVariant = p.muted,
        outline = p.line, surfaceContainerHigh = p.surface, surfaceContainer = p.surface,
    ) else lightColorScheme(
        primary = p.accent, onPrimary = p.onAccent, background = p.bg, onBackground = p.ink,
        surface = p.surface, onSurface = p.ink, surfaceVariant = p.line, onSurfaceVariant = p.muted,
        outline = p.line, surfaceContainerHigh = p.surface, surfaceContainer = p.surface,
    )
    CompositionLocalProvider(LocalPal provides p) {
        MaterialTheme(colorScheme = scheme) {
            CompositionLocalProvider(LocalContentColor provides p.ink, content = content)
        }
    }
}
