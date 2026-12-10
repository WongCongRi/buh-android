package studio.ai.buh

import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import com.google.android.play.core.appupdate.AppUpdateManager
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.install.InstallStateUpdatedListener
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.InstallStatus
import com.google.android.play.core.install.model.UpdateAvailability
import studio.ai.buh.notify.DeviceLog

/**
 * Play in-app updates (requirement: the native counterpart of the PWA's "new version" refresh).
 * Flexible flow: the update downloads in the background while buh. stays usable, and installs when the
 * app next leaves the screen. Does nothing for sideloaded/CI builds that Play doesn't know about.
 */
class InAppUpdates(private val activity: ComponentActivity, private val launcher: ActivityResultLauncher<IntentSenderRequest>) {
    private val manager: AppUpdateManager? = runCatching { AppUpdateManagerFactory.create(activity) }.getOrNull()
    private var downloaded = false
    private val listener = InstallStateUpdatedListener { state ->
        if (state.installStatus() == InstallStatus.DOWNLOADED) {
            downloaded = true
            DeviceLog.add(activity, "App update downloaded", "installs when buh. is closed", source = "app")
        }
    }

    /** Every Activity instance listens (also after rotation); the store check runs once per launch. */
    fun start(checkStore: Boolean) {
        val m = manager ?: return
        runCatching {
            m.registerListener(listener)
            if (!checkStore) return
            m.appUpdateInfo.addOnSuccessListener { info ->
                when {
                    info.installStatus() == InstallStatus.DOWNLOADED -> downloaded = true
                    info.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE &&
                        info.isUpdateTypeAllowed(AppUpdateType.FLEXIBLE) -> runCatching {
                        m.startUpdateFlowForResult(info, launcher, AppUpdateOptions.newBuilder(AppUpdateType.FLEXIBLE).build())
                    }
                }
            }
        }
    }

    /** Called from onStop: install a finished download while buh. is off screen. */
    fun installIfReady() {
        if (downloaded) runCatching { manager?.completeUpdate() }
    }

    fun release() {
        runCatching { manager?.unregisterListener(listener) }
    }
}
