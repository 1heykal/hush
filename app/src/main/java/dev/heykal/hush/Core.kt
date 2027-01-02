package dev.heykal.hush

import java.util.UUID

/** Pure logic: no Android imports, so it can be unit-tested on a plain JVM. */

class AppInfo(val pkg: String, val label: String)

enum class Phase { FOCUS, OVERTIME, BREAK, BREAK_OVERTIME, OPEN }
enum class Note { FOCUS_DONE, BREAK_DONE }
/** Early break: resume the same block with its remaining time, or start a fresh full block. */
enum class EarlyBreakMode { RESUME, START_OVER }
enum class StreakState { DONE, PENDING, AT_RISK }

data class Active(
    val phase: Phase,
    val taskId: String?,
    val title: String,
    val startedAt: Long,
    val phaseStart: Long,
    val phaseMs: Long,          // planned length of this phase; 0 = counts up (OPEN, OVERTIME; BREAK_OVERTIME is legacy)
    val breakMin: Int,
    val focusMs: Long = 0,      // focus time banked from finished blocks
    val overtimeMs: Long = 0,   // overtime banked from finished overtime stretches
    val blocks: Int = 0,        // blocked launch attempts during this session
    val focusMin: Int = 0,      // planned focus block length; a fresh block of this size follows an early break
    val earlyBreak: Boolean = false, // current BREAK returns to a new focus block instead of ending the session
    val breakMs: Long = 0,      // break time banked from finished early breaks
    val rounds: Int = 0,        // cycle mode: total focus rounds, 0 = plain session
    val round: Int = 1,         // cycle mode: current round, 1-based
    val longBreakMin: Int = 0,  // cycle mode: break after the last round, then the session ends
    val nextRound: Boolean = false, // cycle: a finished round awaits its break, or current break precedes round+1
    val longBreak: Boolean = false, // cycle: final round done; its long break is pending or current
    val breakWarned: Boolean = false, // 1-minute warning already fired for the current BREAK
    val routineId: String? = null,    // set when started from a routine: finishing marks its task done for today
    val resumeRemainingMs: Long = 0,  // early break in RESUME mode: focus time left to resume after the break; 0 = fresh block
    val paused: Boolean = false,      // timer frozen by the user (going out, something came up); apps open
    val pausedPhase: Phase? = null,   // phase to restore on resume; phase itself is left untouched while paused
    val pausedRemainingMs: Long = 0,  // frozen clock: time left in a countdown phase, elapsed in overtime
    val pausedAt: Long = 0,           // when it was paused; paused time counts as neither focus nor break
    val breakKilled: Boolean = false, // paused during BREAK: break is over (elapsed banked); resume runs the next step
) {
    val blocking: Boolean get() = !paused && phase != Phase.BREAK && phase != Phase.BREAK_OVERTIME
    val endsAt: Long get() = if (!paused && phaseMs > 0) phaseStart + phaseMs else 0L
    val cycle: Boolean get() = rounds > 0
}

data class SessionLog(
    val id: String, val title: String, val start: Long, val end: Long,
    val focusMs: Long, val overtimeMs: Long, val breakMs: Long, val blocks: Int, val open: Boolean,
    val rating: Int = 0,        // focus rating: 0 unrated, 1 struggled, 2 okay, 3 deep
)

data class Advance(val active: Active?, val log: SessionLog?, val note: Note)

object Core {
    fun focus(title: String, taskId: String?, minutes: Int, breakMin: Int, now: Long, routineId: String? = null) =
        Active(Phase.FOCUS, taskId, title, now, now, minutes * 60_000L, breakMin, focusMin = minutes, routineId = routineId)

    fun open(title: String, now: Long) = Active(Phase.OPEN, null, title, now, now, 0, 0)

    /** Pomodoro cycle: focus overtime waits for the user to start the break; breaks end on time. */
    fun cycle(title: String, taskId: String?, minutes: Int, breakMin: Int, rounds: Int, longBreakMin: Int, now: Long, routineId: String? = null) =
        Active(
            Phase.FOCUS, taskId, title, now, now, minutes * 60_000L, breakMin, focusMin = minutes,
            rounds = rounds.coerceIn(2, 8), round = 1, longBreakMin = longBreakMin.coerceAtLeast(0),
            routineId = routineId,
        )

    /** Timer-driven transitions. Idempotent: returns null when nothing is due (or paused). */
    fun advance(a: Active, now: Long): Advance? {
        if (a.paused) return null
        val end = a.phaseStart + a.phaseMs
        return when {
            // Every focus block (plain or cycle round) rolls into overtime and keeps
            // blocking. A cycle round waits there until the user starts the break
            // (or the next round / finish when that break is zero-length).
            a.phase == Phase.FOCUS && now >= end -> Advance(
                a.copy(
                    phase = Phase.OVERTIME, phaseStart = end, phaseMs = 0,
                    focusMs = a.focusMs + a.phaseMs, resumeRemainingMs = 0,
                    nextRound = a.cycle && a.round < a.rounds,
                    longBreak = a.cycle && a.round >= a.rounds,
                ),
                null, Note.FOCUS_DONE,
            )
            // Cycle breaks have no overtime: a round break rolls straight into the
            // next round and re-locks; the long break finishes the session. This
            // also covers a legacy cycle break persisted with earlyBreak=true.
            a.cycle && a.phase == Phase.BREAK && a.nextRound && a.round < a.rounds && a.focusMin > 0 && now >= end -> Advance(
                a.copy(
                    phase = Phase.FOCUS, phaseStart = end, phaseMs = a.focusMin * 60_000L,
                    round = a.round + 1, earlyBreak = false, nextRound = false, longBreak = false,
                    breakWarned = false, breakMs = a.breakMs + a.phaseMs, resumeRemainingMs = 0,
                ),
                null, Note.BREAK_DONE,
            )
            a.cycle && a.phase == Phase.BREAK && a.longBreak && now >= end ->
                Advance(null, finish(a, end), Note.BREAK_DONE)
            // Persisted break overtime from before this change migrates at once:
            // into the next round, or finishing after the long break. The extra
            // break time taken banks as break time.
            a.phase == Phase.BREAK_OVERTIME && a.cycle && a.nextRound && a.round < a.rounds && a.focusMin > 0 -> Advance(
                a.copy(
                    phase = Phase.FOCUS, phaseStart = now, phaseMs = a.focusMin * 60_000L,
                    round = a.round + 1, earlyBreak = false, nextRound = false, longBreak = false,
                    breakWarned = false,
                    breakMs = a.breakMs + (now - a.phaseStart).coerceAtLeast(0), resumeRemainingMs = 0,
                ),
                null, Note.BREAK_DONE,
            )
            a.phase == Phase.BREAK_OVERTIME -> Advance(null, finish(a, now), Note.BREAK_DONE)
            // An early break rolls straight back into focus (same round in a cycle)
            // and re-locks: the remaining time in RESUME mode, else a fresh full block.
            a.phase == Phase.BREAK && a.earlyBreak && a.focusMin > 0 && now >= end -> Advance(
                a.copy(
                    phase = Phase.FOCUS, phaseStart = end,
                    phaseMs = if (a.resumeRemainingMs > 0) a.resumeRemainingMs else a.focusMin * 60_000L,
                    earlyBreak = false, breakMs = a.breakMs + a.phaseMs, resumeRemainingMs = 0,
                    nextRound = false, longBreak = false,
                ),
                null, Note.BREAK_DONE,
            )
            a.phase == Phase.BREAK && now >= end -> Advance(null, finish(a, end), Note.BREAK_DONE)
            else -> null
        }
    }

    /**
     * Start the break waiting after overtime. Plain sessions get their final break;
     * a cycle round gets the round break, the last round the long break. Returns
     * null when that break is zero-length (start the next round / finish instead).
     */
    fun toBreak(a: Active, now: Long): Active? {
        if (a.paused || a.phase != Phase.OVERTIME) return null
        val len = when {
            !a.cycle -> a.breakMin
            a.round < a.rounds -> a.breakMin
            else -> a.longBreakMin
        }
        if (len <= 0) return null
        return a.copy(
            phase = Phase.BREAK, phaseStart = now, phaseMs = len * 60_000L,
            earlyBreak = false, breakWarned = false, resumeRemainingMs = 0,
            nextRound = a.cycle && a.round < a.rounds,
            longBreak = a.cycle && a.round >= a.rounds,
            overtimeMs = a.overtimeMs + (now - a.phaseStart).coerceAtLeast(0),
        )
    }

    /**
     * Start the next cycle round by hand: from focus overtime when the round break
     * is zero-length, or by cutting a round break short. (A break that runs out
     * starts the next round itself in advance().)
     * Focus overtime banks as overtime; break time taken banks as break time.
     */
    fun startNextRound(a: Active, now: Long): Active? {
        if (a.paused || !a.cycle || a.round >= a.rounds || a.focusMin <= 0) return null
        val spent = (now - a.phaseStart).coerceAtLeast(0)
        val banked = when (a.phase) {
            Phase.OVERTIME -> if (a.breakMin > 0) return null
                else a.copy(overtimeMs = a.overtimeMs + spent)
            Phase.BREAK -> if (!a.nextRound) return null
                else a.copy(breakMs = a.breakMs + minOf(spent, a.phaseMs))
            else -> return null
        }
        return banked.copy(
            phase = Phase.FOCUS, phaseStart = now, phaseMs = a.focusMin * 60_000L,
            round = a.round + 1, earlyBreak = false, nextRound = false, longBreak = false,
            breakWarned = false, resumeRemainingMs = 0,
        )
    }

    /**
     * Break taken mid-block (30 of 45): elapsed minutes count as focused and apps unlock
     * for the break length. Then advance() either resumes this block with its remaining
     * 15 minutes ([EarlyBreakMode.RESUME]) or starts a fresh full block
     * ([EarlyBreakMode.START_OVER], the original behavior and the default here).
     * Same round either way in a cycle. Break length is the session's breakMin, falling
     * back to the default, then 5, so it works even with breaks set to 0.
     */
    fun earlyBreak(a: Active, now: Long, fallbackBreakMin: Int, mode: EarlyBreakMode = EarlyBreakMode.START_OVER): Active? {
        if (a.paused || a.phase != Phase.FOCUS) return null
        val len = when {
            a.breakMin > 0 -> a.breakMin
            fallbackBreakMin > 0 -> fallbackBreakMin
            else -> 5
        }
        val spent = (now - a.phaseStart).coerceIn(0, a.phaseMs)
        val remaining = a.phaseMs - spent
        // Nothing left to resume: the block is done and overtime owns the transition.
        if (mode == EarlyBreakMode.RESUME && remaining <= 0) return null
        return a.copy(
            phase = Phase.BREAK, phaseStart = now, phaseMs = len * 60_000L, earlyBreak = true, breakWarned = false,
            nextRound = false, longBreak = false,
            resumeRemainingMs = if (mode == EarlyBreakMode.RESUME) remaining else 0,
            focusMs = a.focusMs + spent,
            focusMin = if (a.focusMin > 0) a.focusMin else (a.phaseMs / 60_000L).toInt(),
        )
    }

    /** Cut an early break short: bank the break time taken and return to focus now (remaining time if resuming, else fresh). */
    fun skipBreak(a: Active, now: Long): Active? {
        if (a.paused || a.phase != Phase.BREAK || !a.earlyBreak || a.nextRound || a.longBreak || a.focusMin <= 0) return null
        val spent = (now - a.phaseStart).coerceIn(0, a.phaseMs)
        return a.copy(
            phase = Phase.FOCUS, phaseStart = now,
            phaseMs = if (a.resumeRemainingMs > 0) a.resumeRemainingMs else a.focusMin * 60_000L,
            earlyBreak = false, breakMs = a.breakMs + spent, resumeRemainingMs = 0,
            nextRound = false, longBreak = false,
        )
    }

    const val BREAK_WARN_MS = 60_000L

    /**
     * The 1-minute warning is due: in a break longer than a minute, not yet warned for
     * this break, and the end is within the next minute (but not already past it — that
     * is advance()'s job). Fires late-but-once if the process was dead at the crossing.
     */
    fun breakWarningDue(a: Active, now: Long): Boolean =
        !a.paused && a.phase == Phase.BREAK && !a.breakWarned && a.phaseMs > BREAK_WARN_MS &&
            a.endsAt - now in 1..BREAK_WARN_MS

    /**
     * Freeze the session where it stands (going out, something came up): the clock
     * stops, apps open, and the paused stretch counts as neither focus nor break.
     * Focus stores the time left, overtime its elapsed time; resume restores both.
     * Pausing during a BREAK kills the break instead: the break time taken banks,
     * and the flags already on the session (nextRound / earlyBreak / longBreak)
     * remember what resume does next. OPEN already waits for the user.
     */
    fun pause(a: Active, now: Long): Active? {
        if (a.paused) return null
        return when (a.phase) {
            Phase.FOCUS -> a.copy(
                paused = true, pausedPhase = a.phase, pausedAt = now,
                pausedRemainingMs = (a.phaseStart + a.phaseMs - now).coerceIn(0, a.phaseMs),
            )
            Phase.OVERTIME -> a.copy(
                paused = true, pausedPhase = a.phase, pausedAt = now,
                pausedRemainingMs = (now - a.phaseStart).coerceAtLeast(0),
            )
            Phase.BREAK -> a.copy(
                paused = true, pausedPhase = a.phase, pausedAt = now, pausedRemainingMs = 0,
                breakKilled = true,
                breakMs = a.breakMs + (now - a.phaseStart).coerceIn(0, a.phaseMs),
            )
            else -> null
        }
    }

    /** Paused after a killed break whose next step is ending the session (long / final break). */
    fun resumeFinishes(a: Active): Boolean =
        a.paused && (a.pausedPhase ?: a.phase) == Phase.BREAK &&
            !(a.cycle && a.nextRound && a.round < a.rounds && a.focusMin > 0) &&
            !(a.earlyBreak && a.focusMin > 0)

    /**
     * Unfreeze. Focus/overtime restart with exactly the time they had when paused,
     * by shifting phaseStart so the usual banking math is unchanged (a focus block
     * paused at zero lands in its end transition on the next advance()).
     * A killed break does not come back: resume starts the next cycle round, or
     * returns to focus honoring the early-break resume/start-over choice. When the
     * break was the long/final one this returns null and [resumeFinishes] is true:
     * the caller finishes and logs the session instead.
     */
    fun resume(a: Active, now: Long): Active? {
        if (!a.paused) return null
        val phase = a.pausedPhase ?: a.phase
        if (phase == Phase.BREAK) {
            // A break frozen by an older build has breakKilled=false and its elapsed
            // time not yet banked; bank it now so the totals stay honest.
            val base = if (a.breakKilled) a else a.copy(
                breakMs = a.breakMs + (a.phaseMs - a.pausedRemainingMs).coerceIn(0, a.phaseMs),
            )
            val cleared = base.copy(
                phase = Phase.FOCUS, phaseStart = now, earlyBreak = false,
                nextRound = false, longBreak = false, breakWarned = false,
                resumeRemainingMs = 0, paused = false, pausedPhase = null,
                pausedRemainingMs = 0, pausedAt = 0, breakKilled = false,
            )
            return when {
                a.cycle && a.nextRound && a.round < a.rounds && a.focusMin > 0 ->
                    cleared.copy(round = a.round + 1, phaseMs = a.focusMin * 60_000L)
                a.earlyBreak && a.focusMin > 0 -> cleared.copy(
                    phaseMs = if (a.resumeRemainingMs > 0) a.resumeRemainingMs else a.focusMin * 60_000L,
                )
                else -> null   // long / final break: resume finishes the session
            }
        }
        val start = when (phase) {
            Phase.FOCUS -> now - (a.phaseMs - a.pausedRemainingMs).coerceAtLeast(0)
            else -> now - a.pausedRemainingMs.coerceAtLeast(0)   // overtime counts up from where it froze
        }
        return a.copy(
            phase = phase, phaseStart = start,
            paused = false, pausedPhase = null, pausedRemainingMs = 0, pausedAt = 0, breakKilled = false,
        )
    }

    fun finish(a: Active, now: Long): SessionLog {
        val spent = (now - a.phaseStart).coerceAtLeast(0)
        var focus = a.focusMs; var over = a.overtimeMs; var brk = a.breakMs
        if (a.paused) {
            // Only the pre-pause part of the phase counts; the paused stretch is nothing.
            // A killed break already banked its elapsed time at pause, so it adds no more.
            when (a.pausedPhase ?: a.phase) {
                Phase.FOCUS -> focus += (a.phaseMs - a.pausedRemainingMs).coerceIn(0, a.phaseMs)
                Phase.BREAK -> if (!a.breakKilled) brk += (a.phaseMs - a.pausedRemainingMs).coerceIn(0, a.phaseMs)
                Phase.OVERTIME -> over += a.pausedRemainingMs.coerceAtLeast(0)
                Phase.BREAK_OVERTIME -> brk += a.pausedRemainingMs.coerceAtLeast(0)
                Phase.OPEN -> focus = a.pausedRemainingMs.coerceAtLeast(0)
            }
        } else when (a.phase) {
            Phase.FOCUS -> focus += minOf(spent, a.phaseMs)
            Phase.OPEN -> focus = spent
            Phase.OVERTIME -> over += spent
            Phase.BREAK -> brk += minOf(spent, a.phaseMs)
            Phase.BREAK_OVERTIME -> brk += spent   // legacy phase; planned break was banked on entry
        }
        return SessionLog(UUID.randomUUID().toString(), a.title, a.startedAt, now, focus, over, brk, a.blocks, a.phase == Phase.OPEN)
    }

    // ---- usage aggregation -------------------------------------------------

    /** type 1 = foreground, 2 = background, 16 = screen off (UsageEvents.Event constants). */
    data class Ev(val pkg: String, val type: Int, val t: Long)

    fun foregroundTimes(events: List<Ev>, end: Long): Map<String, Long> {
        val open = HashMap<String, Long>()
        val out = HashMap<String, Long>()
        for (e in events) when (e.type) {
            1 -> if (!open.containsKey(e.pkg)) open[e.pkg] = e.t
            2 -> open.remove(e.pkg)?.let { out[e.pkg] = (out[e.pkg] ?: 0L) + (e.t - it).coerceAtLeast(0) }
            16 -> { for ((p, s) in open) out[p] = (out[p] ?: 0L) + (e.t - s).coerceAtLeast(0); open.clear() }
        }
        for ((p, s) in open) out[p] = (out[p] ?: 0L) + (end - s).coerceAtLeast(0)
        return out
    }

    /**
     * Polling-friendly foreground tracker. Feed it whatever queryEvents(w.from, now) returns, every poll.
     * Overlapping windows are fine: events already seen are skipped. Tracks which app is in front (fg) and
     * returns the packages that just came to the foreground (type 1) in this batch, in order.
     */
    class Watcher(start: Long) {
        var fg: String? = null; private set
        var from: Long = start; private set
        private val atFrom = HashSet<String>()

        fun feed(events: List<Ev>): List<String> {
            val opened = ArrayList<String>()
            var top = from
            val seen = HashSet<String>()
            for (e in events) {
                val key = "${e.pkg}|${e.type}"
                if (e.t < from || (e.t == from && key in atFrom)) continue
                when (e.type) {
                    1 -> { fg = e.pkg; opened.add(e.pkg) }
                    2 -> if (fg == e.pkg) fg = null
                    16 -> fg = null
                }
                if (e.t > top) { top = e.t; seen.clear() }
                if (e.t == top) seen.add(key)
            }
            if (top > from) { from = top; atFrom.clear() }
            atFrom.addAll(seen)
            return opened
        }
    }

    // ---- streak ---------------------------------------------------------------

    /**
     * A day counts if it has at least one logged session. Today may still be open: an unfinished
     * today doesn't break the chain. Frozen (restored) days bridge the chain like a Duolingo
     * freeze but never add to the count: 4 real days + 1 frozen = a 4 day streak, not 5.
     */
    fun streak(real: Set<java.time.LocalDate>, frozen: Set<java.time.LocalDate>, today: java.time.LocalDate): Int {
        var day = today
        if (day !in real && day !in frozen) day = day.minusDays(1)
        var n = 0
        while (day in real || day in frozen) {
            if (day in real) n++
            day = day.minusDays(1)
        }
        return n
    }

    /** Last seven days, oldest first, today last. */
    fun week(have: Set<java.time.LocalDate>, today: java.time.LocalDate): List<Boolean> =
        (6 downTo 0).map { today.minusDays(it.toLong()) in have }

    const val RESTORES_PER_MONTH = 4

    /** Restores left this calendar month; each restored day spends one, counted in the month it is used. */
    fun restoresLeft(usedOn: List<java.time.LocalDate>, today: java.time.LocalDate): Int =
        (RESTORES_PER_MONTH - usedOn.count { it.year == today.year && it.month == today.month }).coerceAtLeast(0)

    /**
     * The missed days a restore would fill: the consecutive gap ending yesterday, but only when
     * there is a real streak on the other side of it (within 31 days). Empty when yesterday was
     * done (streak alive) or there is nothing to reconnect to.
     */
    fun restoreGap(have: Set<java.time.LocalDate>, today: java.time.LocalDate): List<java.time.LocalDate> {
        var day = today.minusDays(1)
        if (day in have) return emptyList()
        val gap = ArrayList<java.time.LocalDate>()
        while (day !in have && gap.size < 31) { gap.add(day); day = day.minusDays(1) }
        return if (day in have) gap else emptyList()
    }

    // ---- sleep ------------------------------------------------------------------

    const val SLEEP_GRACE_MS = 10 * 60_000L        // no prompt right after starting: he's putting the phone down
    const val SLEEP_ACTIVE_MS = 90_000L            // screen on + unlocked this long = probably awake
    const val SLEEP_PROMPT_COOLDOWN_MS = 30 * 60_000L
    const val SLEEP_MAX_MS = 16 * 60 * 60_000L     // forgotten tracking auto-stops here

    /**
     * Should we ask "are you awake?" — sleep tracking is on, past the grace period, the phone
     * has been actively used (screen on, unlocked) for [SLEEP_ACTIVE_MS] straight, and the
     * last prompt was at least a cooldown ago. [activeSince] is when the current stretch of
     * activity began, 0 when the phone is idle.
     */
    fun awakePromptDue(sleepStart: Long, now: Long, activeSince: Long, lastPromptAt: Long): Boolean =
        sleepStart > 0 && now - sleepStart >= SLEEP_GRACE_MS &&
            activeSince > 0 && now - activeSince >= SLEEP_ACTIVE_MS &&
            now - lastPromptAt >= SLEEP_PROMPT_COOLDOWN_MS

    fun sleepTooLong(sleepStart: Long, now: Long): Boolean =
        sleepStart > 0 && now - sleepStart >= SLEEP_MAX_MS

    /** Nothing logged by 18:00 counts as "at risk". */
    fun streakState(doneToday: Boolean, hour: Int): StreakState = when {
        doneToday -> StreakState.DONE
        hour >= 18 -> StreakState.AT_RISK
        else -> StreakState.PENDING
    }

    // ---- apps screen ---------------------------------------------------------

    /** The usual time-sinks (including common regional/lite variants). Matched against what is installed. */
    val USUAL_SUSPECTS: Set<String> = setOf(
        "com.instagram.android", "com.instagram.lite",
        "com.zhiliaoapp.musically", "com.ss.android.ugc.trill",             // TikTok
        "com.twitter.android", "com.twitter.android.lite",                  // X
        "com.facebook.katana", "com.facebook.lite",
        "com.google.android.youtube",
        "com.snapchat.android",
        "com.reddit.frontpage",
        "com.whatsapp", "com.whatsapp.w4b",
        "org.telegram.messenger", "org.telegram.messenger.web",
        "com.facebook.orca", "com.facebook.mlite",                          // Messenger
        "com.pinterest",
        "com.netflix.mediaclient",
        "tv.twitch.android.app",
        "com.discord",
    )

    /** Quick-add categories for the Apps screen (09): label to packages, matched against installed. */
    val SUSPECT_CATEGORIES: List<Pair<String, Set<String>>> = listOf(
        "Social" to setOf(
            "com.instagram.android", "com.instagram.lite", "com.facebook.katana", "com.facebook.lite",
            "com.twitter.android", "com.twitter.android.lite", "com.snapchat.android",
            "com.reddit.frontpage", "com.pinterest",
        ),
        "Video" to setOf(
            "com.google.android.youtube", "com.zhiliaoapp.musically", "com.ss.android.ugc.trill",
            "com.netflix.mediaclient", "tv.twitch.android.app",
        ),
        "Messaging" to setOf(
            "com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger", "org.telegram.messenger.web",
            "com.facebook.orca", "com.facebook.mlite", "com.discord",
        ),
        "Games" to setOf(
            "com.supercell.clashofclans", "com.supercell.clashroyale", "com.king.candycrushsaga",
            "com.roblox.client", "com.mojang.minecraftpe", "com.tencent.ig", "com.dts.freefireth",
            "com.activision.callofduty.shooter", "com.epicgames.fortnite", "com.miHoYo.GenshinImpact",
        ),
    )

    /** Usual suspects that are installed and not selected yet. Always additive: never touches the current selection. */
    fun suspectsToAdd(installed: Collection<String>, blocked: Set<String>): Set<String> =
        installed.filterTo(HashSet()) { it in USUAL_SUSPECTS && it !in blocked }

    /**
     * Selected apps first (A-Z, so the group doesn't shuffle while you tap), then everything else by today's
     * usage, most used first (A-Z as the tie-break). The search filter applies before grouping, so selected
     * apps also lead the search results. Pure function of its inputs: selecting an app re-groups instantly.
     */
    fun orderApps(apps: List<AppInfo>, blocked: Set<String>, usage: Map<String, Long>, query: String): List<AppInfo> {
        val q = query.trim()
        val shown = if (q.isEmpty()) apps else apps.filter { it.label.contains(q, ignoreCase = true) }
        val (sel, rest) = shown.partition { it.pkg in blocked }
        return sel.sortedBy { it.label.lowercase() } +
            rest.sortedWith(compareByDescending<AppInfo> { usage[it.pkg] ?: 0L }.thenBy { it.label.lowercase() })
    }

    const val HEAVY_MS = 3_600_000L
    fun usageLine(ms: Long): String = if (ms <= 0) "not opened today" else "${dur(ms)} today"
    fun isHeavy(ms: Long): Boolean = ms >= HEAVY_MS

    // ---- insights: heatmap + focus quality -----------------------------------

    /** Heatmap intensity from focused minutes that day: 0 none .. 4 deep day. */
    fun heatLevel(focusMin: Long): Int = when {
        focusMin <= 0 -> 0
        focusMin < 25 -> 1
        focusMin < 60 -> 2
        focusMin < 120 -> 3
        else -> 4
    }

    /**
     * Best 2-hour focus window from rated sessions: (startHour, deepPercent), or null
     * until at least 5 sessions are rated. Windows are [h, h+2) for h in 0..22 step 2;
     * ties break toward more samples, then earlier.
     */
    fun bestFocusWindow(samples: List<Pair<Int, Int>>): Pair<Int, Int>? {
        val rated = samples.filter { it.second in 1..3 }
        if (rated.size < 5) return null
        var best: Triple<Int, Int, Int>? = null   // startHour, deepPct, count
        for (h in 0..22 step 2) {
            val inWin = rated.filter { it.first in h until h + 2 }
            if (inWin.size < 3) continue
            val pct = inWin.count { it.second == 3 } * 100 / inWin.size
            val cur = best
            if (cur == null || pct > cur.second || (pct == cur.second && inWin.size > cur.third))
                best = Triple(h, pct, inWin.size)
        }
        return best?.let { it.first to it.second }
    }

    /** Share of rated sessions marked deep, percent; null when nothing is rated. */
    fun deepPercent(ratings: List<Int>): Int? {
        val rated = ratings.filter { it in 1..3 }
        return if (rated.isEmpty()) null else rated.count { it == 3 } * 100 / rated.size
    }

    // ---- insights: weekly / monthly dashboard --------------------------------

    enum class StatsPeriod { WEEK, MONTH }

    /** One chart column: a day in WEEK, a Mon–Sun slice of the month in MONTH. */
    data class StatsBucket(
        val start: java.time.LocalDate, val end: java.time.LocalDate,
        val focusedMs: Long, val screenMs: Long, val sleepMs: Long = 0L,
    )

    data class TaskStat(val title: String, val focusedMs: Long, val sessions: Int)

    /**
     * Aggregates for a calendar week (Mon–Sun) or month: the current one when
     * the offset passed to [periodStats] is 0, an earlier one when negative (never a
     * future period). The current period counts up to [elapsedEnd] (today), so
     * future days chart as empty, never as data; a past period is fully elapsed.
     * [prevFocusedMs] is the matching slice of the period before it — for the
     * current period the same elapsed slice (last week Mon–same weekday, last
     * month 1st–same day), for a past period the whole previous period — so
     * [deltaPct] always compares like with like. Null when that slice had no
     * focus to compare against.
     */
    data class PeriodStats(
        val period: StatsPeriod,
        val start: java.time.LocalDate, val end: java.time.LocalDate, val elapsedEnd: java.time.LocalDate,
        val focusedMs: Long,          // focus + overtime
        val breakMs: Long,
        val sessions: Int,
        val activeDays: Int,          // days with any focused time
        val avgPerActiveDayMs: Long,
        val bestDay: java.time.LocalDate?, val bestDayMs: Long,
        val deepPct: Int?,            // null until a session in the period is rated
        val resisted: Int,            // blocked-app hits (blocksByDay)
        val buckets: List<StatsBucket>,
        val topTasks: List<TaskStat>, // top 5 by focused time
        val prevFocusedMs: Long,
        val deltaPct: Int?,
    )

    fun periodStats(
        sessions: List<SessionLog>,
        blocksByDay: Map<String, Int>,
        screenByDay: Map<java.time.LocalDate, Long>,
        period: StatsPeriod,
        today: java.time.LocalDate,
        zone: java.time.ZoneId,
        offset: Int = 0,
        sleepByDay: Map<java.time.LocalDate, Long> = emptyMap(),
    ): PeriodStats {
        val off = offset.coerceAtMost(0).toLong()
        val start: java.time.LocalDate
        val end: java.time.LocalDate
        val elapsedEnd: java.time.LocalDate
        val prevStart: java.time.LocalDate
        val prevEnd: java.time.LocalDate
        when (period) {
            StatsPeriod.WEEK -> {
                start = today.minusDays((today.dayOfWeek.value - 1).toLong()).plusWeeks(off)
                end = start.plusDays(6)
                elapsedEnd = if (off == 0L) today else end
                prevStart = start.minusDays(7)
                prevEnd = prevStart.plusDays((elapsedEnd.toEpochDay() - start.toEpochDay()))
            }
            StatsPeriod.MONTH -> {
                start = today.withDayOfMonth(1).plusMonths(off)
                end = start.plusMonths(1).minusDays(1)
                elapsedEnd = if (off == 0L) today else end
                prevStart = start.minusMonths(1)
                val prevLen = prevStart.lengthOfMonth()
                prevEnd = if (off == 0L) prevStart.plusDays(minOf(today.dayOfMonth, prevLen) - 1L)
                    else prevStart.plusDays(prevLen - 1L)
            }
        }
        fun dayOf(s: SessionLog) = java.time.Instant.ofEpochMilli(s.start).atZone(zone).toLocalDate()
        val cur = sessions.filter { dayOf(it) in start..elapsedEnd }
        val prevFocused = sessions.filter { dayOf(it) in prevStart..prevEnd }
            .sumOf { it.focusMs + it.overtimeMs }

        val byDay = HashMap<java.time.LocalDate, Long>()
        for (s in cur) {
            val d = dayOf(s)
            byDay[d] = (byDay[d] ?: 0L) + s.focusMs + s.overtimeMs
        }
        val focused = byDay.values.sum()
        val activeDays = byDay.values.count { it > 0 }
        val best = byDay.entries.filter { it.value > 0 }
            .sortedWith(compareByDescending<Map.Entry<java.time.LocalDate, Long>> { it.value }.thenBy { it.key })
            .firstOrNull()

        // Chart columns: 7 days for a week; Mon–Sun slices (5–6) for a month, so
        // every column stays wide enough to carry its value labels.
        val ranges = ArrayList<Pair<java.time.LocalDate, java.time.LocalDate>>()
        if (period == StatsPeriod.WEEK) {
            for (i in 0..6) ranges.add(start.plusDays(i.toLong()) to start.plusDays(i.toLong()))
        } else {
            var b = start
            while (!b.isAfter(end)) {
                val bEnd = minOf(b.plusDays((7 - b.dayOfWeek.value).toLong()), end)
                ranges.add(b to bEnd)
                b = bEnd.plusDays(1)
            }
        }
        val buckets = ranges.map { (bs, be) ->
            var f = 0L; var sc = 0L; var sl = 0L; var d = bs
            while (!d.isAfter(be)) {
                if (!d.isAfter(elapsedEnd)) {
                    f += byDay[d] ?: 0L; sc += screenByDay[d] ?: 0L; sl += sleepByDay[d] ?: 0L
                }
                d = d.plusDays(1)
            }
            StatsBucket(bs, be, f, sc, sl)
        }

        val topTasks = cur.groupBy { it.title.trim().ifBlank { "Untitled" }.lowercase() }
            .map { (_, v) ->
                TaskStat(
                    v.first().title.trim().ifBlank { "Untitled" },
                    v.sumOf { it.focusMs + it.overtimeMs }, v.size,
                )
            }
            .filter { it.focusedMs > 0 }
            .sortedWith(compareByDescending<TaskStat> { it.focusedMs }.thenByDescending { it.sessions }.thenBy { it.title.lowercase() })
            .take(5)

        var resisted = 0
        var d = start
        while (!d.isAfter(elapsedEnd)) { resisted += blocksByDay[d.toString()] ?: 0; d = d.plusDays(1) }

        return PeriodStats(
            period = period, start = start, end = end, elapsedEnd = elapsedEnd,
            focusedMs = focused,
            breakMs = cur.sumOf { it.breakMs },
            sessions = cur.size,
            activeDays = activeDays,
            avgPerActiveDayMs = if (activeDays > 0) focused / activeDays else 0L,
            bestDay = best?.key, bestDayMs = best?.value ?: 0L,
            deepPct = deepPercent(cur.map { it.rating }),
            resisted = resisted,
            buckets = buckets,
            topTasks = topTasks,
            prevFocusedMs = prevFocused,
            deltaPct = if (prevFocused > 0)
                Math.round((focused - prevFocused) * 100.0 / prevFocused).toInt() else null,
        )
    }

    // ---- routines: weekday schedule ------------------------------------------

    /** Weekdays are ISO: 1 = Monday .. 7 = Sunday. A routine defaults to all seven. */
    val ALL_DAYS: Set<Int> = (1..7).toSet()
    val WEEKDAYS: Set<Int> = (1..5).toSet()
    val WEEKEND: Set<Int> = setOf(6, 7)
    private val DAY_NAMES = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

    fun routineOnDay(days: Set<Int>, weekday: Int): Boolean = weekday in 1..7 && weekday in days

    /**
     * Short schedule label: "Every day", "Weekdays", "Weekend", a wrap-around range
     * for one unbroken stretch ("Sat–Thu"), otherwise the days listed ("Mon, Wed, Fri").
     */
    fun routineDaysLabel(days: Set<Int>): String {
        val d = days.filter { it in 1..7 }.toSet()
        return when {
            d.isEmpty() -> "No days"
            d == ALL_DAYS -> "Every day"
            d == WEEKDAYS -> "Weekdays"
            d == WEEKEND -> "Weekend"
            else -> {
                // One circular stretch: a start whose previous day is off, covering all of d.
                val start = d.firstOrNull { s ->
                    (if (s == 1) 7 else s - 1) !in d &&
                        (0 until d.size).all { ((s - 1 + it) % 7) + 1 in d }
                }
                if (start != null && d.size >= 2) {
                    val end = ((start - 1 + d.size - 1) % 7) + 1
                    "${DAY_NAMES[start - 1]}–${DAY_NAMES[end - 1]}"
                } else d.sorted().joinToString(", ") { DAY_NAMES[it - 1] }
            }
        }
    }

    // ---- formatting --------------------------------------------------------

    fun clock(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%02d:%02d".format(m, sec)
    }

    fun dur(ms: Long): String {
        val m = (ms / 60_000).coerceAtLeast(0)
        return when {
            m >= 60 -> "%dh %02dm".format(m / 60, m % 60)
            ms in 1..59_999 -> "<1m"
            else -> "${m}m"
        }
    }
}
