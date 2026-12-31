package dev.heykal.hush

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle as DayStyle
import java.util.Locale

/**
 * Strava-style share card: a 1080x1350 PNG of focused time, rendered with
 * Canvas in the current palette/style. Deliberately generic — totals, streak,
 * sessions, resisted and a bar strip; never task names, so sharing never
 * leaks what he was working on.
 */
enum class SharePeriod(val label: String) { TODAY("Today"), WEEK("Week"), MONTH("Month") }

class ShareStats(
    val periodLabel: String,      // "TODAY" / "THIS WEEK" / "DECEMBER 2026"
    val dateLabel: String,        // "Thursday, 1 January" / "28 Dec – 3 Jan"
    val focusedMs: Long,
    val sessions: Int,
    val streak: Int,
    val resisted: Int,
    val deepPct: Int?,
    val bars: List<Pair<String, Long>>,  // label to focused ms
    val hiBar: Int,                      // highlighted bar (today), -1 for none
)

fun shareStats(d: Data, period: SharePeriod, today: LocalDate = LocalDate.now()): ShareStats {
    val zone = ZoneId.systemDefault()
    val streak = Core.streak(d.sessionDays(), d.frozenDays(), today)
    fun dayOf(s: SessionLog) = Instant.ofEpochMilli(s.start).atZone(zone).toLocalDate()
    fun focused(s: SessionLog) = s.focusMs + s.overtimeMs
    return when (period) {
        SharePeriod.TODAY -> {
            val todays = d.sessions.filter { dayOf(it) == today }
            // Bar strip is the last 7 days ending today, today highlighted.
            val bars = (6 downTo 0).map { back ->
                val day = today.minusDays(back.toLong())
                day.dayOfWeek.getDisplayName(DayStyle.SHORT, Locale.getDefault()) to
                    d.sessions.filter { dayOf(it) == day }.sumOf { focused(it) }
            }
            ShareStats(
                "TODAY",
                today.format(DateTimeFormatter.ofPattern("EEEE, d MMMM")),
                todays.sumOf { focused(it) }, todays.size, streak,
                todays.sumOf { it.blocks },
                Core.deepPercent(todays.map { it.rating }),
                bars, hiBar = bars.lastIndex,
            )
        }
        SharePeriod.WEEK, SharePeriod.MONTH -> {
            val p = if (period == SharePeriod.WEEK) Core.StatsPeriod.WEEK else Core.StatsPeriod.MONTH
            val s = Core.periodStats(d.sessions, d.blocksByDay, emptyMap(), p, today, zone)
            val fmt = DateTimeFormatter.ofPattern("d MMM")
            ShareStats(
                if (period == SharePeriod.WEEK) "THIS WEEK"
                else today.format(DateTimeFormatter.ofPattern("MMMM yyyy")).uppercase(),
                "${s.start.format(fmt)} – ${s.end.format(fmt)}",
                s.focusedMs, s.sessions, streak, s.resisted, s.deepPct,
                s.buckets.map { b ->
                    val label = if (period == SharePeriod.WEEK)
                        b.start.dayOfWeek.getDisplayName(DayStyle.SHORT, Locale.getDefault())
                    else if (b.start == b.end) "${b.start.dayOfMonth}" else "${b.start.dayOfMonth}–${b.end.dayOfMonth}"
                    label to b.focusedMs
                },
                hiBar = s.buckets.indexOfFirst { today in it.start..it.end },
            )
        }
    }
}

private fun typefaceFor(pal: Pal, bold: Boolean): Typeface = when (pal.style) {
    7 -> if (bold) Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) else Typeface.MONOSPACE
    2, 5, 8 -> if (bold) Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD) else Typeface.SANS_SERIF
    6, 10 -> Typeface.create(Typeface.SANS_SERIF, if (bold) Typeface.NORMAL else Typeface.NORMAL)
    else -> if (bold) Typeface.create(Typeface.SERIF, Typeface.BOLD) else Typeface.SERIF
}

/** Render the card. 1080x1350 (4:5, the social-feed portrait ratio). */
fun renderShareCard(stats: ShareStats, pal: Pal): Bitmap {
    val w = 1080; val h = 1350
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val cv = Canvas(bmp)
    val margin = 96f
    fun paint(color: androidx.compose.ui.graphics.Color, size: Float = 40f, bold: Boolean = false,
              align: Paint.Align = Paint.Align.LEFT, spacing: Float = 0f) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color.toArgb(); textSize = size; textAlign = align
        typeface = typefaceFor(pal, bold); letterSpacing = spacing
    }
    fun sans(color: androidx.compose.ui.graphics.Color, size: Float, bold: Boolean = false,
             align: Paint.Align = Paint.Align.LEFT, spacing: Float = 0f) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color.toArgb(); textSize = size; textAlign = align
        typeface = if (pal.style == 7) Typeface.MONOSPACE
            else if (bold) Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD) else Typeface.SANS_SERIF
        letterSpacing = spacing
    }

    // Ground + a quiet accent rule across the top.
    cv.drawColor(pal.bg.toArgb())
    cv.drawRect(0f, 0f, w.toFloat(), 14f, Paint().apply { color = pal.accent.toArgb() })

    // Focus-ring motif, top right: ring with a sprout dot, echoing the app icon.
    val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = pal.moss.toArgb(); style = Paint.Style.STROKE; strokeWidth = 16f; strokeCap = Paint.Cap.ROUND
    }
    cv.drawArc(RectF(w - margin - 150f, 84f, w - margin, 234f), -90f, 300f, false, ring)
    cv.drawCircle(w - margin - 75f, 159f, 17f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pal.sun.toArgb() })

    // Wordmark + period.
    cv.drawText(pal.cased("hush"), margin, 196f, paint(pal.ink, 84f, bold = true))
    cv.drawText(stats.periodLabel, margin, 268f, sans(pal.accent, 38f, bold = true, spacing = 0.22f))
    cv.drawText(stats.dateLabel, margin, 326f, sans(pal.muted, 40f))

    // The number. Shrink to fit so a huge month never clips.
    val total = Core.dur(stats.focusedMs)
    var size = 230f
    val numPaint = paint(pal.ink, size, bold = pal.style in listOf(1, 2, 4, 5, 7, 8))
    while (numPaint.measureText(total) > w - margin * 2 && size > 90f) {
        size -= 10f; numPaint.textSize = size
    }
    cv.drawText(total, margin, 620f, numPaint)
    cv.drawText("focused", margin, 692f, paint(pal.moss, 56f))

    // Hairline, then the three supporting stats.
    val linePaint = Paint().apply { color = pal.line.toArgb(); strokeWidth = 2f }
    cv.drawLine(margin, 772f, w - margin, 772f, linePaint)
    val cells = listOf(
        "${stats.streak}" to if (stats.streak == 1) "day streak" else "day streak",
        "${stats.sessions}" to if (stats.sessions == 1) "session" else "sessions",
        "${stats.resisted}x" to "resisted",
    )
    val cellW = (w - margin * 2) / 3f
    cells.forEachIndexed { i, (value, label) ->
        val x = margin + i * cellW
        cv.drawText(value, x, 872f, paint(pal.ink, 76f, bold = true))
        cv.drawText(label.uppercase(), x, 922f, sans(pal.muted, 30f, spacing = 0.14f))
    }
    if (stats.deepPct != null) {
        cv.drawText("${stats.deepPct}% of sessions were deep", margin, 986f, sans(pal.moss, 36f))
    }

    // Bar strip: focused per day/slice, today in moss, the rest quiet.
    val chartTop = 1040f; val chartBottom = 1210f
    val maxBar = stats.bars.maxOfOrNull { it.second }?.coerceAtLeast(1L) ?: 1L
    val slot = (w - margin * 2) / stats.bars.size.coerceAtLeast(1)
    val barW = slot * 0.52f
    stats.bars.forEachIndexed { i, (label, ms) ->
        val x = margin + i * slot + (slot - barW) / 2f
        val bh = if (ms <= 0) 8f else (chartBottom - chartTop) * (ms.toFloat() / maxBar).coerceAtLeast(0.06f)
        val col = when {
            i == stats.hiBar -> pal.moss
            ms > 0 -> pal.accent.copy(alpha = 0.55f)
            else -> pal.line
        }
        val radius = if (pal.sharp) 0f else barW / 2f
        cv.drawRoundRect(RectF(x, chartBottom - bh, x + barW, chartBottom), radius, radius,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col.toArgb() })
        cv.drawText(label, x + barW / 2f, chartBottom + 46f,
            sans(if (i == stats.hiBar) pal.ink else pal.muted, 28f, bold = i == stats.hiBar, align = Paint.Align.CENTER))
    }

    cv.drawText("held the line", w - margin, h - 52f,
        sans(pal.muted, 32f, align = Paint.Align.RIGHT, spacing = 0.08f))
    return bmp
}

private fun shareBitmap(ctx: Context, bmp: Bitmap, period: SharePeriod) {
    val dir = File(ctx.cacheDir, "exports").apply { mkdirs() }
    val file = File(dir, "hush-focus-${period.name.lowercase()}.png")
    file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    val uri = FileProvider.getUriForFile(ctx, "dev.heykal.hush.files", file)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    ctx.startActivity(Intent.createChooser(send, "Share your focus"))
}

private fun saveBitmapToGallery(ctx: Context, bmp: Bitmap, period: SharePeriod): Boolean {
    val name = "hush-focus-${period.name.lowercase()}-${System.currentTimeMillis()}.png"
    return runCatching {
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Hush")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return false
            val written = ctx.contentResolver.openOutputStream(uri)?.use {
                bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
            } ?: false
            if (!written) { ctx.contentResolver.delete(uri, null, null); return false }
            values.clear(); values.put(MediaStore.Images.Media.IS_PENDING, 0)
            ctx.contentResolver.update(uri, values, null, null)
            true
        } else {
            @Suppress("DEPRECATION")
            val dir = File(android.os.Environment.getExternalStoragePublicDirectory(
                android.os.Environment.DIRECTORY_PICTURES), "Hush").apply { mkdirs() }
            val dst = File(dir, name)
            dst.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DATA, dst.absolutePath)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            }
            ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) != null
        }
    }.getOrDefault(false)
}

/**
 * Preview before anything leaves the phone: period toggle, the exact image,
 * then Share or Save. [initial] is where it opens (dashboard passes its
 * current period, the rating card passes Today).
 */
@Composable
fun ShareFocusDialog(d: Data, initial: SharePeriod, onDismiss: () -> Unit) {
    val c = H.c
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var period by remember { mutableStateOf(initial) }
    val bmp by produceState<Bitmap?>(null, period, d.sessions, c) {
        value = withContext(Dispatchers.Default) { renderShareCard(shareStats(d, period), c) }
    }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.clip(RoundedCornerShape(24.dp)).background(c.surface).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Share your focus", style = T.h, color = c.ink, modifier = Modifier.weight(1f))
                IconAction(G.Close, "Close", onDismiss, size = 36.dp, glyphSize = 18.dp)
            }
            Spacer(Modifier.height(12.dp))
            Segmented(SharePeriod.entries.map { it.label }, period.ordinal) { period = SharePeriod.entries[it] }
            Spacer(Modifier.height(16.dp))
            val image = bmp
            if (image != null) {
                Image(
                    image.asImageBitmap(), "Focus share card preview",
                    Modifier.fillMaxWidth(0.84f).aspectRatio(1080f / 1350f).clip(RoundedCornerShape(12.dp)),
                    contentScale = ContentScale.FillBounds,
                )
            } else {
                Box(Modifier.fillMaxWidth(0.84f).aspectRatio(1080f / 1350f), contentAlignment = Alignment.Center) {
                    Text("Drawing…", style = T.small, color = c.muted)
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.weight(1f)) {
                    HButton("Save image", {
                        val b = bmp ?: return@HButton
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) { saveBitmapToGallery(ctx, b, period) }
                            Toast.makeText(ctx, if (ok) "Saved to Pictures/Hush" else "Couldn't save image",
                                Toast.LENGTH_SHORT).show()
                        }
                    }, Modifier.fillMaxWidth(), Kind.Ghost, enabled = image != null)
                }
                Box(Modifier.weight(1f)) {
                    HButton("Share", {
                        val b = bmp ?: return@HButton
                        scope.launch {
                            runCatching { withContext(Dispatchers.IO) { shareBitmap(ctx, b, period) } }
                                .onFailure { Toast.makeText(ctx, "No app to share to", Toast.LENGTH_SHORT).show() }
                        }
                    }, Modifier.fillMaxWidth(), Kind.Primary, enabled = image != null)
                }
            }
        }
    }
}
