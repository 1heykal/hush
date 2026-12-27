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
    val wild: Boolean = false,                 // Poster theme: design changes, not just colors
) {
    fun stroke(r: Int) = when (r) { 0 -> ink; 1 -> accent; 2 -> moss; 3 -> clay; 4 -> sun; else -> muted }
    fun fill(r: Int) = when (r) { 1 -> accentSoft; 2 -> mossSoft; 3 -> claySoft; 4 -> sunSoft; else -> Color.Transparent }
}

val LightPal = Pal(false, Color(0xFFF3EFE6), Color(0xFFFBF9F3), Color(0xFF211E19), Color(0xFF7A7366), Color(0xFFE2DBCB),
    Color(0xFF2F4A87), Color.White, Color(0xFFE3E8F4),
    Color(0xFF4F8160), Color(0xFFE1EBDD), Color(0xFFC4553A), Color(0xFFF5DDD3), Color(0xFFD9A21B), Color(0xFFF6E9BF),
    Color(0xFF4A90C4), Color(0xFFDCEBF7), Color(0xFF6C5B9E), Color(0xFFE6E0F2))

val DarkPal = Pal(true, Color(0xFF171512), Color(0xFF201E1A), Color(0xFFEEE9DD), Color(0xFF9A9384), Color(0xFF38342D),
    Color(0xFFA9BDF0), Color(0xFF14192A), Color(0xFF26304A),
    Color(0xFF8FBE9F), Color(0xFF22332A), Color(0xFFE58C74), Color(0xFF40261F), Color(0xFFE8C25A), Color(0xFF3B3216),
    Color(0xFF7FB8E0), Color(0xFF1E3040), Color(0xFFB3A6E0), Color(0xFF2A2440))

/** Wild "Poster": cream paper, black ink, orange/yellow/teal/pink. Sharp, loud, stickered. */
val WildPal = Pal(false, Color(0xFFFFF6E5), Color.White, Color(0xFF141414), Color(0xFF5C5546), Color(0xFF141414),
    Color(0xFFFF4D00), Color.White, Color(0xFFFFE3D1),
    Color(0xFF00B8A9), Color(0xFFD2F2EE), Color(0xFFD90429), Color(0xFFFBDCE2), Color(0xFFFFC700), Color(0xFFFFF0C2),
    Color(0xFF0090C4), Color(0xFFD9F0FA), Color(0xFF7B2CBF), Color(0xFFEAD9FA), wild = true)

/** Wild Poster after dark: black paper, cream ink, same loud accents. */
val WildDarkPal = Pal(true, Color(0xFF141414), Color(0xFF1F1F1F), Color(0xFFFFF6E5), Color(0xFFB8AE97), Color(0xFFFFF6E5),
    Color(0xFFFF5C1F), Color.White, Color(0xFF4A2408),
    Color(0xFF00C9B7), Color(0xFF0B3532), Color(0xFFFF4D6D), Color(0xFF45121E), Color(0xFFFFC700), Color(0xFF453500),
    Color(0xFF4DC3FF), Color(0xFF12303F), Color(0xFFB388FF), Color(0xFF2E1F4A), wild = true)

val LocalPal = staticCompositionLocalOf { LightPal }

object H {
    val c: Pal @Composable @ReadOnlyComposable get() = LocalPal.current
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
fun HushTheme(theme: Int, wild: Boolean = false, content: @Composable () -> Unit) {
    val dark = isDark(theme)
    val p = if (wild) (if (dark) WildDarkPal else WildPal) else if (dark) DarkPal else LightPal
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
