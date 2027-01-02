package dev.heykal.hush

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.Executors

data class Task(
    val id: String, val title: String, val focusMin: Int, val breakMin: Int, val updatedAt: Long,
    val rounds: Int = 0,        // Pomodoro cycles: total rounds, 0 = plain preset
    val longBreakMin: Int = 15, // cycle long break after the last round
)
data class Prefs(
    val theme: Int = 0,                 // mode: 0 system, 1 light, 2 dark
    val style: Int = 0,                 // style axis, independent of mode (0 Classic .. 10 Ocean)
    val icon: Int = 0,                  // launcher icon choice (0 Classic .. 5 Candy)
    val focusTone: String = "glass",
    val breakTone: String = "chime",
    val defaultFocus: Int = 30,
    val defaultBreak: Int = 5,
    val graphMode: Int = 0,             // week graph: 0 grouped bars, 1 lines
    val graphRange: Int = 0,            // 0 last 7 days, 1 last 30 days
    val draftOpen: Boolean = false,     // Today setup survives tab switches, started or not
    val draftMinutes: Int = 0,          // 0 = not set yet, use defaultFocus
    val draftBreak: Int = -1,           // -1 = not set yet, use defaultBreak
    val draftTaskId: String? = null,
    val draftCycle: Boolean = false,    // Today setup: Pomodoro cycle mode
    val draftRounds: Int = 4,           // cycle rounds, 2..8
    val draftLongBreak: Int = 15,       // cycle long break minutes
    val statsPeriod: Int = 0,           // Insights dashboard: 0 week, 1 month
    val quietFinish: Boolean = false,   // session options: skip the tone when a session ends
    // Welcome shown once on a truly fresh install (Codec.fresh sets false).
    // Default true so existing installs/backups without the field never see it.
    val welcomed: Boolean = true,
)
/**
 * A routine: an ordered set of tasks (with their cycles) scheduled on [days]
 * (ISO weekdays, 1 = Mon .. 7 = Sun; all seven by default, so different routines
 * can own different days and some days have none). Done marks belong to one day
 * only — [doneDate] is that epoch day; any other day reads as all unchecked,
 * so the routine renews itself every scheduled morning with no reset job.
 */
data class Routine(
    val id: String, val name: String, val taskIds: List<String> = emptyList(),
    val doneDate: Long = 0, val doneTaskIds: List<String> = emptyList(),
    val days: Set<Int> = Core.ALL_DAYS,
) {
    fun scheduledOn(date: LocalDate): Boolean = Core.routineOnDay(days, date.dayOfWeek.value)

    fun doneOn(epochDay: Long): Set<String> =
        if (doneDate == epochDay) doneTaskIds.toSet() else emptySet()

    fun markDone(taskId: String, epochDay: Long): Routine =
        copy(doneDate = epochDay, doneTaskIds = (doneOn(epochDay) + taskId).toList())

    fun toggleDone(taskId: String, epochDay: Long): Routine {
        val cur = doneOn(epochDay)
        return copy(doneDate = epochDay, doneTaskIds = (if (taskId in cur) cur - taskId else cur + taskId).toList())
    }
}

/** Mark on a done item: none, liked, or loved (mutually exclusive). */
object SavedMark {
    const val NONE = "none"
    const val LIKED = "liked"
    const val LOVED = "loved"
    fun clean(v: String?): String = when (v?.trim()?.lowercase()) {
        LIKED -> LIKED; LOVED -> LOVED; else -> NONE
    }
}

/** Wire encoding in the saved item's "status" field. New values:
 *  "saved" | "done" | "done:liked" | "done:loved". The short-lived
 *  liked/loved-as-lists values decode too: "later" -> saved,
 *  "liked" -> done+liked, "loved" -> done+loved. Missing/unknown -> saved. */
object SavedState {
    fun encode(done: Boolean, mark: String): String = when {
        !done -> "saved"
        SavedMark.clean(mark) == SavedMark.NONE -> "done"
        else -> "done:" + SavedMark.clean(mark)
    }
    fun decode(v: String?): Pair<Boolean, String> = when (v?.trim()?.lowercase()) {
        "done" -> true to SavedMark.NONE
        "done:liked", "liked" -> true to SavedMark.LIKED
        "done:loved", "loved" -> true to SavedMark.LOVED
        else -> false to SavedMark.NONE
    }
}

/** A pick that was shown in Today's Picks. shownAt = first time it appeared. */
data class PickHistoryItem(val kind: String, val title: String, val why: String, val url: String, val shownAt: Long)

const val PICK_HISTORY_CAP = 500

/** Record shown picks: deduped by URL (first-shown date kept), newest first, capped. */
fun List<PickHistoryItem>.withShown(shown: List<PickHistoryItem>): List<PickHistoryItem> {
    val known = mapTo(HashSet()) { it.url }
    val fresh = shown.filter { it.url.isNotBlank() && known.add(it.url) }
    if (fresh.isEmpty()) return this
    return (fresh + this).take(PICK_HISTORY_CAP)
}

data class SavedItem(
    val kind: String, val title: String, val why: String, val url: String, val at: Long,
    val done: Boolean = false,               // false = Saved (not consumed yet), true = Done
    val mark: String = SavedMark.NONE,       // liked/loved; only meaningful when done
) {
    val cleanMark: String get() = if (done) SavedMark.clean(mark) else SavedMark.NONE
    fun withState(done: Boolean, mark: String): SavedItem =
        copy(done = done, mark = if (done) SavedMark.clean(mark) else SavedMark.NONE)
}
// Parked distraction. image is a bare filename under filesDir/jots/ (see JotImages);
// the file itself is NOT in the JSON backup, only this name travels with it.
data class Jot(val id: String, val text: String, val at: Long, val done: Boolean = false, val image: String? = null)
data class DayStat(val screenMs: Long, val top: Map<String, Long>)
data class SleepLog(val start: Long, val end: Long) {
    val ms: Long get() = (end - start).coerceAtLeast(0)
}

data class Data(
    val accountId: String? = null,      // null = local only. Set when sign-in is added.
    val deviceId: String,
    val prefs: Prefs = Prefs(),
    val blocked: Set<String> = emptySet(),
    val tasks: List<Task> = emptyList(),
    val sessions: List<SessionLog> = emptyList(),
    val days: Map<String, DayStat> = emptyMap(),
    val blocksByDay: Map<String, Int> = emptyMap(),
    val active: Active? = null,
    val restoredDays: Set<String> = emptySet(),   // missed days filled by a streak restore; count for the streak
    val restoreUsedOn: List<String> = emptyList(), // one entry per restored day, dated when spent (4/month quota)
    val sleeps: List<SleepLog> = emptyList(),
    val sleepStart: Long = 0,           // running sleep tracking since this epoch ms, 0 = not tracking
    val sleepPromptAt: Long = 0,        // last "are you awake?" prompt, for the 30 min cooldown
    val saved: List<SavedItem> = emptyList(),  // bookmarks (Saved/Done, liked/loved marks), untouched by suggestions file changes
    val pickHistory: List<PickHistoryItem> = emptyList(),  // every pick ever shown, newest first
    val jots: List<Jot> = emptyList(),          // parked distractions, checked off after the session
    val pendingRating: String? = null,          // session id awaiting a Struggled/Okay/Deep rating
    val routines: List<Routine> = emptyList(),  // daily routines of tasks; renew every morning
)

/** Sleep counts toward the morning you wake up on: last night shows on today. */
fun Data.sleepMsOn(date: LocalDate): Long {
    val zone = java.time.ZoneId.systemDefault()
    return sleeps.filter { java.time.Instant.ofEpochMilli(it.end).atZone(zone).toLocalDate() == date }.sumOf { it.ms }
}

/** Real session days: these are the only days that add to the streak count. */
fun Data.sessionDays(): Set<LocalDate> {
    val zone = java.time.ZoneId.systemDefault()
    return sessions.mapTo(HashSet()) { java.time.Instant.ofEpochMilli(it.start).atZone(zone).toLocalDate() }
}

/** Frozen days from streak restores: they bridge the chain but never count. */
fun Data.frozenDays(): Set<LocalDate> =
    restoredDays.mapNotNullTo(HashSet()) { runCatching { LocalDate.parse(it) }.getOrNull() }

/** Real + frozen, for finding the missed gap a restore would fill. */
fun Data.streakDays(): Set<LocalDate> = sessionDays() + frozenDays()

fun today(): String = LocalDate.now().toString()

object Codec {
    const val SCHEMA = 1

    fun fresh() = Data(
        deviceId = UUID.randomUUID().toString(),
        prefs = Prefs(welcomed = false),
        tasks = listOf(
            Task(UUID.randomUUID().toString(), "Deep work", 50, 10, System.currentTimeMillis()),
            Task(UUID.randomUUID().toString(), "Quick focus", 25, 5, System.currentTimeMillis()),
        ),
    )

    fun toJson(d: Data, withActive: Boolean): JSONObject {
        val o = JSONObject()
        o.put("schema", SCHEMA)
        o.put("app", "hush")
        o.put("exportedAt", System.currentTimeMillis())
        o.put("account", d.accountId?.let { JSONObject().put("id", it) } ?: JSONObject.NULL)
        o.put("deviceId", d.deviceId)
        o.put("prefs", JSONObject()
            .put("theme", d.prefs.theme).put("style", d.prefs.style).put("wild", d.prefs.style == 1).put("icon", d.prefs.icon).put("focusTone", d.prefs.focusTone).put("breakTone", d.prefs.breakTone)
            .put("defaultFocus", d.prefs.defaultFocus).put("defaultBreak", d.prefs.defaultBreak)
            .put("graphMode", d.prefs.graphMode).put("graphRange", d.prefs.graphRange)
            .put("draftOpen", d.prefs.draftOpen).put("draftMinutes", d.prefs.draftMinutes)
            .put("draftBreak", d.prefs.draftBreak).put("draftTaskId", d.prefs.draftTaskId ?: JSONObject.NULL)
            .put("draftCycle", d.prefs.draftCycle).put("draftRounds", d.prefs.draftRounds)
            .put("draftLongBreak", d.prefs.draftLongBreak)
            .put("statsPeriod", d.prefs.statsPeriod).put("quietFinish", d.prefs.quietFinish).put("welcomed", d.prefs.welcomed))
        o.put("blocked", JSONArray(d.blocked.toList()))
        o.put("tasks", JSONArray().also { a -> d.tasks.forEach { a.put(JSONObject()
            .put("id", it.id).put("title", it.title).put("focusMin", it.focusMin)
            .put("breakMin", it.breakMin).put("updatedAt", it.updatedAt)
            .put("rounds", it.rounds).put("longBreakMin", it.longBreakMin)) } })
        o.put("sessions", JSONArray().also { a -> d.sessions.forEach { a.put(JSONObject()
            .put("id", it.id).put("title", it.title).put("start", it.start).put("end", it.end)
            .put("focusMs", it.focusMs).put("overtimeMs", it.overtimeMs).put("breakMs", it.breakMs)
            .put("blocks", it.blocks).put("open", it.open).put("rating", it.rating)) } })
        o.put("days", JSONObject().also { m -> d.days.forEach { (k, v) -> m.put(k, JSONObject()
            .put("screenMs", v.screenMs)
            .put("top", JSONObject().also { t -> v.top.forEach { (p, ms) -> t.put(p, ms) } })) } })
        o.put("blocksByDay", JSONObject().also { m -> d.blocksByDay.forEach { (k, v) -> m.put(k, v) } })
        o.put("restoredDays", JSONArray(d.restoredDays.toList()))
        o.put("restoreUsedOn", JSONArray(d.restoreUsedOn))
        o.put("sleeps", JSONArray().also { a -> d.sleeps.forEach { a.put(JSONObject().put("start", it.start).put("end", it.end)) } })
        o.put("sleepStart", d.sleepStart).put("sleepPromptAt", d.sleepPromptAt)
        o.put("saved", JSONArray().also { a -> d.saved.forEach { a.put(JSONObject()
            .put("kind", it.kind).put("title", it.title).put("why", it.why).put("url", it.url).put("at", it.at)
            .put("status", SavedState.encode(it.done, it.mark))) } })
        o.put("pickHistory", JSONArray().also { a -> d.pickHistory.forEach { a.put(JSONObject()
            .put("kind", it.kind).put("title", it.title).put("why", it.why).put("url", it.url)
            .put("shownAt", it.shownAt)) } })
        o.put("jots", JSONArray().also { a -> d.jots.forEach { a.put(JSONObject()
            .put("id", it.id).put("text", it.text).put("at", it.at).put("done", it.done)
            .put("image", it.image ?: JSONObject.NULL)) } })
        o.put("pendingRating", d.pendingRating ?: JSONObject.NULL)
        o.put("routines", JSONArray().also { a -> d.routines.forEach { a.put(JSONObject()
            .put("id", it.id).put("name", it.name).put("taskIds", JSONArray(it.taskIds))
            .put("doneDate", it.doneDate).put("doneTaskIds", JSONArray(it.doneTaskIds))
            .put("days", JSONArray(it.days.filter { d -> d in 1..7 }.sorted()))) } })
        if (withActive && d.active != null) {
            val a = d.active
            o.put("active", JSONObject()
                .put("phase", a.phase.name).put("taskId", a.taskId ?: JSONObject.NULL).put("title", a.title)
                .put("startedAt", a.startedAt).put("phaseStart", a.phaseStart).put("phaseMs", a.phaseMs)
                .put("breakMin", a.breakMin).put("focusMs", a.focusMs).put("overtimeMs", a.overtimeMs)
                .put("blocks", a.blocks).put("focusMin", a.focusMin).put("earlyBreak", a.earlyBreak)
                .put("breakMs", a.breakMs).put("rounds", a.rounds).put("round", a.round)
                .put("longBreakMin", a.longBreakMin).put("nextRound", a.nextRound).put("longBreak", a.longBreak)
                .put("breakWarned", a.breakWarned).put("routineId", a.routineId ?: JSONObject.NULL)
                .put("resumeRemainingMs", a.resumeRemainingMs)
                .put("paused", a.paused).put("pausedPhase", a.pausedPhase?.name ?: JSONObject.NULL)
                .put("pausedRemainingMs", a.pausedRemainingMs).put("pausedAt", a.pausedAt)
                .put("breakKilled", a.breakKilled))
        }
        return o
    }

    private inline fun JSONArray?.each(f: (JSONObject) -> Unit) {
        if (this == null) return
        for (i in 0 until length()) optJSONObject(i)?.let(f)
    }

    fun fromJson(o: JSONObject, fallbackDevice: String = UUID.randomUUID().toString()): Data {
        val p = o.optJSONObject("prefs")
        val d0 = Prefs()
        val prefs = if (p == null) d0 else Prefs(
            p.optInt("theme", d0.theme).let { if (it == 3) 1 else it },
            if (p.has("style")) p.optInt("style", 0).coerceIn(0, 11)
            else if (p.optBoolean("wild", p.optInt("theme", 0) == 3)) 1 else 0,
            p.optInt("icon", 0).coerceIn(0, 11),
            p.optString("focusTone", d0.focusTone), p.optString("breakTone", d0.breakTone),
            p.optInt("defaultFocus", d0.defaultFocus), p.optInt("defaultBreak", d0.defaultBreak),
            p.optInt("graphMode", d0.graphMode), p.optInt("graphRange", d0.graphRange),
            p.optBoolean("draftOpen", d0.draftOpen), p.optInt("draftMinutes", d0.draftMinutes),
            p.optInt("draftBreak", d0.draftBreak),
            if (p.isNull("draftTaskId")) null else p.optString("draftTaskId").ifBlank { null },
            p.optBoolean("draftCycle", d0.draftCycle),
            p.optInt("draftRounds", d0.draftRounds).coerceIn(2, 8),
            p.optInt("draftLongBreak", d0.draftLongBreak).coerceIn(0, 120),
            // Optional: saves from before the dashboard have no such field (week).
            p.optInt("statsPeriod", d0.statsPeriod).coerceIn(0, 1),
            p.optBoolean("quietFinish", d0.quietFinish),
            // Missing in older saves/backups -> already welcomed (see Prefs).
            if (p.has("welcomed")) p.optBoolean("welcomed", true) else true,
        )
        val blocked = HashSet<String>()
        o.optJSONArray("blocked")?.let { a -> for (i in 0 until a.length()) blocked.add(a.getString(i)) }
        val tasks = ArrayList<Task>()
        o.optJSONArray("tasks").each { tasks.add(Task(it.getString("id"), it.getString("title"), it.optInt("focusMin", 30), it.optInt("breakMin", 5), it.optLong("updatedAt"),
            it.optInt("rounds", 0).let { r -> if (r <= 0) 0 else r.coerceIn(2, 8) },
            it.optInt("longBreakMin", 15).coerceIn(0, 120))) }
        val sessions = ArrayList<SessionLog>()
        o.optJSONArray("sessions").each { sessions.add(SessionLog(it.getString("id"), it.optString("title"), it.optLong("start"), it.optLong("end"), it.optLong("focusMs"), it.optLong("overtimeMs"), it.optLong("breakMs"), it.optInt("blocks"), it.optBoolean("open"), it.optInt("rating", 0).coerceIn(0, 3))) }
        val days = HashMap<String, DayStat>()
        o.optJSONObject("days")?.let { m -> m.keys().forEach { k ->
            val v = m.getJSONObject(k)
            val top = HashMap<String, Long>()
            v.optJSONObject("top")?.let { t -> t.keys().forEach { pk -> top[pk] = t.optLong(pk) } }
            days[k] = DayStat(v.optLong("screenMs"), top)
        } }
        val bbd = HashMap<String, Int>()
        o.optJSONObject("blocksByDay")?.let { m -> m.keys().forEach { k -> bbd[k] = m.optInt(k) } }
        val active = o.optJSONObject("active")?.let {
            Active(Phase.valueOf(it.getString("phase")), if (it.isNull("taskId")) null else it.getString("taskId"),
                it.optString("title"), it.getLong("startedAt"), it.getLong("phaseStart"), it.getLong("phaseMs"),
                it.optInt("breakMin"), it.optLong("focusMs"), it.optLong("overtimeMs"), it.optInt("blocks"),
                it.optInt("focusMin"), it.optBoolean("earlyBreak"), it.optLong("breakMs"),
                it.optInt("rounds", 0), it.optInt("round", 1).coerceAtLeast(1), it.optInt("longBreakMin", 0),
                it.optBoolean("nextRound"), it.optBoolean("longBreak"), it.optBoolean("breakWarned"),
                if (it.isNull("routineId")) null else it.optString("routineId").ifBlank { null },
                // Optional: saves from before the resume choice have no such field (0 = fresh block).
                resumeRemainingMs = it.optLong("resumeRemainingMs", 0).coerceAtLeast(0),
                // Optional: saves from before pause have none of these (not paused).
                paused = it.optBoolean("paused", false),
                pausedPhase = if (it.isNull("pausedPhase")) null
                    else runCatching { Phase.valueOf(it.optString("pausedPhase")) }.getOrNull(),
                pausedRemainingMs = it.optLong("pausedRemainingMs", 0).coerceAtLeast(0),
                pausedAt = it.optLong("pausedAt", 0),
                // Optional: older saves froze the break instead of killing it.
                breakKilled = it.optBoolean("breakKilled", false))
        }
        val restored = HashSet<String>()
        o.optJSONArray("restoredDays")?.let { a -> for (i in 0 until a.length()) restored.add(a.getString(i)) }
        val restoreUsed = ArrayList<String>()
        o.optJSONArray("restoreUsedOn")?.let { a -> for (i in 0 until a.length()) restoreUsed.add(a.getString(i)) }
        val acc = o.optJSONObject("account")?.optString("id")
        val sleeps = ArrayList<SleepLog>()
        o.optJSONArray("sleeps")?.let { a ->
            for (i in 0 until a.length()) a.getJSONObject(i).let { sleeps.add(SleepLog(it.getLong("start"), it.getLong("end"))) }
        }
        val saved = ArrayList<SavedItem>()
        o.optJSONArray("saved").each {
            // Optional: saves/backups from before marks have no status -> Saved.
            val (done, mark) = SavedState.decode(it.optString("status"))
            saved.add(SavedItem(it.optString("kind"), it.optString("title"), it.optString("why"), it.optString("url"), it.optLong("at"), done, mark))
        }
        // Optional: saves/backups from before picks history have no list.
        val pickHistory = ArrayList<PickHistoryItem>()
        o.optJSONArray("pickHistory").each {
            pickHistory.add(PickHistoryItem(it.optString("kind"), it.optString("title"),
                it.optString("why"), it.optString("url"), it.optLong("shownAt")))
        }
        val jots = ArrayList<Jot>()
        o.optJSONArray("jots").each { jots.add(Jot(it.optString("id").ifBlank { UUID.randomUUID().toString() }, it.optString("text"), it.optLong("at"), it.optBoolean("done"),
            // Optional (older saves/backups have no image). Basename only: a
            // restored backup must never point outside filesDir/jots/.
            if (it.isNull("image")) null else File(it.optString("image")).name.ifBlank { null })) }
        val routines = ArrayList<Routine>()
        o.optJSONArray("routines").each { r ->
            fun ids(key: String): List<String> {
                val a = r.optJSONArray(key) ?: return emptyList()
                return (0 until a.length()).mapNotNull { a.optString(it).ifBlank { null } }
            }
            // Missing "days" (older saves/backups) means every day; an explicit
            // array is taken as-is, filtered to real weekdays.
            val days = r.optJSONArray("days")?.let { a ->
                (0 until a.length()).map { a.optInt(it) }.filter { it in 1..7 }.toSet()
            } ?: Core.ALL_DAYS
            routines.add(Routine(
                r.optString("id").ifBlank { UUID.randomUUID().toString() }, r.optString("name"),
                ids("taskIds").distinct(), r.optLong("doneDate", 0), ids("doneTaskIds"), days,
            ))
        }
        return Data(
            acc, o.optString("deviceId", fallbackDevice), prefs, blocked, tasks, sessions, days, bbd, active,
            restored, restoreUsed, sleeps, o.optLong("sleepStart", 0), o.optLong("sleepPromptAt", 0), saved,
            pickHistory.distinctBy { it.url }.take(PICK_HISTORY_CAP),
            jots, if (o.isNull("pendingRating")) null else o.optString("pendingRating").ifBlank { null },
            routines,
        )
    }
}


/**
 * Jot image files: copied into filesDir/jots/ so a jot keeps its picture even if
 * the original leaves the gallery. Only the filename is stored on the Jot (and in
 * the JSON backup); the image bytes are not backed up.
 */
object JotImages {
    fun dir(ctx: Context): File = File(ctx.filesDir, "jots").apply { mkdirs() }

    /** Filename is always reduced to its basename, never a path. */
    fun file(ctx: Context, name: String): File = File(dir(ctx), File(name).name)

    fun delete(ctx: Context, name: String?) {
        if (!name.isNullOrBlank()) runCatching { file(ctx, name).delete() }
    }

    private fun extFor(mime: String?): String = when (mime?.lowercase()) {
        "image/png" -> "png"; "image/webp" -> "webp"; "image/gif" -> "gif"
        "image/heic" -> "heic"; "image/heif" -> "heif"; "image/bmp" -> "bmp"
        else -> "jpg"
    }

    fun mimeFor(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "png" -> "image/png"; "webp" -> "image/webp"; "gif" -> "image/gif"
        "heic" -> "image/heic"; "heif" -> "image/heif"; "bmp" -> "image/bmp"
        else -> "image/jpeg"
    }

    /** Copy a picked image into jot storage. Returns the stored filename, or null. Blocking: call off the main thread. */
    fun importUri(ctx: Context, uri: android.net.Uri): String? {
        val mime = runCatching { ctx.contentResolver.getType(uri) }.getOrNull()
        if (mime != null && !mime.startsWith("image/")) return null
        val name = "jot_${UUID.randomUUID()}.${extFor(mime)}"
        val out = file(ctx, name)
        val ok = runCatching {
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                out.outputStream().use { input.copyTo(it) }
            } != null && out.length() > 0
        }.getOrDefault(false)
        if (!ok) { runCatching { out.delete() }; return null }
        return name
    }

    /** Empty file for the camera to write into via FileProvider (files-path "jots"). */
    fun newCapture(ctx: Context): File = file(ctx, "jot_${UUID.randomUUID()}.jpg")

    /** Copy the stored image into Pictures/Hush in the gallery. Blocking: call off the main thread. */
    fun saveToGallery(ctx: Context, name: String): Boolean {
        val src = file(ctx, name)
        if (!src.exists() || src.length() == 0L) return false
        val display = "hush-${src.name}"
        return runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                val values = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, display)
                    put(android.provider.MediaStore.Images.Media.MIME_TYPE, mimeFor(name))
                    put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Hush")
                    put(android.provider.MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = ctx.contentResolver.insert(
                    android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
                val written = ctx.contentResolver.openOutputStream(uri)?.use { out ->
                    src.inputStream().use { it.copyTo(out) }; true
                } ?: false
                if (!written) { ctx.contentResolver.delete(uri, null, null); return false }
                values.clear()
                values.put(android.provider.MediaStore.Images.Media.IS_PENDING, 0)
                ctx.contentResolver.update(uri, values, null, null)
                true
            } else {
                // Pre-29 needs legacy storage access Hush doesn't hold; try anyway
                // and report failure honestly instead of pretending it saved.
                @Suppress("DEPRECATION")
                val dir = File(android.os.Environment.getExternalStoragePublicDirectory(
                    android.os.Environment.DIRECTORY_PICTURES), "Hush").apply { mkdirs() }
                val dst = File(dir, display)
                src.inputStream().use { input -> dst.outputStream().use { input.copyTo(it) } }
                val values = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.Images.Media.DATA, dst.absolutePath)
                    put(android.provider.MediaStore.Images.Media.MIME_TYPE, mimeFor(name))
                }
                ctx.contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) != null
            }
        }.getOrDefault(false)
    }
}

object Store {
    private lateinit var file: File
    private val io = Executors.newSingleThreadExecutor()
    private val _data = MutableStateFlow(Data(deviceId = ""))
    val data: StateFlow<Data> = _data

    fun init(ctx: Context) {
        file = File(ctx.filesDir, "hush.json")
        val loaded = runCatching { Codec.fromJson(JSONObject(file.readText())) }.getOrNull()
        _data.value = loaded ?: Codec.fresh()
        if (loaded == null) persist(_data.value)
    }

    @Synchronized
    fun update(f: (Data) -> Data) {
        val n = f(_data.value)
        _data.value = n
        persist(n)
    }

    private fun persist(d: Data) {
        val s = Codec.toJson(d, true).toString()
        io.execute {
            runCatching {
                val tmp = File(file.path + ".tmp")
                tmp.writeText(s)
                tmp.renameTo(file)
            }
        }
    }

    fun exportText(): String = Codec.toJson(_data.value, false).toString(2)

    /** Full restore: replaces everything except this device's id and any running session. */
    fun importText(text: String): Boolean {
        val parsed = runCatching { Codec.fromJson(JSONObject(text)) }.getOrNull() ?: return false
        if (parsed.tasks.isEmpty() && parsed.sessions.isEmpty() && parsed.blocked.isEmpty() && parsed.days.isEmpty()) return false
        update { cur -> parsed.copy(deviceId = cur.deviceId, active = cur.active) }
        return true
    }
}

/**
 * Routine import/export: a small shareable JSON file, separate from the full
 * backup. Format:
 * {"routines":[{"name":"Build Journey","days":[6,7,1,2,3,4],"tasks":[
 *   {"name":"DDIA reading","focusMin":25,"breakMin":5,"rounds":4,"longBreakMin":15}]}]}
 * Days are ISO weekdays (1 = Mon .. 7 = Sun); missing/empty means every day.
 * rounds 0 (or missing) is a plain task; 2..8 makes it a Pomodoro cycle.
 */
object RoutineIO {
    private data class ParsedTask(val name: String, val focusMin: Int, val breakMin: Int, val rounds: Int, val longBreakMin: Int)
    private data class ParsedRoutine(val name: String, val days: Set<Int>, val tasks: List<ParsedTask>)

    /** True only for the routine format — a full backup also has "routines", but with taskIds, not tasks. */
    private fun parse(text: String): List<ParsedRoutine>? {
        val arr = runCatching { JSONObject(text).optJSONArray("routines") }.getOrNull() ?: return null
        var sawTasks = false
        val out = ArrayList<ParsedRoutine>()
        for (i in 0 until arr.length()) {
            val r = arr.optJSONObject(i) ?: continue
            val taskArr = r.optJSONArray("tasks") ?: continue
            sawTasks = true
            val name = r.optString("name").trim()
            if (name.isEmpty()) continue
            val tasks = ArrayList<ParsedTask>()
            for (j in 0 until taskArr.length()) {
                val t = taskArr.optJSONObject(j) ?: continue
                val tName = t.optString("name").ifBlank { t.optString("title") }.trim()
                if (tName.isEmpty()) continue
                tasks.add(ParsedTask(
                    tName,
                    t.optInt("focusMin", 30).coerceIn(1, 480),
                    t.optInt("breakMin", 5).coerceIn(0, 180),
                    t.optInt("rounds", 0).let { if (it <= 0) 0 else it.coerceIn(2, 8) },
                    t.optInt("longBreakMin", 15).coerceIn(0, 120),
                ))
            }
            if (tasks.isEmpty()) continue
            val days = r.optJSONArray("days")?.let { a ->
                (0 until a.length()).map { a.optInt(it) }.filter { it in 1..7 }.toSet()
            }?.ifEmpty { Core.ALL_DAYS } ?: Core.ALL_DAYS
            out.add(ParsedRoutine(name, days, tasks))
        }
        return if (sawTasks && out.isNotEmpty()) out else null
    }

    fun isRoutineFile(text: String): Boolean = parse(text) != null

    /**
     * Import routines from [text]. Tasks dedup by name (case-insensitive): an
     * existing task is reused and its timings updated. A routine whose name
     * already exists keeps its id/done marks, with task list and days replaced.
     * Returns (routine name, task count) per imported routine, or null if the
     * text is not a routine file.
     */
    fun importText(text: String): List<Pair<String, Int>>? {
        val parsed = parse(text) ?: return null
        val now = System.currentTimeMillis()
        val results = ArrayList<Pair<String, Int>>()
        Store.update { cur ->
            val tasks = cur.tasks.toMutableList()
            val routines = cur.routines.toMutableList()
            for (pr in parsed) {
                val ids = ArrayList<String>()
                for (pt in pr.tasks) {
                    val idx = tasks.indexOfFirst { it.title.equals(pt.name, ignoreCase = true) }
                    val task = if (idx >= 0) tasks[idx].copy(
                        focusMin = pt.focusMin, breakMin = pt.breakMin,
                        rounds = pt.rounds, longBreakMin = pt.longBreakMin, updatedAt = now,
                    ).also { tasks[idx] = it }
                    else Task(UUID.randomUUID().toString(), pt.name, pt.focusMin, pt.breakMin, now, pt.rounds, pt.longBreakMin)
                        .also { tasks.add(it) }
                    if (task.id !in ids) ids.add(task.id)
                }
                val rIdx = routines.indexOfFirst { it.name.equals(pr.name, ignoreCase = true) }
                if (rIdx >= 0) routines[rIdx] = routines[rIdx].copy(
                    taskIds = ids, days = pr.days,
                    doneTaskIds = routines[rIdx].doneTaskIds.filter { it in ids },
                ) else routines.add(Routine(UUID.randomUUID().toString(), pr.name, ids, days = pr.days))
                results.add(pr.name to ids.size)
            }
            cur.copy(tasks = tasks, routines = routines)
        }
        return results
    }

    /** Toast line for an import: "Imported routine: X (N tasks)", joined if several. */
    fun summary(results: List<Pair<String, Int>>): String =
        results.joinToString("\n") { (name, n) -> "Imported routine: $name ($n ${if (n == 1) "task" else "tasks"})" }

    /** Current routines in the import format, ready to share. Null when there are none. */
    fun exportText(): String? {
        val d = Store.data.value
        if (d.routines.isEmpty()) return null
        val byId = d.tasks.associateBy { it.id }
        val arr = JSONArray()
        for (r in d.routines) {
            val tasks = JSONArray()
            for (id in r.taskIds) byId[id]?.let { t -> tasks.put(JSONObject()
                .put("name", t.title).put("focusMin", t.focusMin).put("breakMin", t.breakMin)
                .put("rounds", t.rounds).put("longBreakMin", t.longBreakMin)) }
            arr.put(JSONObject().put("name", r.name)
                .put("days", JSONArray(r.days.filter { it in 1..7 }.sorted()))
                .put("tasks", tasks))
        }
        return JSONObject().put("routines", arr).toString(2)
    }
}
