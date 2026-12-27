package dev.heykal.hush
var fails = 0
fun check(name: String, ok: Boolean) { println((if (ok) "PASS " else "FAIL ") + name); if (!ok) fails++ }
fun main() {
    val m = 60_000L; val t0 = 1_000_000L
    val a = Core.focus("Deep work", "id1", 30, 10, t0)
    check("focus blocks", a.blocking && a.phase == Phase.FOCUS && a.endsAt == t0 + 30 * m)
    check("advance idempotent before end", Core.advance(a, t0 + 29 * m) == null)
    val adv = Core.advance(a, t0 + 41 * m)!!
    val o = adv.active!!
    check("focus->overtime note", adv.note == Note.FOCUS_DONE && o.phase == Phase.OVERTIME)
    check("overtime starts at planned end (catch-up after sleep)", o.phaseStart == t0 + 30 * m && o.focusMs == 30 * m)
    check("overtime still blocks, no end time", o.blocking && o.endsAt == 0L && Core.advance(o, t0 + 999 * m) == null)
    val b = Core.toBreak(o, t0 + 41 * m)!!
    check("break banks 11m overtime, unblocks", b.phase == Phase.BREAK && b.overtimeMs == 11 * m && !b.blocking && b.focusMs == 30 * m)
    check("no break when breakMin=0", Core.toBreak(Core.advance(Core.focus("x", null, 25, 0, t0), t0 + 26 * m)!!.active!!, t0 + 27 * m) == null)
    val end = Core.advance(b, t0 + 41 * m + 10 * m)!!
    check("break end finishes session + note", end.active == null && end.note == Note.BREAK_DONE && end.log != null)
    val log = end.log!!
    check("log totals focus 30 / over 11 / break 10", log.focusMs == 30 * m && log.overtimeMs == 11 * m && log.breakMs == 10 * m && !log.open)
    val early = Core.finish(a, t0 + 12 * m)
    check("ending early logs only time spent", early.focusMs == 12 * m && early.overtimeMs == 0L)
    val late = Core.finish(a, t0 + 99 * m)
    check("finish after planned end caps focus at plan", late.focusMs == 30 * m)
    val open = Core.open("Study", t0)
    check("open session blocks and never advances", open.blocking && Core.advance(open, t0 + 10_000 * m) == null)
    val ol = Core.finish(open, t0 + 95 * m)
    check("open session logs elapsed as focus, flagged open", ol.focusMs == 95 * m && ol.open)
    val ev = listOf(Core.Ev("a", 1, 0), Core.Ev("a", 2, 100), Core.Ev("b", 1, 150), Core.Ev("b", 16, 250), Core.Ev("c", 1, 300), Core.Ev("a", 1, 400))
    val f = Core.foregroundTimes(ev, 1000)
    check("usage: pair, screen-off closes open app, still-open runs to end", f["a"] == 100L + 600L && f["b"] == 100L && f["c"] == 700L)
    check("usage: duplicate resume ignored", Core.foregroundTimes(listOf(Core.Ev("a",1,0),Core.Ev("a",1,50),Core.Ev("a",2,100)), 500)["a"] == 100L)
    check("clock formats", Core.clock(65_000) == "01:05" && Core.clock(3_725_000) == "1:02:05" && Core.clock(-5) == "00:00")
    check("dur formats", Core.dur(0) == "0m" && Core.dur(30_000) == "<1m" && Core.dur(5 * m) == "5m" && Core.dur(125 * m) == "2h 05m")
    // ---- apps screen -------------------------------------------------------
    val A = { p: String, l: String -> AppInfo(p, l) }
    val apps = listOf(A("ig", "Instagram"), A("yt", "YouTube"), A("mail", "Gmail"), A("cam", "Camera"), A("tt", "TikTok"), A("clock", "Clock"))
    val use = mapOf("yt" to 90 * m, "ig" to 30 * m, "cam" to 5 * m, "tt" to 0L)
    val names = { l: List<AppInfo> -> l.joinToString(",") { it.pkg } }
    check("nothing selected: most used first, ties A-Z", names(Core.orderApps(apps, emptySet(), use, "")) == "yt,ig,cam,clock,mail,tt")
    check("selecting moves app into top group instantly", names(Core.orderApps(apps, setOf("cam"), use, "")) == "cam,yt,ig,clock,mail,tt")
    check("selected group is A-Z and stable regardless of usage", names(Core.orderApps(apps, setOf("yt", "cam", "ig"), use, "")) == "cam,ig,yt,clock,mail,tt")
    check("deselecting drops it back by usage", names(Core.orderApps(apps, setOf("ig"), use, "")) == "ig,yt,cam,clock,mail,tt" && names(Core.orderApps(apps, emptySet(), use, "")) == "yt,ig,cam,clock,mail,tt")
    check("search: filter, case-insensitive", names(Core.orderApps(apps, emptySet(), use, "  c ")) == "cam,clock")
    check("search: selected still lead the results", names(Core.orderApps(apps, setOf("clock"), use, "c")) == "clock,cam")
    check("no usage access: falls back to A-Z", names(Core.orderApps(apps, emptySet(), emptyMap(), "")) == "cam,clock,mail,ig,tt,yt")
    check("empty/blank list is safe", Core.orderApps(emptyList(), setOf("x"), use, "z").isEmpty())
    val installed = listOf("com.instagram.android", "com.whatsapp", "com.google.android.youtube", "com.some.game", "com.discord", "com.android.camera")
    check("suspects: only installed ones", Core.suspectsToAdd(installed, emptySet()) == setOf("com.instagram.android", "com.whatsapp", "com.google.android.youtube", "com.discord"))
    check("suspects: skips already selected (additive)", Core.suspectsToAdd(installed, setOf("com.whatsapp", "com.some.game")) == setOf("com.instagram.android", "com.google.android.youtube", "com.discord"))
    check("suspects: none installed -> nothing", Core.suspectsToAdd(listOf("com.some.game"), emptySet()).isEmpty())
    val sel = setOf("com.some.game", "com.whatsapp")
    check("applying suspects keeps existing selection", (sel + Core.suspectsToAdd(installed, sel)).containsAll(sel))
    val wanted = listOf("instagram", "tiktok", "twitter", "facebook", "youtube", "snapchat", "reddit", "whatsapp", "telegram", "orca", "pinterest", "netflix", "twitch", "discord")
    check("all 14 requested apps covered", wanted.all { w -> Core.USUAL_SUSPECTS.any { it.contains(w) || (w == "tiktok" && it.contains("musically")) || (w == "twitter" && it.contains("twitter")) } })
    check("usage line", Core.usageLine(0) == "not opened today" && Core.usageLine(80 * m) == "1h 20m today" && Core.usageLine(30_000) == "<1m today" && Core.usageLine(12 * m) == "12m today")
    check("heavy at exactly 1h, not before", Core.isHeavy(60 * m) && !Core.isHeavy(60 * m - 1) && Core.isHeavy(200 * m))
    // ---- engine: foreground watcher ----------------------------------------
    val blocked = setOf("ig")
    fun hit(w: Core.Watcher, evs: List<Core.Ev>): Boolean { val o = w.feed(evs); return w.fg in blocked && w.fg in o }
    val w = Core.Watcher(0)
    check("watcher: seed finds app already in front", run { w.feed(listOf(Core.Ev("home", 1, 10), Core.Ev("home", 2, 20), Core.Ev("ig", 1, 25))); w.fg == "ig" })
    check("watcher: re-feeding the same window yields nothing new", w.feed(listOf(Core.Ev("home", 2, 20), Core.Ev("ig", 1, 25))).isEmpty() && w.fg == "ig")
    check("watcher: blocked app opening is detected", run { val x = Core.Watcher(0); x.feed(listOf(Core.Ev("home", 1, 5))); hit(x, listOf(Core.Ev("home", 2, 100), Core.Ev("ig", 1, 101))) })
    check("watcher: opening a normal app is not a hit", run { val x = Core.Watcher(0); !hit(x, listOf(Core.Ev("mail", 1, 100))) })
    check("watcher: blocked app opened then left in same batch is not a hit", run { val x = Core.Watcher(0); !hit(x, listOf(Core.Ev("ig", 1, 100), Core.Ev("ig", 2, 150), Core.Ev("home", 1, 151))) })
    check("watcher: pause of an app that is not in front is ignored", run { val x = Core.Watcher(0); x.feed(listOf(Core.Ev("a", 1, 1), Core.Ev("b", 1, 2), Core.Ev("a", 2, 3))); x.fg == "b" })
    check("watcher: screen off clears foreground", run { val x = Core.Watcher(0); x.feed(listOf(Core.Ev("ig", 1, 1), Core.Ev("android", 16, 2))); x.fg == null })
    check("watcher: reopening after leaving is a fresh hit", run {
        val x = Core.Watcher(0); x.feed(listOf(Core.Ev("ig", 1, 1)))
        x.feed(listOf(Core.Ev("ig", 2, 50), Core.Ev("home", 1, 51)))
        hit(x, listOf(Core.Ev("home", 2, 90), Core.Ev("ig", 1, 91))) })
    check("watcher: same-millisecond events split across polls are not lost or doubled", run {
        val x = Core.Watcher(0)
        val first = x.feed(listOf(Core.Ev("a", 1, 100)))
        val second = x.feed(listOf(Core.Ev("a", 1, 100), Core.Ev("ig", 1, 100)))   // next poll re-reads t=100 and sees one new event
        first == listOf("a") && second == listOf("ig") && x.fg == "ig" })
    check("watcher: query cursor advances", run { val x = Core.Watcher(0); x.feed(listOf(Core.Ev("a", 1, 777))); x.from == 777L })
    // ---- streak ---------------------------------------------------------------
    val d0 = java.time.LocalDate.of(2026, 12, 22)
    fun days(vararg back: Int) = back.map { d0.minusDays(it.toLong()) }.toSet()
    check("streak: none", Core.streak(emptySet(), emptySet(), d0) == 0)
    check("streak: today + 2 previous days", Core.streak(days(0, 1, 2), emptySet(), d0) == 3)
    check("streak: today not done yet keeps yesterday's chain alive", Core.streak(days(1, 2, 3, 4), emptySet(), d0) == 4)
    check("streak: a gap ends the chain", Core.streak(days(0, 1, 3, 4), emptySet(), d0) == 2)
    check("streak: yesterday missed and today missed = 0", Core.streak(days(2, 3), emptySet(), d0) == 0)
    check("streak: crosses month and year boundary", Core.streak(setOf(java.time.LocalDate.of(2026,1,1), java.time.LocalDate.of(2025,12,31), java.time.LocalDate.of(2025,12,30)), emptySet(), java.time.LocalDate.of(2026,1,1)) == 3)
    check("week: oldest first, today last", Core.week(days(0, 1, 3), d0) == listOf(false, false, false, true, false, true, true))
    check("streak state: done wins", Core.streakState(true, 23) == StreakState.DONE)
    check("streak state: pending until 18:00", Core.streakState(false, 17) == StreakState.PENDING && Core.streakState(false, 0) == StreakState.PENDING)
    check("streak state: at risk from 18:00", Core.streakState(false, 18) == StreakState.AT_RISK && Core.streakState(false, 23) == StreakState.AT_RISK)
    // ---- early break ------------------------------------------------------------
    val f45 = Core.focus("Deep work", "id1", 45, 7, t0)
    val eb = Core.earlyBreak(f45, t0 + 30 * m, 5)!!
    check("early break: 30 banked, 7m break, unblocked", eb.phase == Phase.BREAK && eb.earlyBreak && eb.focusMs == 30 * m && eb.phaseMs == 7 * m && !eb.blocking)
    check("early break: no transition before break ends", Core.advance(eb, t0 + 36 * m) == null)
    val nb = Core.advance(eb, t0 + 37 * m)!!
    check("early break end: fresh 45m block, re-locks, note", nb.active!!.phase == Phase.FOCUS && nb.active!!.phaseMs == 45 * m &&
        nb.active!!.phaseStart == t0 + 37 * m && nb.active!!.blocking && nb.note == Note.BREAK_DONE && nb.log == null)
    check("early break time banked in breakMs", nb.active!!.breakMs == 7 * m && nb.active!!.focusMs == 30 * m)
    val eb2 = Core.earlyBreak(nb.active!!, t0 + 37 * m + 45 * m, 5)!!
    check("second early break accumulates focus", eb2.focusMs == 75 * m)
    val sk = Core.skipBreak(eb, t0 + 33 * m)!!
    check("skip early break: block starts now, 3m break banked", sk.phase == Phase.FOCUS && sk.phaseStart == t0 + 33 * m && sk.breakMs == 3 * m && !sk.earlyBreak)
    check("early break only from focus", Core.earlyBreak(eb, t0 + 31 * m, 5) == null && Core.earlyBreak(open, t0 + m, 5) == null)
    check("early break falls back when breakMin=0", Core.earlyBreak(Core.focus("x", null, 45, 0, t0), t0 + 30 * m, 9)!!.phaseMs == 9 * m &&
        Core.earlyBreak(Core.focus("x", null, 45, 0, t0), t0 + 30 * m, 0)!!.phaseMs == 5 * m)
    val fin = Core.finish(nb.active!!, t0 + 37 * m + 10 * m)
    check("finish in second block logs both blocks + break", fin.focusMs == 40 * m && fin.breakMs == 7 * m)
    val finBreak = Core.finish(eb, t0 + 34 * m)
    check("finish during early break logs banked focus + break taken", finBreak.focusMs == 30 * m && finBreak.breakMs == 4 * m)
    // ---- streak restore -----------------------------------------------------------
    check("restore: alive streak has no gap", Core.restoreGap(days(1, 2, 3), d0).isEmpty())
    check("restore: one missed day", Core.restoreGap(days(2, 3, 4), d0) == listOf(d0.minusDays(1)))
    check("restore: two missed days", Core.restoreGap(days(3, 4), d0).toSet() == days(1, 2))
    check("restore: today done, yesterday missed still restorable", Core.restoreGap(days(0, 2, 3), d0) == listOf(d0.minusDays(1)))
    check("restore: nothing to reconnect to", Core.restoreGap(emptySet(), d0).isEmpty() && Core.restoreGap(days(40, 41), d0).isEmpty())
    check("restore: quota is 4 per calendar month", Core.restoresLeft(emptyList(), d0) == 4 &&
        Core.restoresLeft(listOf(d0, d0.minusDays(3), d0.minusDays(20)), d0) == 1 &&
        Core.restoresLeft(listOf(d0.minusMonths(1), d0.minusMonths(1)), d0) == 4 &&
        Core.restoresLeft(List(6) { d0 }, d0) == 0)
    check("freeze: bridges but does not count (4 real + 1 frozen = 4, not 5)",
        Core.streak(days(0, 2, 3, 4), days(1), d0) == 4)
    check("freeze: today not done, frozen yesterday bridges to 3 real",
        Core.streak(days(2, 3, 4), days(1), d0) == 3)
    check("freeze: two frozen days add nothing", Core.streak(days(0, 3), days(1, 2), d0) == 2)
    check("freeze: frozen alone is no streak", Core.streak(emptySet(), days(0, 1), d0) == 0)
    // ---- sleep awake prompt -------------------------------------------------------
    val bed = t0
    check("sleep: no prompt in the first 10 minutes", !Core.awakePromptDue(bed, bed + 9 * m, bed + m, 0))
    check("sleep: brief check of the time is not awake", !Core.awakePromptDue(bed, bed + 60 * m, bed + 59 * m, 0))
    check("sleep: 90s of use after grace asks", Core.awakePromptDue(bed, bed + 60 * m, bed + 60 * m - 90_000, 0))
    check("sleep: idle phone never asks", !Core.awakePromptDue(bed, bed + 300 * m, 0, 0))
    check("sleep: cooldown after still-sleeping", !Core.awakePromptDue(bed, bed + 80 * m, bed + 70 * m, bed + 60 * m) &&
        Core.awakePromptDue(bed, bed + 91 * m, bed + 80 * m, bed + 60 * m))
    check("sleep: not tracking, no prompt", !Core.awakePromptDue(0, bed + 300 * m, bed, 0))
    check("sleep: forgotten tracking caps at 16h", !Core.sleepTooLong(bed, bed + 15 * 60 * m) && Core.sleepTooLong(bed, bed + 16 * 60 * m))
    println(if (fails == 0) "ALL PASSED" else "$fails FAILED"); if (fails > 0) System.exit(1)
}
