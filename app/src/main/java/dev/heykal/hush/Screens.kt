package dev.heykal.hush

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle as DayStyle
import java.util.Locale
import java.util.UUID

class PermState(val overlay: Boolean, val usage: Boolean, val notif: Boolean)
class Fixes(val overlay: () -> Unit, val usage: () -> Unit, val notifications: () -> Unit, val keepAlive: () -> Unit)

@Composable
private fun switchColors() = H.c.let {
    SwitchDefaults.colors(
        checkedThumbColor = it.onAccent, checkedTrackColor = it.accent, checkedBorderColor = it.accent,
        uncheckedThumbColor = it.muted, uncheckedTrackColor = it.bg, uncheckedBorderColor = it.line,
        disabledCheckedTrackColor = it.accent.copy(alpha = 0.4f), disabledUncheckedTrackColor = it.bg,
    )
}

// ---------------------------------------------------------------- setup

@Composable
private fun PermRow(title: String, sub: String, ok: Boolean, action: String, onFix: () -> Unit) {
    val c = H.c
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(28.dp).clip(CircleShape).background(if (ok) c.mossSoft else c.claySoft),
            contentAlignment = Alignment.Center,
        ) { if (ok) Glyph(G.Check, color = c.moss, size = 16.dp, weight = 2.4f) else Glyph(G.Lock, color = c.clay, size = 16.dp, weight = 2.2f) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = T.body, color = c.ink)
            Text(sub, style = T.small, color = c.muted)
        }
        if (!ok || action == "Open") Chip(action, false, onClick = onFix)
    }
}

@Composable
fun SetupCard(p: PermState, f: Fixes, everything: Boolean = false) {
    if (!everything && p.overlay && p.usage && p.notif) return
    val c = H.c
    HCard {
        Text(if (everything) "Permissions" else "Three switches and you're set", style = T.h, color = c.ink)
        Spacer(Modifier.height(6.dp))
        PermRow("Block card", "Draw over other apps. Lets Hush cover a blocked app with the block card.", p.overlay, "Enable", f.overlay)
        PermRow("Usage access", "Lets Hush notice when a blocked app opens and powers screen time. It never reads your screen.", p.usage, "Enable", f.usage)
        PermRow("Notifications", "So the timer and end-of-focus tones can reach you.", p.notif, "Allow", f.notifications)
        if (everything) PermRow("Keep running", "Xiaomi: Autostart on, Battery saver set to No restrictions, and allow Display pop-up windows while running in the background.", false, "Open", f.keepAlive)
    }
}

// ---------------------------------------------------------------- today

@Composable
fun TodayScreen(perms: PermState, fix: Fixes, goTab: (Int) -> Unit, openSettings: () -> Unit) {
    val c = H.c
    val ctx = LocalContext.current
    val d by Store.data.collectAsState()
    val a = d.active
    val dark = isDark(d.prefs.theme)

    LaunchedEffect(perms.usage) { if (perms.usage) withContext(Dispatchers.IO) { runCatching { Usage.archive(ctx) } } }
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { runCatching { Folder.sync(ctx) } } }
    val usage by produceState<Usage.Snapshot?>(null, perms.usage) {
        if (perms.usage) while (true) {
            value = withContext(Dispatchers.IO) { runCatching { Usage.live(ctx) }.getOrNull() }
            delay(30_000)
        }
    }

    // The setup is a persisted draft: toggle "until I resume" (or set minutes, pick a
    // task), wander to another tab without starting, come back - it's as you left it.
    var sel by rememberSaveable { mutableStateOf(d.prefs.draftTaskId) }
    var minutes by rememberSaveable { mutableIntStateOf(if (d.prefs.draftMinutes > 0) d.prefs.draftMinutes else d.prefs.defaultFocus) }
    var breakMinutes by rememberSaveable { mutableIntStateOf(if (d.prefs.draftBreak >= 0) d.prefs.draftBreak else d.prefs.defaultBreak) }
    var open by rememberSaveable { mutableStateOf(d.prefs.draftOpen) }
    var cycle by rememberSaveable { mutableStateOf(d.prefs.draftCycle) }
    var rounds by rememberSaveable { mutableIntStateOf(d.prefs.draftRounds.coerceIn(2, 8)) }
    var longBreak by rememberSaveable { mutableIntStateOf(d.prefs.draftLongBreak) }
    fun saveDraft() = Store.update {
        it.copy(prefs = it.prefs.copy(
            draftOpen = open, draftMinutes = minutes, draftBreak = breakMinutes, draftTaskId = sel,
            draftCycle = cycle, draftRounds = rounds, draftLongBreak = longBreak,
        ))
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Header("Today", LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE, d MMMM"))) {
            IconBtn(if (dark) G.Sun else G.Moon, { Store.update { it.copy(prefs = it.prefs.copy(theme = if (dark) 1 else 2)) } })
            IconBtn(G.Sliders, openSettings)
        }
        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            SetupCard(perms, fix)
            HCard(tint = c.accentSoft) {
                val q = Daily.quote()
                Text("TODAY'S QUOTE", style = T.label, color = c.muted)
                Spacer(Modifier.height(6.dp))
                Text("\u201C${q.text}\u201D", style = T.h, color = c.ink)
                Spacer(Modifier.height(4.dp))
                Text("- ${q.author}", style = T.small, color = c.muted)
            }

            if (a == null) {
                HCard {
                    Doodle(Art.Sprout, Modifier.fillMaxWidth().height(116.dp))
                    Spacer(Modifier.height(8.dp))
                    Text("Ready when you are", style = T.title, color = c.ink)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (d.blocked.isEmpty()) "Pick the apps you want out of the way first." else "${d.blocked.size} apps will be blocked.",
                            style = T.body, color = c.muted, modifier = Modifier.weight(1f),
                        )
                        Chip("Customize apps ›", false) { goTab(2) }
                    }
                    Spacer(Modifier.height(16.dp))
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Chip("Quick", sel == null) { sel = null; saveDraft() }
                        d.tasks.forEach { t -> Chip(t.title, sel == t.id) {
                            sel = t.id; minutes = t.focusMin; breakMinutes = t.breakMin
                            cycle = t.rounds > 0
                            if (t.rounds > 0) { rounds = t.rounds; longBreak = t.longBreakMin }
                            saveDraft()
                        } }
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (open) "No timer" else "Focus for", style = T.body, color = c.muted, modifier = Modifier.weight(1f))
                        if (!open) Stepper(minutes, "min", { minutes = it; saveDraft() }, 1, 480)
                    }
                    if (!open) {
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (breakMinutes > 0) "Then a break of" else "No break after", style = T.body, color = c.muted, modifier = Modifier.weight(1f))
                            Stepper(breakMinutes, "min", { breakMinutes = it; saveDraft() }, 0, 180)
                        }
                        Spacer(Modifier.height(6.dp))
                        Text("Tap a number to type exact minutes.", style = T.small, color = c.muted)
                    }
                    if (!open) {
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Pomodoro cycles", style = T.body, color = c.ink)
                                Text("Overtime waits for you between rounds", style = T.small, color = c.muted)
                            }
                            Switch(cycle, { cycle = it; saveDraft() }, colors = switchColors())
                        }
                        if (cycle) {
                            Spacer(Modifier.height(10.dp))
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("Rounds", style = T.body, color = c.muted, modifier = Modifier.weight(1f))
                                Stepper(rounds, "rounds", { rounds = it; saveDraft() }, 2, 8, step = 1)
                            }
                            Spacer(Modifier.height(10.dp))
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("Long break", style = T.body, color = c.muted, modifier = Modifier.weight(1f))
                                Stepper(longBreak, "min", { longBreak = it; saveDraft() }, 0, 120)
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "$rounds rounds · ${minutes}m focus · ${if (breakMinutes > 0) breakMinutes else d.prefs.defaultBreak}m break · long break ${longBreak}m",
                                style = T.small, color = c.accent,
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Until I resume", style = T.body, color = c.ink)
                            Text("Block with no end time", style = T.small, color = c.muted)
                        }
                        Switch(open, { open = it; saveDraft() }, colors = switchColors())
                    }
                    Spacer(Modifier.height(16.dp))
                    val label = when {
                        !perms.overlay -> "Allow display over apps first"
                        !perms.usage -> "Allow usage access first"
                        d.blocked.isEmpty() -> "Choose apps to block"
                        open -> "Block until I resume"
                        cycle -> "Start cycle · $rounds rounds"
                        else -> "Start $minutes min focus"
                    }
                    HButton(label, {
                        when {
                            !perms.overlay -> fix.overlay()
                            !perms.usage -> fix.usage()
                            d.blocked.isEmpty() -> goTab(2)
                            else -> {
                                if (!perms.notif) fix.notifications()
                                val t = d.tasks.firstOrNull { it.id == sel }
                                when {
                                    open -> Engine.startOpen(ctx, t?.title ?: "Focus")
                                    cycle -> Engine.startCycle(
                                        ctx, t, t?.title ?: "Focus", minutes,
                                        if (breakMinutes > 0) breakMinutes else d.prefs.defaultBreak,
                                        rounds, longBreak,
                                    )
                                    else -> Engine.startFocus(ctx, t, t?.title ?: "Focus", minutes, breakMinutes)
                                }
                            }
                        }
                    }, Modifier.fillMaxWidth())
                }
            } else {
                if ((!perms.usage || !perms.overlay) && d.blocked.isNotEmpty()) {
                    HCard(tint = c.claySoft) {
                        Text("Blocking is not working", style = T.h, color = c.clay)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Hush needs ${listOfNotNull(if (!perms.usage) "usage access" else null, if (!perms.overlay) "display over other apps" else null).joinToString(" and ")} to cover blocked apps in this session.",
                            style = T.body, color = c.ink,
                        )
                        Spacer(Modifier.height(10.dp))
                        HButton("Fix now", { if (!perms.usage) fix.usage() else fix.overlay() }, Modifier.fillMaxWidth())
                    }
                }
                ActiveCard(a, d.blocked.size, d.prefs.defaultBreak)
            }

            val pendingLog = d.pendingRating?.let { id -> d.sessions.firstOrNull { it.id == id && it.rating == 0 } }
            if (a == null && pendingLog != null) RatingCard(pendingLog)
            if (d.jots.any { !it.done }) ParkedCard(d.jots)

            // stats
            val tot = usage?.today?.values?.sum() ?: 0L
            val y = usage?.yesterdaySameTime ?: 0L
            val pct = if (y > 0) ((tot - y) * 100f / y).toInt() else 0
            val sub = when {
                !perms.usage -> "Allow usage access"
                y <= 0 -> "so far today"
                pct <= -1 -> "${-pct}% less than yesterday"
                pct >= 1 -> "$pct% more than yesterday"
                else -> "same as yesterday"
            }
            val subColor = when { !perms.usage || y <= 0 || pct == 0 -> c.muted; pct < 0 -> c.moss; else -> c.clay }
            val t0 = Usage.dayStart(LocalDate.now())
            val focusToday = d.sessions.filter { it.start >= t0 }.sumOf { it.focusMs + it.overtimeMs }
            HCard(onClick = { goTab(3) }) {
                Text("SCREEN TIME", style = T.label, color = c.muted)
                Text(if (perms.usage) Core.dur(tot) else "-", style = T.display, color = c.ink)
                Text(sub, style = T.small, color = subColor)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                HCard(Modifier.weight(1f)) {
                    Text("FOCUSED", style = T.label, color = c.muted)
                    Text(Core.dur(focusToday), style = T.title, color = c.ink)
                }
                HCard(Modifier.weight(1f)) {
                    Text("RESISTED", style = T.label, color = c.muted)
                    Text("${d.blocksByDay[today()] ?: 0}x", style = T.title, color = c.ink)
                }
            }
            SleepCard(d, perms, fix)
            Spacer(Modifier.height(8.dp))
        }
    }
}

/**
 * Sleep tracking: start it before bed, stop it in the morning. If the phone is used while
 * it's on, Engine asks "You're up?" by notification instead of assuming.
 */
@Composable
private fun SleepCard(d: Data, perms: PermState, fix: Fixes) {
    val c = H.c
    val ctx = LocalContext.current
    val now by rememberNow()
    val last = d.sleeps.maxByOrNull { it.end }
    HCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Glyph(G.Moon, color = c.sleep, size = 22.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(if (d.sleepStart > 0) "Sleeping" else "Sleep", style = T.h, color = c.ink)
                Text(
                    when {
                        d.sleepStart > 0 -> "Since ${java.time.Instant.ofEpochMilli(d.sleepStart).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("h:mm a"))} - if you use your phone, I'll ask if you're up."
                        last != null -> "Last night ${Core.dur(last.ms)}. Start it before bed, stop it in the morning."
                        else -> "Start it before bed, stop it in the morning. It joins the week graph."
                    },
                    style = T.small, color = c.muted,
                )
            }
            if (d.sleepStart > 0) {
                Text(Core.dur(now - d.sleepStart), style = T.title, color = c.sleep)
            }
        }
        Spacer(Modifier.height(12.dp))
        if (d.sleepStart > 0) {
            HButton("I'm awake", { Engine.stopSleep(ctx) }, Modifier.fillMaxWidth())
        } else {
            HButton("Start sleep", {
                if (!perms.notif) fix.notifications()
                Engine.startSleep(ctx)
            }, Modifier.fillMaxWidth(), Kind.Soft)
        }
    }
}

/** Decode a jot image downsampled to ~maxPx, EXIF rotation applied (camera shots). Blocking. */
private fun decodeJotBitmap(ctx: Context, name: String, maxPx: Int): android.graphics.Bitmap? {
    val f = JotImages.file(ctx, name)
    if (!f.exists()) return null
    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    android.graphics.BitmapFactory.decodeFile(f.absolutePath, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxPx) sample *= 2
    val bmp = android.graphics.BitmapFactory.decodeFile(
        f.absolutePath, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
    val orientation = runCatching {
        android.media.ExifInterface(f.absolutePath)
            .getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL)
    }.getOrDefault(android.media.ExifInterface.ORIENTATION_NORMAL)
    val matrix = android.graphics.Matrix()
    when (orientation) {
        android.media.ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
        android.media.ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
        android.media.ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
        android.media.ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
        android.media.ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
        else -> return bmp
    }
    return runCatching {
        android.graphics.Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
    }.getOrDefault(bmp)
}

@Composable
private fun JotThumb(name: String, size: androidx.compose.ui.unit.Dp, onClick: () -> Unit) {
    val ctx = LocalContext.current
    val bmp by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, name) {
        value = withContext(Dispatchers.IO) { decodeJotBitmap(ctx, name, 256)?.asImageBitmap() }
    }
    Box(
        Modifier.size(size).clip(RoundedCornerShape(10.dp)).background(H.c.accentSoft).clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        val b = bmp
        if (b != null) Image(b, contentDescription = "Jot image", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        else Glyph(G.Image, color = H.c.muted, size = 20.dp)
    }
}

/**
 * One copy, both halves: a single ClipData carrying the text item and the image
 * as a FileProvider content URI, with both MIME types in the clip description.
 * Rich-paste apps take text + image together; text-only apps read the first
 * (text) item. The clipboard service grants the pasting app temporary read
 * access to the URI, so no per-package grant is needed (or possible) here.
 * No image (or its file is gone) falls back to the plain-text copy.
 */
private fun copyJot(ctx: Context, jot: Jot) {
    val cm = ctx.getSystemService(ClipboardManager::class.java)
    val name = jot.image
    val file = name?.let { JotImages.file(ctx, it) }?.takeIf { it.exists() && it.length() > 0 }
    if (file == null || name == null) {
        if (jot.text.isBlank()) { Toast.makeText(ctx, "Nothing to copy", Toast.LENGTH_SHORT).show(); return }
        cm?.setPrimaryClip(ClipData.newPlainText("jot", jot.text))
        Toast.makeText(ctx, "Copied", Toast.LENGTH_SHORT).show()
        return
    }
    val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "dev.heykal.hush.files", file)
    val mime = ctx.contentResolver.getType(uri)?.takeIf { it.startsWith("image/") } ?: JotImages.mimeFor(name)
    val clip = if (jot.text.isBlank()) {
        ClipData.newUri(ctx.contentResolver, "jot", uri)
    } else {
        // Text item first so plain-text fields paste the words, not the URI;
        // the description advertises both types so rich targets find the image.
        ClipData(
            ClipDescription("jot", arrayOf(ClipDescription.MIMETYPE_TEXT_PLAIN, mime)),
            ClipData.Item(jot.text),
        ).apply { addItem(ClipData.Item(uri)) }
    }
    cm?.setPrimaryClip(clip)
    Toast.makeText(ctx, "Copied", Toast.LENGTH_SHORT).show()
}

/**
 * Copy all parked jots as one thing: a single ClipData whose first item is the
 * combined text (one bullet per jot, in order; image-only jots read "Photo")
 * followed by every jot image as a FileProvider URI item, with text/plain and
 * each image MIME type advertised in the clip description. Rich-paste apps
 * take the text and all images together; text-only apps read the first item.
 * No images at all falls back to a plain-text clip.
 */
private fun copyAllJots(ctx: Context, jots: List<Jot>) {
    val open = jots.filter { !it.done }
    if (open.isEmpty()) { Toast.makeText(ctx, "Nothing to copy", Toast.LENGTH_SHORT).show(); return }
    val cm = ctx.getSystemService(ClipboardManager::class.java)
    val text = open.joinToString("\n") { "• " + it.text.ifBlank { "Photo" } }
    val images = open.mapNotNull { jot ->
        val name = jot.image ?: return@mapNotNull null
        val file = JotImages.file(ctx, name).takeIf { it.exists() && it.length() > 0 }
            ?: return@mapNotNull null
        val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "dev.heykal.hush.files", file)
        val mime = ctx.contentResolver.getType(uri)?.takeIf { it.startsWith("image/") } ?: JotImages.mimeFor(name)
        uri to mime
    }
    val clip = if (images.isEmpty()) {
        ClipData.newPlainText("jots", text)
    } else {
        val mimes = (listOf(ClipDescription.MIMETYPE_TEXT_PLAIN) + images.map { it.second }).distinct()
        ClipData(ClipDescription("jots", mimes.toTypedArray()), ClipData.Item(text)).apply {
            images.forEach { addItem(ClipData.Item(it.first)) }
        }
    }
    cm?.setPrimaryClip(clip)
    Toast.makeText(ctx, if (open.size == 1) "Copied 1 jot" else "Copied ${open.size} jots", Toast.LENGTH_SHORT).show()
}

/** Small icon+label action used on jot rows and in the image viewer. */
@Composable
private fun JotAction(glyph: G, label: String, onClick: () -> Unit) {
    val c = H.c
    Row(
        Modifier.clip(CircleShape).border(1.dp, c.line, CircleShape).clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Glyph(glyph, color = c.accent, size = 15.dp)
        Spacer(Modifier.width(5.dp))
        Text(label, style = T.small, color = c.ink)
    }
}

/** Full-screen jot image: tap outside or Close to dismiss; copy/save act on the jot. */
@Composable
private fun JotImageViewer(jot: Jot, onDone: () -> Unit) {
    val c = H.c
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val name = jot.image ?: ""
    val bmp by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, name) {
        value = withContext(Dispatchers.IO) { decodeJotBitmap(ctx, name, 1600)?.asImageBitmap() }
    }
    Dialog(onDismissRequest = onDone) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.surface).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val b = bmp
            if (b != null) Image(b, contentDescription = "Jot image", contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).clip(RoundedCornerShape(12.dp)))
            else Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
                Glyph(G.Image, color = c.muted, size = 32.dp)
            }
            if (jot.text.isNotBlank()) Text(jot.text, style = T.body, color = c.ink)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                JotAction(G.Copy, "Copy") { copyJot(ctx, jot) }
                JotAction(G.Download, "Save image") {
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { JotImages.saveToGallery(ctx, name) }
                        Toast.makeText(ctx, if (ok) "Saved to Pictures/Hush" else "Couldn't save image", Toast.LENGTH_SHORT).show()
                    }
                }
                JotAction(G.Close, "Close", onDone)
            }
        }
    }
}

@Composable
private fun JotDialog(onDone: () -> Unit) {
    val c = H.c
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var image by remember { mutableStateOf<String?>(null) }
    var captureName by rememberSaveable { mutableStateOf<String?>(null) }
    var parked by remember { mutableStateOf(false) }

    fun discard() {   // cancel/dismiss must not orphan the attached file
        if (!parked) JotImages.delete(ctx, image)
        onDone()
    }
    val gallery = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) scope.launch {
            val name = withContext(Dispatchers.IO) { JotImages.importUri(ctx, uri) }
            if (name == null) Toast.makeText(ctx, "Couldn't attach that image", Toast.LENGTH_SHORT).show()
            else { JotImages.delete(ctx, image); image = name }
        }
    }
    val camera = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.TakePicture(),
    ) { ok ->
        val name = captureName; captureName = null
        if (ok && name != null && JotImages.file(ctx, name).length() > 0) {
            JotImages.delete(ctx, image); image = name
        } else JotImages.delete(ctx, name)
    }
    AlertDialog(
        onDismissRequest = { discard() }, containerColor = c.surface, titleContentColor = c.ink, textContentColor = c.muted,
        title = { Text("Park it", style = T.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    text, { text = it.take(200) }, singleLine = true,
                    label = { Text("Distraction") }, placeholder = { Text("Reply to Omar about referral") },
                    shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth(),
                )
                val img = image
                if (img != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        JotThumb(img, 56.dp) { }
                        Spacer(Modifier.width(10.dp))
                        Text("Image attached", style = T.small, color = c.muted, modifier = Modifier.weight(1f))
                        Box(
                            Modifier.size(32.dp).clip(CircleShape).clickable { JotImages.delete(ctx, img); image = null },
                            contentAlignment = Alignment.Center,
                        ) { Glyph(G.Close, color = c.muted, size = 15.dp) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    JotAction(G.Image, "Gallery") { gallery.launch(arrayOf("image/*")) }
                    JotAction(G.Camera, "Camera") {
                        val f = JotImages.newCapture(ctx)
                        captureName = f.name
                        val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "dev.heykal.hush.files", f)
                        runCatching { camera.launch(uri) }.onFailure {
                            JotImages.delete(ctx, f.name); captureName = null
                            Toast.makeText(ctx, "No camera app found", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                Text("Written down, out of your head. It waits under the timer.", style = T.small, color = c.muted)
            }
        },
        confirmButton = {
            TextButton(
                onClick = { parked = true; Engine.addJot(ctx, text, image); onDone() },
                enabled = text.isNotBlank() || image != null,
            ) { Text("Park it", color = c.accent) }
        },
        dismissButton = { TextButton(onClick = { discard() }) { Text("Cancel", color = c.muted) } },
    )
}

/** Parked distractions: visible during the session and after, until checked off. */
@Composable
private fun ParkedCard(jots: List<Jot>) {
    val c = H.c
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val open = jots.filter { !it.done }
    var viewing by remember { mutableStateOf<Jot?>(null) }
    var attachId by rememberSaveable { mutableStateOf<String?>(null) }
    var captureName by rememberSaveable { mutableStateOf<String?>(null) }

    val gallery = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri ->
        val id = attachId; attachId = null
        if (uri != null && id != null) scope.launch {
            val name = withContext(Dispatchers.IO) { JotImages.importUri(ctx, uri) }
            if (name == null) Toast.makeText(ctx, "Couldn't attach that image", Toast.LENGTH_SHORT).show()
            else Engine.attachJotImage(ctx, id, name)
        }
    }
    val camera = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.TakePicture(),
    ) { ok ->
        val id = attachId; val name = captureName
        attachId = null; captureName = null
        if (ok && id != null && name != null && JotImages.file(ctx, name).length() > 0)
            Engine.attachJotImage(ctx, id, name)
        else JotImages.delete(ctx, name)
    }
    var jotOpen by remember { mutableStateOf(false) }
    if (jotOpen) JotDialog { jotOpen = false }
    viewing?.let { JotImageViewer(it) { viewing = null } }
    if (open.isEmpty()) return

    HCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("PARKED FOR LATER", style = T.label, color = c.clay, modifier = Modifier.weight(1f))
            JotAction(G.Plus, "Jot") { jotOpen = true }
            Spacer(Modifier.width(8.dp))
            JotAction(G.Copy, "Copy all") { copyAllJots(ctx, open) }
        }
        Spacer(Modifier.height(6.dp))
        open.forEach { j ->
            Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(28.dp).clip(CircleShape).border(1.5.dp, c.moss, CircleShape)
                            .clickable { Engine.toggleJot(j.id) },
                        contentAlignment = Alignment.Center,
                    ) { Glyph(G.Check, color = c.moss, size = 15.dp, weight = 2.4f) }
                    Spacer(Modifier.width(10.dp))
                    if (j.image != null) {
                        JotThumb(j.image, 44.dp) { viewing = j }
                        Spacer(Modifier.width(10.dp))
                    }
                    Text(
                        j.text.ifBlank { "Photo" }, style = T.body, color = c.ink,
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        Modifier.size(32.dp).clip(CircleShape).clickable { Engine.deleteJot(ctx, j.id) },
                        contentAlignment = Alignment.Center,
                    ) { Glyph(G.Close, color = c.muted, size = 15.dp) }
                }
                Spacer(Modifier.height(6.dp))
                Row(
                    Modifier.padding(start = 38.dp).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (j.text.isNotBlank() || j.image != null) JotAction(G.Copy, "Copy") { copyJot(ctx, j) }
                    if (j.image != null) JotAction(G.Download, "Save image") {
                        val name = j.image
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) { JotImages.saveToGallery(ctx, name) }
                            Toast.makeText(ctx, if (ok) "Saved to Pictures/Hush" else "Couldn't save image", Toast.LENGTH_SHORT).show()
                        }
                    }
                    JotAction(G.Image, if (j.image == null) "Gallery" else "Replace") {
                        attachId = j.id; gallery.launch(arrayOf("image/*"))
                    }
                    JotAction(G.Camera, "Camera") {
                        val f = JotImages.newCapture(ctx)
                        attachId = j.id; captureName = f.name
                        val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "dev.heykal.hush.files", f)
                        runCatching { camera.launch(uri) }.onFailure {
                            JotImages.delete(ctx, f.name); attachId = null; captureName = null
                            Toast.makeText(ctx, "No camera app found", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }
    }
}

/** One-tap focus rating for the session that just ended. Skip is always there. */
@Composable
private fun RatingCard(log: SessionLog) {
    val c = H.c
    HCard {
        Text("Session done", style = T.title, color = c.ink)
        Spacer(Modifier.height(4.dp))
        Text("${Core.dur(log.focusMs + log.overtimeMs)} focused · ${log.blocks} resisted", style = T.small, color = c.muted)
        Spacer(Modifier.height(12.dp))
        Text("How deep was it?", style = T.body, color = c.ink)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf("Struggled" to 1, "Okay" to 2, "Deep" to 3).forEach { (label, value) ->
                Box(Modifier.weight(1f)) {
                    HButton(label, { Engine.rateSession(log.id, value) }, Modifier.fillMaxWidth(),
                        if (value == 3) Kind.Primary else Kind.Soft)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { Engine.dismissRating() }) { Text("Skip", color = c.muted) }
        }
    }
}

@Composable
private fun ActiveCard(a: Active, blockedCount: Int, defaultBreak: Int) {
    val breakLen = when { a.breakMin > 0 -> a.breakMin; defaultBreak > 0 -> defaultBreak; else -> 5 }
    val c = H.c
    val ctx = LocalContext.current
    var jotOpen by remember { mutableStateOf(false) }
    if (jotOpen) JotDialog { jotOpen = false }
    val now by rememberNow()
    // Paused: the clock is frozen at the stored time, however long ago it paused.
    val elapsed = if (a.paused) when (a.pausedPhase ?: a.phase) {
        Phase.FOCUS, Phase.BREAK -> (a.phaseMs - a.pausedRemainingMs).coerceAtLeast(0)
        else -> a.pausedRemainingMs
    } else now - a.phaseStart
    val remaining = if (a.paused) a.pausedRemainingMs else a.endsAt - now
    var breakChoice by remember { mutableStateOf(false) }
    if (breakChoice) {
        val fullMin = if (a.focusMin > 0) a.focusMin else (a.phaseMs / 60_000).toInt()
        AlertDialog(
            onDismissRequest = { breakChoice = false }, containerColor = c.surface, titleContentColor = c.ink, textContentColor = c.muted,
            title = { Text("Take a $breakLen min break?", style = T.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Time so far counts as focused either way. Apps unlock for the break, then lock again.",
                        style = T.body,
                    )
                    HButton("Resume after break · ${Core.dur(remaining.coerceAtLeast(0))} left", {
                        breakChoice = false; Engine.earlyBreak(ctx, EarlyBreakMode.RESUME)
                    }, Modifier.fillMaxWidth())
                    HButton("Start over · fresh $fullMin min block", {
                        breakChoice = false; Engine.earlyBreak(ctx, EarlyBreakMode.START_OVER)
                    }, Modifier.fillMaxWidth(), Kind.Soft)
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { breakChoice = false }) { Text("Keep focusing", color = c.muted) } },
        )
    }
    val tag = if (a.paused) "PAUSED" else when (a.phase) { Phase.FOCUS -> "FOCUS"; Phase.OVERTIME -> "OVERTIME"; Phase.BREAK -> "BREAK"; Phase.BREAK_OVERTIME -> "BREAK OVER"; Phase.OPEN -> "BLOCKING" }
    val clock = when (a.phase) {
        Phase.FOCUS, Phase.BREAK -> Core.clock(remaining)
        Phase.OVERTIME, Phase.BREAK_OVERTIME -> "+" + Core.clock(elapsed)
        Phase.OPEN -> Core.clock(elapsed)
    }
    val prog = when (a.phase) { Phase.FOCUS, Phase.BREAK -> (elapsed.toFloat() / a.phaseMs).coerceIn(0f, 1f); else -> 1f }
    val col = if (a.paused) c.muted else when (a.phase) { Phase.FOCUS, Phase.OPEN -> c.accent; Phase.OVERTIME -> c.sun; Phase.BREAK, Phase.BREAK_OVERTIME -> c.moss }

    HCard {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (a.phase == Phase.BREAK || a.phase == Phase.BREAK_OVERTIME) Doodle(Art.Cup, Modifier.fillMaxWidth().height(150.dp))
            else {
                Ring(prog, 232.dp, col, c.line)
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(tag, style = T.label, color = c.muted)
                    Text(clock, style = T.num, color = c.ink)
                    // Keep the name inside the ring: at title height the chord is
                    // ~190dp wide, so cap at 168dp, wrap to two centred lines and
                    // step down a size for long names instead of crossing the ring.
                    Text(
                        a.title,
                        style = if (a.title.length > 24) T.small else T.body,
                        color = c.muted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.width(168.dp),
                    )
                }
            }
        }
        if (a.cycle) {
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (i in 1..a.rounds) {
                    val done = i < a.round || (i == a.round && (a.longBreak || a.nextRound))
                    Box(
                        Modifier.size(12.dp).clip(CircleShape)
                            .background(if (done) c.moss else Color.Transparent)
                            .border(2.dp, c.moss, CircleShape),
                    )
                    if (i < a.rounds) Spacer(Modifier.width(8.dp))
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                when {
                    a.longBreak && a.phase == Phase.OVERTIME ->
                        if (a.longBreakMin > 0) "Round ${a.round} of ${a.rounds} done · long break next"
                        else "Round ${a.round} of ${a.rounds} done · finish when ready"
                    a.longBreak -> "Long break · cycle complete"
                    a.nextRound && a.phase == Phase.OVERTIME ->
                        if (a.breakMin > 0) "Round ${a.round} of ${a.rounds} done · break next"
                        else "Round ${a.round} of ${a.rounds} done · round ${a.round + 1} next"
                    a.nextRound -> "Round ${a.round} of ${a.rounds} done · round ${a.round + 1} next"
                    else -> "Round ${a.round} of ${a.rounds}"
                },
                style = T.small, color = c.muted, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
            )
        }
        if (a.phase == Phase.BREAK || a.phase == Phase.BREAK_OVERTIME) {
            Text(clock, style = T.num, color = c.ink, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            Text(
                when {
                    a.paused -> "Break ended. Apps are open. " + when {
                        Core.resumeFinishes(a) -> "Resume finishes and logs the session."
                        a.cycle && a.nextRound -> "Resume starts round ${a.round + 1}."
                        a.earlyBreak && a.resumeRemainingMs > 0 ->
                            "Resume continues with ${Core.dur(a.resumeRemainingMs)} left."
                        a.earlyBreak -> "Resume starts a fresh ${a.focusMin} min focus block."
                        else -> "Resume picks the session back up."
                    }
                    a.phase == Phase.BREAK_OVERTIME -> "Break over."
                    a.longBreak -> "Cycle done. Apps are open; the session finishes when this ends."
                    a.nextRound -> "Apps are open. Round ${a.round + 1} starts when this ends, and apps will close."
                    a.earlyBreak && a.resumeRemainingMs > 0 -> "Apps are open. Your session resumes with ${Core.dur(a.resumeRemainingMs)} left when this ends."
                    a.earlyBreak -> "Apps are open. A fresh ${a.focusMin} min focus block starts when this ends."
                    else -> "Apps are open. Stretch, drink water."
                },
                style = T.body, color = c.muted, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
            )
        } else {
            Spacer(Modifier.height(10.dp))
            Text(
                if (a.paused) "Paused. Apps are open; the timer resumes where it froze."
                else "$blockedCount apps blocked" + if (a.blocks > 0) " - held the line ${a.blocks}x" else "",
                style = T.small, color = c.muted, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
            )
        }
        Spacer(Modifier.height(16.dp))
        if (a.paused) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            HButton(
                when {
                    Core.resumeFinishes(a) -> "Finish & log session"
                    a.cycle && a.nextRound && (a.pausedPhase ?: a.phase) == Phase.BREAK ->
                        "Resume · start round ${a.round + 1}"
                    else -> "Resume"
                },
                { Engine.resume(ctx) }, Modifier.fillMaxWidth(),
            )
            HButton("Jot something down", { jotOpen = true }, Modifier.fillMaxWidth(), Kind.Ghost)
            if (!Core.resumeFinishes(a))
                HButton("Finish session", { Engine.finish(ctx) }, Modifier.fillMaxWidth(), Kind.Ghost)
        } else when (a.phase) {
            Phase.FOCUS -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                HButton("Jot a distraction", { jotOpen = true }, Modifier.fillMaxWidth(), Kind.Ghost)
                HButton("Break now · $breakLen min", { breakChoice = true }, Modifier.fillMaxWidth(), Kind.Soft)
                HButton("Pause", { Engine.pause(ctx) }, Modifier.fillMaxWidth(), Kind.Ghost)
                Text(
                    "Resume this session after the break with the time left, or start the block over.",
                    style = T.small, color = c.muted, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
                )
                HoldButton("Hold to end early", { Engine.finish(ctx) }, Modifier.fillMaxWidth())
            }
            Phase.OPEN -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                HButton("Jot a distraction", { jotOpen = true }, Modifier.fillMaxWidth(), Kind.Ghost)
                HoldButton("Hold to resume my apps", { Engine.finish(ctx) }, Modifier.fillMaxWidth())
            }
            Phase.OVERTIME -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                HButton("Jot a distraction", { jotOpen = true }, Modifier.fillMaxWidth(), Kind.Ghost)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    when {
                        a.cycle && a.round < a.rounds && a.breakMin <= 0 ->
                            HButton("Start round ${a.round + 1}", { Engine.startNextRound(ctx) }, Modifier.weight(1.4f))
                        a.cycle && a.round >= a.rounds && a.longBreakMin > 0 ->
                            HButton("Start long break · ${a.longBreakMin} min", { Engine.toBreak(ctx) }, Modifier.weight(1.4f))
                        a.cycle && a.round >= a.rounds -> {}
                        a.cycle ->
                            HButton("Start break · ${a.breakMin} min", { Engine.toBreak(ctx) }, Modifier.weight(1.4f))
                        a.breakMin > 0 ->
                            HButton("${a.breakMin} min break", { Engine.toBreak(ctx) }, Modifier.weight(1.4f), Kind.Soft)
                    }
                    HButton("Finish", { Engine.finish(ctx) }, Modifier.weight(1f),
                        if (a.cycle && !(a.round >= a.rounds && a.longBreakMin <= 0)) Kind.Ghost else Kind.Primary)
                }
                HButton("Pause", { Engine.pause(ctx) }, Modifier.fillMaxWidth(), Kind.Ghost)
            }
            Phase.BREAK -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                HButton("Jot something down", { jotOpen = true }, Modifier.fillMaxWidth(), Kind.Ghost)
                when {
                    a.cycle && a.nextRound -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        HButton("Start round ${a.round + 1} now", { Engine.startNextRound(ctx) }, Modifier.weight(1.4f))
                        HButton("Finish", { Engine.finish(ctx) }, Modifier.weight(1f), Kind.Ghost)
                    }
                    a.earlyBreak -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        HButton("Start focus now", { Engine.skipBreak(ctx) }, Modifier.weight(1.4f))
                        HButton("Finish", { Engine.finish(ctx) }, Modifier.weight(1f), Kind.Ghost)
                    }
                    else -> HButton(if (a.longBreak) "Finish" else "Skip break", { Engine.finish(ctx) }, Modifier.fillMaxWidth(), Kind.Ghost)
                }
                HButton("Pause", { Engine.pause(ctx) }, Modifier.fillMaxWidth(), Kind.Ghost)
            }
            // Legacy phase: advance() migrates it on the next tick; Finish still works meanwhile.
            Phase.BREAK_OVERTIME -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                HButton("Jot something down", { jotOpen = true }, Modifier.fillMaxWidth(), Kind.Ghost)
                HButton("Finish", { Engine.finish(ctx) }, Modifier.fillMaxWidth())
            }
        }
    }
}

// ---------------------------------------------------------------- tasks

/** One card shape for Today's Picks and Saved: kind + domain row, serif title, why, share, bookmark. */
@Composable
private fun PickCard(
    kind: String, title: String, why: String, url: String, isSaved: Boolean,
    done: Boolean? = null, mark: String = SavedMark.NONE,
    onSetState: ((Boolean, String) -> Unit)? = null, meta: String? = null,
    onToggleSave: () -> Unit,
) {
    val c = H.c
    val ctx = LocalContext.current
    HCard(onClick = {
        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))) }
    }) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(kind, style = T.label, color = c.accent, modifier = Modifier.weight(1f))
            Text(
                (android.net.Uri.parse(url).host?.removePrefix("www.") ?: "") + " \u2197",
                style = T.small, color = c.accent,
            )
            IconAction(G.Share, "Share", {
                val text = if (why.isBlank()) "$title\n$url" else "$title \u2014 $why\n$url"
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, text)
                }
                runCatching { ctx.startActivity(Intent.createChooser(send, "Share pick")) }
            }, bordered = false, size = 36.dp)
            IconAction(
                G.Bookmark,
                if (isSaved) "Remove" else "Save for later",
                onToggleSave,
                active = isSaved, bordered = false, size = 36.dp,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(title, style = T.h, color = c.ink)
        if (why.isNotBlank()) Text(why, style = T.small, color = c.muted)
        if (meta != null) {
            Spacer(Modifier.height(6.dp))
            Text(meta, style = T.small, color = c.muted)
        }
        if (done != null && onSetState != null) {
            // Icon-only actions, words in long-press tooltips: check moves
            // Saved -> Done (tooltip says Read/Watched/Listened by kind) or
            // undoes back to Saved; star/heart go straight to Done+Liked/Loved
            // and toggle the mark while staying in Done.
            val liked = done && mark == SavedMark.LIKED
            val loved = done && mark == SavedMark.LOVED
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconAction(
                    G.Check,
                    if (done) "Done \u00b7 back to Saved" else "Mark ${doneLabel(kind, url).lowercase()}",
                    {
                        if (done) onSetState(false, SavedMark.NONE) else onSetState(true, SavedMark.NONE)
                    },
                    active = done, filled = false,
                )
                IconAction(G.Star, if (liked) "Liked" else "Like", {
                    onSetState(true, if (liked) SavedMark.NONE else SavedMark.LIKED)
                }, active = liked)
                IconAction(G.Heart, if (loved) "Loved" else "Love", {
                    onSetState(true, if (loved) SavedMark.NONE else SavedMark.LOVED)
                }, active = loved)
            }
        }
    }
}

@Composable
fun TasksScreen(onStarted: () -> Unit) {
    val c = H.c
    val ctx = LocalContext.current
    val d by Store.data.collectAsState()
    var editing by remember { mutableStateOf<Task?>(null) }
    var creating by remember { mutableStateOf(false) }
    var editingRoutine by remember { mutableStateOf<Routine?>(null) }
    var creatingRoutine by remember { mutableStateOf(false) }

    // One start path for task cards and routine rows; routine starts carry their
    // origin so finishing marks the task done in that routine for today.
    fun startTask(t: Task, routineId: String? = null) {
        when {
            d.active != null -> Toast.makeText(ctx, "A session is already running", Toast.LENGTH_SHORT).show()
            d.blocked.isEmpty() -> Toast.makeText(ctx, "Choose apps to block first", Toast.LENGTH_SHORT).show()
            !Perms.overlay(ctx) || !Perms.usage(ctx) -> Toast.makeText(ctx, "Allow display over apps and usage access first (Today tab)", Toast.LENGTH_SHORT).show()
            else -> {
                if (t.rounds > 0) Engine.startCycle(
                    ctx, t, t.title, t.focusMin,
                    if (t.breakMin > 0) t.breakMin else d.prefs.defaultBreak,
                    t.rounds, t.longBreakMin, routineId,
                ) else Engine.startFocus(ctx, t, t.title, t.focusMin, t.breakMin, routineId)
                onStarted()
            }
        }
    }
    val routineImportLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            val text = runCatching {
                ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.readText()
            }.getOrNull()
            Toast.makeText(ctx, importJsonFile(ctx, text), Toast.LENGTH_LONG).show()
        }
    }
    var showSaved by rememberSaveable { mutableStateOf(false) }
    if (showSaved) { SavedScreen { showSaved = false }; return }

    Column(Modifier.fillMaxSize()) {
        Header("Tasks", "Presets you can start in one tap") { IconBtn(G.Plus, { creating = true }) }
        var picksRefresh by remember { mutableIntStateOf(Daily.refreshCount(ctx)) }
        val picks = Daily.recs(ctx, picksRefresh)
        // Every pick shown lands in History (deduped by URL, first-shown kept).
        LaunchedEffect(picks.map { it.url }) {
            val now = System.currentTimeMillis()
            Store.update { st ->
                st.copy(pickHistory = st.pickHistory.withShown(
                    picks.map { PickHistoryItem(it.kind, it.title, it.why, it.url, now) }))
            }
        }
        LazyColumn(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item(key = "daily_head") {
                var refresh by remember { mutableIntStateOf(Daily.refreshCount(ctx)) }
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("TODAY'S PICKS", style = T.label, color = c.muted, modifier = Modifier.weight(1f))
                    // Saved is a destination, not a filter: a bookmark icon beside
                    // Refresh, count as a small badge (hidden at zero), full
                    // label in the long-press tooltip / content description.
                    val savedCount = d.saved.count { !it.done }
                    Box {
                        IconAction(
                            G.Bookmark,
                            if (savedCount > 0) "Saved \u00b7 $savedCount" else "Saved",
                            { showSaved = true },
                        )
                        if (savedCount > 0) Box(
                            Modifier.align(Alignment.TopEnd)
                                .offset(x = 4.dp, y = (-4).dp)
                                .defaultMinSize(minWidth = 18.dp, minHeight = 18.dp)
                                .clip(CircleShape)
                                .background(c.accent)
                                .padding(horizontal = 5.dp, vertical = 1.dp)
                                .clearAndSetSemantics { },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                if (savedCount > 99) "99+" else "$savedCount",
                                style = T.label.copy(fontWeight = FontWeight.Bold),
                                color = c.onAccent, maxLines = 1,
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Chip("Refresh picks", false) { refresh = Daily.bumpRefresh(ctx); picksRefresh = refresh }
                }
            }
            items(picks, key = { it.kind }) { r ->
                val isSaved = d.saved.any { it.url == r.url }
                PickCard(r.kind, r.title, r.why, r.url, isSaved) {
                    Store.update { s ->
                        if (isSaved) s.copy(saved = s.saved.filterNot { it.url == r.url })
                        else s.copy(saved = listOf(SavedItem(r.kind, r.title, r.why, r.url, System.currentTimeMillis())) + s.saved)
                    }
                }
            }
            item(key = "routines_head") {
                Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (c.style == 7) "> routines" else c.cased("ROUTINES"), style = c.labelStyle, color = c.muted, modifier = Modifier.weight(1f))
                    IconBtn(G.Download, { routineImportLauncher.launch(arrayOf("*/*")) }, tint = c.muted)
                    Spacer(Modifier.width(6.dp))
                    IconBtn(G.Upload, { exportRoutinesFile(ctx) }, tint = c.muted)
                    Spacer(Modifier.width(8.dp))
                    Chip("New routine", false) { creatingRoutine = true }
                }
            }
            if (d.routines.isEmpty()) item(key = "routines_empty") {
                Text("A routine is a set of tasks for chosen weekdays, renewing each scheduled morning. Tap New routine to build one.", style = T.body, color = c.muted)
            }
            // Today's routines lead; off-day ones sit muted under "Not today",
            // still editable (and startable), labelled with their days.
            val (routinesToday, routinesOff) = d.routines.partition { it.scheduledOn(LocalDate.now()) }
            items(routinesToday, key = { "routine_" + it.id }) { r ->
                RoutineCard(r, d, onStart = { t -> startTask(t, r.id) }, onEdit = { editingRoutine = r })
            }
            if (routinesOff.isNotEmpty()) item(key = "routines_off_head") {
                Text(if (c.style == 7) "> not today" else c.cased("NOT TODAY"), style = c.labelStyle, color = c.muted, modifier = Modifier.padding(top = 6.dp))
            }
            items(routinesOff, key = { "routine_" + it.id }) { r ->
                RoutineCard(r, d, onStart = { t -> startTask(t, r.id) }, onEdit = { editingRoutine = r })
            }
            item(key = "tasks_head") { SectionLabel("YOUR TASKS") }
            if (d.tasks.isEmpty()) item(key = "tasks_empty") {
                Text("No tasks yet. Tap + to add one with a focus length and a break.", style = T.body, color = c.muted)
            }
            items(d.tasks, key = { it.id }) { t ->
                HCard(onClick = { editing = t }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(t.title, style = T.h, color = c.ink)
                            Text(
                                if (t.rounds > 0) "${t.focusMin}m focus · ${if (t.breakMin > 0) t.breakMin else d.prefs.defaultBreak}m break · ${t.rounds} rounds"
                                else "${t.focusMin} min focus - ${if (t.breakMin > 0) "${t.breakMin} min break" else "no break"}",
                                style = T.small, color = c.muted,
                            )
                        }
                        Box(
                            Modifier.size(46.dp).clip(CircleShape).background(c.accent).clickable { startTask(t) },
                            contentAlignment = Alignment.Center,
                        ) { Glyph(G.Play, color = c.onAccent, size = 20.dp, weight = 2f) }
                    }
                }
            }
        }
    }

    if (creating || editing != null) {
        TaskEditor(
            task = editing, defFocus = d.prefs.defaultFocus, defBreak = d.prefs.defaultBreak,
            onSave = { t -> Store.update { s -> s.copy(tasks = if (s.tasks.any { it.id == t.id }) s.tasks.map { if (it.id == t.id) t else it } else s.tasks + t) }; creating = false; editing = null },
            onDelete = editing?.let { e -> {
                Store.update { s -> s.copy(
                    tasks = s.tasks.filter { it.id != e.id },
                    routines = s.routines.map { r -> r.copy(taskIds = r.taskIds - e.id, doneTaskIds = r.doneTaskIds - e.id) },
                ) }
                editing = null
            } },
            onDismiss = { creating = false; editing = null },
        )
    }

    if (creatingRoutine || editingRoutine != null) {
        RoutineEditor(
            routine = editingRoutine, d = d,
            onSave = { r ->
                Store.update { s -> s.copy(routines = if (s.routines.any { it.id == r.id }) s.routines.map { if (it.id == r.id) r else it } else s.routines + r) }
                creatingRoutine = false; editingRoutine = null
            },
            onDelete = editingRoutine?.let { e -> {
                Store.update { s -> s.copy(routines = s.routines.filter { it.id != e.id }) }
                editingRoutine = null
            } },
            onDismiss = { creatingRoutine = false; editingRoutine = null },
        )
    }
}

private fun taskMeta(t: Task, defBreak: Int): String =
    if (t.rounds > 0) "${t.focusMin}m focus · ${if (t.breakMin > 0) t.breakMin else defBreak}m break · ${t.rounds} rounds"
    else "${t.focusMin}m focus · ${if (t.breakMin > 0) "${t.breakMin}m break" else "no break"}"

/**
 * One routine: its tasks with today's check marks. Done marks are dated, so a
 * new day shows everything unchecked again — the routine renews itself. On a
 * day it isn't scheduled for, the card renders muted with its days label and
 * no Start next; rows stay startable and the pencil still edits it.
 */
@Composable
private fun RoutineCard(r: Routine, d: Data, onStart: (Task) -> Unit, onEdit: () -> Unit) {
    val c = H.c
    val todayDate = LocalDate.now()
    val today = todayDate.toEpochDay()
    val scheduled = r.scheduledOn(todayDate)
    val tasks = r.taskIds.mapNotNull { id -> d.tasks.firstOrNull { it.id == id } }
    val done = r.doneOn(today)
    val next = tasks.firstOrNull { it.id !in done }
    HCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(r.name.ifBlank { "Routine" }, style = T.h, color = if (scheduled) c.ink else c.muted, modifier = Modifier.weight(1f))
            if (tasks.isNotEmpty()) Text("${tasks.count { it.id in done }}/${tasks.size}", style = T.small, color = if (scheduled) c.moss else c.muted)
            Spacer(Modifier.width(6.dp))
            IconBtn(G.Pencil, onEdit, tint = c.muted)
        }
        if (r.days != Core.ALL_DAYS) Text(Core.routineDaysLabel(r.days), style = T.small, color = c.muted)
        if (tasks.isEmpty()) {
            Text("No tasks yet. Tap the pencil to add some.", style = T.small, color = c.muted)
        }
        tasks.forEach { t ->
            val isDone = t.id in done
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { onStart(t) }.padding(vertical = 9.dp, horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(26.dp).clip(CircleShape)
                        .background(if (isDone) (if (scheduled) c.moss else c.muted) else Color.Transparent)
                        .border(2.dp, if (scheduled) c.moss else c.muted, CircleShape)
                        .clickable {
                            Store.update { s -> s.copy(routines = s.routines.map { if (it.id == r.id) it.toggleDone(t.id, today) else it }) }
                        },
                    contentAlignment = Alignment.Center,
                ) { if (isDone) Glyph(G.Check, color = c.onAccent, size = 15.dp, weight = 2.6f) }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(t.title, style = T.body, color = if (isDone || !scheduled) c.muted else c.ink)
                    Text(taskMeta(t, d.prefs.defaultBreak), style = T.small, color = c.muted)
                }
                Glyph(G.Play, color = if (isDone || !scheduled) c.muted else c.accent, size = 18.dp, weight = 2f)
            }
        }
        if (scheduled) {
            Spacer(Modifier.height(8.dp))
            if (next != null) HButton("Start next · ${next.title}", { onStart(next) })
            else if (tasks.isNotEmpty()) Text("Done for today. Renews on its next scheduled morning.", style = T.small, color = c.moss)
        }
    }
}

/**
 * Build or edit a routine: name it, pull in existing tasks, or create a new task —
 * a task created here lands in Tasks as well as in this routine.
 */
@Composable
private fun RoutineEditor(routine: Routine?, d: Data, onSave: (Routine) -> Unit, onDelete: (() -> Unit)?, onDismiss: () -> Unit) {
    val c = H.c
    var name by remember { mutableStateOf(routine?.name ?: "") }
    var days by remember { mutableStateOf(routine?.days ?: Core.ALL_DAYS) }
    var included by remember { mutableStateOf(routine?.taskIds ?: emptyList()) }
    var picking by remember { mutableStateOf(false) }
    var creatingTask by remember { mutableStateOf(false) }
    val includedTasks = included.mapNotNull { id -> d.tasks.firstOrNull { it.id == id } }
    val available = d.tasks.filter { it.id !in included }

    AlertDialog(
        onDismissRequest = onDismiss, containerColor = c.surface, titleContentColor = c.ink, textContentColor = c.ink,
        title = { Text(if (routine == null) "New routine" else "Edit routine", style = T.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("Routine name") }, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth())
                Text("DAYS", style = T.label, color = c.muted)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("All", days == Core.ALL_DAYS) { days = Core.ALL_DAYS }
                    Chip("Weekdays", days == Core.WEEKDAYS) { days = Core.WEEKDAYS }
                    Chip("Weekend", days == Core.WEEKEND) { days = Core.WEEKEND }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun").forEachIndexed { i, label ->
                        val day = i + 1
                        Chip(label, day in days) { days = if (day in days) days - day else days + day }
                    }
                }
                Text(
                    if (days.isEmpty()) "Pick at least one day." else Core.routineDaysLabel(days),
                    style = T.small, color = if (days.isEmpty()) c.clay else c.muted,
                )
                Text("IN THIS ROUTINE", style = T.label, color = c.muted)
                if (includedTasks.isEmpty()) Text("No tasks yet. Add existing ones, or create a new task.", style = T.small, color = c.muted)
                includedTasks.forEach { t ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(t.title, style = T.body, color = c.ink)
                            Text(taskMeta(t, d.prefs.defaultBreak), style = T.small, color = c.muted)
                        }
                        IconBtn(G.Close, { included = included - t.id }, tint = c.muted)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Chip("Add existing task", false) { picking = true }
                    Chip("Create new task", false) { creatingTask = true }
                }
                Text("Renews on its scheduled days: check marks reset each such morning. New tasks also appear in Tasks.", style = T.small, color = c.muted)
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (name.isNotBlank() && days.isNotEmpty()) onSave(
                        Routine(
                            routine?.id ?: UUID.randomUUID().toString(), name.trim(), included,
                            routine?.doneDate ?: 0, (routine?.doneTaskIds ?: emptyList()).filter { it in included },
                            days,
                        ),
                    )
                },
                enabled = name.isNotBlank() && days.isNotEmpty(),
            ) { Text("Save", color = c.accent) }
        },
        dismissButton = {
            Row {
                if (onDelete != null) TextButton(onClick = onDelete) { Text("Delete", color = c.clay) }
                TextButton(onClick = onDismiss) { Text("Cancel", color = c.muted) }
            }
        },
    )

    if (picking) {
        AlertDialog(
            onDismissRequest = { picking = false }, containerColor = c.surface, titleContentColor = c.ink, textContentColor = c.ink,
            title = { Text("Add a task", style = T.title) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (available.isEmpty()) Text("Every task is already in this routine.", style = T.body, color = c.muted)
                    available.forEach { t ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                .clickable { included = included + t.id; picking = false }
                                .padding(vertical = 10.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(t.title, style = T.body, color = c.ink)
                                Text(taskMeta(t, d.prefs.defaultBreak), style = T.small, color = c.muted)
                            }
                            Glyph(G.Plus, color = c.accent, size = 20.dp)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { picking = false }) { Text("Cancel", color = c.muted) } },
        )
    }

    if (creatingTask) {
        TaskEditor(
            task = null, defFocus = d.prefs.defaultFocus, defBreak = d.prefs.defaultBreak,
            onSave = { t ->
                Store.update { s -> s.copy(tasks = s.tasks + t) }
                included = included + t.id
                creatingTask = false
            },
            onDelete = null,
            onDismiss = { creatingTask = false },
        )
    }
}

@Composable
private fun TaskEditor(task: Task?, defFocus: Int, defBreak: Int, onSave: (Task) -> Unit, onDelete: (() -> Unit)?, onDismiss: () -> Unit) {
    val c = H.c
    var title by remember { mutableStateOf(task?.title ?: "") }
    var focus by remember { mutableIntStateOf(task?.focusMin ?: defFocus) }
    var brk by remember { mutableIntStateOf(task?.breakMin ?: defBreak) }
    var cycle by remember { mutableStateOf((task?.rounds ?: 0) > 0) }
    var rounds by remember { mutableIntStateOf((task?.rounds ?: 4).coerceIn(2, 8)) }
    var longBreak by remember { mutableIntStateOf(task?.longBreakMin ?: 15) }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = c.surface, titleContentColor = c.ink, textContentColor = c.ink,
        title = { Text(if (task == null) "New task" else "Edit task", style = T.title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                OutlinedTextField(title, { title = it }, singleLine = true, label = { Text("Title") }, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically) { Text("Focus", Modifier.weight(1f), style = T.body); Stepper(focus, "min", { focus = it }, 1, 480) }
                Row(verticalAlignment = Alignment.CenterVertically) { Text("Break", Modifier.weight(1f), style = T.body); Stepper(brk, "min", { brk = it }, 0, 180) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Pomodoro cycles", style = T.body, color = c.ink)
                        Text("Overtime waits for you between rounds", style = T.small, color = c.muted)
                    }
                    Switch(cycle, { cycle = it }, colors = switchColors())
                }
                if (cycle) {
                    Row(verticalAlignment = Alignment.CenterVertically) { Text("Rounds", Modifier.weight(1f), style = T.body); Stepper(rounds, "rounds", { rounds = it }, 2, 8, step = 1) }
                    Row(verticalAlignment = Alignment.CenterVertically) { Text("Long break", Modifier.weight(1f), style = T.body); Stepper(longBreak, "min", { longBreak = it }, 0, 120) }
                    Text("$rounds rounds · ${focus}m focus · ${if (brk > 0) brk else defBreak}m break · long break ${longBreak}m", style = T.small, color = c.accent)
                }
                Text("Tap a number to type exact minutes, like 33 focus and 7 break.", style = T.small, color = c.muted)
                Text(
                    if (cycle) "Each round blocks into overtime until you start the break; when a break ends, the next round starts and apps close."
                    else "When focus ends, blocking carries on as overtime until you take your break or finish.",
                    style = T.small, color = c.muted,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { if (title.isNotBlank()) onSave(Task(task?.id ?: UUID.randomUUID().toString(), title.trim(), focus, brk, System.currentTimeMillis(), if (cycle) rounds else 0, longBreak)) }) {
                Text("Save", color = c.accent)
            }
        },
        dismissButton = {
            Row {
                if (onDelete != null) TextButton(onClick = onDelete) { Text("Delete", color = c.clay) }
                TextButton(onClick = onDismiss) { Text("Cancel", color = c.muted) }
            }
        },
    )
}

// ---------------------------------------------------------------- apps

private fun toggleBlocked(pkg: String) =
    Store.update { s -> s.copy(blocked = if (pkg in s.blocked) s.blocked - pkg else s.blocked + pkg) }

@Composable
private fun AppRow(app: AppInfo, on: Boolean, sub: String?, heavy: Boolean, enabled: Boolean, modifier: Modifier = Modifier) {
    val c = H.c
    val ctx = LocalContext.current
    val icon by produceState<androidx.compose.ui.graphics.ImageBitmap?>(Apps.iconCached(app.pkg)?.asImageBitmap(), app.pkg) {
        if (value == null) value = withContext(Dispatchers.Default) { Apps.icon(ctx, app.pkg)?.asImageBitmap() }
    }
    Row(
        modifier.fillMaxWidth().clickable(enabled = enabled) { toggleBlocked(app.pkg) }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val ic = icon
        if (ic != null) Image(ic, null, Modifier.size(42.dp).clip(RoundedCornerShape(11.dp)))
        else Box(Modifier.size(42.dp).clip(RoundedCornerShape(11.dp)).background(c.line))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(app.label, style = T.body, color = c.ink, maxLines = 1)
            if (sub != null) Text(sub, style = T.small, color = if (heavy) c.accent else c.muted, maxLines = 1)
        }
        Switch(on, { toggleBlocked(app.pkg) }, enabled = enabled, colors = switchColors())
    }
}

@Composable
private fun SectionLabel(text: String) {
    val c = H.c
    Text(if (c.style == 7) "> ${text.lowercase()}" else c.cased(text), style = c.labelStyle, color = c.muted,
        modifier = Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 2.dp))
}

@Composable
fun AppsScreen(perms: PermState, fix: Fixes) {
    val c = H.c
    val ctx = LocalContext.current
    val d by Store.data.collectAsState()
    val locked = d.active?.blocking == true

    // Paint instantly from the preloaded cache (memory, else disk); refresh behind the scenes.
    var apps by remember { mutableStateOf(Apps.cached() ?: emptyList()) }
    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) { Apps.refresh(ctx) }
    }

    // Today's foreground time per app, seeded from cache so minutes show on first paint;
    // refreshed while this tab is open. No usage access -> empty, never a crash.
    val usage by produceState<Map<String, Long>>(Usage.cachedToday() ?: emptyMap(), perms.usage) {
        while (perms.usage) {
            value = withContext(Dispatchers.IO) { Usage.refreshToday(ctx) }
            delay(30_000)
        }
    }
    // The minutes shown are live, but the usage-based sort order is fixed when the tab opens so rows don't
    // shuffle under your finger every refresh. Selecting/deselecting still re-groups instantly.
    var rank by remember { mutableStateOf<Map<String, Long>?>(null) }
    LaunchedEffect(usage) { if (rank == null && usage.isNotEmpty()) rank = usage }
    val order = if (perms.usage) (rank ?: usage) else emptyMap()

    var q by rememberSaveable { mutableStateOf("") }
    val rows = remember(apps, d.blocked, order, q) { Core.orderApps(apps, d.blocked, order, q) }
    val split = rows.indexOfFirst { it.pkg !in d.blocked }.let { if (it < 0) rows.size else it }
    val installed = remember(apps) { apps.map { it.pkg } }
    val toAdd = remember(installed, d.blocked) { Core.suspectsToAdd(installed, d.blocked) }
    var confirmClear by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        Header("Apps", "${d.blocked.size} blocked")
        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (locked) HCard(tint = H.c.sunSoft) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Glyph(G.Lock, color = c.ink, size = 20.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Blocking is on. You can add apps, but not remove them until it ends.", style = T.small, color = c.ink)
                }
            }
            if (!perms.usage) HCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Allow usage access to see today's minutes per app and sort by most used.", style = T.small, color = c.muted, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(10.dp))
                    Chip("Allow", false, onClick = fix.usage)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                HButton(
                    if (toAdd.isNotEmpty()) "Usual suspects +${toAdd.size}" else "Usual suspects",
                    {
                        when {
                            apps.isEmpty() -> {}
                            installed.none { it in Core.USUAL_SUSPECTS } ->
                                Toast.makeText(ctx, "None of the usual suspects are installed", Toast.LENGTH_SHORT).show()
                            toAdd.isEmpty() -> Toast.makeText(ctx, "They're all selected already", Toast.LENGTH_SHORT).show()
                            else -> {
                                val n = toAdd.size
                                Store.update { it.copy(blocked = it.blocked + toAdd) }   // adds, never replaces
                                Toast.makeText(ctx, "Added $n app${if (n == 1) "" else "s"}", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    Modifier.weight(1f), Kind.Soft,
                )
                HButton("Clear all", { confirmClear = true }, Modifier.weight(0.7f), Kind.Danger, enabled = d.blocked.isNotEmpty() && !locked)
            }
            OutlinedTextField(
                q, { q = it }, singleLine = true, placeholder = { Text("Search apps") },
                leadingIcon = { Glyph(G.Search, color = c.muted, size = 20.dp) },
                shape = CircleShape, modifier = Modifier.fillMaxWidth(),
            )
        }
        LazyColumn(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp)) {
            if (split > 0) item(key = "h_sel") { SectionLabel("BLOCKED  -  $split") }
            items(rows.subList(0, split), key = { it.pkg }) { app ->
                val ms = usage[app.pkg] ?: 0L
                AppRow(app, true, if (perms.usage) Core.usageLine(ms) else null, Core.isHeavy(ms), !locked, Modifier.animateItem())
            }
            if (split < rows.size) item(key = "h_rest") { SectionLabel(if (split > 0) "OTHER APPS" else "ALL APPS") }
            items(rows.subList(split, rows.size), key = { it.pkg }) { app ->
                val ms = usage[app.pkg] ?: 0L
                AppRow(app, false, if (perms.usage) Core.usageLine(ms) else null, Core.isHeavy(ms), true, Modifier.animateItem())
            }
            if (rows.isEmpty() && apps.isNotEmpty()) item(key = "empty") {
                Text("No apps match \"${q.trim()}\"", style = T.body, color = c.muted, modifier = Modifier.fillMaxWidth().padding(24.dp), textAlign = TextAlign.Center)
            }
        }
    }

    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false }, containerColor = c.surface, titleContentColor = c.ink, textContentColor = c.muted,
        title = { Text("Clear all blocked apps?", style = T.title) },
        text = { Text("This unselects all ${d.blocked.size} apps. Your tasks, history and settings stay as they are.", style = T.body) },
        confirmButton = {
            TextButton(onClick = {
                confirmClear = false
                if (Store.data.value.active?.blocking != true) Store.update { it.copy(blocked = emptySet()) }
            }) { Text("Clear all", color = c.clay) }
        },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel", color = c.muted) } },
    )
}

// ---------------------------------------------------------------- insights

@Composable
fun InsightsScreen(perms: PermState) {
    val c = H.c
    val ctx = LocalContext.current
    val d by Store.data.collectAsState()
    val usage by produceState<Usage.Snapshot?>(null, perms.usage) {
        if (perms.usage) while (true) {
            value = withContext(Dispatchers.IO) { runCatching { Usage.archive(ctx); Usage.live(ctx) }.getOrNull() }
            delay(30_000)
        }
    }
    val zone = ZoneId.systemDefault()
    // Week navigation: 0 = the 7 days ending today, -1 = the week before, and so on.
    var weekOffset by rememberSaveable { mutableIntStateOf(0) }
    val end = LocalDate.now().plusDays(weekOffset * 7L)
    val dates = (6 downTo 0).map { end.minusDays(it.toLong()) }
    val screen = dates.map { dt ->
        if (dt == LocalDate.now()) usage?.today?.values?.sum() ?: 0L else d.days[dt.toString()]?.screenMs ?: 0L
    }
    val focus = dates.map { dt -> d.sessions.filter { Instant.ofEpochMilli(it.start).atZone(zone).toLocalDate() == dt }.sumOf { it.focusMs + it.overtimeMs } }
    val sleep = dates.map { dt -> d.sleepMsOn(dt) }
    val labels = dates.map { it.dayOfWeek.getDisplayName(DayStyle.NARROW, Locale.getDefault()) }
    val weekLabel = when (weekOffset) {
        0 -> "This week"
        -1 -> "Last week"
        else -> {
            val fmt = DateTimeFormatter.ofPattern("MMM d")
            "${dates.first().format(fmt)} - ${dates.last().format(fmt)}"
        }
    }

    val tot = screen.last(); val y = usage?.yesterdaySameTime ?: 0L
    val headline = when {
        !perms.usage -> "Allow usage access to see how your day compares."
        y > 0 && tot < y -> "${Core.dur(y - tot)} less than yesterday by this time."
        y > 0 && tot > y -> "${Core.dur(tot - y)} more than yesterday by this time."
        y > 0 -> "Right on yesterday's pace."
        else -> "Come back after a day of data for your first comparison."
    }
    val have = d.streakDays()
    val frozen = d.frozenDays()
    val streak = Core.streak(d.sessionDays(), frozen, LocalDate.now())
    val frozenIdx = dates.indices.filter { dates[it] in frozen }.toSet()
    val restoreGap = Core.restoreGap(have, LocalDate.now())
    val restoresLeft = Core.restoresLeft(
        d.restoreUsedOn.mapNotNull { runCatching { LocalDate.parse(it) }.getOrNull() }, LocalDate.now(),
    )
    var confirmRestore by remember { mutableStateOf(false) }
    val topToday = usage?.today?.entries?.sortedByDescending { it.value }?.take(6) ?: emptyList()

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Header("Insights", "Are you getting your time back?")
        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            DashboardCard(d, streak, usage?.today?.values?.sum())
            HCard {
                Text("TODAY, SO FAR", style = T.label, color = c.muted)
                Text(if (perms.usage) Core.dur(tot) else "-", style = T.display, color = c.ink)
                Text(headline, style = T.body, color = if (y > 0 && tot < y) c.moss else c.muted)
            }
            HCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Your week", style = T.h, color = c.ink, modifier = Modifier.weight(1f))
                    Text(if (streak > 0) "$streak day streak" else "no streak yet", style = T.small, color = c.muted)
                    GraphSwitch(d.prefs.graphMode == 1) { lines ->
                        Store.update { it.copy(prefs = it.prefs.copy(graphMode = if (lines) 1 else 0)) }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(c.accent.copy(alpha = 0.55f)))
                        Text("Screen", style = T.small, color = c.muted)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(c.moss))
                        Text("Focused", style = T.small, color = c.muted)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(c.sleep))
                        Text("Sleep", style = T.small, color = c.muted)
                    }
                    if (frozenIdx.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Glyph(G.Snow, color = c.ice, size = 14.dp)
                        Text("Frozen", style = T.small, color = c.ice)
                    }
                }
                Spacer(Modifier.height(14.dp))
                WeekGraph(screen, focus, sleep, labels, if (weekOffset == 0) 6 else -1, lines = d.prefs.graphMode == 1, frozen = frozenIdx)
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(32.dp).clip(CircleShape).border(1.dp, c.line, CircleShape)
                            .clickable { if (weekOffset > -52) weekOffset-- },
                        contentAlignment = Alignment.Center,
                    ) { Glyph(G.Back, color = c.ink, size = 18.dp) }
                    Text(weekLabel, style = T.small, color = c.ink, modifier = Modifier.widthIn(min = 92.dp), textAlign = TextAlign.Center)
                    Box(
                        Modifier.size(32.dp).clip(CircleShape).border(1.dp, c.line, CircleShape)
                            .clickable { if (weekOffset < 0) weekOffset++ },
                        contentAlignment = Alignment.Center,
                    ) { Glyph(G.Next, color = if (weekOffset < 0) c.ink else c.muted.copy(alpha = 0.4f), size = 18.dp) }
                }
                Spacer(Modifier.height(12.dp))
                if (restoreGap.isNotEmpty()) {
                    Text(
                        "Streak broken by ${restoreGap.size} missed day${if (restoreGap.size == 1) "" else "s"}. " +
                            "$restoresLeft of ${Core.RESTORES_PER_MONTH} restores left this month.",
                        style = T.small, color = c.muted,
                    )
                    Spacer(Modifier.height(10.dp))
                    if (restoresLeft >= restoreGap.size) {
                        HButton(
                            "Restore streak" + if (restoreGap.size > 1) " (uses ${restoreGap.size})" else "",
                            { confirmRestore = true }, Modifier.fillMaxWidth(), Kind.Soft,
                        )
                    } else {
                        Text("Not enough restores left to cover the gap. They refill next month.", style = T.small, color = c.muted)
                    }
                } else {
                    Text("$restoresLeft of ${Core.RESTORES_PER_MONTH} streak restores left this month.", style = T.small, color = c.muted)
                }
            }
            HeatmapCard(d)
            if (topToday.isNotEmpty()) HCard {
                Text("Most used today", style = T.h, color = c.ink)
                Spacer(Modifier.height(10.dp))
                val top = topToday.first().value.toFloat().coerceAtLeast(1f)
                topToday.forEach { (pkg, ms) ->
                    val icon by produceState<androidx.compose.ui.graphics.ImageBitmap?>(Apps.iconCached(pkg)?.asImageBitmap(), pkg) {
                        if (value == null) value = withContext(Dispatchers.Default) { Apps.icon(ctx, pkg)?.asImageBitmap() }
                    }
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        val ic = icon
                        if (ic != null) Image(ic, null, Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)))
                        else Box(Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)).background(c.line))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Row { Text(Apps.label(ctx, pkg), style = T.small, color = c.ink, modifier = Modifier.weight(1f), maxLines = 1); Text(Core.dur(ms), style = T.small, color = c.muted) }
                            Spacer(Modifier.height(5.dp))
                            Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(c.line)) {
                                Box(Modifier.fillMaxWidth(ms / top).fillMaxHeight().background(c.accent))
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }

    if (confirmRestore) AlertDialog(
        onDismissRequest = { confirmRestore = false }, containerColor = c.surface, titleContentColor = c.ink, textContentColor = c.muted,
        title = { Text("Restore your streak?", style = T.title) },
        text = {
            Text(
                "This freezes ${restoreGap.size} missed day${if (restoreGap.size == 1) "" else "s"} so your streak survives. " +
                    "Frozen days don't add to the count. " +
                    "It uses ${restoreGap.size} of your ${Core.RESTORES_PER_MONTH} monthly restores, leaving ${restoresLeft - restoreGap.size}.",
                style = T.body,
            )
        },
        confirmButton = {
            TextButton(onClick = {
                confirmRestore = false
                if (Engine.restoreStreak(ctx)) Toast.makeText(ctx, "Streak restored", Toast.LENGTH_SHORT).show()
            }) { Text("Restore", color = c.accent) }
        },
        dismissButton = { TextButton(onClick = { confirmRestore = false }) { Text("Cancel", color = c.muted) } },
    )
}

/**
 * Weekly / monthly dashboard on top of Insights: period switcher (remembered),
 * flat stat rows, grouped focused/screen bars with a value on every column
 * (7 days, or Mon–Sun slices of the month), comparison against the same
 * elapsed slice of the previous period, and the top tasks by focused time.
 * The rolling week graph and heatmap stay below it.
 */
@Composable
private fun DashboardCard(d: Data, streak: Int, screenTodayMs: Long?) {
    val c = H.c
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now()
    val period = if (d.prefs.statsPeriod == 1) Core.StatsPeriod.MONTH else Core.StatsPeriod.WEEK
    val screenByDay = remember(d.days, screenTodayMs) {
        val m = HashMap<LocalDate, Long>()
        d.days.forEach { (k, v) -> runCatching { LocalDate.parse(k) }.getOrNull()?.let { m[it] = v.screenMs } }
        if (screenTodayMs != null) m[today] = screenTodayMs
        m
    }
    val s = remember(d.sessions, d.blocksByDay, screenByDay, period) {
        Core.periodStats(d.sessions, d.blocksByDay, screenByDay, period, today, zone)
    }
    val month = period == Core.StatsPeriod.MONTH
    val rangeFmt = DateTimeFormatter.ofPattern("MMM d")
    val title = if (month) today.format(DateTimeFormatter.ofPattern("MMMM yyyy"))
        else "${s.start.format(rangeFmt)} – ${s.end.format(rangeFmt)}"
    val prevName = if (month) "last month" else "last week"

    HCard {
        // Header: title/range left, period switch compact on the right.
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (month) "Your month" else "Your week", style = T.h, color = c.ink)
                Text(title, style = T.small, color = c.muted)
            }
            Box(Modifier.width(152.dp)) {
                Segmented(listOf("Week", "Month"), d.prefs.statsPeriod.coerceIn(0, 1)) { v ->
                    Store.update { it.copy(prefs = it.prefs.copy(statsPeriod = v)) }
                }
            }
        }
        Spacer(Modifier.height(18.dp))
        // Headline: the one number, then the chart right under it.
        Text("FOCUSED", style = T.label, color = c.muted)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(Core.dur(s.focusedMs), style = T.display, color = c.ink)
            Spacer(Modifier.width(10.dp))
            val delta = s.deltaPct
            Text(
                when {
                    delta != null && delta > 0 -> "▲ $delta% vs $prevName"
                    delta != null && delta < 0 -> "▼ ${-delta}% vs $prevName"
                    delta != null -> "Same as $prevName"
                    s.focusedMs > 0 -> "No $prevName to compare"
                    else -> "No sessions yet"
                },
                style = T.small,
                color = when {
                    delta != null && delta > 0 -> c.moss
                    delta != null && delta < 0 -> c.clay
                    else -> c.muted
                },
                modifier = Modifier.padding(bottom = 7.dp),
            )
        }
        if (s.deltaPct != null) Text(
            "$prevName by now: ${Core.dur(s.prevFocusedMs)}", style = T.small, color = c.muted,
        )
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(c.accent.copy(alpha = 0.55f)))
                Text("Screen", style = T.small, color = c.muted)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(c.moss))
                Text("Focused", style = T.small, color = c.muted)
            }
        }
        Spacer(Modifier.height(10.dp))
        StatsBars(s, today)
        Spacer(Modifier.height(20.dp))
        // Stats: flat two-column text rows, hairlines between — no boxes.
        val bestFmt = DateTimeFormatter.ofPattern("EEE d MMM")
        val stats = listOf(
            Triple("Sessions", "${s.sessions}", "${s.activeDays} active day${if (s.activeDays == 1) "" else "s"}"),
            Triple("Avg / active day", if (s.activeDays > 0) Core.dur(s.avgPerActiveDayMs) else "—", "focused time"),
            Triple("Best day", s.bestDay?.format(bestFmt) ?: "—", if (s.bestDay != null) Core.dur(s.bestDayMs) + " focused" else "nothing logged yet"),
            Triple("Streak", if (streak > 0) "$streak day${if (streak == 1) "" else "s"}" else "—", "current"),
            Triple("Deep", s.deepPct?.let { "$it%" } ?: "—", if (s.deepPct != null) "of rated sessions" else "rate sessions to see"),
            Triple("Breaks", Core.dur(s.breakMs), "taken ${if (month) "this month" else "this week"}"),
            Triple("Resisted", "${s.resisted}x", "held the line"),
            Triple("Active days", "${s.activeDays}", "of ${s.elapsedEnd.toEpochDay() - s.start.toEpochDay() + 1} so far"),
        )
        stats.chunked(2).forEachIndexed { i, row ->
            if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(c.line.copy(alpha = 0.6f)))
            Row(Modifier.padding(vertical = 11.dp)) {
                row.forEachIndexed { j, (label, value, sub) ->
                    if (j > 0) Spacer(Modifier.width(20.dp))
                    Column(Modifier.weight(1f)) {
                        Text(label.uppercase(), style = T.label, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(2.dp))
                        // Best day carries a date ("Mon 28 Dec") — one size down so it fits whole.
                        Text(value, style = if (label == "Best day") T.h else T.title, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(sub, style = T.small, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.line.copy(alpha = 0.6f)))
        Spacer(Modifier.height(16.dp))
        Text("Top tasks", style = T.h, color = c.ink)
        Spacer(Modifier.height(6.dp))
        if (s.topTasks.isEmpty()) {
            Text("Finish a session and your heaviest tasks show up here.", style = T.small, color = c.muted)
        } else {
            val top = s.topTasks.first().focusedMs.toFloat().coerceAtLeast(1f)
            s.topTasks.forEach { t ->
                Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                    Row {
                        Text(t.title, style = T.small, color = c.ink, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${Core.dur(t.focusedMs)} · ${t.sessions}x", style = T.small, color = c.muted)
                    }
                    Spacer(Modifier.height(5.dp))
                    Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(c.line)) {
                        Box(Modifier.fillMaxWidth(t.focusedMs / top).fillMaxHeight().background(c.moss))
                    }
                }
            }
        }
    }
}

/** Grouped screen/focused bars for dashboard buckets; every column labelled. */
@Composable
private fun StatsBars(s: Core.PeriodStats, today: LocalDate) {
    val c = H.c
    val max = s.buckets.maxOfOrNull { maxOf(it.focusedMs, it.screenMs) }?.toFloat()?.coerceAtLeast(1f) ?: 1f
    fun compact(ms: Long): String {
        val mins = (ms / 60_000).toInt()
        return when {
            mins >= 60 -> "${mins / 60}h%02d".format(mins % 60)
            ms > 0 && mins == 0 -> "<1m"
            else -> "${mins}m"
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        s.buckets.forEach { b ->
            val future = b.start.isAfter(today)
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(compact(b.screenMs), style = T.label, color = if (future) c.muted.copy(alpha = 0.4f) else c.accent, maxLines = 1)
                Text(compact(b.focusedMs), style = T.label, color = if (future) c.muted.copy(alpha = 0.4f) else c.moss, maxLines = 1)
            }
        }
    }
    Spacer(Modifier.height(4.dp))
    Box(Modifier.fillMaxWidth().height(110.dp)) {
        Canvas(Modifier.fillMaxSize()) {
            for (g in 0..4) {
                val gy = size.height * g / 4f
                drawLine(c.line, Offset(0f, gy), Offset(size.width, gy), strokeWidth = 1.2f)
            }
        }
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            s.buckets.forEach { b ->
                val future = b.start.isAfter(today)
                Row(
                    Modifier.weight(1f).fillMaxHeight(),
                    horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom,
                ) {
                    Box(
                        Modifier.weight(1f)
                            .fillMaxHeight((b.screenMs / max).coerceIn(0.02f, 1f))
                            .clip(RoundedCornerShape(5.dp))
                            .background(c.accent.copy(alpha = if (future || b.screenMs == 0L) 0.18f else 0.55f)),
                    )
                    Box(
                        Modifier.weight(1f)
                            .fillMaxHeight((b.focusedMs / max).coerceIn(0.02f, 1f))
                            .clip(RoundedCornerShape(5.dp))
                            .background(c.moss.copy(alpha = if (future || b.focusedMs == 0L) 0.18f else 0.9f)),
                    )
                }
            }
        }
    }
    Spacer(Modifier.height(6.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        s.buckets.forEach { b ->
            val label = if (s.period == Core.StatsPeriod.WEEK)
                b.start.dayOfWeek.getDisplayName(DayStyle.SHORT, Locale.getDefault())
            else if (b.start == b.end) "${b.start.dayOfMonth}"
            else "${b.start.dayOfMonth}–${b.end.dayOfMonth}"
            val isToday = today in b.start..b.end
            Text(
                label, style = T.label, textAlign = TextAlign.Center, maxLines = 1,
                color = if (isToday) c.ink else c.muted,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/**
 * GitHub-style year grid (last 26 weeks): intensity by focused minutes per day.
 * Frozen days stay ice-blue and are never filled with focus data; today is outlined.
 * Best-window/deep lines appear only once enough sessions are rated.
 */
@Composable
private fun HeatmapCard(d: Data) {
    val c = H.c
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now()
    val focusByDay = remember(d.sessions) {
        d.sessions.groupBy { Instant.ofEpochMilli(it.start).atZone(zone).toLocalDate() }
            .mapValues { (_, v) -> v.sumOf { it.focusMs + it.overtimeMs } }
    }
    val frozen = d.frozenDays()
    val weeks = 26
    // Column = week (oldest first), row = weekday Mon..Sun; last column ends today.
    val start = today.minusDays((weeks * 7 - 1).toLong())
    val levels = listOf(c.line.copy(alpha = 0.55f), c.mossSoft, c.moss.copy(alpha = 0.55f), c.moss.copy(alpha = 0.8f), c.moss)
    val samples = d.sessions.filter { it.rating in 1..3 }
        .map { Instant.ofEpochMilli(it.start).atZone(zone).hour to it.rating }
    val best = Core.bestFocusWindow(samples)
    val deepPct = Core.deepPercent(d.sessions.map { it.rating })

    HCard {
        Text("Your year in focus", style = T.h, color = c.ink)
        Spacer(Modifier.height(12.dp))
        Canvas(Modifier.fillMaxWidth().height(104.dp)) {
            val gap = 3.dp.toPx()
            val cell = (size.width - gap * (weeks - 1)) / weeks
            for (wk in 0 until weeks) for (dy in 0 until 7) {
                val date = start.plusDays((wk * 7 + dy).toLong())
                if (date.isAfter(today)) continue
                val x = wk * (cell + gap); val y = dy * (cell + gap)
                val col = if (date in frozen && (focusByDay[date] ?: 0L) <= 0L) c.ice
                    else levels[Core.heatLevel((focusByDay[date] ?: 0L) / 60_000)]
                drawRoundRect(col, Offset(x, y), Size(cell, cell), CornerRadius(2.dp.toPx(), 2.dp.toPx()))
                if (date == today) drawRoundRect(
                    c.ink, Offset(x, y), Size(cell, cell), CornerRadius(2.dp.toPx(), 2.dp.toPx()),
                    style = Stroke(1.5.dp.toPx()),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Less", style = T.small, color = c.muted)
            Spacer(Modifier.width(6.dp))
            levels.forEach { col ->
                Box(Modifier.size(10.dp).clip(RoundedCornerShape(2.dp)).background(col))
                Spacer(Modifier.width(3.dp))
            }
            Text("More", style = T.small, color = c.muted)
            Spacer(Modifier.weight(1f))
            Glyph(G.Snow, color = c.ice, size = 13.dp)
            Spacer(Modifier.width(4.dp))
            Text("Frozen", style = T.small, color = c.ice)
        }
        if (best != null || deepPct != null) {
            Spacer(Modifier.height(12.dp))
            if (best != null) {
                val fmt = { h: Int -> java.time.LocalTime.of(h, 0).format(DateTimeFormatter.ofPattern("h a")).lowercase() }
                Text("Best focus window", style = T.body, color = c.ink)
                Text("${fmt(best.first)}–${fmt((best.first + 2) % 24)} · deep ${best.second}% of rated sessions there",
                    style = T.small, color = c.moss)
            }
            if (deepPct != null) Text("$deepPct% of rated sessions were deep.", style = T.small, color = c.muted)
        } else {
            Spacer(Modifier.height(8.dp))
            Text("Rate sessions after they end and your best focus window shows up here.",
                style = T.small, color = c.muted)
        }
    }
}

/** Saved filter buckets. Kinds in the wild: BOOK, PODCAST, WATCH (stuff) — WATCH mixes
 *  videos and articles, so it splits by URL host; anything unrecognised is Other. */
private enum class SavedBucket(val label: String) {
    All("All"), Books("Books"), Podcasts("Podcasts"), Blogs("Blog posts"), Videos("Videos"), Other("Other")
}

private fun savedBucket(item: SavedItem): SavedBucket = savedBucket(item.kind, item.url)

private fun savedBucket(kind: String, url: String): SavedBucket {
    val host = runCatching { java.net.URI(url).host?.lowercase() ?: "" }.getOrDefault("")
    val videoHost = listOf("youtube.com", "youtu.be", "vimeo.com", "twitch.tv", "dailymotion.com")
        .any { host == it || host.endsWith(".$it") }
    return when (kind.trim().uppercase()) {
        "BOOK", "BOOKS" -> SavedBucket.Books
        "PODCAST", "PODCASTS", "AUDIO" -> SavedBucket.Podcasts
        "VIDEO", "VIDEOS", "FILM" -> SavedBucket.Videos
        "BLOG", "BLOGS", "ARTICLE", "POST", "READ", "ESSAY" -> SavedBucket.Blogs
        "WATCH", "STUFF" -> if (videoHost) SavedBucket.Videos else SavedBucket.Blogs
        else -> if (videoHost) SavedBucket.Videos else SavedBucket.Other
    }
}

/** What finishing this kind is called, for the done check on its card. */
private fun doneLabel(kind: String, url: String): String = when (savedBucket(kind, url)) {
    SavedBucket.Books, SavedBucket.Blogs -> "Read"
    SavedBucket.Videos -> "Watched"
    SavedBucket.Podcasts -> "Listened"
    else -> "Done"
}

@Composable
fun SavedScreen(onBack: () -> Unit) {
    val c = H.c
    val ctx = LocalContext.current
    val d by Store.data.collectAsState()
    // Three lists only: Saved (not consumed yet), Done (consumed, with an
    // optional Liked/Loved mark), History (every pick ever shown).
    // One filter menu within whichever list is open; Done also filters by status.
    var list by rememberSaveable { mutableStateOf("saved") }
    var filter by rememberSaveable { mutableStateOf(SavedBucket.All.name) }
    // NONE = All, "read" = done unmarked, else SavedMark.LIKED / LOVED.
    var markFilter by rememberSaveable { mutableStateOf(SavedMark.NONE) }
    val tabs = listOf("saved", "done", "history")
    val isHistory = list == "history"
    val isDone = list == "done"
    val savedCount = d.saved.count { !it.done }
    val doneCount = d.saved.count { it.done }
    val inList = when {
        isHistory -> emptyList()
        isDone -> d.saved.filter { it.done }
        else -> d.saved.filter { !it.done }
    }
    val markCounts = remember(inList) {
        mapOf(
            SavedMark.NONE to inList.size,
            "read" to inList.count { it.cleanMark == SavedMark.NONE },
            SavedMark.LIKED to inList.count { it.cleanMark == SavedMark.LIKED },
            SavedMark.LOVED to inList.count { it.cleanMark == SavedMark.LOVED },
        )
    }
    val markShown = when {
        !isDone || markFilter == SavedMark.NONE -> inList
        markFilter == "read" -> inList.filter { it.cleanMark == SavedMark.NONE }
        else -> inList.filter { it.cleanMark == markFilter }
    }
    val counts = remember(markShown, d.pickHistory, isHistory) {
        val m = if (isHistory) d.pickHistory.groupingBy { savedBucket(it.kind, it.url) }.eachCount()
            else markShown.groupingBy { savedBucket(it) }.eachCount()
        val total = if (isHistory) d.pickHistory.size else markShown.size
        SavedBucket.entries.associateWith { if (it == SavedBucket.All) total else (m[it] ?: 0) }
    }
    val selected = SavedBucket.entries.firstOrNull { it.name == filter } ?: SavedBucket.All
    // All always; a kind chip only when it has items in this list (or is the
    // active filter, so it can be tapped back off). Zero-count chips are noise.
    val buckets = SavedBucket.entries.filter {
        it == SavedBucket.All || (counts[it] ?: 0) > 0 || it == selected
    }
    val shown = if (selected == SavedBucket.All) markShown else markShown.filter { savedBucket(it) == selected }
    val shownHistory = if (selected == SavedBucket.All) d.pickHistory
        else d.pickHistory.filter { savedBucket(it.kind, it.url) == selected }
    val listLabel = when (list) { "done" -> "Done"; "history" -> "History"; else -> "Saved" }
    val listEmpty = if (isHistory) d.pickHistory.isEmpty() else inList.isEmpty()
    val shownEmpty = if (isHistory) shownHistory.isEmpty() else shown.isEmpty()
    fun toastFor(done: Boolean, mark: String) = Toast.makeText(
        ctx,
        when {
            !done -> "Back to Saved"
            mark == SavedMark.LIKED -> "Done \u00b7 Liked"
            mark == SavedMark.LOVED -> "Done \u00b7 Loved"
            else -> "Moved to Done"
        },
        Toast.LENGTH_SHORT,
    ).show()
    Column(Modifier.fillMaxSize()) {
        Header("Saved", "Saved, done, and every pick you've seen.", back = onBack)
        if (d.saved.isNotEmpty() || d.pickHistory.isNotEmpty()) {
            Box(Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
                Segmented(
                    listOf(
                        "Saved \u00b7 $savedCount",
                        "Done \u00b7 $doneCount",
                        "History \u00b7 ${d.pickHistory.size}",
                    ),
                    selected = tabs.indexOf(list).coerceAtLeast(0),
                ) { i -> list = tabs[i] }
            }
            // No filter over an empty list \u2014 the empty state says it all.
            // One menu instead of chip rows: Status (Done only) + Kind.
            if (!listEmpty) {
                var menuOpen by remember { mutableStateOf(false) }
                val markLabel = when (markFilter) {
                    "read" -> "Read"; SavedMark.LIKED -> "Liked"; SavedMark.LOVED -> "Loved"; else -> null
                }
                val activeParts = listOfNotNull(
                    if (isDone) markLabel else null,
                    if (selected != SavedBucket.All) selected.label else null,
                )
                val shownCount = if (isHistory) shownHistory.size else shown.size
                Box(Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
                    Row(
                        Modifier.clip(c.pillShape)
                            .background(if (activeParts.isEmpty()) Color.Transparent else c.accentSoft)
                            .border(c.borderW, if (c.wild || c.sharp) c.ink
                                else if (activeParts.isEmpty()) c.line else c.accent, c.pillShape)
                            .clickable { menuOpen = true }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Glyph(G.Sliders, color = if (activeParts.isEmpty()) c.ink else c.accent, size = 16.dp)
                        Text(
                            c.cased(if (activeParts.isEmpty()) "All" else activeParts.joinToString(" \u00b7 ")),
                            style = c.labelStyle.copy(fontSize = T.small.fontSize),
                            color = if (activeParts.isEmpty()) c.ink else c.accent,
                            maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
                        )
                        Text("\u00b7 $shownCount", style = T.small, color = c.muted, maxLines = 1)
                    }
                    DropdownMenu(
                        expanded = menuOpen,
                        onDismissRequest = { menuOpen = false },
                        containerColor = c.surface,
                        tonalElevation = 0.dp,
                        shadowElevation = 6.dp,
                    ) {
                        // Stays open while picking, so Status + Kind can both
                        // be set in one visit; tap outside to dismiss.
                        if (isDone) {
                            Text("STATUS", style = T.label, color = c.muted,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                            listOf(
                                SavedMark.NONE to "All",
                                "read" to "Read",
                                SavedMark.LIKED to "Liked",
                                SavedMark.LOVED to "Loved",
                            ).forEach { (value, label) ->
                                val n = markCounts[value] ?: 0
                                if (value == SavedMark.NONE || n > 0 || markFilter == value)
                                    DropdownMenuItem(
                                        text = { Text(label, style = T.body, color = c.ink) },
                                        onClick = { markFilter = value },
                                        leadingIcon = {
                                            if (markFilter == value)
                                                Glyph(G.Check, color = c.accent, size = 18.dp, weight = 2.4f)
                                            else Spacer(Modifier.width(18.dp))
                                        },
                                        trailingIcon = { Text("$n", style = T.small, color = c.muted) },
                                    )
                            }
                            HorizontalDivider(color = c.line, modifier = Modifier.padding(vertical = 4.dp))
                        }
                        // Header only when Status sits above it; alone it says nothing.
                        if (isDone) Text("KIND", style = T.label, color = c.muted,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                        buckets.forEach { b ->
                            DropdownMenuItem(
                                text = { Text(b.label, style = T.body, color = c.ink) },
                                onClick = { filter = b.name },
                                leadingIcon = {
                                    if (selected == b)
                                        Glyph(G.Check, color = c.accent, size = 18.dp, weight = 2.4f)
                                    else Spacer(Modifier.width(18.dp))
                                },
                                trailingIcon = { Text("${counts[b] ?: 0}", style = T.small, color = c.muted) },
                            )
                        }
                    }
                }
            }
        }
        if (d.saved.isEmpty() && d.pickHistory.isEmpty()) {
            Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Glyph(G.Bookmark, color = c.muted, size = 40.dp)
                Spacer(Modifier.height(12.dp))
                Text("Nothing saved yet", style = T.title, color = c.ink)
                Text("Tap the bookmark on any pick and it lives here.", style = T.body, color = c.muted, textAlign = TextAlign.Center)
            }
        } else if (listEmpty) {
            Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Glyph(
                    when (list) { "done" -> G.Check; "history" -> G.Bookmark; else -> G.Bookmark },
                    color = c.muted, size = 40.dp,
                )
                Spacer(Modifier.height(12.dp))
                Text("Nothing in $listLabel yet", style = T.title, color = c.ink)
                Text(
                    when (list) {
                        "done" -> "Finished something? Tap the check on a saved card and it moves here. Long-press any icon to see what it does."
                        "history" -> "Picks you see in Today's Picks land here."
                        else -> "Everything's done. New bookmarks land here."
                    },
                    style = T.body, color = c.muted, textAlign = TextAlign.Center,
                )
            }
        } else if (shownEmpty) {
            Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Glyph(G.Bookmark, color = c.muted, size = 40.dp)
                Spacer(Modifier.height(12.dp))
                Text(
                    when {
                        isDone && markFilter != SavedMark.NONE && selected == SavedBucket.All ->
                            if (markFilter == "read") "Nothing read in Done yet" else "Nothing ${markFilter} in Done yet"
                        else -> "No ${selected.label.lowercase()} in $listLabel"
                    },
                    style = T.title, color = c.ink,
                )
                Text("Try another filter.", style = T.body, color = c.muted, textAlign = TextAlign.Center)
            }
        }
        LazyColumn(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (isHistory) {
                items(shownHistory, key = { "hist_" + it.url }) { r ->
                    val existing = d.saved.firstOrNull { it.url == r.url }
                    PickCard(
                        r.kind, r.title, r.why, r.url, isSaved = existing != null,
                        // Reflects its state now; unsaved reads as not-done.
                        done = existing?.done ?: false,
                        mark = existing?.cleanMark ?: SavedMark.NONE,
                        onSetState = { done, mark ->
                            Store.update { s ->
                                if (s.saved.any { it.url == r.url })
                                    s.copy(saved = s.saved.map { if (it.url == r.url) it.withState(done, mark) else it })
                                else s.copy(saved = listOf(
                                    SavedItem(r.kind, r.title, r.why, r.url, System.currentTimeMillis()).withState(done, mark)) + s.saved)
                            }
                            toastFor(done, mark)
                        },
                        meta = "Shown " + shownLabel(r.shownAt),
                    ) {
                        // Bookmark toggles membership; off deletes entirely.
                        Store.update { s ->
                            if (s.saved.any { it.url == r.url })
                                s.copy(saved = s.saved.filterNot { it.url == r.url })
                            else s.copy(saved = listOf(
                                SavedItem(r.kind, r.title, r.why, r.url, System.currentTimeMillis())) + s.saved)
                        }
                    }
                }
            } else {
                items(shown, key = { it.url }) { r ->
                    PickCard(
                        r.kind, r.title, r.why, r.url, isSaved = true,
                        done = r.done,
                        mark = r.cleanMark,
                        onSetState = { done, mark ->
                            Store.update { s ->
                                s.copy(saved = s.saved.map { if (it.url == r.url) it.withState(done, mark) else it })
                            }
                            toastFor(done, mark)
                        },
                    ) {
                        // Bookmark off deletes the item entirely, whichever list it is in.
                        Store.update { s -> s.copy(saved = s.saved.filterNot { it.url == r.url }) }
                    }
                }
            }
        }
    }
}

/** "today" / "yesterday" / "31 Dec 2026" for a history card's first-shown date. */
private fun shownLabel(at: Long): String {
    if (at <= 0) return "earlier"
    val date = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate()
    return when (date) {
        LocalDate.now() -> "today"
        LocalDate.now().minusDays(1) -> "yesterday"
        else -> date.format(DateTimeFormatter.ofPattern("d MMM yyyy"))
    }
}

// ---------------------------------------------------------------- app icon switcher

val ICON_NAMES = listOf("Classic", "Riso", "Bauhaus", "Garden", "Mono", "Candy", "Midnight", "Sunset", "Forest", "Paper", "Ultraviolet", "Lagoon")
private val ICON_ALIASES = listOf("IconClassic", "IconRiso", "IconBauhaus", "IconGarden", "IconMono", "IconCandy", "IconMidnight", "IconSunset", "IconForest", "IconPaper", "IconUltraviolet", "IconLagoon")

/** Enable the chosen launcher alias first, then disable the rest, so there is never zero. */
private fun switchIcon(ctx: android.content.Context, index: Int) {
    val pm = ctx.packageManager
    ICON_ALIASES.forEachIndexed { i, alias ->
        if (i == index) pm.setComponentEnabledSetting(
            ComponentName(ctx.packageName, "dev.heykal.hush.$alias"),
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
    }
    ICON_ALIASES.forEachIndexed { i, alias ->
        if (i != index) pm.setComponentEnabledSetting(
            ComponentName(ctx.packageName, "dev.heykal.hush.$alias"),
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
    }
}

/** Same ring-and-sprout motif, art-directed per style like the adaptive icons (108 grid). */
@Composable
private fun IconPreview(index: Int) {
    val bg = listOf(0xFFF3EFE6, 0xFFF4EDE0, 0xFFF5F0E6, 0xFF16241C, 0xFF101010, 0xFFFFF0F5, 0xFF141414, 0xFFE4572E, 0xFF16241C, 0xFFFFFFFF, 0xFF4361EE, 0xFF0E7A94)[index]
    Box(Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)).background(Color(bg))) {
        Canvas(Modifier.fillMaxSize()) {
            val u = size.minDimension / 108f
            fun o(x: Float, y: Float) = Offset(x * u, y * u)
            fun ring(color: Color, cx: Float, cy: Float, r: Float, w: Float) =
                drawCircle(color, r * u, o(cx, cy), style = Stroke(w * u, cap = StrokeCap.Round))
            fun leaf(color: Color, pts: FloatArray) {
                val path = Path().apply {
                    moveTo(pts[0] * u, pts[1] * u)
                    cubicTo(pts[2] * u, pts[3] * u, pts[4] * u, pts[5] * u, pts[6] * u, pts[7] * u)
                    cubicTo(pts[8] * u, pts[9] * u, pts[10] * u, pts[11] * u, pts[0] * u, pts[1] * u)
                    close()
                }
                drawPath(path, color)
            }
            // Standard sprout leaf, as in Classic/Riso.
            val sprout = floatArrayOf(54f, 72f, 54f, 60f, 58f, 51f, 69f, 47f, 70f, 59f, 65f, 69f)
            when (index) {
                0 -> { // Classic: clean ring + sprout
                    ring(Color(0xFF2F4A87), 54f, 54f, 23f, 5f)
                    leaf(Color(0xFF4F8160), sprout)
                    drawLine(Color(0xFF4F8160), o(54f, 74f), o(54f, 58f), 3.5f * u, StrokeCap.Round)
                }
                1 -> { // Riso: misregistered orange ring behind blue, orange leaf, blue stem
                    ring(Color(0xFFE4572E), 57f, 57f, 23f, 5f)
                    ring(Color(0xFF2B4B9B), 54f, 54f, 23f, 5f)
                    leaf(Color(0xFFE4572E), sprout)
                    drawLine(Color(0xFF2B4B9B), o(54f, 74f), o(54f, 58f), 3.5f * u, StrokeCap.Round)
                }
                2 -> { // Bauhaus: red/yellow semicircle disc, blue square, cream leaf
                    drawArc(Color(0xFFE30613), 180f, 180f, true, o(31f, 31f), Size(46f * u, 46f * u))
                    drawArc(Color(0xFFF5C400), 0f, 180f, true, o(31f, 31f), Size(46f * u, 46f * u))
                    drawRect(Color(0xFF1D4E9E), o(46f, 46f), Size(16f * u, 16f * u))
                    leaf(Color(0xFFF5F0E6), floatArrayOf(54f, 66f, 54f, 58f, 57f, 52f, 64f, 49f, 65f, 57f, 61f, 64f))
                }
                3 -> { // Garden: thin green outer ring, gold ring, filled leaf with vein
                    ring(Color(0xFF3E6B4F), 54f, 54f, 30f, 2f)
                    ring(Color(0xFFE8C25A), 54f, 54f, 23f, 3f)
                    val gardenLeaf = Path().apply {
                        moveTo(54f * u, 74f * u)
                        cubicTo(44f * u, 62f * u, 44f * u, 46f * u, 54f * u, 34f * u)
                        cubicTo(64f * u, 46f * u, 64f * u, 62f * u, 54f * u, 74f * u)
                        close()
                    }
                    drawPath(gardenLeaf, Color(0xFF7FA886))
                    drawPath(gardenLeaf, Color(0xFF7FA886), style = Stroke(3f * u))
                    drawLine(Color(0xFF16241C), o(54f, 72f), o(54f, 38f), 2f * u, StrokeCap.Round)
                }
                4 -> { // Mono: pixel/blocky square frame + block sprout, all green
                    val green = Color(0xFF9BE15D)
                    drawRect(green, o(38f, 30f), Size(32f * u, 6f * u))
                    drawRect(green, o(38f, 72f), Size(32f * u, 6f * u))
                    drawRect(green, o(32f, 36f), Size(6f * u, 36f * u))
                    drawRect(green, o(70f, 36f), Size(6f * u, 36f * u))
                    drawRect(green, o(51f, 54f), Size(6f * u, 12f * u))
                    val blockLeaf = Path().apply {
                        moveTo(57f * u, 54f * u)
                        cubicTo(57f * u, 48f * u, 60f * u, 45f * u, 66f * u, 44f * u)
                        cubicTo(66f * u, 50f * u, 63f * u, 53f * u, 57f * u, 54f * u)
                        close()
                    }
                    drawPath(blockLeaf, green)
                }
                5 -> { // Candy: soft pink halo disc, thick pink ring, purple leaf
                    drawCircle(Color(0xFFFFD6E8), 28f * u, o(54f, 54f))
                    ring(Color(0xFFFF7BAC), 54f, 54f, 22f, 6f)
                    leaf(Color(0xFF7B61C9), floatArrayOf(54f, 70f, 54f, 59f, 58f, 51f, 68f, 47f, 69f, 58f, 64f, 67f))
                    drawLine(Color(0xFF7B61C9), o(54f, 72f), o(54f, 57f), 4f * u, StrokeCap.Round)
                }
                else -> { // Spotify-style colorways: same mark, bold swap
                    val ringC = listOf(0xFFF3EFE6, 0xFFFFF6E5, 0xFFE8C25A, 0xFF111111, 0xFFFFFFFF, 0xFFFFFFFF)[index - 6]
                    val leafC = listOf(0xFFE8C25A, 0xFFFFF6E5, 0xFF7FA886, 0xFF111111, 0xFFFFFFFF, 0xFFFFFFFF, 0xFFFFFFFF)[index - 6]
                    ring(Color(ringC), 54f, 54f, 23f, 5f)
                    leaf(Color(leafC), sprout)
                    drawLine(Color(leafC), o(54f, 74f), o(54f, 58f), 3.5f * u, StrokeCap.Round)
                }
            }
        }
    }
}


/** Mini phone preview of a style: its bg, backdrop motif, title, lines, button. */
@Composable
private fun StylePreview(style: Int, dark: Boolean) {
    val pal = palFor(style, dark)
    Canvas(Modifier.fillMaxSize()) {
        val w = size.width; val h = size.height
        fun x(f: Float) = w * f
        fun y(f: Float) = h * f
        // background (Dusk gets its sky gradient)
        if (style == 6) drawRect(Brush.verticalGradient(
            if (dark) listOf(Color(0xFF1B2340), Color(0xFF3A2E5C), Color(0xFF7A3B4F))
            else listOf(Color(0xFFF6DFC8), Color(0xFFE8D8EE))))
        else drawRect(pal.bg)
        // backdrop motif, simplified
        when (style) {
            1 -> { // Riso halftone patch + offset title bars
                for (i in 0..5) for (j in 0..3)
                    drawCircle(pal.accent.copy(alpha = .45f), w * .016f, Offset(x(.68f + i * .055f), y(.05f + j * .04f)))
                drawRect(pal.clay, Offset(x(.14f), y(.145f)), Size(x(.46f), y(.055f)))
                drawRect(pal.accent, Offset(x(.11f), y(.13f)), Size(x(.46f), y(.055f)))
            }
            2 -> { // Bauhaus semicircle + square
                drawArc(pal.clay, 180f, 180f, true, Offset(x(.62f), y(.02f)), Size(x(.34f), x(.34f)))
                drawArc(pal.sun, 0f, 180f, true, Offset(x(.62f), y(.02f)), Size(x(.34f), x(.34f)))
                drawRect(pal.accent, Offset(x(.11f), y(.30f)), Size(x(.16f), x(.16f)))
            }
            3 -> { // Garden concentric arcs
                for (r in listOf(.34f, .25f, .16f))
                    drawCircle(pal.moss.copy(alpha = .55f), w * r, Offset(x(1.02f), y(.02f)), style = Stroke(w * .012f))
                for (r in listOf(.30f, .21f))
                    drawCircle(pal.moss.copy(alpha = .4f), w * r, Offset(x(-.02f), y(.98f)), style = Stroke(w * .012f))
            }
            4 -> { // Broadsheet rules + H
                drawRect(pal.ink, Offset(x(.11f), y(.07f)), Size(x(.78f), h * .012f))
                drawRect(pal.ink, Offset(x(.11f), y(.095f)), Size(x(.78f), h * .005f))
                val hx = x(.74f); val hy = y(.58f); val hw = x(.13f); val hh = y(.17f)
                drawRect(pal.ink.copy(alpha = .16f), Offset(hx, hy), Size(w * .035f, hh))
                drawRect(pal.ink.copy(alpha = .16f), Offset(hx + hw, hy), Size(w * .035f, hh))
                drawRect(pal.ink.copy(alpha = .16f), Offset(hx, hy + hh * .45f), Size(hw + w * .035f, h * .012f))
            }
            5 -> { // Swiss red block + grid rules
                drawRect(pal.accent, Offset(x(.72f), 0f), Size(x(.28f), y(.20f)))
                drawRect(pal.ink, Offset(x(.11f), y(.07f)), Size(x(.5f), h * .01f))
                drawRect(pal.ink.copy(alpha = .35f), Offset(x(.11f), y(.24f)), Size(x(.78f), h * .004f))
            }
            6 -> { // Dusk glow + stars
                drawCircle(Color(0xFFFFB37A).copy(alpha = .5f), w * .30f, Offset(x(.86f), y(.14f)))
                drawCircle(Color(0xFFFFB37A).copy(alpha = .35f), w * .18f, Offset(x(.86f), y(.14f)))
                if (dark) listOf(.18f to .10f, .4f to .06f, .62f to .16f, .25f to .3f).forEach { (fx, fy) ->
                    drawCircle(Color.White.copy(alpha = .8f), w * .012f, Offset(x(fx), y(fy)))
                }
            }
            7 -> { // Mono dot grid + $
                for (i in 0..7) for (j in 0..10)
                    drawCircle(pal.muted.copy(alpha = .35f), w * .011f, Offset(x(.08f + i * .12f), y(.05f + j * .09f)))
                drawRect(pal.accent.copy(alpha = .8f), Offset(x(.78f), y(.06f)), Size(w * .03f, y(.13f)))
                drawArc(pal.accent.copy(alpha = .8f), -90f, 180f, false, Offset(x(.70f), y(.05f)), Size(x(.16f), y(.07f)), style = Stroke(w * .03f))
                drawArc(pal.accent.copy(alpha = .8f), 90f, 180f, false, Offset(x(.70f), y(.115f)), Size(x(.16f), y(.07f)), style = Stroke(w * .03f))
            }
            8 -> { // Candy blobs
                drawCircle(pal.claySoft, w * .30f, Offset(x(.95f), y(.10f)))
                drawCircle(pal.accentSoft, w * .34f, Offset(x(.02f), y(.92f)))
                drawCircle(pal.sunSoft, w * .20f, Offset(x(.92f), y(.72f)))
            }
            9 -> { // Desert sun + dunes
                drawCircle(pal.sun, w * .17f, Offset(x(.80f), y(.15f)))
                val dune = Path().apply {
                    moveTo(0f, y(.86f)); quadraticBezierTo(x(.35f), y(.76f), x(.65f), y(.85f))
                    quadraticBezierTo(x(.85f), y(.90f), w, y(.84f)); lineTo(w, h); lineTo(0f, h); close()
                }
                drawPath(dune, pal.sun.copy(alpha = .45f))
                val dune2 = Path().apply {
                    moveTo(0f, y(.93f)); quadraticBezierTo(x(.4f), y(.85f), x(.75f), y(.92f))
                    quadraticBezierTo(x(.9f), y(.95f), w, y(.92f)); lineTo(w, h); lineTo(0f, h); close()
                }
                drawPath(dune2, pal.clay.copy(alpha = .35f))
            }
            10 -> { // Ocean waves + bubbles
                for (i in 0..2) {
                    val base = .80f + i * .07f
                    val wave = Path().apply {
                        moveTo(0f, y(base)); quadraticBezierTo(x(.25f), y(base - .05f), x(.5f), y(base))
                        quadraticBezierTo(x(.75f), y(base + .05f), w, y(base)); lineTo(w, h); lineTo(0f, h); close()
                    }
                    drawPath(wave, pal.accent.copy(alpha = .18f + i * .14f))
                }
                listOf(.2f to .3f, .85f to .42f, .15f to .58f).forEach { (fx, fy) ->
                    drawCircle(pal.accent.copy(alpha = .6f), w * .03f, Offset(x(fx), y(fy)), style = Stroke(w * .012f))
                }
            }
        }
        // title bar + content lines (Riso title already drawn as offset bars)
        if (style != 1) drawRoundRect(pal.ink, Offset(x(.11f), y(.13f)), Size(x(.44f), y(.055f)), CornerRadius(w * .02f))
        drawRoundRect(pal.muted.copy(alpha = .75f), Offset(x(.11f), y(.215f)), Size(x(.62f), y(.028f)), CornerRadius(w * .014f))
        // content card
        val cardR = when (style) { 2, 4, 5 -> 0f; 7 -> w * .04f; 1 -> w * .05f; 8 -> w * .16f; 3, 6 -> w * .14f; else -> w * .11f }
        drawRoundRect(pal.surface.copy(alpha = if (style == 3 || style == 6 || style == 10) .92f else 1f),
            Offset(x(.11f), y(.30f)), Size(x(.78f), y(.34f)), CornerRadius(cardR))
        if (style == 1 || style == 2 || style == 4 || style == 5)
            drawRoundRect(pal.ink, Offset(x(.11f), y(.30f)), Size(x(.78f), y(.34f)), CornerRadius(cardR), style = Stroke(w * .018f))
        drawRoundRect(pal.ink.copy(alpha = .85f), Offset(x(.19f), y(.37f)), Size(x(.5f), y(.04f)), CornerRadius(w * .02f))
        drawRoundRect(pal.muted.copy(alpha = .7f), Offset(x(.19f), y(.45f)), Size(x(.38f), y(.028f)), CornerRadius(w * .014f))
        // accent button, shape per style
        val btnR = when (style) { 2, 4, 5 -> 0f; 7 -> w * .04f; else -> h * .04f }
        drawRoundRect(pal.accent, Offset(x(.19f), y(.53f)), Size(x(.62f), y(.075f)), CornerRadius(btnR))
        // bottom lines
        drawRoundRect(pal.muted.copy(alpha = .55f), Offset(x(.11f), y(.71f)), Size(x(.34f), y(.03f)), CornerRadius(w * .015f))
        drawRoundRect(pal.muted.copy(alpha = .55f), Offset(x(.55f), y(.71f)), Size(x(.34f), y(.03f)), CornerRadius(w * .015f))
    }
}

// ---------------------------------------------------------------- settings

// One sniff for every JSON import: routines file if it carries routines
// with tasks, otherwise a suggestions file. Returns the toast line.
// Shared by Settings and the Routines header in Tasks.
private fun importJsonFile(ctx: Context, text: String?): String {
    if (text == null) return "Couldn't read that file"
    RoutineIO.importText(text)?.let { return RoutineIO.summary(it) }
    val n = Daily.import(ctx, text)
    return if (n > 0) "Suggestions updated: $n entries"
    else "That file isn't a valid suggestions or routines file"
}

private fun exportRoutinesFile(ctx: Context) {
    val text = RoutineIO.exportText()
    if (text == null) {
        Toast.makeText(ctx, "No routines to export yet", Toast.LENGTH_LONG).show(); return
    }
    runCatching {
        val dir = java.io.File(ctx.cacheDir, "exports").apply { mkdirs() }
        val f = java.io.File(dir, "hush-routines.json").apply { writeText(text) }
        val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "dev.heykal.hush.files", f)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(send, "Export routines"))
    }.onFailure { Toast.makeText(ctx, "Couldn't export routines", Toast.LENGTH_LONG).show() }
}

@Composable
fun SettingsScreen(perms: PermState, fix: Fixes, onBack: () -> Unit, onExport: () -> Unit, onImport: () -> Unit) {
    val c = H.c
    val ctx = LocalContext.current
    val d by Store.data.collectAsState()
    val p = d.prefs
    var confirmImport by remember { mutableStateOf(false) }
    fun set(f: (Prefs) -> Prefs) = Store.update { it.copy(prefs = f(it.prefs)) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Header("Settings", back = onBack)
        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            HCard {
                Text("Appearance", style = T.h, color = c.ink)
                Spacer(Modifier.height(12.dp))
                Text("Mode", style = T.small, color = c.muted)
                Spacer(Modifier.height(6.dp))
                Segmented(listOf("System", "Light", "Dark"), p.theme) { v -> set { it.copy(theme = v) } }
                Spacer(Modifier.height(14.dp))
                Text("Style", style = T.small, color = c.muted)
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    STYLE_NAMES.forEachIndexed { i, name ->
                        val on = p.style == i
                        Column(
                            Modifier.width(92.dp).clickable { set { it.copy(style = i) } },
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(
                                Modifier.width(92.dp).aspectRatio(3f / 4f)
                                    .clip(RoundedCornerShape(16.dp))
                                    .border(if (on) 2.5.dp else 1.dp, if (on) c.accent else c.line, RoundedCornerShape(16.dp)),
                            ) {
                                StylePreview(i, c.dark)
                                if (on) Box(
                                    Modifier.align(Alignment.TopEnd).padding(6.dp).size(20.dp)
                                        .clip(CircleShape).background(c.accent),
                                    contentAlignment = Alignment.Center,
                                ) { Glyph(G.Check, color = c.onAccent, size = 13.dp, weight = 2.6f) }
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(name, style = c.labelStyle, color = if (on) c.ink else c.muted, maxLines = 1)
                        }
                    }
                }
            }
            HCard {
                Text("App icon", style = T.h, color = c.ink)
                Text("Pick a launcher icon. The home screen may take a moment to catch up.", style = T.small, color = c.muted)
                Spacer(Modifier.height(12.dp))
                Row(
                    Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ICON_NAMES.forEachIndexed { i, name ->
                        val on = p.icon == i
                        Box(
                            Modifier.width(76.dp).clip(RoundedCornerShape(18.dp)).background(c.surface)
                                .border(if (on) 2.5.dp else 1.dp, if (on) c.accent else c.line, RoundedCornerShape(18.dp))
                                .clickable {
                                    set { it.copy(icon = i) }
                                    switchIcon(ctx, i)
                                    Toast.makeText(ctx, "Icon set to $name", Toast.LENGTH_SHORT).show()
                                }
                                .padding(vertical = 12.dp),
                        ) {
                            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                                IconPreview(i)
                                Spacer(Modifier.height(7.dp))
                                Text(name, style = c.labelStyle, color = if (on) c.ink else c.muted, maxLines = 1)
                            }
                            if (on) Box(
                                Modifier.align(Alignment.TopEnd).padding(7.dp).size(20.dp)
                                    .clip(CircleShape).background(c.accent),
                                contentAlignment = Alignment.Center,
                            ) { Glyph(G.Check, color = c.onAccent, size = 13.dp, weight = 2.6f) }
                        }
                    }
                }
            }
            HCard {
                Text("Alert tones", style = T.h, color = c.ink)
                Spacer(Modifier.height(12.dp))
                Text("Focus complete", style = T.small, color = c.muted)
                Spacer(Modifier.height(6.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Notifier.tones.forEach { t -> Chip(t.label, p.focusTone == t.id) { set { it.copy(focusTone = t.id) }; Notifier.preview(ctx, t) } }
                }
                Spacer(Modifier.height(14.dp))
                Text("Break over", style = T.small, color = c.muted)
                Spacer(Modifier.height(6.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Notifier.tones.forEach { t -> Chip(t.label, p.breakTone == t.id) { set { it.copy(breakTone = t.id) }; Notifier.preview(ctx, t) } }
                }
            }
            HCard {
                Text("Defaults", style = T.h, color = c.ink)
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) { Text("Focus", Modifier.weight(1f), style = T.body); Stepper(p.defaultFocus, "min", { v -> set { it.copy(defaultFocus = v) } }, 1, 480) }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) { Text("Break", Modifier.weight(1f), style = T.body); Stepper(p.defaultBreak, "min", { v -> set { it.copy(defaultBreak = v) } }, 0, 180) }
            }
            HCard {
                Text("Your data", style = T.h, color = c.ink)
                Text("Everything lives on this phone. Export a backup any time; import restores it.", style = T.small, color = c.muted)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    HButton("Export", onExport, Modifier.weight(1f), Kind.Soft)
                    HButton("Import", { confirmImport = true }, Modifier.weight(1f), Kind.Ghost)
                }
            }
            HCard {
                Text("Routines", style = T.h, color = c.ink)
                Text(
                    "Import a routines file to add its tasks and routines (same-named tasks and routines are updated, not duplicated). You can also share a routines file straight into Hush.",
                    style = T.small, color = c.muted,
                )
                Spacer(Modifier.height(12.dp))
                val routineLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                    androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
                ) { uri ->
                    if (uri != null) {
                        val text = runCatching {
                            ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.readText()
                        }.getOrNull()
                        Toast.makeText(ctx, importJsonFile(ctx, text), Toast.LENGTH_LONG).show()
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    HButton("Import routines", { routineLauncher.launch(arrayOf("*/*")) }, Modifier.weight(1f), Kind.Soft)
                    HButton("Export routines", { exportRoutinesFile(ctx) }, Modifier.weight(1f), Kind.Ghost)
                }
            }
            HCard {
                Text("Suggestions", style = T.h, color = c.ink)
                val at = Daily.importedAt(ctx)
                Text(
                    if (at > 0) "Using your imported suggestions file, updated " +
                        java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
                            .format(DateTimeFormatter.ofPattern("d MMM")) + ". Import a newer file any time; nothing leaves this phone."
                    else "Today's picks come from the built-in list. Import a suggestions file to replace them; it stays on this phone.",
                    style = T.small, color = c.muted,
                )
                Spacer(Modifier.height(12.dp))
                val sugLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                    androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
                ) { uri ->
                    if (uri != null) {
                        val text = runCatching {
                            ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.readText()
                        }.getOrNull()
                        Toast.makeText(ctx, importJsonFile(ctx, text), Toast.LENGTH_LONG).show()
                    }
                }
                HButton("Import suggestions file", { sugLauncher.launch(arrayOf("*/*")) }, Modifier.fillMaxWidth(), Kind.Soft)
                Spacer(Modifier.height(10.dp))
                var folderTick by remember { mutableIntStateOf(0) }
                val folderName = remember(folderTick) { Folder.folderName(ctx) }
                val treeLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                    androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree(),
                ) { uri ->
                    if (uri != null) {
                        Folder.grant(ctx, uri)
                        folderTick++
                        Thread { runCatching { Folder.sync(ctx) } }.start()
                        Toast.makeText(ctx, "Watching that folder for suggestions", Toast.LENGTH_LONG).show()
                    }
                }
                Text(
                    if (folderName != null) "Watching folder: $folderName. Drop suggestions.json in there and Hush picks it up on open."
                    else "Or grant your Hush folder once (create Download/Hush in the picker) and Hush auto-updates from suggestions.json dropped in there.",
                    style = T.small, color = c.muted,
                )
                Spacer(Modifier.height(10.dp))
                HButton(
                    if (folderName != null) "Change watched folder" else "Watch my Hush folder",
                    { treeLauncher.launch(null) }, Modifier.fillMaxWidth(), Kind.Ghost,
                )
            }
            SetupCard(perms, fix, everything = true)
            Text(
                "Hush 0.1  -  local only. Accounts can be added later without losing what's here.",
                style = T.small, color = c.muted, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), textAlign = TextAlign.Center,
            )
        }
    }

    if (confirmImport) AlertDialog(
        onDismissRequest = { confirmImport = false }, containerColor = c.surface, titleContentColor = c.ink, textContentColor = c.muted,
        title = { Text("Restore from backup?", style = T.title) },
        text = { Text("This replaces your tasks, blocked apps, history and settings with the file's contents.", style = T.body) },
        confirmButton = { TextButton(onClick = { confirmImport = false; onImport() }) { Text("Choose file", color = c.accent) } },
        dismissButton = { TextButton(onClick = { confirmImport = false }) { Text("Cancel", color = c.muted) } },
    )
}
