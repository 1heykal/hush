package dev.heykal.hush

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween

// ---------- doodles (hand-drawn art, defined once in tools/art.py) ----------

@Composable
fun Doodle(art: ArtDef, modifier: Modifier = Modifier) {
    val c = H.c
    val paths = remember(art) { art.inks.map { PathParser().parsePathString(it.d).toPath() } }
    Canvas(modifier) {
        val s = minOf(size.width / art.w, size.height / art.h)
        val dx = (size.width - art.w * s) / 2f
        val dy = (size.height - art.h * s) / 2f
        withTransform({ translate(dx, dy); scale(s, s, Offset.Zero) }) {
            art.inks.forEachIndexed { i, k ->
                if (k.fill >= 0) drawPath(paths[i], c.fill(k.fill))
                drawPath(paths[i], c.stroke(k.stroke), style = Stroke(k.w, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}

// ---------- line icons (24x24 grid, one stroke weight) ----------

enum class G(val d: String) {
    Sun("M12,8 a4,4 0 1,0 0.01,0 z M12,2.5 v2 M12,19.5 v2 M2.5,12 h2 M19.5,12 h2 M5.3,5.3 l1.4,1.4 M17.3,17.3 l1.4,1.4 M5.3,18.7 l1.4,-1.4 M17.3,6.7 l1.4,-1.4"),
    Moon("M20,14.5 A8.5,8.5 0 1,1 9.5,4 A6.8,6.8 0 0,0 20,14.5 z"),
    Check("M5,12.5 l4.5,4.5 L19,7.5"),
    Focus("M12,3.5 a8.5,8.5 0 1,0 0.01,0 z M12,8.5 a3.5,3.5 0 1,0 0.01,0 z"),
    Tasks("M10,6 h10 M10,12 h10 M10,18 h10 M4,6 l1.5,1.5 L8,4.5 M4,12 l1.5,1.5 L8,10.5 M4.5,18 h2.5"),
    Apps("M4,4 h6 v6 h-6 z M14,4 h6 v6 h-6 z M4,14 h6 v6 h-6 z M14,14 h6 v6 h-6 z"),
    Bars("M5,20 V12 M12,20 V5 M19,20 V9"),
    Sliders("M4,7 h9 M17,7 h3 M4,17 h3 M11,17 h9 M15,4.5 v5 M9,14.5 v5"),
    Back("M15,5 L8,12 l7,7"),
    Next("M9,5 L16,12 l-7,7"),
    Plus("M12,5 v14 M5,12 h14"),
    Minus("M5,12 h14"),
    Search("M10.5,4 a6.5,6.5 0 1,0 0.01,0 z M15.5,15.5 L20,20"),
    Trash("M5,7 h14 M9,7 V4.5 h6 V7 M7,7 l1,13 h8 l1,-13"),
    Download("M12,4 v11 M7,10.5 l5,5 5,-5 M5,20 h14"),
    Upload("M12,16 V5 M7,9.5 l5,-5 5,5 M5,20 h14"),
    Play("M8,5 L19,12 L8,19 Z"),
    Snow("M12,3 V21 M4.2,7.5 L19.8,16.5 M19.8,7.5 L4.2,16.5 M12,3 l-2,2.4 M12,3 l2,2.4 M12,21 l-2,-2.4 M12,21 l2,-2.4"),
    Line("M3.5,17.5 L8.5,10.5 L12.5,14 L20.5,4.5 M15.5,4.5 h5 v5"),
    Lock("M6,11 h12 v9 h-12 z M8.5,11 V8 a3.5,3.5 0 0 1 7,0 v3"),
    Bell("M6,17 h12 l-1.5,-2 V10.5 a4.5,4.5 0 0 0 -9,0 V15 z M10.5,20 h3"),
    Bookmark("M7,4 h10 v16 l-5,-3.5 L7,20 z"),
    Pencil("M4,20 l1,-4 L16.5,4.5 a2.1,2.1 0 0,1 3,3 L8,19 z M14.5,6.5 l3,3"),
    Close("M6,6 L18,18 M18,6 L6,18"),
    Camera("M4,8 h3 l2,-2.5 h6 L17,8 h3 v11 h-16 z M12,17 a3.5,3.5 0 1,0 0.01,0 z"),
    Image("M4,5 h16 v14 h-16 z M4,16 l5,-5 4,4 3,-3 4,4 M9,9 a1.6,1.6 0 1,0 0.01,0 z"),
    Copy("M9,9 h11 v11 h-11 z M5,15 V4 h11"),
    Star("M12,3.5 l2.6,5.4 5.9,.8 -4.3,4.1 1,5.9 -5.2,-2.8 -5.2,2.8 1,-5.9 -4.3,-4.1 5.9,-.8 z"),
    Heart("M12,20.5 C7,16.5 3.5,13.2 3.5,9.3 A4.6,4.6 0 0,1 12,6.6 A4.6,4.6 0 0,1 20.5,9.3 C20.5,13.2 17,16.5 12,20.5 z"),
    Share("M6.5,12 a2.5,2.5 0 1,0 0.01,0 z M17.5,5.5 a2.5,2.5 0 1,0 0.01,0 z M17.5,18.5 a2.5,2.5 0 1,0 0.01,0 z M8.7,10.8 L15.3,6.7 M8.7,13.2 L15.3,17.3"),
    Book("M12,6 C10,4.5 7,4 4,4.5 V19 C7,18.5 10,19 12,20.5 C14,19 17,18.5 20,19 V4.5 C17,4 14,4.5 12,6 z M12,6 V20.5"),
    Refresh("M21.3,5.2 v5.1 h-5.1 M19.2,14.6 a7.7,7.7 0 1,1 -1.8,-8 L21.3,10.3"),
    More("M12,5 a1,1 0 1,0 0.01,0 z M12,12 a1,1 0 1,0 0.01,0 z M12,19 a1,1 0 1,0 0.01,0 z"),
    Pause("M8,5 v14 M16,5 v14"),
    ChevronDown("M5,9 l7,7 7,-7"),
    Flame("M12,3 C12,7 8,9 8,13 a4.5,4.5 0 0,0 9,0 C17,9.5 14,7.5 13.5,5 C13,6.5 12.3,7.3 11.5,8 C11.8,6 12,4.5 12,3 z"),
}

@Composable
fun Glyph(g: G, modifier: Modifier = Modifier, color: Color = H.c.ink, size: Dp = 24.dp, weight: Float = 1.8f, filled: Boolean = false) {
    val path = remember(g) { PathParser().parsePathString(g.d).toPath() }
    Canvas(modifier.size(size)) {
        val s = this.size.minDimension / 24f
        withTransform({ scale(s, s, Offset.Zero) }) {
            if (filled) drawPath(path, color) else drawPath(path, color, style = Stroke(weight, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}


// ---------- per-style backdrop: ornament behind every screen ----------

/**
 * Structural identity per style, drawn behind content above the bg colour.
 * Kept in the corners/edges and low-alpha so text stays readable in both modes.
 * Classic draws nothing.
 */
@Composable
fun StyleBackdrop(modifier: Modifier = Modifier) {
    val c = H.c
    if (c.style == 0) return
    Canvas(modifier.fillMaxSize()) {
        val w = size.width; val h = size.height
        fun dp(v: Float) = v.dp.toPx()
        when (c.style) {
            1 -> { // Riso: halftone dot patch, top-end
                for (i in 0 until 7) for (j in 0 until 5)
                    drawCircle(c.accent.copy(alpha = 0.28f), dp(2.2f), Offset(w - dp(18f + i * 13f), dp(16f + j * 13f)))
            }
            2 -> { // Bauhaus: red semicircle + yellow quarter + blue square
                drawArc(c.clay, 90f, 180f, true, Offset(w - dp(74f), -dp(52f)), Size(dp(104f), dp(104f)))
                drawArc(c.sun, 90f, 90f, true, Offset(w - dp(52f), -dp(52f)), Size(dp(104f), dp(104f)))
                drawRect(c.accent.copy(alpha = 0.9f), Offset(dp(20f), dp(96f)), Size(dp(16f), dp(16f)))
            }
            3 -> { // Garden: concentric arcs, both corners
                listOf(150f, 112f, 74f).forEach { r ->
                    drawCircle(c.moss.copy(alpha = 0.35f), dp(r), Offset(w + dp(30f), -dp(30f)), style = Stroke(dp(1.5f)))
                    drawCircle(c.moss.copy(alpha = 0.28f), dp(r), Offset(-dp(40f), h + dp(40f)), style = Stroke(dp(1.5f)))
                }
            }
            4 -> { // Broadsheet: faint column rule + oversized H watermark
                drawLine(c.ink.copy(alpha = 0.10f), Offset(w / 2, 0f), Offset(w / 2, h), dp(1f))
                drawContext.canvas.nativeCanvas.drawText("H", w - dp(118f), h - dp(36f),
                    android.graphics.Paint().apply {
                        color = c.ink.copy(alpha = 0.07f).toArgb(); textSize = dp(190f)
                        typeface = android.graphics.Typeface.SERIF; isFakeBoldText = true; isAntiAlias = true
                    })
            }
            5 -> { // Swiss: red block top-end, thin grid rules
                drawRect(c.accent, Offset(w - dp(56f), 0f), Size(dp(56f), dp(14f)))
                listOf(0.25f, 0.5f, 0.75f).forEach { f ->
                    drawLine(c.ink.copy(alpha = 0.07f), Offset(w * f, 0f), Offset(w * f, h), dp(1f))
                }
                drawLine(c.ink.copy(alpha = 0.12f), Offset(0f, dp(118f)), Offset(w, dp(118f)), dp(1f))
            }
            6 -> { // Dusk: gradient sky, warm glow, stars after dark
                drawRect(Brush.verticalGradient(
                    if (c.dark) listOf(Color(0xFF1B2340), Color(0xFF3A2E5C), Color(0xFF7A3B4F))
                    else listOf(Color(0xFFF7E3D3), Color(0xFFF3EAF2), Color(0xFFE4D8EC))))
                drawCircle(Brush.radialGradient(listOf(c.accent.copy(alpha = 0.45f), Color.Transparent),
                    Offset(w - dp(50f), dp(90f)), dp(170f)), dp(170f), Offset(w - dp(50f), dp(90f)))
                if (c.dark) listOf(0.14f to 0.10f, 0.34f to 0.06f, 0.62f to 0.16f, 0.20f to 0.34f, 0.88f to 0.42f, 0.10f to 0.58f)
                    .forEach { (fx, fy) -> drawCircle(Color.White.copy(alpha = 0.75f), dp(1.4f), Offset(w * fx, h * fy)) }
            }
            7 -> { // Mono: faint dot grid + $ watermark
                var x = dp(18f); while (x < w) { var y = dp(18f); while (y < h) {
                    drawCircle(c.ink.copy(alpha = 0.10f), dp(1.3f), Offset(x, y)); y += dp(26f) }; x += dp(26f) }
                drawContext.canvas.nativeCanvas.drawText("$", w - dp(104f), h - dp(40f),
                    android.graphics.Paint().apply {
                        color = c.accent.copy(alpha = 0.12f).toArgb(); textSize = dp(170f)
                        typeface = android.graphics.Typeface.MONOSPACE; isFakeBoldText = true; isAntiAlias = true
                    })
            }
            8 -> { // Candy: soft pastel blobs
                drawCircle(c.accent.copy(alpha = 0.20f), dp(86f), Offset(w - dp(16f), dp(70f)))
                drawCircle(c.ice.copy(alpha = 0.22f), dp(104f), Offset(-dp(30f), h - dp(120f)))
                drawCircle(c.sun.copy(alpha = 0.24f), dp(54f), Offset(w - dp(40f), h - dp(210f)))
            }
            9 -> { // Desert: sun disc + dune curves
                drawCircle(c.sun.copy(alpha = 0.85f), dp(46f), Offset(w - dp(64f), dp(96f)))
                listOf(0.16f to 0.30f, 0.26f to 0.42f).forEach { (a, lift) ->
                    val p = Path().apply {
                        moveTo(0f, h - dp(70f))
                        quadraticBezierTo(w * 0.35f, h - dp(70f) - h * lift * 0.22f, w * 0.65f, h - dp(58f))
                        quadraticBezierTo(w * 0.85f, h - dp(50f), w, h - dp(66f))
                        lineTo(w, h); lineTo(0f, h); close()
                    }
                    drawPath(p, c.clay.copy(alpha = a))
                }
            }
            10 -> { // Ocean: layered wave bands + bubbles
                listOf(0.12f to 120f, 0.20f to 84f, 0.30f to 48f).forEach { (a, base) ->
                    val p = Path().apply {
                        moveTo(0f, h - dp(base))
                        quadraticBezierTo(w * 0.25f, h - dp(base) - dp(26f), w * 0.5f, h - dp(base))
                        quadraticBezierTo(w * 0.75f, h - dp(base) + dp(26f), w, h - dp(base))
                        lineTo(w, h); lineTo(0f, h); close()
                    }
                    drawPath(p, c.accent.copy(alpha = a))
                }
                listOf(0.16f to 0.22f, 0.86f to 0.30f, 0.24f to 0.52f, 0.90f to 0.60f).forEach { (fx, fy) ->
                    drawCircle(c.ice.copy(alpha = 0.55f), dp(4f), Offset(w * fx, h * fy), style = Stroke(dp(1.4f)))
                }
            }
        }
    }
}

// ---------- building blocks ----------

enum class Kind { Primary, Soft, Ghost, Danger }

/** Per-style shapes: sharp print styles square off, soft styles round further and drop borders. */
val Pal.cardShape: Shape get() = when (style) {
    1 -> RoundedCornerShape(6.dp)                 // Riso
    2, 4, 5 -> RectangleShape                     // Bauhaus, Broadsheet, Swiss
    3, 6 -> RoundedCornerShape(28.dp)             // Garden, Dusk
    7 -> RoundedCornerShape(4.dp)                 // Mono
    8 -> RoundedCornerShape(32.dp)                // Candy
    else -> RoundedCornerShape(24.dp)             // Classic, Desert, Ocean
}
val Pal.pillShape: Shape get() = if (sharp) RectangleShape else CircleShape
val Pal.borderW: Dp get() = when (style) {
    1, 2, 5 -> 2.dp
    4 -> 1.5.dp
    3, 6, 8, 9, 10, 11 -> 0.dp                       // soft styles: no border, surface carries it
    else -> 1.dp
}
/** Border colour: ink on print styles, quiet line elsewhere. */
val Pal.edge: Color get() = if (wild || sharp) ink else line
/** Selected chip fills solid on Riso/Bauhaus; elsewhere it tints. */
val Pal.chipFill: Boolean get() = style == 0 || style == 1 || style == 2 || style == 5

@Composable
fun HButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, kind: Kind = Kind.Primary, enabled: Boolean = true) {
    val c = H.c
    val bg: Color; val fg: Color; val bd: Color
    when (kind) {
        Kind.Primary -> { bg = c.accent; fg = c.onAccent; bd = Color.Transparent }
        Kind.Soft -> { bg = c.accentSoft; fg = c.accent; bd = Color.Transparent }
        Kind.Ghost -> { bg = if (c.wild || c.sharp) c.surface else Color.Transparent; fg = c.ink; bd = c.line }
        Kind.Danger -> { bg = c.claySoft; fg = c.clay; bd = Color.Transparent }
    }
    Box(modifier.then(if (c.wild) Modifier.padding(end = 5.dp, bottom = 5.dp) else Modifier)) {
        if (c.wild) Box(Modifier.matchParentSize().offset(5.dp, 5.dp).clip(c.pillShape).background(c.clay))
        Box(
            Modifier.fillMaxWidth().height(52.dp).clip(c.pillShape).background(if (enabled) bg else c.line)
                .border(c.borderW, if (c.wild || c.sharp) c.ink else bd, c.pillShape).clickable(enabled = enabled, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            // Long labels in a half-width row (e.g. "Start long break · 15 min"
            // beside Finish) shrink to fit on one centred line instead of
            // wrapping and spilling past the pill edge; ellipsis is the floor.
            val base = c.buttonStyle.fontSize
            var size by remember(text, base) { mutableStateOf(base) }
            Text(
                c.cased(text),
                style = c.buttonStyle.copy(fontSize = size),
                color = if (enabled) fg else c.muted,
                textAlign = TextAlign.Center,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 16.dp),
                onTextLayout = { if (it.hasVisualOverflow && size > 12.sp) size = (size.value - 1f).sp },
            )
        }
    }
}

/**
 * Press and hold to confirm: the friction that keeps "end early" a decision, not a reflex.
 * [quiet] shrinks it below the primary action: shorter, transparent, muted until held.
 */
@Composable
fun HoldButton(text: String, onDone: () -> Unit, modifier: Modifier = Modifier, holdMs: Int = 1500, quiet: Boolean = false) {
    val c = H.c
    val scope = rememberCoroutineScope()
    val p = remember { Animatable(0f) }
    val shape = c.pillShape
    Box(
        modifier.height(if (quiet) 44.dp else 52.dp).clip(shape)
            .background(if (quiet || c.flat) Color.Transparent else c.surface)
            .border(if (c.flat) 1.dp else c.borderW, if ((quiet || c.flat) && !c.wild && !c.sharp) c.line else c.edge, shape)
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    val job = scope.launch { p.animateTo(1f, tween(holdMs, easing = LinearEasing)); onDone() }
                    tryAwaitRelease()
                    job.cancel()
                    scope.launch { p.snapTo(0f) }
                })
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(p.value).background(c.claySoft))
        Text(c.cased(if (p.value > 0f) "Keep holding..." else text), style = if (quiet) T.small else c.buttonStyle, color = if (quiet && p.value == 0f) c.muted else c.clay, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp), textAlign = TextAlign.Center, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    }
}


/**
 * Circular hold-to-confirm for the immersive session screen: press and hold
 * the disc, a clay arc sweeps around it, release early and it resets.
 * The label sits under the disc, quiet until held.
 */
@Composable
fun HoldCircle(label: String, holdMs: Int = 1500, onDone: () -> Unit) {
    val c = H.c
    val scope = rememberCoroutineScope()
    val p = remember { Animatable(0f) }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(64.dp)
                .semantics { contentDescription = label; role = Role.Button }
                .pointerInput(Unit) {
                    detectTapGestures(onPress = {
                        val job = scope.launch { p.animateTo(1f, tween(holdMs, easing = LinearEasing)); onDone() }
                        tryAwaitRelease()
                        job.cancel()
                        scope.launch { p.snapTo(0f) }
                    })
                },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val w = 2.5.dp.toPx()
                val inset = w / 2 + 1.dp.toPx()
                drawCircle(if (c.flat) Color.Transparent else c.surface, radius = size.minDimension / 2 - 4.dp.toPx())
                drawArc(c.line, 0f, 360f, false, Offset(inset, inset),
                    Size(size.width - inset * 2, size.height - inset * 2), style = Stroke(w, cap = StrokeCap.Round))
                if (p.value > 0f) drawArc(c.clay, -90f, 360f * p.value, false, Offset(inset, inset),
                    Size(size.width - inset * 2, size.height - inset * 2), style = Stroke(w, cap = StrokeCap.Round))
            }
            Glyph(G.Close, color = c.clay, size = 22.dp, weight = 2f)
        }
        Spacer(Modifier.height(6.dp))
        Text(if (p.value > 0f) "Keep holding..." else label, style = T.small, color = c.clay, maxLines = 1)
    }
}

@Composable
fun HCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, tint: Color? = null, content: @Composable ColumnScope.() -> Unit) {
    val c = H.c
    // Flat: no card at all - content sits on the bg, one hairline under it
    // (top+bottom doubled between adjacent cards).
    // Tint is dropped too; dialogs/overlay keep c.surface elsewhere.
    if (c.flat) {
        Column(modifier.fillMaxWidth()) {
            Column(
                Modifier.fillMaxWidth()
                    .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                    .padding(vertical = 16.dp),
                content = content,
            )
            Box(Modifier.fillMaxWidth().height(1.dp).background(c.line.copy(alpha = 0.6f)))
        }
        return
    }
    val shape = c.cardShape
    Box(modifier.fillMaxWidth().then(if (c.wild) Modifier.padding(end = 6.dp, bottom = 6.dp) else Modifier)) {
        if (c.wild) Box(Modifier.matchParentSize().offset(6.dp, 6.dp).clip(shape).background(c.accent))
        Column(
            Modifier.fillMaxWidth().clip(shape).background(tint ?: if (c.style == 3 || c.style == 6 || c.style == 10) c.surface.copy(alpha = 0.92f) else c.surface)
                .border(c.borderW, c.edge, shape)
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(18.dp),
            content = content,
        )
    }
}

@Composable
fun Chip(text: String, selected: Boolean, compact: Boolean = false, onClick: () -> Unit) {
    val c = H.c
    Box(
        Modifier.clip(c.pillShape)
            .background(if (selected) (if (c.chipFill) c.accent else c.accentSoft) else Color.Transparent)
            .border(c.borderW, if (c.wild || c.sharp) c.ink else if (selected) c.accent else c.line, c.pillShape)
            .clickable(onClick = onClick)
            .padding(horizontal = if (compact) 11.dp else 14.dp, vertical = if (compact) 5.dp else 8.dp),
    ) {
        Text(
            c.cased(text),
            style = (if (c.wild) T.small.copy(fontWeight = FontWeight.Bold)
                else c.labelStyle.copy(fontSize = T.small.fontSize))
                .copy(fontSize = if (compact) 12.sp else T.small.fontSize),
            color = if (selected) (if (c.chipFill) c.onAccent else c.accent) else c.ink,
            maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val c = H.c
    // Classic segmented is a light pill on a white track (Osama's redesign);
    // print styles keep the solid fill.
    val selBg = if (c.style == 0 || c.flat) c.accentSoft else c.accent
    val selFg = if (c.style == 0 || c.flat) c.accent else c.onAccent
    Row(Modifier.fillMaxWidth().clip(c.pillShape).background(if (c.flat) c.line.copy(alpha = 0.35f) else if (c.style == 0) c.surface else c.bg).border(c.borderW, c.edge, c.pillShape).padding(4.dp)) {
        options.forEachIndexed { i, o ->
            Box(
                Modifier.weight(1f).clip(c.pillShape).background(if (i == selected) selBg else Color.Transparent)
                    .clickable { onSelect(i) }.padding(vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) { Text(c.cased(o), style = c.labelStyle.copy(fontSize = T.small.fontSize), color = if (i == selected) selFg else c.ink, textAlign = TextAlign.Center, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 6.dp)) }
        }
    }
}

/**
 * Icon-only circular action, no visible label: the word lives in a long-press
 * tooltip (Material3 TooltipBox + PlainTooltip) and in the content description,
 * so the row stays clear without losing meaning. Active = filled glyph on an
 * accent-soft disc with an accent ring. [bordered] off for quiet top-row
 * actions (share/bookmark) that already sit on the card surface.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IconAction(
    g: G, label: String, onClick: () -> Unit,
    active: Boolean = false, filled: Boolean = active, bordered: Boolean = true,
    size: Dp = 40.dp, glyphSize: Dp = 20.dp,
    tint: Color? = null, bg: Color? = null, borderColor: Color? = null,
    enabled: Boolean = true, showGlyph: Boolean = true, glyphWeight: Float? = null, borderWidth: Dp? = null,
) {
    val c = H.c
    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = {
            PlainTooltip(containerColor = c.ink, contentColor = c.bg) {
                Text(label, style = T.small)
            }
        },
        state = rememberTooltipState(),
    ) {
        Box(
            Modifier.size(size).clip(c.pillShape)
                .background(bg ?: if (active) c.accentSoft else Color.Transparent)
                .then(
                    if (bordered) Modifier.border(
                        borderWidth ?: c.borderW,
                        borderColor ?: if (c.wild || c.sharp) c.ink else if (active) c.accent else c.line,
                        c.pillShape,
                    ) else Modifier
                )
                .semantics {
                    contentDescription = label
                    role = Role.Button
                    selected = active
                    if (!enabled) disabled()
                }
                .clickable(enabled = enabled, onClickLabel = label, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            if (showGlyph) Glyph(
                g,
                color = if (!enabled) c.muted.copy(alpha = 0.4f) else tint ?: if (active) c.accent else c.muted,
                size = glyphSize,
                weight = glyphWeight ?: if (active) 2.2f else 1.8f,
                filled = filled,
            )
        }
    }
}

/**
 * +/- moves in steps of 5 for speed; tapping the number opens a keypad so any exact
 * value in [min, max] can be typed (33 min focus, 7 min break, ...).
 */
@Composable
fun Stepper(value: Int, unit: String, onChange: (Int) -> Unit, min: Int, max: Int, step: Int = 5) {
    val c = H.c
    var typing by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        IconAction(G.Minus, "Decrease", { onChange((value - step).coerceAtLeast(min)) }, size = 44.dp, glyphSize = 22.dp, tint = c.ink, bg = if (c.wild || c.sharp) c.surface else Color.Transparent)
        Box(
            Modifier.widthIn(min = 84.dp).clip(if (c.wild || c.sharp) RectangleShape else RoundedCornerShape(14.dp))
                .background(c.accentSoft)
                .border(if (c.wild || c.sharp) 2.dp else 0.dp, if (c.wild || c.sharp) c.ink else Color.Transparent, if (c.wild || c.sharp) RectangleShape else RoundedCornerShape(14.dp))
                .clickable { typing = true }.padding(horizontal = 10.dp, vertical = 9.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text("$value $unit", style = if (c.style == 7) T.h.copy(fontFamily = FontFamily.Monospace) else T.h, color = c.ink, textAlign = TextAlign.Center, maxLines = 1)
        }
        IconAction(G.Plus, "Increase", { onChange((value + step).coerceAtMost(max)) }, size = 44.dp, glyphSize = 22.dp, tint = c.ink, bg = if (c.wild || c.sharp) c.surface else Color.Transparent)
    }
    if (typing) {
        var text by remember(value) { mutableStateOf(value.toString()) }
        val parsed = text.toIntOrNull()
        AlertDialog(
            onDismissRequest = { typing = false }, containerColor = c.surface, titleContentColor = c.ink, textContentColor = c.muted,
            title = { Text("Set minutes", style = T.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        text, { text = it.filter { ch -> ch.isDigit() }.take(3) }, singleLine = true,
                        label = { Text("Minutes") }, suffix = { Text(unit) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth(),
                    )
                    Text("Anything from $min to $max.", style = T.small, color = c.muted)
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { parsed?.let { onChange(it.coerceIn(min, max)) }; typing = false },
                    enabled = parsed != null,
                ) { Text("Set", color = c.accent) }
            },
            dismissButton = { TextButton(onClick = { typing = false }) { Text("Cancel", color = c.muted) } },
        )
    }
}

@Composable
fun Header(title: String, sub: String? = null, back: (() -> Unit)? = null, trailing: @Composable RowScope.() -> Unit = {}) {
    val c = H.c
    Column {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (back != null) { IconAction(G.Back, "Back", back, size = 44.dp, glyphSize = 22.dp, tint = c.ink, bg = if (c.wild || c.sharp) c.surface else Color.Transparent); Spacer(Modifier.width(12.dp)) }
            Column(Modifier.weight(1f)) {
                Box {
                    if (c.wild) Text(title, style = c.displayStyle,
                        color = c.clay, modifier = Modifier.offset(2.5.dp, 2.5.dp))
                    Text(
                        c.cased(title),
                        style = c.displayStyle,
                        color = if (c.wild) c.accent else c.ink,
                    )
                }
                if (sub != null) Text(if (c.style == 7) "# $sub".lowercase() else sub, style = c.bodyStyle.copy(fontSize = T.small.fontSize), color = c.muted)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), content = trailing)
        }
        if (c.style == 4) {   // Broadsheet: double rule under the masthead
            Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(3.dp).background(c.ink))
            Spacer(Modifier.height(3.dp))
            Box(Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(1.dp).background(c.ink))
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
fun Ring(progress: Float, size: Dp, color: Color, track: Color, stroke: Dp = 10.dp) {
    Canvas(Modifier.size(size)) {
        val w = stroke.toPx()
        val inset = w / 2
        val sz = Size(this.size.width - w, this.size.height - w)
        drawArc(track, 0f, 360f, false, Offset(inset, inset), sz, style = Stroke(w, cap = StrokeCap.Round))
        if (progress > 0.002f) drawArc(color, -90f, 360f * progress.coerceIn(0f, 1f), false, Offset(inset, inset), sz, style = Stroke(w, cap = StrokeCap.Round))
    }
}

/**
 * The Insights chart: screen time, focused time and sleep together, two modes:
 * grouped bars side by side per column, or three lines over a grid (the chart-emoji look).
 * Horizontal gridlines with an hours axis on the right, Digital-Wellbeing style.
 * All three times are labelled on every column: screen in accent, focused in moss,
 * sleep in indigo ("4h36" / "1h42" / "7h05"). A frozen day shows a snowflake and ice
 * instead of a focused value: it was never filled with data and does not count.
 * Columns from [futureFrom] on are still to come in the current period: dimmed
 * in bars mode, and the lines stop before them instead of plunging to zero.
 * Values are milliseconds.
 */
@Composable
fun WeekGraph(screenMs: List<Long>, focusMs: List<Long>, sleepMs: List<Long>, labels: List<String>, hi: Int, lines: Boolean, frozen: Set<Int> = emptySet(), height: Dp = 110.dp, futureFrom: Int = Int.MAX_VALUE) {
    val c = H.c
    val dataMax = (screenMs + focusMs + sleepMs).maxOrNull() ?: 1L
    // Nice axis: 4 intervals, top just above the tallest value. Steps past 8h
    // cover month slices, where a column aggregates up to seven days.
    val stepH = listOf(1, 2, 3, 4, 6, 8, 12, 16, 24).firstOrNull { it * 4 * 3_600_000L >= dataMax } ?: 36
    val max = (stepH * 4 * 3_600_000L).toFloat()
    val axisW = 34.dp
    fun compact(ms: Long): String {
        val mins = (ms / 60_000).toInt()
        return when {
            mins >= 60 -> "${mins / 60}h%02d".format(mins % 60)
            ms > 0 && mins == 0 -> "<1m"
            else -> "${mins}m"
        }
    }
    // Value labels, fixed height so the plot baseline never moves.
    Row(Modifier.fillMaxWidth().padding(end = axisW), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        screenMs.forEachIndexed { i, screen ->
            val dim = c.muted.copy(alpha = 0.4f)
            Column(Modifier.weight(1f).height(52.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                Text(compact(screen), style = T.label, color = if (i >= futureFrom) dim else c.accent, maxLines = 1)
                if (i in frozen) Glyph(G.Snow, color = c.ice, size = 15.dp)
                else Text(compact(focusMs.getOrElse(i) { 0L }), style = T.label, color = if (i >= futureFrom) dim else c.moss, maxLines = 1)
                Text(compact(sleepMs.getOrElse(i) { 0L }), style = T.label, color = if (i >= futureFrom) dim else c.sleep, maxLines = 1)
            }
        }
    }
    Spacer(Modifier.height(4.dp))
    Box(Modifier.fillMaxWidth().height(height)) {
        // Gridlines + hours axis, behind both modes.
        Canvas(Modifier.fillMaxSize()) {
            val plotW = size.width - axisW.toPx()
            val paint = android.graphics.Paint().apply {
                color = c.muted.toArgb(); textSize = 11.dp.toPx(); isAntiAlias = true
            }
            for (g in 0..4) {
                val gy = size.height * g / 4f
                drawLine(c.line, Offset(0f, gy), Offset(plotW, gy), strokeWidth = 1.2f)
                drawContext.canvas.nativeCanvas.drawText("${stepH * (4 - g)}h", plotW + 6.dp.toPx(), gy + 4.dp.toPx(), paint)
            }
            if (lines) {
                val colW = plotW / screenMs.size
                for (i in 0..screenMs.size) {
                    drawLine(c.line, Offset(colW * i, 0f), Offset(colW * i, size.height), strokeWidth = 1.2f)
                }
            }
        }
        if (lines) {
            Canvas(Modifier.fillMaxSize()) {
                val plotW = size.width - axisW.toPx()
                val colW = plotW / screenMs.size
                fun x(i: Int) = colW * (i + 0.5f)
                fun y(ms: Long) = size.height - (ms / max).coerceIn(0f, 1f) * size.height
                fun series(values: List<Long>, color: Color, skip: Set<Int>) {
                    // Segments only between neighbouring days; a skipped (frozen) day breaks the line.
                    for (i in 0 until values.size - 1) {
                        if (i in skip || i + 1 in skip) continue
                        drawLine(
                            color, Offset(x(i), y(values[i])), Offset(x(i + 1), y(values[i + 1])),
                            strokeWidth = 3.5.dp.toPx(), cap = StrokeCap.Round,
                        )
                    }
                    values.indices.filter { it !in skip }.forEach { drawCircle(color, 4.dp.toPx(), Offset(x(it), y(values[it]))) }
                }
                val future = screenMs.indices.filter { it >= futureFrom }.toSet()
                series(screenMs, c.accent, future)
                // Focused line bridges a frozen day with a dashed ice segment + snowflake marker.
                frozen.forEach { i ->
                    val prev = (i - 1 downTo 0).firstOrNull { it !in frozen }
                    val next = (i + 1 until focusMs.size).firstOrNull { it !in frozen }
                    if (prev != null && next != null) {
                        drawLine(
                            c.ice, Offset(x(prev), y(focusMs[prev])), Offset(x(next), y(focusMs[next])),
                            strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(2f, 10f), 0f),
                        )
                        val my = (y(focusMs[prev]) + y(focusMs[next])) / 2f
                        val r = 7.dp.toPx()
                        listOf(Offset(0f, -r) to Offset(0f, r), Offset(-r * .87f, -r / 2) to Offset(r * .87f, r / 2),
                            Offset(r * .87f, -r / 2) to Offset(-r * .87f, r / 2)).forEach { (a, b) ->
                            drawLine(c.ice, Offset(x(i) + a.x, my + a.y), Offset(x(i) + b.x, my + b.y), strokeWidth = 2.2.dp.toPx(), cap = StrokeCap.Round)
                        }
                    }
                }
                series(focusMs, c.moss, frozen + future)
                series(sleepMs, c.sleep, future)
            }
        } else {
            Row(
                Modifier.fillMaxSize().padding(end = axisW),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                screenMs.forEachIndexed { i, screen ->
                    val focus = focusMs.getOrElse(i) { 0L }
                    val sleep = sleepMs.getOrElse(i) { 0L }
                    Row(
                        Modifier.weight(1f).fillMaxHeight(),
                        horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom,
                    ) {
                        Box(
                            Modifier.weight(1f).fillMaxHeight((screen / max).coerceIn(0.02f, 1f)).clip(RoundedCornerShape(5.dp))
                                .background(c.accent.copy(alpha = if (i >= futureFrom) 0.18f else if (i == hi) 1f else 0.55f)),
                        )
                        if (i in frozen) {
                            Box(
                                Modifier.weight(1f).fillMaxHeight(0.18f).clip(RoundedCornerShape(5.dp))
                                    .background(c.iceSoft).border(1.5.dp, c.ice, RoundedCornerShape(5.dp)),
                            )
                        } else {
                            Box(
                                Modifier.weight(1f).fillMaxHeight((focus / max).coerceIn(0.02f, 1f)).clip(RoundedCornerShape(5.dp))
                                    .background(c.moss.copy(alpha = if (i >= futureFrom) 0.18f else if (focus == 0L) 0.25f else if (i == hi) 1f else 0.8f)),
                            )
                        }
                        Box(
                            Modifier.weight(1f).fillMaxHeight((sleep / max).coerceIn(0.02f, 1f)).clip(RoundedCornerShape(5.dp))
                                .background(c.sleep.copy(alpha = if (i >= futureFrom) 0.18f else if (sleep == 0L) 0.25f else if (i == hi) 1f else 0.8f)),
                        )
                    }
                }
            }
        }
    }
    Spacer(Modifier.height(6.dp))
    Row(Modifier.fillMaxWidth().padding(end = axisW), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        labels.forEachIndexed { i, label ->
            Text(
                label, style = T.label, textAlign = TextAlign.Center,
                color = if (i >= futureFrom) c.muted.copy(alpha = 0.4f) else if (i in frozen) c.ice else if (i == hi) c.ink else c.muted,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** Bars / lines mode switcher for the Insights chart. Each segment is icon-only,
 *  so it carries the same long-press tooltip + content description as IconAction. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GraphSwitch(lines: Boolean, onChange: (Boolean) -> Unit) {
    val c = H.c
    Row(Modifier.clip(CircleShape).border(1.dp, c.line, CircleShape).padding(3.dp)) {
        listOf(false to G.Bars, true to G.Line).forEach { (mode, glyph) ->
            val label = if (mode) "Lines" else "Bars"
            TooltipBox(
                positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
                tooltip = {
                    PlainTooltip(containerColor = c.ink, contentColor = c.bg) {
                        Text(label, style = T.small)
                    }
                },
                state = rememberTooltipState(),
            ) {
                Box(
                    Modifier.size(width = 38.dp, height = 28.dp).clip(CircleShape)
                        .background(if (lines == mode) c.accentSoft else Color.Transparent)
                        .semantics {
                            contentDescription = label
                            role = Role.Button
                            selected = lines == mode
                        }
                        .clickable(onClickLabel = label) { onChange(mode) },
                    contentAlignment = Alignment.Center,
                ) { Glyph(glyph, color = if (lines == mode) c.accent else c.muted, size = 18.dp) }
            }
        }
    }
}

@Composable
fun rememberNow(): State<Long> = produceState(System.currentTimeMillis()) {
    while (true) { value = System.currentTimeMillis(); delay(1000) }
}
