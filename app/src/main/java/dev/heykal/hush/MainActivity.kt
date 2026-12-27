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

    /** Tab requested by a widget tap (0 Today, 1 Tasks, 2 Apps, 3 Insights); -1 = none. */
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

    /** suggestions.json shared/opened into Hush: import it, toast the result. */
    private fun handleShared(intent: Intent?) {
        val uri: Uri = when (intent?.action) {
            @Suppress("DEPRECATION") Intent.ACTION_SEND -> intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            Intent.ACTION_VIEW -> intent.data
            else -> null
        } ?: return
        // An APK shared into Hush goes straight to the system installer.
        val type = intent?.type ?: contentResolver.getType(uri)
        val name = runCatching {
            contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull()
        if (type == "application/vnd.android.package-archive" || name?.endsWith(".apk", true) == true) {
            val install = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            runCatching { startActivity(install) }
                .onFailure { Toast.makeText(this, "Couldn't open the installer for that file", Toast.LENGTH_LONG).show() }
            return
        }
        Thread {
            val text = runCatching {
                contentResolver.openInputStream(uri)?.bufferedReader()?.readText()
            }.getOrNull()
            val n = if (text == null) -1 else Daily.import(this, text)
            runOnUiThread {
                Toast.makeText(
                    this,
                    if (n > 0) "Suggestions updated: $n entries" else "That file isn't a valid suggestions file",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }.start()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Apps.preload(this)   // Apps tab data ready before the user taps over to it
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
            HushTheme(d.prefs.theme) { Root(this, permTick) }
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

    var tab by rememberSaveable { mutableIntStateOf(0) }
    var settings by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(host.wantTab) {
        if (host.wantTab in 0..3) { tab = host.wantTab; settings = false }
        if (host.wantTab >= 0) host.tabHandled()
    }
    BackHandler(enabled = settings || tab != 0) { if (settings) settings = false else tab = 0 }

    Column(Modifier.fillMaxSize().background(c.bg)) {
        Box(Modifier.weight(1f).statusBarsPadding()) {
            if (settings) SettingsScreen(perms, fix, { settings = false },
                onExport = { exportLauncher.launch("hush-backup-${LocalDate.now()}.json") },
                onImport = { importLauncher.launch(arrayOf("*/*")) })
            else when (tab) {
                0 -> TodayScreen(perms, fix, { tab = it }, { settings = true })
                1 -> TasksScreen { tab = 0 }
                2 -> AppsScreen(perms, fix)
                else -> InsightsScreen(perms)
            }
        }
        if (!settings) BottomBar(tab) { tab = it }
    }
}

@Composable
private fun BottomBar(selected: Int, onSelect: (Int) -> Unit) {
    val c = H.c
    val items = listOf("Today" to G.Focus, "Tasks" to G.Tasks, "Apps" to G.Apps, "Insights" to G.Bars)
    Column(Modifier.fillMaxWidth().background(c.surface)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
        Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(vertical = 8.dp)) {
            items.forEachIndexed { i, (label, g) ->
                val on = i == selected
                Column(
                    Modifier.weight(1f).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onSelect(i) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier.clip(CircleShape).background(if (on) c.accentSoft else androidx.compose.ui.graphics.Color.Transparent)
                            .padding(horizontal = 18.dp, vertical = 6.dp),
                    ) { Glyph(g, color = if (on) c.accent else c.muted, size = 24.dp, weight = if (on) 2.1f else 1.8f) }
                    Spacer(Modifier.height(2.dp))
                    Text(label, style = T.label, color = if (on) c.ink else c.muted)
                }
            }
        }
    }
}
