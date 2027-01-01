package dev.heykal.hush

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Home Screen widgets (classic RemoteViews: no extra library). Four designs: Focus (adaptive
 * idle/active), Streak (streak + focused today + week dots), Today (heatmap grid +
 * focused/resisted/streak line), and Picks (today's three picks, refreshable in place).
 * HeatmapWidget stays registered as an alias rendering Today,
 * so already-placed copies keep updating; its provider xml carries hide_from_picker.
 *
 * Updates are event-driven, never on a timer: Engine.sync() (session start, phase change, finish), the app
 * leaving the screen, boot, a date/time change, and one alarm per day-part (18:00 "at risk", then midnight).
 * The countdown itself is a native Chronometer, so it ticks without waking the app.
 */
object Widgets {
    const val ACT_START = "dev.heykal.hush.WIDGET_START"
    const val ACT_BREAK = "dev.heykal.hush.WIDGET_BREAK"
    const val ACT_EARLY_BREAK = "dev.heykal.hush.WIDGET_EARLY_BREAK"
    const val ACT_SKIP_BREAK = "dev.heykal.hush.WIDGET_SKIP_BREAK"
    const val ACT_NEXT_ROUND = "dev.heykal.hush.WIDGET_NEXT_ROUND"
    const val ACT_FINISH = "dev.heykal.hush.WIDGET_FINISH"
    const val ACT_PAUSE = "dev.heykal.hush.WIDGET_PAUSE"
    const val ACT_RESUME = "dev.heykal.hush.WIDGET_RESUME"
    const val ACT_REFRESH = "dev.heykal.hush.WIDGET_REFRESH"
    const val ACT_PICKS_REFRESH = "dev.heykal.hush.WIDGET_PICKS_REFRESH"
    const val ACT_SLEEP_STOP = "dev.heykal.hush.SLEEP_STOP"
    const val ACT_SLEEP_KEEP = "dev.heykal.hush.SLEEP_KEEP"
    const val EXTRA_TASK = "task"
    private const val WIDE_DP = 250
    private const val TALL_DP = 172   // timer + title + subtitle need about this much height

    private val io = Executors.newSingleThreadExecutor()

    /** Safe from any thread. Work happens on a background thread; [done] runs afterwards (for goAsync receivers). */
    fun refresh(ctx: Context, done: (() -> Unit)? = null) {
        val c = ctx.applicationContext
        io.execute { try { runCatching { refreshNow(c) } } finally { done?.invoke() } }
    }

    /** Can a session start right now? Same gate as the app: overlay + usage access granted, and apps chosen. */
    fun ready(ctx: Context, d: Data): Boolean = Perms.overlay(ctx) && Perms.usage(ctx) && d.blocked.isNotEmpty()

    private fun refreshNow(c: Context) {
        val mgr = AppWidgetManager.getInstance(c)
        val d = Store.data.value
        var any = false
        fun each(cls: Class<*>, build: (wide: Boolean, tall: Boolean) -> RemoteViews) {
            for (id in mgr.getAppWidgetIds(ComponentName(c, cls))) {
                any = true
                val o = mgr.getAppWidgetOptions(id)
                val w = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
                val h = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0)
                runCatching { mgr.updateAppWidget(id, build(w >= WIDE_DP, h >= TALL_DP)) }
            }
        }
        each(FocusWidget::class.java) { wide, tall -> focus(c, d, wide, tall) }
        each(StreakWidget::class.java) { wide, _ -> streak(c, d, wide) }
        each(TodayWidget::class.java) { wide, _ -> today(c, d, wide) }
        each(HeatmapWidget::class.java) { wide, _ -> today(c, d, wide) }
        each(PicksWidget::class.java) { wide, tall -> picks(c, wide, tall) }
        if (any) scheduleNext(c)
    }

    // ---------------------------------------------------------------- taps

    private fun act(c: Context, action: String, task: String? = null): PendingIntent {
        val i = Intent(c, WidgetActionReceiver::class.java).setAction(action)
        if (task != null) i.putExtra(EXTRA_TASK, task)
        return PendingIntent.getBroadcast(c, "$action|$task".hashCode(), i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    // "tab" extra: 0 Today, 1 Tasks, 2 Read, 3 Insights, 4 Apps sub-screen over Today.
    private fun open(c: Context, tab: Int): PendingIntent = PendingIntent.getActivity(
        c, 1000 + tab,
        Intent(c, MainActivity::class.java).putExtra("tab", tab).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    // ---------------------------------------------------------------- focus

    private fun hhmm(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("H:mm"))
    private fun appsLabel(d: Data): String = "${d.blocked.size} app${if (d.blocked.size == 1) "" else "s"} blocked"

    private fun focus(c: Context, d: Data, wide: Boolean, tall: Boolean): RemoteViews {
        val a = d.active ?: return focusIdle(c, d, wide)
        val now = System.currentTimeMillis()
        val el = SystemClock.elapsedRealtime()
        val home = open(c, 0)
        if (a.paused) {
            val over = (a.pausedPhase ?: a.phase) == Phase.OVERTIME
            val rv = RemoteViews(c.packageName, R.layout.w_focus_over).apply {
                setTextViewText(R.id.w_tag, "PAUSED")
                // Frozen clock: chronometer base set to the stored time, not started.
                if (over) {
                    setChronometer(R.id.w_clock, el - a.pausedRemainingMs, "+%s", false)
                    setChronometerCountDown(R.id.w_clock, false)
                } else {
                    setChronometer(R.id.w_clock, el + a.pausedRemainingMs, null, false)
                    setChronometerCountDown(R.id.w_clock, true)
                }
                setTextViewText(R.id.w_title, a.title)
                setTextViewText(R.id.w_sub, when (a.pausedPhase ?: a.phase) {
                    // Pausing killed the break; resume runs the next step.
                    Phase.BREAK -> when {
                        Core.resumeFinishes(a) -> "Break ended - resume finishes the session"
                        a.cycle && a.nextRound -> "Break ended - resume starts round ${a.round + 1}"
                        a.earlyBreak && a.resumeRemainingMs > 0 ->
                            "Break ended - resume continues with ${Core.dur(a.resumeRemainingMs)} left"
                        a.earlyBreak -> "Break ended - resume starts a fresh block"
                        else -> "Break ended - apps are open"
                    }
                    Phase.OVERTIME -> "Overtime paused - apps are open"
                    else -> "Timer frozen - apps are open"
                })
                setTextViewText(R.id.w_btn1, when {
                    Core.resumeFinishes(a) -> "Finish & log"
                    a.cycle && a.nextRound && (a.pausedPhase ?: a.phase) == Phase.BREAK ->
                        "Start round ${a.round + 1}"
                    else -> "Resume"
                })
                setOnClickPendingIntent(R.id.w_btn1, act(c, ACT_RESUME))
                // btn2 is Finish; hide it when resume itself finishes (killed long/final break).
                if (Core.resumeFinishes(a)) setViewVisibility(R.id.w_btn2, View.GONE)
                else setOnClickPendingIntent(R.id.w_btn2, act(c, ACT_FINISH))
                setOnClickPendingIntent(R.id.w_root, home)
            }
            if (!tall) rv.setViewVisibility(R.id.w_sub, View.GONE)
            return rv
        }
        val rv = when (a.phase) {
            Phase.FOCUS, Phase.OPEN -> RemoteViews(c.packageName, R.layout.w_focus_run).apply {
                val upTimer = a.phase == Phase.OPEN
                setTextViewText(R.id.w_tag, if (upTimer) "BLOCKING" else "FOCUS")
                if (upTimer) setChronometer(R.id.w_clock, el - (now - a.phaseStart), null, true)
                else setChronometer(R.id.w_clock, el + (a.endsAt - now), null, true)
                setChronometerCountDown(R.id.w_clock, !upTimer)
                setTextViewText(R.id.w_title, a.title)
                setTextViewText(R.id.w_sub, (if (upTimer) "until you resume" else "until ${hhmm(a.endsAt)}") + " - " + appsLabel(d))
                // Stopping is deliberate: it opens Hush, where ending early needs the hold-to-end button.
                setOnClickPendingIntent(R.id.w_btn1, home)
                setOnClickPendingIntent(R.id.w_root, home)
            }
            Phase.OVERTIME -> RemoteViews(c.packageName, R.layout.w_focus_over).apply {
                setChronometer(R.id.w_clock, el - (now - a.phaseStart), "+%s", true)
                setChronometerCountDown(R.id.w_clock, false)
                setTextViewText(R.id.w_title, a.title)
                setTextViewText(R.id.w_sub,
                    if (a.cycle) "Round ${a.round} done. Still blocking." else "Focus done. Still blocking.")
                when {
                    a.cycle && a.round < a.rounds && a.breakMin <= 0 -> {
                        setTextViewText(R.id.w_btn1, "Start round ${a.round + 1}")
                        setOnClickPendingIntent(R.id.w_btn1, act(c, ACT_NEXT_ROUND))
                    }
                    a.cycle && a.round >= a.rounds && a.longBreakMin <= 0 ->
                        setViewVisibility(R.id.w_btn1, View.GONE)
                    a.cycle -> {
                        setTextViewText(R.id.w_btn1,
                            if (a.round >= a.rounds) "Start long break" else "Start break")
                        setOnClickPendingIntent(R.id.w_btn1, act(c, ACT_BREAK))
                    }
                    a.breakMin > 0 -> {
                        setTextViewText(R.id.w_btn1, "Break")
                        setOnClickPendingIntent(R.id.w_btn1, act(c, ACT_BREAK))
                    }
                    else -> setViewVisibility(R.id.w_btn1, View.GONE)
                }
                setOnClickPendingIntent(R.id.w_btn2, act(c, ACT_FINISH))
                setOnClickPendingIntent(R.id.w_root, home)
            }
            Phase.BREAK, Phase.BREAK_OVERTIME -> RemoteViews(c.packageName, R.layout.w_focus_break).apply {
                val over = a.phase == Phase.BREAK_OVERTIME
                setTextViewText(R.id.w_tag, if (over) "BREAK OVER" else "BREAK")
                if (over) {
                    setChronometer(R.id.w_clock, el - (now - a.phaseStart), "+%s", true)
                    setChronometerCountDown(R.id.w_clock, false)
                } else {
                    setChronometer(R.id.w_clock, el + (a.endsAt - now), null, true)
                    setChronometerCountDown(R.id.w_clock, true)
                }
                setTextViewText(R.id.w_title, if (a.longBreak) "Long break" else "Break")
                when {
                    a.cycle && a.nextRound && over -> {
                        // Legacy phase: advance() migrates it into the next round on the next tick.
                        setTextViewText(R.id.w_sub, "Round ${a.round + 1} starting")
                        setTextViewText(R.id.w_btn1, "Finish")
                        setOnClickPendingIntent(R.id.w_btn1, act(c, ACT_FINISH))
                    }
                    a.cycle && a.nextRound -> {
                        setTextViewText(R.id.w_sub, "Round ${a.round + 1} at ${hhmm(a.endsAt)} - apps close")
                        setTextViewText(R.id.w_btn1, "Start round ${a.round + 1} now")
                        setOnClickPendingIntent(R.id.w_btn1, act(c, ACT_NEXT_ROUND))
                    }
                    a.earlyBreak -> {
                        setTextViewText(R.id.w_sub, if (a.resumeRemainingMs > 0)
                            "Resumes with ${Core.dur(a.resumeRemainingMs)} left at ${hhmm(a.endsAt)}"
                            else "New ${a.focusMin} min block at ${hhmm(a.endsAt)}")
                        setTextViewText(R.id.w_btn1, "Start focus now")
                        setOnClickPendingIntent(R.id.w_btn1, act(c, ACT_SKIP_BREAK))
                    }
                    a.longBreak -> {
                        setTextViewText(R.id.w_sub,
                            if (over) "Finishing" else "Session finishes at ${hhmm(a.endsAt)}")
                        setTextViewText(R.id.w_btn1, "Finish")
                        setOnClickPendingIntent(R.id.w_btn1, act(c, ACT_FINISH))
                    }
                    else -> {
                        setTextViewText(R.id.w_sub, "Back to it at ${hhmm(a.endsAt)}")
                        setTextViewText(R.id.w_btn1, "End session")
                        setOnClickPendingIntent(R.id.w_btn1, act(c, ACT_FINISH))
                    }
                }
                setOnClickPendingIntent(R.id.w_root, home)
            }
        }
        if (!tall) rv.setViewVisibility(R.id.w_sub, View.GONE)
        return rv
    }

    private fun focusIdle(c: Context, d: Data, wide: Boolean): RemoteViews {
        val rv = RemoteViews(c.packageName, if (wide) R.layout.w_focus_idle_w else R.layout.w_focus_idle)
        val perms = Perms.overlay(c) && Perms.usage(c)
        val ready = perms && d.blocked.isNotEmpty()
        val last = d.sessions.lastOrNull()?.title
        val task = d.tasks.firstOrNull { it.title == last } ?: d.tasks.firstOrNull()
        val setup = open(c, if (perms) 4 else 0)   // not ready: Apps sub-screen picks what to block, Today fixes permissions

        rv.setTextViewText(R.id.w_time, Core.clock((task?.focusMin ?: d.prefs.defaultFocus) * 60_000L))
        rv.setTextViewText(R.id.w_title, when {
            !perms -> "Allow permissions to start"
            d.blocked.isEmpty() -> "Pick apps to block first"
            else -> task?.title ?: "Quick focus"
        })
        rv.setTextViewText(R.id.w_btn1, if (ready) "Start" else "Set up")
        rv.setOnClickPendingIntent(R.id.w_btn1, if (ready) act(c, ACT_START, task?.id) else setup)
        rv.setOnClickPendingIntent(R.id.w_root, open(c, 0))

        if (wide) {   // the wide layout has room for two quick-start tasks
            val others = d.tasks.filter { it.id != task?.id }.take(2)
            rv.setViewVisibility(R.id.w_chips, if (others.isEmpty()) View.GONE else View.VISIBLE)
            intArrayOf(R.id.w_chip1, R.id.w_chip2).forEachIndexed { k, id ->
                val t = others.getOrNull(k)
                if (t == null) rv.setViewVisibility(id, View.GONE) else {
                    rv.setViewVisibility(id, View.VISIBLE)
                    rv.setTextViewText(id, "${t.title} ${t.focusMin}m")
                    rv.setOnClickPendingIntent(id, if (ready) act(c, ACT_START, t.id) else setup)
                }
            }
        }
        return rv
    }

    // ---------------------------------------------------------------- streak

    private fun streak(c: Context, d: Data, wide: Boolean): RemoteViews {
        val today = LocalDate.now()
        val real = d.sessionDays()
        val frozen = d.frozenDays()
        val n = Core.streak(real, frozen, today)
        val week = Core.week(real, today)
        val weekFrozen = Core.week(frozen, today)
        val doneToday = today in real
        val state = Core.streakState(doneToday, LocalTime.now().hour)

        val rv = RemoteViews(c.packageName, if (wide) R.layout.w_streak_w else R.layout.w_streak_s)
        rv.setImageViewResource(R.id.w_flame, if (doneToday) R.drawable.w_flame else R.drawable.w_flame_sleep)
        rv.setTextViewText(R.id.w_num, n.toString())
        rv.setOnClickPendingIntent(R.id.w_root, open(c, 3))

        val dots = intArrayOf(R.id.w_d0, R.id.w_d1, R.id.w_d2, R.id.w_d3, R.id.w_d4, R.id.w_d5, R.id.w_d6)
        dots.forEachIndexed { i, id ->
            rv.setImageViewResource(id, when {
                week[i] -> R.drawable.w_dot_done
                weekFrozen[i] -> R.drawable.w_dot_frozen   // ice-blue freeze, not a done day
                i == 6 -> R.drawable.w_dot_today
                else -> R.drawable.w_dot_off
            })
        }

        if (!wide) {
            rv.setTextViewText(R.id.w_label, if (n == 0) "no streak yet" else "day streak")
            val risk = state == StreakState.AT_RISK && n > 0
            rv.setViewVisibility(R.id.w_label, if (risk) View.GONE else View.VISIBLE)
            rv.setViewVisibility(R.id.w_label_risk, if (risk) View.VISIBLE else View.GONE)
            return rv
        }

        rv.setTextViewText(R.id.w_label, if (n == 0) "no streak yet" else "day streak")
        rv.setViewVisibility(R.id.w_status, if (state == StreakState.DONE) View.VISIBLE else View.GONE)
        rv.setViewVisibility(R.id.w_status_pending, if (state == StreakState.PENDING) View.VISIBLE else View.GONE)
        rv.setViewVisibility(R.id.w_status_risk, if (state == StreakState.AT_RISK) View.VISIBLE else View.GONE)
        if (state == StreakState.PENDING && n == 0) rv.setTextViewText(R.id.w_status_pending, "Focus today to start a streak")

        val t0 = Usage.dayStart(today)
        val focused = d.sessions.filter { it.start >= t0 }.sumOf { it.focusMs + it.overtimeMs }
        val held = d.blocksByDay[today()] ?: 0
        rv.setTextViewText(R.id.w_sub, Core.dur(focused) + " focused today" + if (held > 0) " - held the line ${held}x" else "")

        intArrayOf(R.id.w_l0, R.id.w_l1, R.id.w_l2, R.id.w_l3, R.id.w_l4, R.id.w_l5, R.id.w_l6).forEachIndexed { i, id ->
            rv.setTextViewText(id, today.minusDays((6 - i).toLong()).dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.getDefault()))
        }
        return rv
    }

    // ---------------------------------------------------------------- today (merged)

    /**
     * Heatmap grid on top, one line below: focused today, resisted opens, streak.
     * The grid is a bitmap (RemoteViews can't draw cells): intensity by focused minutes via
     * Core.heatLevel, frozen days ice-blue and never filled, today outlined. Colors come from
     * @color/w_* resources, so values-night gives the dark variant free. Narrow placements
     * (a shrunk Today or legacy Heatmap) show fewer weeks so cells stay readable.
     */
    private fun today(c: Context, d: Data, wide: Boolean): RemoteViews {
        val rv = RemoteViews(c.packageName, R.layout.w_today)
        val today = LocalDate.now()
        val zone = ZoneId.systemDefault()
        val focusByDay = d.sessions.groupBy { Instant.ofEpochMilli(it.start).atZone(zone).toLocalDate() }
            .mapValues { (_, v) -> v.sumOf { it.focusMs + it.overtimeMs } }
        val frozen = d.frozenDays()
        val weeks = if (wide) 15 else 8
        val start = today.minusDays((weeks * 7 - 1).toLong())

        fun col(id: Int, alpha: Int = 255): Int {
            val base = c.getColor(id)
            return (alpha shl 24) or (base and 0x00FFFFFF)
        }
        val levels = intArrayOf(
            col(R.color.w_line, 140), col(R.color.w_moss_soft),
            col(R.color.w_moss, 140), col(R.color.w_moss, 204), col(R.color.w_moss),
        )
        val ice = col(R.color.w_ice)
        val ink = col(R.color.w_ink)

        val cell = 28f; val gap = 6f; val radius = 6f
        val w = (weeks * cell + (weeks - 1) * gap).toInt()
        val h = (7 * cell + 6 * gap).toInt()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = 3f; color = ink
        }
        for (wk in 0 until weeks) for (dy in 0 until 7) {
            val date = start.plusDays((wk * 7 + dy).toLong())
            if (date.isAfter(today)) continue
            val x = wk * (cell + gap); val y = dy * (cell + gap)
            val rect = RectF(x, y, x + cell, y + cell)
            fill.color = if (date in frozen && (focusByDay[date] ?: 0L) <= 0L) ice
                else levels[Core.heatLevel((focusByDay[date] ?: 0L) / 60_000)]
            canvas.drawRoundRect(rect, radius, radius, fill)
            if (date == today) canvas.drawRoundRect(rect, radius, radius, stroke)
        }
        rv.setImageViewBitmap(R.id.w_grid, bmp)

        val real = d.sessionDays()
        val n = Core.streak(real, frozen, today)
        val atRisk = n > 0 && Core.streakState(today in real, LocalTime.now().hour) == StreakState.AT_RISK
        val t0 = Usage.dayStart(today)
        val focused = d.sessions.filter { it.start >= t0 }.sumOf { it.focusMs + it.overtimeMs }
        val resisted = d.blocksByDay[today()] ?: 0
        val line = Core.dur(focused) + " focused - resisted ${resisted}x - " + when {
            n == 0 -> "no streak yet"
            atRisk -> "$n day streak at risk"
            else -> "$n day streak"
        }
        rv.setTextViewText(R.id.w_sub, line)
        rv.setTextViewText(R.id.w_sub_risk, line)
        rv.setViewVisibility(R.id.w_sub, if (atRisk) View.GONE else View.VISIBLE)
        rv.setViewVisibility(R.id.w_sub_risk, if (atRisk) View.VISIBLE else View.GONE)
        rv.setOnClickPendingIntent(R.id.w_root, open(c, 3))   // Insights, where the full grid and streak live
        return rv
    }

    // ---------------------------------------------------------------- picks

    /**
     * Today's three picks (podcast / book / watch), same trio and same refresh counter as the
     * Read tab, so the widget and the app always agree. A row tap opens the pick's link; the
     * header (and anywhere else) opens Read. The refresh icon rolls a new trio in place.
     * Shown picks land in History exactly like in-app, deduped by URL.
     */
    private fun picks(c: Context, wide: Boolean, tall: Boolean): RemoteViews {
        val recs = Daily.recs(c)
        recordShown(recs)
        val rv = RemoteViews(c.packageName, if (wide && tall) R.layout.w_picks else R.layout.w_picks_s)
        val rows = intArrayOf(R.id.w_pick0, R.id.w_pick1, R.id.w_pick2)
        val kinds = intArrayOf(R.id.w_kind0, R.id.w_kind1, R.id.w_kind2)
        val titles = intArrayOf(R.id.w_pick_title0, R.id.w_pick_title1, R.id.w_pick_title2)
        recs.take(3).forEachIndexed { i, r ->
            rv.setTextViewText(kinds[i], r.kind)
            rv.setTextViewText(titles[i], r.title)
            rv.setOnClickPendingIntent(rows[i], openUrl(c, r.url))
        }
        rv.setOnClickPendingIntent(R.id.w_refresh_btn, act(c, ACT_PICKS_REFRESH))
        rv.setOnClickPendingIntent(R.id.w_picks_head, open(c, 2))   // Read tab
        rv.setOnClickPendingIntent(R.id.w_root, open(c, 2))
        return rv
    }

    private fun openUrl(c: Context, url: String): PendingIntent = PendingIntent.getActivity(
        c, url.hashCode(),
        Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Picks on show land in History (first-shown kept); a no-op write is skipped entirely. */
    private fun recordShown(recs: List<Daily.Rec>) {
        val known = Store.data.value.pickHistory.mapTo(HashSet()) { it.url }
        if (recs.none { it.url.isNotBlank() && it.url !in known }) return
        val now = System.currentTimeMillis()
        Store.update { st ->
            st.copy(pickHistory = st.pickHistory.withShown(
                recs.map { PickHistoryItem(it.kind, it.title, it.why, it.url, now) }))
        }
    }

    /** Widget refresh tap: same bump as the Read tab's Refresh, then the new trio is shown. */
    fun refreshPicks(c: Context) {
        Daily.bumpRefresh(c)
        recordShown(Daily.recs(c))
    }

    // ---------------------------------------------------------------- scheduling

    /** One alarm: 18:00 (streak "at risk") if that's still ahead, otherwise midnight (new day). */
    private fun scheduleNext(c: Context) {
        val zone = ZoneId.systemDefault()
        val day = LocalDate.now()
        val sixPm = day.atTime(18, 0).atZone(zone).toInstant().toEpochMilli()
        val midnight = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() + 2_000
        val at = if (System.currentTimeMillis() < sixPm) sixPm else midnight
        val pi = PendingIntent.getBroadcast(
            c, 91, Intent(c, WidgetClockReceiver::class.java).setAction(ACT_REFRESH),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        runCatching { c.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(AlarmManager.RTC, at, pi) }
    }
}

open class HushWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val p = goAsync()
        Widgets.refresh(context) { p.finish() }
    }
    override fun onAppWidgetOptionsChanged(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, newOptions: android.os.Bundle) {
        Widgets.refresh(context)
    }
    override fun onEnabled(context: Context) { Widgets.refresh(context) }
}

class FocusWidget : HushWidget()
class StreakWidget : HushWidget()
class TodayWidget : HushWidget()
class PicksWidget : HushWidget()

// Legacy provider, kept registered so already-placed widgets keep updating; renders the
// merged Today design and is hidden from the picker via hide_from_picker in its provider xml
// (a host may ignore that flag, so its label also reads as a Today variant).
class HeatmapWidget : HushWidget()

/** Taps from widget buttons. Not exported: only our own PendingIntents reach it. */
class WidgetActionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent?) {
        val d = Store.data.value
        when (i?.action) {
            Widgets.ACT_START -> if (d.active == null && Widgets.ready(ctx, d)) {
                val t = i.getStringExtra(Widgets.EXTRA_TASK)?.let { id -> d.tasks.firstOrNull { it.id == id } }
                if (t != null) Engine.startFocus(ctx, t, t.title, t.focusMin, t.breakMin)
                else Engine.startFocus(ctx, null, "Focus", d.prefs.defaultFocus, d.prefs.defaultBreak)
            }
            Widgets.ACT_BREAK -> Engine.toBreak(ctx)
            Widgets.ACT_EARLY_BREAK -> Engine.earlyBreak(ctx)
            Widgets.ACT_SKIP_BREAK -> Engine.skipBreak(ctx)
            Widgets.ACT_NEXT_ROUND -> Engine.startNextRound(ctx)
            Widgets.ACT_FINISH -> Engine.finish(ctx)
            Widgets.ACT_PAUSE -> Engine.pause(ctx)
            Widgets.ACT_RESUME -> Engine.resume(ctx)
            Widgets.ACT_SLEEP_STOP -> Engine.stopSleep(ctx)
            Widgets.ACT_SLEEP_KEEP -> Engine.keepSleeping(ctx)
            Widgets.ACT_PICKS_REFRESH -> Widgets.refreshPicks(ctx)
            Widgets.ACT_REFRESH -> Unit   // redraw below is the whole job now
        }
        val p = goAsync()
        Widgets.refresh(ctx) { p.finish() }
    }
}

/** Date change, clock change, timezone change and our own 18:00 / midnight alarm: just redraw. */
class WidgetClockReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent?) {
        val p = goAsync()
        Widgets.refresh(ctx) { p.finish() }
    }
}
