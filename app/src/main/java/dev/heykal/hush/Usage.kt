package dev.heykal.hush

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Process
import android.provider.Settings
import android.telecom.TelecomManager
import androidx.core.graphics.drawable.toBitmap
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

object Perms {
    /** "Draw over other apps": lets the block card cover a blocked app. */
    fun overlay(ctx: Context): Boolean = Settings.canDrawOverlays(ctx)
    fun usage(ctx: Context): Boolean {
        val ops = ctx.getSystemService(AppOpsManager::class.java)
        @Suppress("DEPRECATION")
        val mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        return if (mode == AppOpsManager.MODE_DEFAULT)
            ctx.checkCallingOrSelfPermission(android.Manifest.permission.PACKAGE_USAGE_STATS) == android.content.pm.PackageManager.PERMISSION_GRANTED
        else mode == AppOpsManager.MODE_ALLOWED
    }
    fun notifications(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 33 || ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED
}

object Apps {
    private val labels = ConcurrentHashMap<String, String>()
    private val icons = ConcurrentHashMap<String, Bitmap>()

    // The launchable list is cached in memory and on disk, and preloaded at app start,
    // so the Apps screen paints instantly instead of re-querying PackageManager every visit.
    @Volatile private var cache: List<AppInfo>? = null
    private val preloading = AtomicBoolean(false)

    fun cached(): List<AppInfo>? = cache

    fun label(ctx: Context, pkg: String): String = labels.getOrPut(pkg) {
        runCatching { ctx.packageManager.let { it.getApplicationLabel(it.getApplicationInfo(pkg, 0)).toString() } }.getOrDefault(pkg)
    }

    /** Icon already in memory, or null. Lets rows paint with no placeholder flash. */
    fun iconCached(pkg: String): Bitmap? = icons[pkg]

    fun icon(ctx: Context, pkg: String): Bitmap? = icons[pkg] ?: runCatching {
        ctx.packageManager.getApplicationIcon(pkg).toBitmap(96, 96)
    }.getOrNull()?.also { icons[pkg] = it }

    private fun launchers(ctx: Context): Set<String> =
        ctx.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .map { it.activityInfo.packageName }.toSet()

    /** Things that must never be blockable: ourselves, the launcher, the dialer, system settings. */
    private fun protected(ctx: Context): Set<String> {
        val dialer = runCatching { ctx.getSystemService(TelecomManager::class.java).defaultDialerPackage }.getOrNull()
        return launchers(ctx) + setOfNotNull(ctx.packageName, dialer, "com.android.settings", "com.android.phone", "com.android.systemui", "android")
    }

    private fun cacheFile(ctx: Context) = File(ctx.filesDir, "apps-cache.tsv")

    /** Last known list from disk; a tiny file, safe to read on the main thread at startup. */
    fun loadDisk(ctx: Context) {
        if (cache != null) return
        runCatching {
            val list = cacheFile(ctx).readLines().mapNotNull { line ->
                val t = line.indexOf('\t')
                if (t <= 0) null else AppInfo(line.substring(0, t), line.substring(t + 1))
            }
            if (list.isNotEmpty()) cache = list
        }
    }

    /** Fresh query against PackageManager; updates the memory + disk cache. Call off the main thread. */
    fun refresh(ctx: Context): List<AppInfo> {
        val pm = ctx.packageManager
        val skip = protected(ctx)
        val list = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { AppInfo(it.activityInfo.packageName, it.loadLabel(pm).toString()) }
            .filter { it.pkg !in skip }.distinctBy { it.pkg }.sortedBy { it.label.lowercase() }
        cache = list
        list.forEach { labels[it.pkg] = it.label }
        runCatching { cacheFile(ctx).writeText(list.joinToString("\n") { "${it.pkg}\t${it.label.replace('\t', ' ')}" }) }
        return list
    }

    fun launchable(ctx: Context): List<AppInfo> = cache ?: refresh(ctx)

    /**
     * Warm everything the Apps screen needs before the user gets there: disk list now,
     * then a background refresh of the list, every icon, and today's usage minutes.
     */
    fun preload(ctx: Context) {
        loadDisk(ctx)
        if (!preloading.compareAndSet(false, true)) return
        val app = ctx.applicationContext
        Thread {
            runCatching {
                val list = refresh(app)
                list.forEach { icon(app, it.pkg) }
                Usage.refreshToday(app)
            }
            preloading.set(false)
        }.apply { isDaemon = true; name = "hush-preload" }.start()
    }

    fun ignoredForStats(ctx: Context): Set<String> = protected(ctx) - "com.android.settings"
}

object Usage {
    private fun zone() = ZoneId.systemDefault()
    fun dayStart(date: LocalDate): Long = date.atStartOfDay(zone()).toInstant().toEpochMilli()

    /** Raw usage events in [start, end], oldest first. Throws if usage access was revoked; callers guard. */
    fun events(ctx: Context, start: Long, end: Long): List<Core.Ev> {
        val usm = ctx.getSystemService(UsageStatsManager::class.java) ?: return emptyList()
        val events = usm.queryEvents(start, end) ?: return emptyList()
        val e = UsageEvents.Event()
        val list = ArrayList<Core.Ev>()
        while (events.hasNextEvent()) { events.getNextEvent(e); list.add(Core.Ev(e.packageName ?: "", e.eventType, e.timeStamp)) }
        return list
    }

    /**
     * Current foreground package, best effort, two independent sources:
     * 1) usage events in the last 10s: latest ACTIVITY_RESUMED/MOVE_TO_FOREGROUND (1)
     *    not cancelled by a later MOVE_TO_BACKGROUND (2) for it or screen-off (16);
     * 2) usage stats: package with the newest lastTimeUsed, if used within 15s.
     * MIUI can delay or drop individual events, so neither source is trusted alone.
     */
    fun foreground(ctx: Context, now: Long): String? {
        var fg: String? = null
        for (e in runCatching { events(ctx, now - 10_000, now) }.getOrDefault(emptyList())) {
            when (e.type) {
                1 -> fg = e.pkg
                2 -> if (fg == e.pkg) fg = null
                16 -> fg = null
            }
        }
        if (fg != null) return fg
        val top = recentTop(ctx, now)
        return top?.takeIf { now - it.second <= 15_000 }?.first
    }

    /** Most recently used package overall (pkg to lastTimeUsed), or null. */
    fun recentTop(ctx: Context, now: Long): Pair<String, Long>? {
        val usm = ctx.getSystemService(UsageStatsManager::class.java) ?: return null
        val stats = runCatching {
            usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - 2 * 86_400_000L, now)
        }.getOrNull() ?: return null
        return stats.filter { it.packageName != null && it.lastTimeUsed > 0 }
            .maxByOrNull { it.lastTimeUsed }
            ?.let { it.packageName to it.lastTimeUsed }
    }

    /** Per-app foreground time in [start, end), excluding launcher/system/Hush. */
    fun times(ctx: Context, start: Long, end: Long): Map<String, Long> {
        val ignore = Apps.ignoredForStats(ctx)
        return Core.foregroundTimes(events(ctx, start, end), end).filterKeys { it !in ignore }
    }

    // Today's per-app minutes, cached so the Apps screen shows them on first paint and
    // refreshes behind the scenes instead of opening blank.
    @Volatile private var todayCache: Map<String, Long>? = null

    fun cachedToday(): Map<String, Long>? = todayCache

    fun refreshToday(ctx: Context): Map<String, Long> {
        val t = runCatching { times(ctx, dayStart(LocalDate.now()), System.currentTimeMillis()) }.getOrDefault(emptyMap())
        if (t.isNotEmpty()) todayCache = t
        return todayCache ?: t
    }

    class Snapshot(val today: Map<String, Long>, val yesterdaySameTime: Long)

    fun live(ctx: Context): Snapshot {
        val now = System.currentTimeMillis()
        val t0 = dayStart(LocalDate.now())
        val y0 = dayStart(LocalDate.now().minusDays(1))
        return Snapshot(times(ctx, t0, now), times(ctx, y0, y0 + (now - t0)).values.sum())
    }

    /** Keeps a permanent copy of finished days: Android only retains about a week of events. */
    fun archive(ctx: Context) {
        val have = Store.data.value.days
        val add = HashMap<String, DayStat>()
        for (i in 1..7) {
            val date = LocalDate.now().minusDays(i.toLong())
            val key = date.toString()
            if (i > 1 && key in have) continue
            val t = times(ctx, dayStart(date), dayStart(date.plusDays(1)))
            if (t.isNotEmpty()) add[key] = DayStat(t.values.sum(), t.entries.sortedByDescending { it.value }.take(10).associate { it.key to it.value })
        }
        if (add.isNotEmpty()) Store.update { it.copy(days = it.days + add) }
    }
}
