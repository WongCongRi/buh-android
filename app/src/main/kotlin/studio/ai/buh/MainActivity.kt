package studio.ai.buh

import android.Manifest
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Color
import android.graphics.drawable.Icon
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import kotlinx.coroutines.flow.map
import studio.ai.buh.notify.Notifications
import studio.ai.buh.state.BuhViewModel
import studio.ai.buh.ui.shell.AppShell
import studio.ai.buh.ui.shell.Hinge
import studio.ai.buh.ui.shell.LocalHinge
import studio.ai.buh.ui.theme.BuhTheme

class MainActivity : ComponentActivity() {
    private val vm: BuhViewModel by viewModels()

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { vm.onSystemStatusMaybeChanged() }

    /** Google's one-time consent screen for Calendar + Tasks access. */
    private val googleConsent =
        registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            vm.onGoogleConsentResult(result.resultCode == RESULT_OK, result.data)
        }

    private val updateFlow = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { }
    private val updates by lazy { InAppUpdates(this, updateFlow) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Notifications.ensureChannels(this)
        publishLauncherShortcuts()
        if (savedInstanceState == null) handleIntent(intent)
        updates.start(checkStore = savedInstanceState == null)

        setContent {
            val state by vm.state.collectAsStateWithLifecycle()
            DisposableEffect(state.isDark) {
                // The app's dark mode is a manual toggle (not the system theme), so set bar icons explicitly.
                val style = if (state.isDark) SystemBarStyle.dark(Color.TRANSPARENT)
                else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose { }
            }
            LaunchedEffect(state.notificationPermissionRequest) {
                if (state.notificationPermissionRequest > 0 && !Notifications.canPost(this@MainActivity)) {
                    notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            LaunchedEffect(state.googleConsentRequest) {
                if (state.googleConsentRequest > 0) {
                    vm.takeGoogleConsentIntent()?.let { pending ->
                        runCatching { googleConsent.launch(IntentSenderRequest.Builder(pending.intentSender).build()) }
                            .onFailure { vm.onGoogleConsentResult(false, null) }
                    }
                }
            }
            // Vertical hinge of the unfolded inner screen (androidx.window), for hinge-aware two-pane splits.
            val hinge by remember {
                WindowInfoTracker.getOrCreate(this@MainActivity).windowLayoutInfo(this@MainActivity).map { info ->
                    info.displayFeatures.filterIsInstance<FoldingFeature>()
                        .firstOrNull { it.orientation == FoldingFeature.Orientation.VERTICAL }
                        ?.let { Hinge(it.bounds.left.toFloat(), it.bounds.right.toFloat()) }
                }
            }.collectAsStateWithLifecycle(initialValue = null)
            BuhTheme(state.decisions.visualStyle, state.isDark, state.decisions.accentColor) {
                CompositionLocalProvider(LocalHinge provides hinge) {
                    AppShell(state, vm, onExit = { finish() })
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        vm.onForeground()
    }

    override fun onResume() {
        super.onResume()
        vm.refreshToday()
        // Returning from system settings (notifications, exact alarms, battery) may have changed things.
        vm.onSystemStatusMaybeChanged()
    }

    /** Flush-on-hide (requirement 4.4): write pending changes as soon as the app leaves the screen. */
    override fun onStop() {
        vm.flushNow()
        vm.onBackground()
        updates.installIfReady()
        super.onStop()
    }

    override fun onDestroy() {
        updates.release()
        super.onDestroy()
    }

    private fun handleIntent(intent: Intent?) {
        // Google Assistant "Note to self" / "create a note in buh." and the share sheet (text only).
        if (intent?.action == ACTION_CREATE_NOTE || (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain")) {
            vm.createNoteFromText(intent.getStringExtra(Intent.EXTRA_SUBJECT), intent.getStringExtra(Intent.EXTRA_TEXT))
            return
        }
        vm.handleShortcut(intent?.getStringExtra(EXTRA_SHORTCUT))
        intent?.getStringExtra(EXTRA_OPEN_TASK)?.let { vm.openTask(it) }
    }

    /** New Task / New Note / New Event launcher shortcuts with the web app's 192px icons. */
    private fun publishLauncherShortcuts() {
        val sm = getSystemService(ShortcutManager::class.java) ?: return
        fun shortcut(id: String, label: String, icon: Int): ShortcutInfo =
            ShortcutInfo.Builder(this, id)
                .setShortLabel(label)
                .setIcon(Icon.createWithResource(this, icon))
                .setIntent(
                    Intent(this, MainActivity::class.java)
                        .setAction(Intent.ACTION_VIEW)
                        .putExtra(EXTRA_SHORTCUT, id),
                )
                .build()
        runCatching {
            sm.dynamicShortcuts = listOf(
                shortcut("new-task", "New Task", R.drawable.shortcut_task),
                shortcut("new-note", "New Note", R.drawable.shortcut_note),
                shortcut("new-event", "New Event", R.drawable.shortcut_event),
            )
        }
    }

    companion object {
        const val EXTRA_SHORTCUT = "shortcut"
        const val EXTRA_OPEN_TASK = "openTask"
        const val ACTION_CREATE_NOTE = "com.google.android.gms.actions.CREATE_NOTE"
    }
}
