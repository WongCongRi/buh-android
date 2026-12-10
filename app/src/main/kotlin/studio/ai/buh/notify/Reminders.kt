package studio.ai.buh.notify

import studio.ai.buh.google.GoogleSyncWorker
import studio.ai.buh.model.ItemSource
import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import studio.ai.buh.MainActivity
import studio.ai.buh.R
import studio.ai.buh.logic.ReminderSchedule
import studio.ai.buh.model.AppSettings
import studio.ai.buh.model.TaskItem
import studio.ai.buh.model.TimeFormat
import studio.ai.buh.state.AppStore
import studio.ai.buh.state.Snapshot
import java.io.File
import java.time.Instant

/** Reminder actions coming from notifications / alarms, delivered to the live app state if it is running. */
sealed interface ReminderEvent {
    val taskId: String
    data class Fired(override val taskId: String, val reminderId: String, val atMs: Long) : ReminderEvent
    data class Snooze(override val taskId: String, val reminderId: String, val atMs: Long) : ReminderEvent
    data class Done(override val taskId: String, val reminderId: String, val atMs: Long) : ReminderEvent
}

object ReminderBus {
    val events = MutableSharedFlow<ReminderEvent>(extraBufferCapacity = 32)

    /** True when the app's state holder is listening; otherwise receivers update the saved file directly. */
    val hasListener: Boolean get() = events.subscriptionCount.value > 0
}

fun snapshotFile(context: Context) = File(context.filesDir, "buh_state_v2.json")

/** Fired-reminder keys (web: localStorage `buh-fired-reminders-v1`), pruned after 48h. */
class FiredStore(context: Context) {
    private val prefs = context.getSharedPreferences("buh-fired-reminders-v1", Context.MODE_PRIVATE)
    private val serializer = MapSerializer(String.serializer(), Long.serializer())

    @Synchronized
    fun load(nowMs: Long = System.currentTimeMillis()): Map<String, Long> {
        val raw = prefs.getString("keys", null) ?: return emptyMap()
        val all = runCatching { Json.decodeFromString(serializer, raw) }.getOrDefault(emptyMap())
        return ReminderSchedule.pruneFired(all, nowMs)
    }

    @Synchronized
    fun mark(vararg keys: String, nowMs: Long = System.currentTimeMillis()) {
        val next = load(nowMs).toMutableMap()
        keys.forEach { next[it] = nowMs }
        prefs.edit().putString("keys", Json.encodeToString(serializer, next)).apply()
    }
}

object Notifications {
    const val CHANNEL_SOUND = "task-reminders"
    const val CHANNEL_SILENT = "task-reminders-silent"
    private val VIBRATION = longArrayOf(0, 180, 90, 180)

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_SOUND, "Task reminders", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Reminders for tasks, with sound"
                enableVibration(true)
                vibrationPattern = VIBRATION
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_SILENT, "Task reminders (silent)", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Reminders for tasks, without sound (Alert sound chime off)"
                setSound(null, null)
                enableVibration(false)
            },
        )
    }

    fun canPost(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED &&
            NotificationManagerCompat.from(context).areNotificationsEnabled()

    private fun actionIntent(context: Context, action: String, s: ReminderSchedule.Scheduled, code: Int): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            code,
            Intent(context, ReminderReceiver::class.java).setAction(action)
                .putExtra(EXTRA_TASK, s.taskId).putExtra(EXTRA_REMINDER, s.reminderId).putExtra(EXTRA_TAG, s.tag)
                .putExtra(EXTRA_TRIGGER, s.triggerAtMs).putExtra(EXTRA_TITLE, s.title),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    /** dispatchSystemTaskNotification: tag buh-reminder-<task>-<rem>, actions Snooze 10m / Done. */
    @SuppressLint("MissingPermission") // checked by canPost() on the first line
    fun post(context: Context, s: ReminderSchedule.Scheduled, silent: Boolean) {
        if (!canPost(context)) return
        ensureChannels(context)
        val open = PendingIntent.getActivity(
            context,
            s.tag.hashCode(),
            Intent(context, MainActivity::class.java)
                .setAction(Intent.ACTION_VIEW)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_OPEN_TASK, s.taskId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, if (silent) CHANNEL_SILENT else CHANNEL_SOUND)
            .setSmallIcon(R.drawable.ic_stat_buh)
            .setContentTitle(s.title)
            .setContentText(s.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(s.body))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setSilent(silent)
            .setWhen(s.triggerAtMs)
            .setShowWhen(true)
            .setContentIntent(open)
            .addAction(0, "Snooze 10m", actionIntent(context, ACTION_SNOOZE, s, (s.tag + ":snooze").hashCode()))
            .addAction(0, "Done", actionIntent(context, ACTION_DONE, s, (s.tag + ":done").hashCode()))
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(s.tag, 0, n) }
    }

    fun cancel(context: Context, tag: String) = NotificationManagerCompat.from(context).cancel(tag, 0)

    /** Settings → Send test. */
    fun postTest(context: Context, silent: Boolean) {
        val now = System.currentTimeMillis()
        post(
            context,
            ReminderSchedule.Scheduled("test", "test", now, "buh. test reminder", "Notifications are working · Snooze 10m and Done appear here", "", "buh-reminder-test"),
            silent,
        )
    }
}

const val ACTION_FIRE = "studio.ai.buh.REMINDER_FIRE"
const val ACTION_SNOOZE = "studio.ai.buh.REMINDER_SNOOZE"
const val ACTION_DONE = "studio.ai.buh.REMINDER_DONE"
const val EXTRA_TASK = "taskId"
const val EXTRA_REMINDER = "reminderId"
const val EXTRA_TAG = "tag"
const val EXTRA_TRIGGER = "triggerAtMs"
const val EXTRA_TITLE = "title"
const val EXTRA_BODY = "body"
const val EXTRA_SILENT = "silent"
/** "alarm" (this phone) or "push" (the buh. server), for the device log. */
const val EXTRA_VIA = "via"
const val ACTION_REMOTE_DISMISS = "studio.ai.buh.REMINDER_REMOTE_DISMISS"

/** Tags of this task's reminder notifications currently in the shade. */
fun activeTagsFor(context: Context, taskId: String): List<String> {
    val prefix = "buh-reminder-$taskId-"
    return context.getSystemService(NotificationManager::class.java)?.activeNotifications.orEmpty()
        .mapNotNull { it.tag }.filter { it.startsWith(prefix) }
}

/**
 * Arms one exact alarm per upcoming reminder (soonest 100), cancelling alarms that are no longer
 * needed. Called after every task change, at app start, on boot and on time/zone changes.
 */
object ReminderScheduler {
    private const val PREFS = "buh-scheduled-alarms"

    private fun alarmIntent(context: Context, requestCode: Int, s: ReminderSchedule.Scheduled? = null, silent: Boolean = false): PendingIntent {
        val intent = Intent(context, ReminderReceiver::class.java).setAction(ACTION_FIRE)
        if (s != null) {
            intent.putExtra(EXTRA_TASK, s.taskId).putExtra(EXTRA_REMINDER, s.reminderId).putExtra(EXTRA_TAG, s.tag)
                .putExtra(EXTRA_TRIGGER, s.triggerAtMs).putExtra(EXTRA_TITLE, s.title).putExtra(EXTRA_BODY, s.body)
                .putExtra(EXTRA_SILENT, silent)
        }
        return PendingIntent.getBroadcast(context, requestCode, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    fun canScheduleExact(context: Context): Boolean =
        context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true

    @Synchronized
    fun reschedule(context: Context, tasks: List<TaskItem>, settings: AppSettings) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val previous = prefs.getStringSet("codes", emptySet()).orEmpty()

        val upcoming = if (settings.taskRemindersEnabled) {
            ReminderSchedule.upcoming(tasks, System.currentTimeMillis(), FiredStore(context).load(), settings.timeFormat ?: TimeFormat.H24)
        } else {
            emptyList() // "Task reminder alerts" off: clear the schedule
        }
        val silent = !settings.reminderSound
        val exact = canScheduleExact(context)
        val codes = mutableSetOf<String>()
        for (s in upcoming) {
            val code = s.tag.hashCode()
            codes += code.toString()
            val pi = alarmIntent(context, code, s, silent)
            runCatching {
                if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, s.triggerAtMs, pi)
                else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, s.triggerAtMs, pi)
            }
        }
        for (stale in previous - codes) {
            stale.toIntOrNull()?.let { am.cancel(alarmIntent(context, it)) }
        }
        prefs.edit().putStringSet("codes", codes).apply()
        if (codes != previous) {
            DeviceLog.add(
                context,
                "Alarms armed: ${codes.size}" + if (!exact && codes.isNotEmpty()) " (inexact: exact alarms not allowed)" else "",
                upcoming.firstOrNull()?.let { "next ${Instant.ofEpochMilli(it.triggerAtMs)}" },
                level = if (!exact && codes.isNotEmpty()) "warn" else "info",
            )
        }
    }

    /** Reschedule from the saved snapshot (boot, time change, or after a notification action with the app closed). */
    fun rescheduleFromSnapshot(context: Context) {
        val saved = AppStore(snapshotFile(context)).load() ?: return
        reschedule(context, saved.tasks, saved.settings)
    }
}

/** Alarm fired, or Snooze/Done tapped on a reminder notification. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val taskId = intent.getStringExtra(EXTRA_TASK) ?: return
        val reminderId = intent.getStringExtra(EXTRA_REMINDER) ?: return
        val tag = intent.getStringExtra(EXTRA_TAG) ?: ReminderSchedule.tag(taskId, reminderId)
        val now = System.currentTimeMillis()
        val fired = FiredStore(context)

        when (intent.action) {
            ACTION_FIRE -> {
                val trigger = intent.getLongExtra(EXTRA_TRIGGER, now)
                val via = intent.getStringExtra(EXTRA_VIA) ?: "alarm"
                if (ReminderSchedule.isBlocked(fired.load(now), taskId, reminderId, trigger)) {
                    DeviceLog.add(context, "Reminder deduped ($via)", "already shown · $taskId:$reminderId")
                    return
                }
                if (!Notifications.canPost(context)) {
                    DeviceLog.add(context, "Reminder not shown: notifications are blocked", "$via · $taskId:$reminderId", level = "error")
                } else {
                    DeviceLog.add(context, "Reminder fired ($via)", "$taskId:$reminderId")
                }
                Notifications.post(
                    context,
                    ReminderSchedule.Scheduled(
                        taskId, reminderId, trigger,
                        intent.getStringExtra(EXTRA_TITLE) ?: "Task reminder",
                        intent.getStringExtra(EXTRA_BODY) ?: "",
                        "", tag,
                    ),
                    silent = intent.getBooleanExtra(EXTRA_SILENT, false),
                )
                fired.mark(ReminderSchedule.timedKey(taskId, reminderId, trigger), ReminderSchedule.pairKey(taskId, reminderId), nowMs = now)
                deliver(context, ReminderEvent.Fired(taskId, reminderId, now))
            }
            ACTION_SNOOZE -> {
                DeviceLog.add(context, "Snooze 10m tapped", "$taskId:$reminderId")
                Notifications.cancel(context, tag)
                fired.mark(ReminderSchedule.pairKey(taskId, reminderId), nowMs = now)
                val trigger = intent.getLongExtra(EXTRA_TRIGGER, now)
                // The phone snoozes tasks it has (local alarm); a reminder pushed for a task it doesn't
                // have yet is snoozed by the server instead, so it isn't snoozed twice.
                if (AppStore(snapshotFile(context)).load()?.tasks?.any { it.id == taskId } == true) {
                    Push.reportSnoozedLocally(context, taskId, reminderId, trigger)
                } else {
                    Push.requestServerSnooze(context, taskId, reminderId, intent.getStringExtra(EXTRA_TITLE).orEmpty(), trigger)
                }
                deliver(context, ReminderEvent.Snooze(taskId, reminderId, now))
            }
            ACTION_DONE -> {
                DeviceLog.add(context, "Done tapped", "$taskId:$reminderId")
                Notifications.cancel(context, tag)
                fired.mark(ReminderSchedule.pairKey(taskId, reminderId), nowMs = now)
                Push.reportDone(context, taskId, reminderId, intent.getLongExtra(EXTRA_TRIGGER, now))
                deliver(context, ReminderEvent.Done(taskId, reminderId, now))
            }
            ACTION_REMOTE_DISMISS -> {
                // Snooze / Done on another device: close this copy and don't fire it here again.
                val tags = if (reminderId.isNotEmpty()) listOf(tag) else activeTagsFor(context, taskId)
                tags.forEach { Notifications.cancel(context, it) }
                if (reminderId.isNotEmpty()) fired.mark(ReminderSchedule.pairKey(taskId, reminderId), nowMs = now)
                DeviceLog.add(context, "Closed by another device", "${tags.size} notification(s) · $taskId")
            }
        }
    }

    /** Live app state if it is running, otherwise the saved snapshot (then re-arm alarms from it). */
    private fun deliver(context: Context, event: ReminderEvent) {
        if (ReminderBus.hasListener && ReminderBus.events.tryEmit(event)) return
        var google = false
        val updated = Snapshot.update(AppStore(snapshotFile(context))) { saved ->
            google = saved.tasks.any { it.id == event.taskId && it.source == ItemSource.Google }
            saved.copy(
                tasks = when (event) {
                    is ReminderEvent.Fired -> ReminderSchedule.markFired(saved.tasks, event.taskId, event.reminderId, event.atMs)
                    is ReminderEvent.Snooze -> ReminderSchedule.snooze(
                        saved.tasks, event.taskId, event.reminderId, event.atMs, ReminderSchedule.snoozedReminder(event.atMs),
                    )
                    is ReminderEvent.Done -> ReminderSchedule.done(saved.tasks, event.taskId, event.atMs, Instant.ofEpochMilli(event.atMs).toString()).tasks
                },
            )
        } ?: return // the open app took the change (it re-arms alarms and sends Google edits itself)
        if (event !is ReminderEvent.Fired) {
            ReminderScheduler.reschedule(context, updated.tasks, updated.settings)
            // Done / Snooze on a Google Task with the app closed: send it to Google straight away.
            if (google) GoogleSyncWorker.flushSoon(context)
        }
    }
}

/** Alarms do not survive reboot or clock changes: re-arm them from the saved snapshot. */
class RescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        ReminderScheduler.rescheduleFromSnapshot(context)
    }
}
