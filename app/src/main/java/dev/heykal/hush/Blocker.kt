package dev.heykal.hush

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlinx.coroutines.delay

/**
 * The blocking engine. FocusService calls poll() about every 700 ms during a blocking phase. We read the
 * usage-event stream (never screen content), and when a blocked app comes to the front we cover it with the
 * block card as a full-screen overlay. Nothing else is involved: no helper services, no screen reading.
 *
 * Trade-off: detection is polled, so a blocked app can be visible for up to ~0.7 s before the card lands.
 */
object Guard {
    private const val SEED_MS = 2 * 60 * 60_000L   // look back this far once, to find an app already in front

    private val main = Handler(Looper.getMainLooper())
    private var watcher: Core.Watcher? = null       // only touched from the watch thread
    private var app: Context? = null

    // main-thread state
    private var lastPkg = ""
    private var lastAt = 0L
    private var root: View? = null
    private var owner: OverlayOwner? = null
    @Volatile private var shownPkg = ""
    @Volatile private var healthWarned = false
    private var excluded: Set<String>? = null   // watch thread only; launcher/systemui/self

    /** Watch thread. Cheap no-op unless a session is in a blocking phase with apps selected. */
    fun poll(ctx: Context) {
        val d = Store.data.value
        val a = d.active
        if (a == null || !a.blocking || d.blocked.isEmpty()) { watcher = null; healthWarned = false; return }
        // Guard health: never fail silently. Without usage access we cannot see
        // foreground apps at all; without overlay the card falls back to an
        // activity MIUI may suppress. Say so, once per session.
        val usageOk = Perms.usage(ctx)
        val overlayOk = Perms.overlay(ctx)
        if (!usageOk || !overlayOk) {
            if (!healthWarned) {
                healthWarned = true
                main.post { Notifier.guardBroken(ctx.applicationContext, usageOk, overlayOk) }
            }
            if (!usageOk) { watcher = null; return }
        } else healthWarned = false

        val now = System.currentTimeMillis()
        val excl = excluded ?: (Apps.ignoredForStats(ctx) + ctx.packageName + "com.android.systemui").also { excluded = it }
        var w = watcher
        if (w == null) {
            w = Core.Watcher(now - SEED_MS)
            w.feed(Usage.events(ctx, now - SEED_MS, now))
            watcher = w
        } else {
            w.feed(Usage.events(ctx, w.from, now))
        }
        // Three independent foreground signals; any blocked hit covers. The
        // incremental watcher alone missed apps already in front / events
        // MIUI delayed, leaving Reddit usable for a whole session.
        if (!ctx.getSystemService(android.os.PowerManager::class.java).isInteractive) return
        val candidates = LinkedHashSet<String>()
        val fresh = Usage.foreground(ctx, now)
        if (fresh != null) {
            // A fresh signal wins over the incremental watcher, whose fg can be
            // stale (e.g. Reddit) after the user already returned to Hush.
            candidates.add(fresh)
        } else {
            w.fg?.let { candidates.add(it) }
            // Long-foreground case: no fresh event, but the most recently used
            // app overall is blocked and nothing newer (Hush/launcher/other
            // app) took over since, so it is still the one in front.
            Usage.recentTop(ctx, now)?.first?.let { top ->
                if (top in d.blocked && w.fg == null) candidates.add(top)
            }
        }
        val fg = candidates.firstOrNull { it in d.blocked && it !in excl } ?: return
        // Re-hit even without a fresh "opened" event if the card isn't up: the
        // overlay can be torn down by the system mid-session.
        if (shownPkg != fg) main.post { hit(ctx.applicationContext, fg) }
    }

    /** Main thread. */
    private fun hit(ctx: Context, pkg: String) {
        val t = SystemClock.elapsedRealtime()
        if (pkg == lastPkg && t - lastAt < 800) return
        lastPkg = pkg; lastAt = t
        val d = Store.data.value
        val a = d.active ?: return
        if (!a.blocking || pkg !in d.blocked) return

        if (shownPkg != pkg) {
            val day = today()
            Store.update { s ->
                s.copy(
                    active = s.active?.let { it.copy(blocks = it.blocks + 1) },
                    blocksByDay = s.blocksByDay + (day to ((s.blocksByDay[day] ?: 0) + 1)),
                )
            }
        }
        if (Perms.overlay(ctx) && showOverlay(ctx, pkg)) return
        // Overlay permission was revoked mid-session (or the window failed): best-effort activity instead.
        runCatching {
            ctx.startActivity(Intent(ctx, BlockActivity::class.java).putExtra("pkg", pkg)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
        }
    }

    private fun showOverlay(ctx: Context, pkg: String): Boolean {
        if (root != null) { if (shownPkg == pkg) return true; remove() }
        return runCatching {
            val c = ctx.applicationContext
            app = c
            val wm = c.getSystemService(WindowManager::class.java)
            val own = OverlayOwner().also { it.create() }
            val frame = OverlayRoot(c) { leave(c, pkg) }
            val card = ComposeView(c).apply {
                setContent {
                    val d by Store.data.collectAsState()
                    HushTheme(d.prefs.theme, d.prefs.style) {
                        BlockCard(pkg, 0, onClose = { leave(c, pkg) }, onOpenHush = { openHush(c) })
                    }
                }
            }
            frame.addView(card)
            own.attach(frame)
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply { gravity = Gravity.TOP or Gravity.START }
            wm.addView(frame, lp)
            own.resume()
            root = frame; owner = own; shownPkg = pkg
            true
        }.getOrElse { remove(); false }
    }

    /** Back to focus / auto-close: send the user Home and kill the blocked app's background process. */
    fun leave(ctx: Context, pkg: String) {
        runCatching { ctx.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        main.postDelayed({ remove() }, 250)          // keep the card up until Home is actually showing
        main.postDelayed({ runCatching { ctx.getSystemService(ActivityManager::class.java).killBackgroundProcesses(pkg) } }, 450)
    }

    fun openHush(ctx: Context) {
        runCatching { ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        remove()
    }

    /** Session ended or service stopped: take the card down. Safe from any thread. */
    fun reset() { main.post { remove() } }

    private fun remove() {
        val v = root ?: return
        val o = owner
        root = null; owner = null; shownPkg = ""
        runCatching { app?.getSystemService(WindowManager::class.java)?.removeView(v) }
        o?.destroy()
    }
}

/** Hosts a ComposeView in a window that isn't an Activity: Compose needs lifecycle, saved-state and VM owners. */
private class OverlayOwner : LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner {
    private val registry = LifecycleRegistry(this)
    private val saved = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry
    override val viewModelStore = ViewModelStore()

    fun create() { saved.performRestore(null); registry.currentState = Lifecycle.State.CREATED }
    fun resume() { registry.currentState = Lifecycle.State.RESUMED }
    fun destroy() { registry.currentState = Lifecycle.State.DESTROYED; viewModelStore.clear() }
    fun attach(v: View) {
        v.setViewTreeLifecycleOwner(this)
        v.setViewTreeViewModelStoreOwner(this)
        v.setViewTreeSavedStateRegistryOwner(this)
    }
}

/** Full-screen, focusable so Back works. Back behaves exactly like "Back to focus". */
private class OverlayRoot(ctx: Context, private val onBack: () -> Unit) : FrameLayout(ctx) {
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.keyCode == KeyEvent.KEYCODE_BACK) { if (e.action == KeyEvent.ACTION_UP) onBack(); return true }
        return super.dispatchKeyEvent(e)
    }
}

/** Fallback delivery: the same card as a translucent activity, used only if the overlay can't be shown. */
class BlockActivity : ComponentActivity() {
    private var pkg by mutableStateOf("")
    private var shown by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        pkg = intent.getStringExtra("pkg") ?: ""
        setContent {
            val d by Store.data.collectAsState()
            HushTheme(d.prefs.theme, d.prefs.style) {
                BlockCard(pkg, shown, onClose = { Guard.leave(applicationContext, pkg); finish() }, onOpenHush = {
                    startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    finish()
                })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        pkg = intent.getStringExtra("pkg") ?: pkg
        shown++
    }
}

@Composable
internal fun BlockCard(pkg: String, nonce: Int, onClose: () -> Unit, onOpenHush: () -> Unit) {
    val c = H.c
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val d by Store.data.collectAsState()
    val a = d.active
    val label = remember(pkg) { Apps.label(ctx, pkg) }
    val now by produceState(System.currentTimeMillis(), nonce) { while (true) { value = System.currentTimeMillis(); delay(1000) } }

    val life = remember(nonce) { Animatable(1f) }
    LaunchedEffect(nonce) {
        life.snapTo(1f)
        life.animateTo(0f, tween(7000, easing = LinearEasing))
        onClose()
    }

    val line = when {
        a == null -> "Nothing is running right now."
        a.paused -> "Paused. Apps are open until you resume."
        a.phase == Phase.OPEN -> "Blocking until you resume."
        a.phase == Phase.OVERTIME && a.cycle ->
            "Round ${a.round} done — overtime: +${Core.clock(now - a.phaseStart)}. Start the break in Hush when ready."
        a.phase == Phase.OVERTIME -> "Overtime: +${Core.clock(now - a.phaseStart)}. Finish or take a break in Hush."
        a.phase == Phase.BREAK || a.phase == Phase.BREAK_OVERTIME -> "It's break time."
        else -> "${Core.clock(a.endsAt - now)} left on ${a.title}."
    }

    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onClose() }
            .systemBarsPadding().padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(30.dp)).background(c.surface)
                .border(1.dp, c.line, RoundedCornerShape(30.dp))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Doodle(Art.Door, Modifier.fillMaxWidth().height(150.dp))
            Spacer(Modifier.height(14.dp))
            Text("$label is resting", style = T.title, color = c.ink, textAlign = TextAlign.Center)
            Spacer(Modifier.height(6.dp))
            Text(line, style = T.body, color = c.muted, textAlign = TextAlign.Center)
            Spacer(Modifier.height(20.dp))
            HButton("Back to focus", onClose, Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            HButton("Open Hush", onOpenHush, Modifier.fillMaxWidth(), Kind.Ghost)
            Spacer(Modifier.height(14.dp))
            Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(c.line)) {
                Box(Modifier.fillMaxWidth(life.value).fillMaxHeight().background(c.accent))
            }
        }
    }
}
