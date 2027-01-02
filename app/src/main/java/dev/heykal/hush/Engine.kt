package dev.heykal.hush

import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

class HushApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        Notifier.setup(this)
        QuoteAlarm.schedule(this)
    }
}

class Tone(val id: String, val label: String, val res: Int)

object Notifier {
    val tones = listOf(
        Tone("glass", "Glass", R.raw.tone_glass),
        Tone("chime", "Chime", R.raw.tone_chime),
        Tone("pulse", "Pulse", R.raw.tone_pulse),
        Tone("drift", "Drift", R.raw.tone_drift),
        Tone("silent", "Silent", 0),
    )
    private const val SESSION = "session_v1"
    private const val SLEEP_CH = "sleep_v1"
    const val ID = 1

    fun setup(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(SESSION, "Running session", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Shows the live timer while a session runs"; setShowBadge(false)
        })
        nm.createNotificationChannel(NotificationChannel(SLEEP_CH, "Sleep", NotificationManager.IMPORTANCE_DEFAULT).apply {
            description = "Asks if you're awake when the phone is used during sleep tracking"; setShowBadge(false)
        })
        val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        for (t in tones) {
            val ch = NotificationChannel("alert_${t.id}_v1", "Alerts - ${t.label}", NotificationManager.IMPORTANCE_HIGH)
            if (t.res != 0) ch.setSound(Uri.parse("android.resource://${ctx.packageName}/${t.res}"), attrs)
            else { ch.setSound(null, null); ch.enableVibration(false) }
            nm.createNotificationChannel(ch)
        }
    }

    private fun open(ctx: Context) = PendingIntent.getActivity(
        ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun session(ctx: Context, a: Active): Notification {
        val roundTag = if (a.cycle) " · Round ${a.round} of ${a.rounds}" else ""
        val (head, sub) = if (a.paused) when (a.pausedPhase ?: a.phase) {
            // Pausing killed the break: resume runs the next step, it does not revive the break.
            Phase.BREAK -> "Paused — break ended" to "${a.title} - apps are open. " + when {
                Core.resumeFinishes(a) -> "Resume finishes and logs the session."
                a.cycle && a.nextRound -> "Resume starts round ${a.round + 1} of ${a.rounds}."
                a.earlyBreak && a.resumeRemainingMs > 0 -> "Resume continues with ${Core.dur(a.resumeRemainingMs)} left."
                a.earlyBreak -> "Resume starts a fresh ${a.focusMin} min focus block."
                else -> "Resume picks the session back up."
            }
            Phase.OVERTIME -> "Paused — +${Core.dur(a.pausedRemainingMs)} overtime" to
                "${a.title} - timer frozen, apps are open"
            else -> "Paused — ${Core.dur(a.pausedRemainingMs)} left" to
                "${a.title} - timer frozen, apps are open"
        } else when (a.phase) {
            Phase.FOCUS -> "Focusing$roundTag" to a.title
            Phase.OVERTIME -> if (a.cycle)
                "Round ${a.round} done — overtime" to "${a.title} - still blocking until you " + when {
                    a.round < a.rounds && a.breakMin <= 0 -> "start round ${a.round + 1}"
                    a.round >= a.rounds && a.longBreakMin <= 0 -> "finish"
                    a.round >= a.rounds -> "start the long break"
                    else -> "start the break"
                }
            else "Overtime" to "${a.title} - still blocking"
            Phase.BREAK -> (if (a.longBreak) "Long break" else "Break") + roundTag to when {
                a.longBreak -> "Apps are open. The session finishes when the timer ends."
                a.nextRound -> "Apps are open. Round ${a.round + 1} of ${a.rounds} starts when the timer ends, and apps will close."
                a.earlyBreak && a.resumeRemainingMs > 0 -> "Apps are open. Your session resumes with ${Core.dur(a.resumeRemainingMs)} left when the timer ends."
                a.earlyBreak -> "Apps are open. A fresh ${a.focusMin} min focus block starts when the timer ends."
                else -> "Apps are open. Back to it when the timer ends."
            }
            // Legacy phase: advance() migrates it into the next round / finish on the next tick.
            Phase.BREAK_OVERTIME -> "Break over" + roundTag to
                if (a.nextRound) "Round ${a.round + 1} of ${a.rounds} is starting."
                else "The session is finishing."
            Phase.OPEN -> "Blocking" to "${a.title} - until you resume"
        }
        val b = NotificationCompat.Builder(ctx, SESSION)
            .setSmallIcon(R.drawable.ic_stat).setContentTitle(head).setContentText(sub)
            .setContentIntent(open(ctx)).setOngoing(true).setOnlyAlertOnce(true)
            .setShowWhen(!a.paused).setUsesChronometer(!a.paused)   // a frozen timer shows no ticking clock
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
        if (a.endsAt > 0) b.setWhen(a.endsAt).setChronometerCountDown(true) else b.setWhen(a.phaseStart)
        fun act(action: String, label: String) {
            val pi = PendingIntent.getBroadcast(
                ctx, action.hashCode(),
                Intent(ctx, WidgetActionReceiver::class.java).setAction(action),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            b.addAction(0, label, pi)
        }
        if (a.paused) {
            act(Widgets.ACT_RESUME, when {
                Core.resumeFinishes(a) -> "Finish & log"
                a.cycle && a.nextRound && (a.pausedPhase ?: a.phase) == Phase.BREAK ->
                    "Start round ${a.round + 1}"
                else -> "Resume"
            })
            if (!Core.resumeFinishes(a)) act(Widgets.ACT_FINISH, "Finish")
            return b.build()
        }
        when (a.phase) {
            Phase.FOCUS -> { act(Widgets.ACT_EARLY_BREAK, "Break now"); act(Widgets.ACT_PAUSE, "Pause") }
            Phase.OVERTIME -> {
                when {
                    a.cycle && a.round < a.rounds && a.breakMin <= 0 ->
                        act(Widgets.ACT_NEXT_ROUND, "Start round ${a.round + 1}")
                    a.cycle && a.round >= a.rounds && a.longBreakMin > 0 ->
                        act(Widgets.ACT_BREAK, "Start long break")
                    a.cycle && a.round >= a.rounds -> {}
                    a.cycle -> act(Widgets.ACT_BREAK, "Start break")
                    a.breakMin > 0 -> act(Widgets.ACT_BREAK, "${a.breakMin} min break")
                }
                act(Widgets.ACT_FINISH, "Finish")
                act(Widgets.ACT_PAUSE, "Pause")
            }
            Phase.BREAK -> when {
                a.cycle && a.nextRound -> {
                    act(Widgets.ACT_NEXT_ROUND, "Start round ${a.round + 1}")
                    act(Widgets.ACT_FINISH, "Finish")
                }
                a.earlyBreak -> {
                    act(Widgets.ACT_SKIP_BREAK, "Start focus now")
                    act(Widgets.ACT_FINISH, "Finish")
                }
                a.longBreak -> act(Widgets.ACT_FINISH, "Finish")
                else -> act(Widgets.ACT_FINISH, "Skip break")
            }.also { act(Widgets.ACT_PAUSE, "Pause") }
            Phase.BREAK_OVERTIME -> act(Widgets.ACT_FINISH, "Finish")
            Phase.OPEN -> {}
        }
        return b.build()
    }

    const val SLEEP_ID = 3
    const val AWAKE_ID = 4
    const val GUARD_ID = 6

    private fun broadcast(ctx: Context, action: String) = PendingIntent.getBroadcast(
        ctx, action.hashCode(), Intent(ctx, WidgetActionReceiver::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Ongoing while sleep tracking runs, with a stop action for the morning. */
    fun sleep(ctx: Context, start: Long): Notification =
        NotificationCompat.Builder(ctx, SESSION)
            .setSmallIcon(R.drawable.ic_stat).setContentTitle("Sleeping")
            .setContentText("Sleep tracking is on. Stop it when you wake up.")
            .setContentIntent(open(ctx)).setOngoing(true).setOnlyAlertOnce(true)
            .setShowWhen(true).setUsesChronometer(true).setWhen(start)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .addAction(0, "I'm awake", broadcast(ctx, Widgets.ACT_SLEEP_STOP))
            .build()

    /** The phone is being used while sleep tracking is on: ask, don't assume. */
    fun awakePrompt(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val n = NotificationCompat.Builder(ctx, SLEEP_CH)
            .setSmallIcon(R.drawable.ic_stat).setContentTitle("You're up?")
            .setContentText("Sleep tracking is still on. Stop it, or keep it running?")
            .setContentIntent(open(ctx)).setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .addAction(0, "I'm awake, stop it", broadcast(ctx, Widgets.ACT_SLEEP_STOP))
            .addAction(0, "Still sleeping", broadcast(ctx, Widgets.ACT_SLEEP_KEEP))
            .build()
        runCatching { nm.notify(AWAKE_ID, n) }
    }

    fun cancelAwake(ctx: Context) =
        ctx.getSystemService(NotificationManager::class.java).cancel(AWAKE_ID)

    /** Placeholder shown for an instant when the service is started but there is nothing left to run. */
    /** Blocking cannot work: tell the user instead of silently not blocking. */
    fun guardBroken(ctx: Context, usageOk: Boolean, overlayOk: Boolean) {
        setup(ctx)
        val missing = listOfNotNull(
            if (!usageOk) "usage access" else null,
            if (!overlayOk) "display over other apps" else null,
        ).joinToString(" and ")
        val n = NotificationCompat.Builder(ctx, SLEEP_CH)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Blocking is not working")
            .setContentText("Hush needs $missing to cover blocked apps. Tap to fix.")
            .setStyle(NotificationCompat.BigTextStyle().bigText(
                "Your session is running but Hush cannot cover blocked apps without $missing. Tap to open Hush and enable it."))
            .setContentIntent(open(ctx)).setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        runCatching { ctx.getSystemService(NotificationManager::class.java).notify(GUARD_ID, n) }
    }

    fun idle(ctx: Context): Notification = NotificationCompat.Builder(ctx, SESSION)
        .setSmallIcon(R.drawable.ic_stat).setContentTitle("Hush").build()

    fun alert(ctx: Context, toneId: String, title: String, text: String) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val n = NotificationCompat.Builder(ctx, "alert_${toneId}_v1")
            .setSmallIcon(R.drawable.ic_stat).setContentTitle(title).setContentText(text)
            .setContentIntent(open(ctx)).setAutoCancel(true).setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_HIGH).build()
        runCatching { nm.notify(2, n) }
    }

    fun preview(ctx: Context, t: Tone) {
        if (t.res == 0) return
        MediaPlayer.create(ctx, t.res)?.apply { setOnCompletionListener { it.release() }; start() }
    }
}

object Engine {
    private fun now() = System.currentTimeMillis()
    private val active get() = Store.data.value.active

    fun startFocus(ctx: Context, task: Task?, title: String, minutes: Int, breakMin: Int, routineId: String? = null) =
        begin(ctx, Core.focus(title.ifBlank { "Focus" }, task?.id, minutes, breakMin, now(), routineId))

    fun startOpen(ctx: Context, title: String) = begin(ctx, Core.open(title.ifBlank { "Focus" }, now()))

    fun startCycle(ctx: Context, task: Task?, title: String, minutes: Int, breakMin: Int, rounds: Int, longBreakMin: Int, routineId: String? = null) =
        begin(ctx, Core.cycle(title.ifBlank { "Focus" }, task?.id, minutes, breakMin, rounds, longBreakMin, now(), routineId))

    fun toBreak(ctx: Context) {
        val a = active ?: return
        Core.toBreak(a, now())?.let { begin(ctx, it) }
    }

    /**
     * Mid-block break: elapsed counts as focused. The in-app button asks resume vs
     * start over; the notification/widget "Break now" action has no room to ask, so
     * it defaults to resuming the session with its remaining time.
     */
    fun earlyBreak(ctx: Context, mode: EarlyBreakMode = EarlyBreakMode.RESUME) {
        val a = active ?: return
        Core.earlyBreak(a, now(), Store.data.value.prefs.defaultBreak, mode)?.let { begin(ctx, it) }
    }

    /** Start the next cycle round by hand from overtime or a round break. */
    fun startNextRound(ctx: Context) {
        val a = active ?: return
        Core.startNextRound(a, now())?.let { begin(ctx, it) }
    }

    /** End an early break now and start the fresh block; a final break just ends the session. */
    fun skipBreak(ctx: Context) {
        val a = active ?: return
        val next = Core.skipBreak(a, now()) ?: Core.startNextRound(a, now())
        if (next != null) begin(ctx, next) else finish(ctx)
    }

    /** Freeze the session: timer stops, apps open, block card comes down at once. In a break, pause ends the break. */
    fun pause(ctx: Context) {
        val a = active ?: return
        Core.pause(a, now())?.let { begin(ctx, it); Guard.reset() }
    }

    /**
     * Unfreeze focus/overtime where they froze. After a break killed by pause,
     * resume starts the next round / focus block — or finishes and logs the
     * session when that break was the long/final one.
     */
    fun resume(ctx: Context) {
        val a = active ?: return
        if (Core.resumeFinishes(a)) finish(ctx)
        else Core.resume(a, now())?.let { begin(ctx, it) }
    }

    /**
     * Restore a broken streak: fill the missed gap ending yesterday, spending one of the
     * 4 monthly restores per missed day. Returns false when there is nothing to restore
     * or not enough restores are left this month.
     */
    fun restoreStreak(ctx: Context): Boolean {
        val d = Store.data.value
        val today = java.time.LocalDate.now()
        val gap = Core.restoreGap(d.streakDays(), today)
        val left = Core.restoresLeft(d.restoreUsedOn.mapNotNull { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }, today)
        if (gap.isEmpty() || gap.size > left) return false
        Store.update {
            it.copy(
                restoredDays = it.restoredDays + gap.map { g -> g.toString() },
                restoreUsedOn = it.restoreUsedOn + List(gap.size) { today.toString() },
            )
        }
        Widgets.refresh(ctx)
        return true
    }

    /**
     * A session started from a routine marks its task done for today once it ends with
     * at least a minute focused. Marks are dated, so tomorrow starts unchecked again.
     */
    private fun Data.withRoutineDone(a: Active, log: SessionLog?): Data {
        val rid = a.routineId ?: return this
        val tid = a.taskId ?: return this
        if (log == null || log.focusMs < 60_000) return this
        val day = java.time.LocalDate.now().toEpochDay()
        return copy(routines = routines.map { if (it.id == rid && tid in it.taskIds) it.markDone(tid, day) else it })
    }

    fun finish(ctx: Context) {
        val a = active ?: return
        val log = Core.finish(a, now())
        Store.update {
            it.withRoutineDone(a, log).copy(
                sessions = (it.sessions + log).takeLast(2000), active = null,
                pendingRating = if (log.focusMs >= 60_000) log.id else it.pendingRating,
            )
        }
        sync(ctx)
    }

    /** One-tap focus rating for the just-finished session; dismissing just clears the prompt. */
    fun rateSession(sessionId: String, rating: Int) {
        Store.update { d ->
            d.copy(
                sessions = d.sessions.map { if (it.id == sessionId) it.copy(rating = rating.coerceIn(1, 3)) else it },
                pendingRating = if (d.pendingRating == sessionId) null else d.pendingRating,
            )
        }
    }

    fun dismissRating() = Store.update { it.copy(pendingRating = null) }

    // ---- parked distractions --------------------------------------------------

    fun addJot(ctx: Context, text: String, image: String? = null) {
        val t = text.trim()
        if (t.isEmpty() && image == null) return
        var evicted: List<Jot> = emptyList()
        Store.update { d ->
            val all = d.jots + Jot(java.util.UUID.randomUUID().toString(), t, now(), image = image)
            evicted = all.dropLast(200)
            d.copy(jots = all.takeLast(200))
        }
        evicted.forEach { JotImages.delete(ctx, it.image) }   // cap must not orphan image files
    }

    /** Attach (or replace) a jot's image; the replaced file is deleted. */
    fun attachJotImage(ctx: Context, id: String, image: String) {
        var replaced: String? = null
        Store.update { d -> d.copy(jots = d.jots.map {
            if (it.id == id) { replaced = it.image; it.copy(image = image) } else it
        }) }
        if (replaced != image) JotImages.delete(ctx, replaced)
    }

    fun toggleJot(id: String) =
        Store.update { d -> d.copy(jots = d.jots.map { if (it.id == id) it.copy(done = !it.done) else it }) }

    fun deleteJot(ctx: Context, id: String) {
        val gone = Store.data.value.jots.firstOrNull { it.id == id }
        Store.update { d -> d.copy(jots = d.jots.filterNot { it.id == id }) }
        JotImages.delete(ctx, gone?.image)
    }

    // ---- sleep ------------------------------------------------------------------

    fun startSleep(ctx: Context) {
        if (Store.data.value.sleepStart > 0) return
        Store.update { it.copy(sleepStart = now(), sleepPromptAt = 0) }
        activeSince = 0
        sync(ctx)
    }

    /** Stop sleep tracking and log it. A start stopped within a minute was a mis-tap: discarded. */
    fun stopSleep(ctx: Context) {
        val start = Store.data.value.sleepStart
        if (start <= 0) return
        val end = minOf(now(), start + Core.SLEEP_MAX_MS)
        Store.update {
            it.copy(
                sleepStart = 0, sleepPromptAt = 0,
                sleeps = if (end - start >= 60_000) (it.sleeps + SleepLog(start, end)).takeLast(1000) else it.sleeps,
            )
        }
        activeSince = 0
        Notifier.cancelAwake(ctx)
        sync(ctx)
    }

    /** "Still sleeping": keep tracking, don't ask again for the cooldown. */
    fun keepSleeping(ctx: Context) {
        Store.update { it.copy(sleepPromptAt = now()) }
        activeSince = 0
        Notifier.cancelAwake(ctx)
    }

    // When the current stretch of phone use began; reset whenever the screen goes off / locks.
    private var activeSince = 0L

    private fun sleepTick(ctx: Context) {
        val d = Store.data.value
        if (d.sleepStart <= 0) { activeSince = 0; return }
        val now = now()
        if (Core.sleepTooLong(d.sleepStart, now)) { stopSleep(ctx); return }
        val pm = ctx.getSystemService(android.os.PowerManager::class.java)
        val km = ctx.getSystemService(android.app.KeyguardManager::class.java)
        val inUse = pm?.isInteractive == true && km?.isKeyguardLocked == false
        if (!inUse) { activeSince = 0; return }
        if (activeSince == 0L) activeSince = now
        if (Core.awakePromptDue(d.sleepStart, now, activeSince, d.sleepPromptAt)) {
            Store.update { it.copy(sleepPromptAt = now) }
            Notifier.awakePrompt(ctx)
        }
    }

    /** Called every second by FocusService and by the backup alarm. Idempotent. */
    fun tick(ctx: Context) {
        sleepTick(ctx)
        val a = active ?: return
        val now = now()
        val adv = Core.advance(a, now)
        if (adv == null) {
            // 1 minute left on a break: warn once, then re-lock happens at the end as usual.
            if (Core.breakWarningDue(a, now)) {
                Store.update { d ->
                    val cur = d.active
                    if (cur != null && cur.phase == Phase.BREAK && cur.endsAt == a.endsAt)
                        d.copy(active = cur.copy(breakWarned = true)) else d
                }
                Notifier.alert(ctx, Store.data.value.prefs.breakTone, "Break ends in 1 minute",
                    when {
                        a.longBreak -> "The session finishes when the timer does."
                        a.cycle && a.nextRound -> "Round ${a.round + 1} of ${a.rounds} starts soon. Apps will close."
                        a.earlyBreak && a.resumeRemainingMs > 0 -> "Your session resumes with ${Core.dur(a.resumeRemainingMs)} left soon. Apps will close."
                        a.earlyBreak -> "A fresh ${a.focusMin} min focus block starts soon. Apps will close."
                        else -> "The session ends when the timer does."
                    })
                sync(ctx)   // move the backup alarm from the warning point to the break end
            }
            return
        }
        Store.update { d ->
            d.withRoutineDone(a, adv.log).copy(
                active = adv.active,
                sessions = adv.log?.let { (d.sessions + it).takeLast(2000) } ?: d.sessions,
                pendingRating = adv.log?.takeIf { it.focusMs >= 60_000 }?.id ?: d.pendingRating,
            )
        }
        val p = Store.data.value.prefs
        val next = adv.active
        when (adv.note) {
            Note.FOCUS_DONE -> Notifier.alert(ctx, if (p.quietFinish) "silent" else p.focusTone,
                if (a.cycle) "Round done — overtime" else "Focus complete",
                when {
                    a.cycle && a.round < a.rounds && a.breakMin > 0 ->
                        "Round ${a.round} of ${a.rounds} done. Still blocking — start your ${a.breakMin} min break when ready."
                    a.cycle && a.round < a.rounds ->
                        "Round ${a.round} of ${a.rounds} done. Still blocking — start round ${a.round + 1} when ready."
                    a.cycle && a.longBreakMin > 0 ->
                        "Last round done. Still blocking — start your ${a.longBreakMin} min long break when ready."
                    a.cycle -> "Last round done. Overtime is running — finish when you're ready."
                    a.breakMin > 0 -> "Overtime is running. Take your ${a.breakMin} min break or finish."
                    else -> "Overtime is running. Finish when you're ready."
                })
            Note.BREAK_DONE -> Notifier.alert(ctx, if (p.quietFinish) "silent" else p.breakTone, "Break's over",
                when {
                    next != null && a.cycle && a.nextRound ->
                        "Round ${next.round} of ${a.rounds} started. Apps blocked again."
                    next == null && a.longBreak -> "Cycle complete. Session logged."
                    next == null -> "Ready for another round?"
                    a.earlyBreak && next != null && next.phaseMs < a.focusMin * 60_000L ->
                        "Session resumed with ${Core.dur(next.phaseMs)} left. Apps blocked again."
                    a.earlyBreak -> "New ${a.focusMin} min focus block started. Apps blocked again."
                    else -> "Ready for another round?"
                })
        }
        sync(ctx)
    }

    private fun begin(ctx: Context, a: Active) {
        Store.update { it.copy(active = a) }
        sync(ctx)
    }

    fun sync(ctx: Context) {
        val a = active
        val sleepStart = Store.data.value.sleepStart
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (a == null && sleepStart <= 0) {
            ctx.stopService(Intent(ctx, FocusService::class.java))
            nm.cancel(Notifier.ID)
            nm.cancel(Notifier.SLEEP_ID)
            alarm(ctx, 0)
            Guard.reset()
            Widgets.refresh(ctx)
            return
        }
        runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, FocusService::class.java)) }
        alarm(ctx, a?.let { alarmAt(it) } ?: 0)
        Widgets.refresh(ctx)
    }

    /**
     * Next moment tick() must run even if the service is dead: the 1-minute break warning
     * point while it is still ahead, otherwise the phase end.
     */
    private fun alarmAt(a: Active): Long {
        val warnAt = a.endsAt - Core.BREAK_WARN_MS
        return if (a.phase == Phase.BREAK && !a.breakWarned && a.phaseMs > Core.BREAK_WARN_MS && warnAt > now())
            warnAt else a.endsAt
    }

    // Backup for when the service gets killed by battery managers (looking at you, MIUI).
    private fun alarm(ctx: Context, at: Long) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(ctx, 7, Intent(ctx, PhaseReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (at <= 0) am.cancel(pi) else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }
}

class FocusService : Service() {
    private val h = Handler(Looper.getMainLooper())
    private val loop = object : Runnable {
        override fun run() {
            Engine.tick(this@FocusService)
            val d = Store.data.value
            if (d.active == null && d.sleepStart <= 0) stopSelf() else h.postDelayed(this, 1000)
        }
    }

    // Detection runs off the UI thread: ~every 700 ms, read usage events and compare with the blocked list.
    private var thread: HandlerThread? = null
    private var wh: Handler? = null
    private val watch = object : Runnable {
        override fun run() {
            runCatching { Guard.poll(applicationContext) }
            if (Store.data.value.active != null) wh?.postDelayed(this, 700)
        }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val t = HandlerThread("hush-watch").also { it.start() }
        thread = t; wh = Handler(t.looper)
    }

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        val d = Store.data.value
        val a = d.active
        if (a == null && d.sleepStart <= 0) {
            ServiceCompat.startForeground(this, Notifier.ID, Notifier.idle(this), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return START_NOT_STICKY
        }
        // Focus session owns the foreground notification when both run; sleep gets its own.
        if (a != null) {
            ServiceCompat.startForeground(this, Notifier.ID, Notifier.session(this, a), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            if (d.sleepStart > 0) {
                getSystemService(NotificationManager::class.java).notify(Notifier.SLEEP_ID, Notifier.sleep(this, d.sleepStart))
            }
        } else {
            ServiceCompat.startForeground(this, Notifier.SLEEP_ID, Notifier.sleep(this, d.sleepStart), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        }
        h.removeCallbacks(loop); h.post(loop)
        wh?.removeCallbacks(watch); wh?.post(watch)
        return START_STICKY
    }

    override fun onDestroy() {
        h.removeCallbacks(loop)
        wh?.removeCallbacks(watch)
        thread?.quitSafely()
        Guard.reset()
        super.onDestroy()
    }
}

class PhaseReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent?) { Engine.tick(ctx) }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent?) {
        val d = Store.data.value
        if (d.active != null || d.sleepStart > 0) { Engine.tick(ctx); Engine.sync(ctx) }
        Widgets.refresh(ctx)   // widgets survive a reboot but need their first redraw
        QuoteAlarm.schedule(ctx)
    }
}
