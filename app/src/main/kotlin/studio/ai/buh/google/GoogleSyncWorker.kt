package studio.ai.buh.google

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import studio.ai.buh.notify.ReminderScheduler
import studio.ai.buh.state.AppStore
import studio.ai.buh.state.PersistedState
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Background Google sync (WorkManager): every ~15 minutes, and once as soon as the network is
 * back after an offline edit. Runs with the app closed, so tasks added in the Google Tasks app
 * get their buh. reminders without opening buh. (requirement 1: no client polling of the buh.
 * server is involved — this talks to Google directly with the user's own access).
 */
class GoogleSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        GoogleSync.init(applicationContext)
        if (!GoogleSync.isConnected) return Result.success()
        val host = GoogleSync.liveHost ?: SnapshotHost.load(applicationContext) ?: return Result.success()
        return when (GoogleSync.sync(host, pull = true)) {
            GoogleSync.Outcome.Offline -> Result.retry()
            else -> Result.success()
        }
    }

    companion object {
        private const val PERIODIC = "buh-google-periodic"
        private const val FLUSH = "buh-google-flush"
        private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        fun schedulePeriodic(context: Context) {
            val request = PeriodicWorkRequestBuilder<GoogleSyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(online)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        /** Send pending changes as soon as there is a network (even if the app is closed by then). */
        fun flushSoon(context: Context) {
            val request = OneTimeWorkRequestBuilder<GoogleSyncWorker>()
                .setConstraints(online)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(FLUSH, ExistingWorkPolicy.REPLACE, request)
        }

        fun cancelAll(context: Context) {
            val wm = WorkManager.getInstance(context)
            wm.cancelUniqueWork(PERIODIC)
            wm.cancelUniqueWork(FLUSH)
        }
    }
}

/** Sync against the saved snapshot when the app isn't running; saves it and re-arms reminder alarms. */
private class SnapshotHost(
    private val context: Context,
    private val store: AppStore,
    private var state: PersistedState,
) : GoogleHost {
    private var changed = false

    override fun read() = GoogleSnapshot(state.tasks, state.events, state.settings, state.notes, state.noteFolders, editingNoteId = null)

    override fun write(transform: (GoogleSnapshot) -> GoogleSnapshot) {
        val next = transform(read())
        if (next.tasks != state.tasks || next.events != state.events || next.notes != state.notes || next.noteFolders != state.noteFolders) {
            state = state.copy(tasks = next.tasks, events = next.events, notes = next.notes, noteFolders = next.noteFolders)
            changed = true
        }
    }

    override fun commit() {
        if (!changed) return
        changed = false
        store.save(state)
        ReminderScheduler.reschedule(context, state.tasks, state.settings)
    }

    companion object {
        fun load(context: Context): SnapshotHost? {
            val store = AppStore(File(context.filesDir, "buh_state_v2.json"))
            // No readable snapshot → do nothing (never treat a missing file as "everything deleted").
            val saved = store.load() ?: return null
            return SnapshotHost(context.applicationContext, store, saved)
        }
    }
}
