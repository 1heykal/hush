package dev.heykal.hush

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.time.LocalDate

class MainActivity : ComponentActivity() {
    private var permTick by mutableIntStateOf(0)
    fun bump() { permTick++ }

    /** Tab requested by a widget tap, legacy numbering (0 Focus, 1 Plan/Tasks, 2 Plan/Ideas, 3 Insights, 4 Apps); -1 = none. */
    var wantTab by mutableIntStateOf(-1); private set
    fun tabHandled() { wantTab = -1 }

    override fun onResume() { super.onResume(); permTick++ }
    override fun onPause() { super.onPause(); Widgets.refresh(this) }   // tasks, sessions or backups may have changed

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        wantTab = intent.getIntExtra("tab", -1)
        handleShared(intent)
    }

    /** A file shared/opened into Hush: an APK goes to the installer, JSON imports
     *  (routines if it has a "routines" list of tasks, else suggestions). */
    private fun handleShared(intent: Intent?) {
        if (intent == null) return
        @Suppress("DEPRECATION")
        val uri: Uri? = when (intent.action) {
            Intent.ACTION_SEND -> intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
                ?: intent.data
            Intent.ACTION_VIEW -> intent.data
            else -> null
        }
        if (uri == null) {
            if (intent.action == Intent.ACTION_SEND)
                Toast.makeText(this, "Hush didn't receive a file (type=${intent.type})", Toast.LENGTH_LONG).show()
            return
        }
        Thread {
            // Sniff the content: chat apps share APKs with generic types and no
            // filename, so type/name checks miss. APK = zip (PK), suggestions = JSON text.
            val bytes = runCatching { contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
            if (bytes == null || bytes.isEmpty()) {
                runOnUiThread { Toast.makeText(this, "Couldn't read that file", Toast.LENGTH_LONG).show() }
                return@Thread
            }
            val isApk = bytes.size > 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()
            if (isApk) {
                runOnUiThread { Toast.makeText(this, "Update received, opening installer...", Toast.LENGTH_SHORT).show() }
                val dir = java.io.File(cacheDir, "updates").apply { mkdirs() }
                val f = java.io.File(dir, "update.apk")
                runCatching { f.writeBytes(bytes) }
                val fileUri = androidx.core.content.FileProvider.getUriForFile(this, "dev.heykal.hush.files", f)
                runOnUiThread {
                    if (!packageManager.canRequestPackageInstalls()) {
                        Toast.makeText(this, "Allow Hush to install updates, then share again", Toast.LENGTH_LONG).show()
                        runCatching {
                            startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                android.net.Uri.parse("package:$packageName")))
                        }
                        return@runOnUiThread
                    }
                    val install = Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(fileUri, "application/vnd.android.package-archive")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    runCatching { startActivity(install) }
                        .onFailure { Toast.makeText(this, "Couldn't open the installer", Toast.LENGTH_LONG).show() }
                }
            } else {
                val text = String(bytes, Charsets.UTF_8)
                val routines = RoutineIO.importText(text)
                val msg = if (routines != null) RoutineIO.summary(routines)
                else Daily.import(this, text).let { n ->
                    if (n > 0) "Suggestions updated: $n entries"
                    else "That file isn't a valid suggestions or routines file"
                }
                runOnUiThread { Toast.makeText(this, msg, Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Apps.preload(this)   // Apps screen data ready before the user opens it
        handleShared(intent)
        if (savedInstanceState == null) wantTab = intent.getIntExtra("tab", -1)
        setContent {
            val d by Store.data.collectAsState()
            val dark = isDark(d.prefs.theme)
            DisposableEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { dark },
                    navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { dark },
                )
                onDispose {}
            }
            HushTheme(d.prefs.theme, d.prefs.style) { Root(this, permTick) }
        }
    }
}

@Composable
private fun Root(host: MainActivity, permTick: Int) {
    val c = H.c
    val ctx = LocalContext.current
    fun toast(s: String) = Toast.makeText(ctx, s, Toast.LENGTH_LONG).show()

    val perms = remember(permTick) { PermState(Perms.overlay(ctx), Perms.usage(ctx), Perms.notifications(ctx)) }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { host.bump() }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) runCatching {
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(Store.exportText().toByteArray()) }
            toast("Backup saved")
        }.onFailure { toast("Couldn't save the backup") }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val text = runCatching { ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } }.getOrNull()
            toast(if (text != null && Store.importText(text)) "Backup restored" else "That file isn't a Hush backup")
        }
    }

    val fix = remember {
        Fixes(
            overlay = {
                ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}")))
                toast("Switch on Allow display over other apps for Hush.")
            },
            usage = { ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)); toast("Find Hush and allow usage access.") },
            notifications = { if (Build.VERSION.SDK_INT >= 33) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
            keepAlive = {
                ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")))
                toast("Autostart on, Battery saver: No restrictions, and allow pop-ups while running in the background.")
            },
        )
    }

    // Tabs per Osama's redesign: Focus / Plan / Apps / Insights.
    // Plan sections: 0 Tasks, 1 Routines, 2 Ideas (picks + saved).
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var planSection by rememberSaveable { mutableIntStateOf(0) }
    var settings by rememberSaveable { mutableStateOf(false) }
    val d by Store.data.collectAsState()
    // First run only: Welcome -> Choose apps -> Permissions. Existing
    // installs have welcomed=true (see Prefs), so they never see this.
    var onboardStep by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(host.wantTab) {
        when (host.wantTab) {
            0 -> { tab = 0; settings = false }
            1 -> { tab = 1; planSection = 0; settings = false }
            2 -> { tab = 1; planSection = 2; settings = false }
            3 -> { tab = 3; settings = false }
            4 -> { tab = 2; settings = false }
        }
        if (host.wantTab >= 0) host.tabHandled()
    }
    BackHandler(enabled = settings || tab != 0) {
        when { settings -> settings = false; else -> tab = 0 }
    }

    Box(Modifier.fillMaxSize().background(c.bg)) {
        StyleBackdrop()
        if (!d.prefs.welcomed) {
            Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                when (onboardStep) {
                    0 -> WelcomeScreen { onboardStep = 1 }
                    1 -> AppsScreen(perms, fix, onboarding = true, onContinue = { onboardStep = 2 })
                    else -> PermissionsScreen(perms, fix) {
                        Store.update { it.copy(prefs = it.prefs.copy(welcomed = true)) }
                    }
                }
            }
        } else Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).statusBarsPadding()) {
            if (settings) SettingsScreen(perms, fix, { settings = false },
                onExport = { exportLauncher.launch("hush-backup-${LocalDate.now()}.json") },
                onImport = { importLauncher.launch(arrayOf("*/*")) },
                openApps = { settings = false; tab = 2 })
            else when (tab) {
                0 -> TodayScreen(perms, fix, { tab = it }, { settings = true }, openApps = { tab = 2 })
                1 -> PlanScreen(onStarted = { tab = 0 }, section = planSection, onSection = { planSection = it })
                2 -> AppsScreen(perms, fix, onContinue = { tab = 0 })
                else -> InsightsScreen(perms)
            }
        }
        // In session on Focus: immersive, no tab bar.
        if (!settings && !(tab == 0 && d.active != null)) BottomBar(tab) { tab = it }
        }
    }
}

@Composable
private fun BottomBar(selected: Int, onSelect: (Int) -> Unit) {
    val c = H.c
    val items = listOf("Focus" to G.Focus, "Plan" to G.Tasks, "Apps" to G.Apps, "Insights" to G.Bars)
    Column(Modifier.fillMaxWidth().background(when { c.flat -> c.bg; c.style == 3 || c.style == 6 || c.style == 10 -> c.surface.copy(alpha = 0.92f); else -> c.surface })) {
        Box(Modifier.fillMaxWidth().height(if (c.wild || c.sharp) 3.dp else 1.dp).background(if (c.wild || c.sharp) c.ink else c.line))
        Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(vertical = 8.dp)) {
            items.forEachIndexed { i, (label, g) ->
                val on = i == selected
                Column(
                    Modifier.weight(1f).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onSelect(i) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier.clip(if (c.wild || c.sharp) androidx.compose.ui.graphics.RectangleShape else CircleShape)
                            .background(if (on) (if (c.chipFill || c.style == 5) c.accent else c.accentSoft) else androidx.compose.ui.graphics.Color.Transparent)
                            .padding(horizontal = 18.dp, vertical = 6.dp),
                    ) { Glyph(g, color = if (on) (if (c.chipFill || c.style == 5) c.onAccent else c.accent) else c.muted, size = 24.dp, weight = if (on) 2.1f else 1.8f) }
                    Spacer(Modifier.height(2.dp))
                    Text(c.cased(label), style = c.labelStyle, color = if (on) c.ink else c.muted, maxLines = 1)
                }
            }
        }
    }
}
