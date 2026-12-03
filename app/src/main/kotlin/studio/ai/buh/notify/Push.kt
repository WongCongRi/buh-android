package studio.ai.buh.notify

import android.content.Context
import android.content.Intent
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import studio.ai.buh.BuildConfig
import studio.ai.buh.logic.ReminderSchedule
import studio.ai.buh.state.AppStore
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

/**
 * Native replacement for the web's Service Worker push (requirements §1): this device registers with the
 * buh. server as the push endpoint "native-fcm:<FCM token>", owned by the signed-in buh. Cloud account.
 * The server's existing per-account fan-out then delivers reminders scheduled from any device (the web
 * app's /api/push/schedule, Snooze on another device, the 1-minute cron) to this phone even while buh.
 * is closed. Snooze / Done here are reported back exactly like the web Service Worker does.
 *
 * Reminders the phone already knows about still fire from its own AlarmManager alarms; a pushed copy of
 * the same reminder is dropped by the shared fired-key check (same tag/key format as the web).
 */
object Push {
    private const val PREFS = "buh-native-push"
    private const val KEY_ENDPOINT = "endpoint"
    const val PREFIX = "native-fcm:"

    val available: Boolean get() = BuildConfig.FIREBASE_CONFIGURED && BuildConfig.BUH_SERVER_URL.startsWith("https://")

    private fun firebaseReady(context: Context) = available && FirebaseApp.getApps(context).isNotEmpty()

    fun registeredEndpoint(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_ENDPOINT, null)

    private fun setRegistered(context: Context, endpoint: String?) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().apply {
            if (endpoint == null) remove(KEY_ENDPOINT) else putString(KEY_ENDPOINT, endpoint)
        }.apply()
    }

    // ---- requests (queued through WorkManager so they survive being offline, like the web's offline queue) ----

    fun registerSoon(context: Context) {
        if (!firebaseReady(context)) return
        enqueue(context, "push-register", workDataOf(PushWorker.OP to PushWorker.OP_REGISTER))
    }

    /** Sign-out: forget this device on the server (no auth needed: the endpoint is the secret). */
    fun unregister(context: Context) {
        val endpoint = registeredEndpoint(context) ?: return
        setRegistered(context, null)
        if (!firebaseReady(context)) return
        enqueue(context, "push-unregister", workDataOf(PushWorker.OP to PushWorker.OP_UNREGISTER, PushWorker.ENDPOINT to endpoint))
        runCatching { FirebaseMessaging.getInstance().deleteToken() }
    }

    /** Done on a reminder: stop this reminder (and the task's other pending pushes) on every device. */
    fun reportDone(context: Context, taskId: String, reminderId: String, triggerAtMs: Long) =
        reportAction(context, PushWorker.OP_DISMISS, taskId, reminderId, triggerAtMs, complete = true)

    /** Snooze handled on this phone (task is here): just dismiss the server copy so it doesn't nag twice. */
    fun reportSnoozedLocally(context: Context, taskId: String, reminderId: String, triggerAtMs: Long) =
        reportAction(context, PushWorker.OP_DISMISS, taskId, reminderId, triggerAtMs, complete = false)

    /** Snooze for a task this phone doesn't have (pushed from the web): let the server re-send it in 10m. */
    fun requestServerSnooze(context: Context, taskId: String, reminderId: String, title: String, triggerAtMs: Long) =
        reportAction(context, PushWorker.OP_SNOOZE, taskId, reminderId, triggerAtMs, complete = false, title = title)

    private fun reportAction(
        context: Context, op: String, taskId: String, reminderId: String, triggerAtMs: Long, complete: Boolean, title: String = "",
    ) {
        if (!firebaseReady(context) || registeredEndpoint(context) == null || taskId == "test") return
        enqueue(
            context, "push-$op-$taskId-$reminderId",
            workDataOf(
                PushWorker.OP to op, PushWorker.TASK to taskId, PushWorker.REMINDER to reminderId,
                PushWorker.TRIGGER to triggerAtMs, PushWorker.COMPLETE to complete, PushWorker.TITLE to title,
            ),
        )
    }

    private fun enqueue(context: Context, name: String, data: androidx.work.Data) {
        val request = OneTimeWorkRequestBuilder<PushWorker>()
            .setInputData(data)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(name, ExistingWorkPolicy.REPLACE, request)
    }

    // ---- HTTP ------------------------------------------------------------------------------------

    class HttpFailure(val status: Int, val body: String) : IOException("HTTP $status")

    /** POST JSON; returns the response body. Non-2xx throws [HttpFailure] with the server's message. */
    internal suspend fun post(path: String, body: JsonObject, idToken: String?): String = withContext(Dispatchers.IO) {
        val conn = URL("${BuildConfig.BUH_SERVER_URL}$path").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            if (idToken != null) conn.setRequestProperty("Authorization", "Bearer $idToken")
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val status = conn.responseCode
            val text = (if (status in 200..299) conn.inputStream else conn.errorStream)
                ?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            if (status !in 200..299) throw HttpFailure(status, serverError(text))
            text
        } finally {
            conn.disconnect()
        }
    }

    private fun serverError(text: String): String = runCatching {
        Json.parseToJsonElement(text).jsonObject["error"]?.jsonPrimitive?.contentOrNull
    }.getOrNull() ?: text.take(160)

    internal suspend fun idToken(): String? {
        val user = FirebaseAuth.getInstance().currentUser ?: return null
        if (!user.isEmailVerified) return null
        return runCatching { user.getIdToken(false).await().token }.getOrNull()
    }

    internal suspend fun register(context: Context): Boolean {
        val id = idToken() ?: run {
            note(context, "Not registered: sign in to buh. Cloud with a verified account")
            return true // signed out: nothing to register
        }
        val token = try {
            FirebaseMessaging.getInstance().token.await()
        } catch (e: Exception) {
            note(context, "Couldn't get a push token from Firebase: ${e.message ?: e.javaClass.simpleName}")
            throw e
        }
        val endpoint = PREFIX + token
        try {
            post(
                "/api/push/subscribe",
                buildJsonObject {
                    putJsonObject("subscription") {
                        put("endpoint", endpoint)
                        putJsonObject("keys") { put("p256dh", "native-fcm"); put("auth", "native-fcm") }
                    }
                },
                id,
            )
        } catch (e: HttpFailure) {
            note(context, "The buh. server refused this device (HTTP ${e.status}): ${e.body}")
            throw e
        } catch (e: Exception) {
            note(context, "Couldn't reach the buh. server: ${e.message ?: e.javaClass.simpleName}")
            throw e
        }
        setRegistered(context, endpoint)
        note(context, "Registered with the buh. server")
        return true
    }

    // ---- diagnostics (Settings → Notifications) ---------------------------------------------------

    private const val KEY_NOTE = "note"
    private const val KEY_NOTE_AT = "noteAt"
    private const val KEY_LAST_PUSH = "lastPush"
    private const val KEY_LAST_PUSH_AT = "lastPushAt"

    /** The last registration result on this phone, e.g. why it couldn't register. */
    fun note(context: Context, text: String) {
        val bad = text.startsWith("Couldn't") || text.contains("refused") || text.contains("couldn't send")
        DeviceLog.add(context, text, level = if (bad) "error" else "info", source = "app")
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_NOTE, text).putLong(KEY_NOTE_AT, System.currentTimeMillis()).apply()
    }

    fun lastNote(context: Context): Pair<String, Long>? {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val text = p.getString(KEY_NOTE, null) ?: return null
        return text to p.getLong(KEY_NOTE_AT, 0L)
    }

    internal fun notePushReceived(context: Context, what: String) {
        DeviceLog.add(context, "Push received", what)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_LAST_PUSH, what).putLong(KEY_LAST_PUSH_AT, System.currentTimeMillis()).apply()
    }

    fun lastPush(context: Context): Pair<String, Long>? {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val text = p.getString(KEY_LAST_PUSH, null) ?: return null
        return text to p.getLong(KEY_LAST_PUSH_AT, 0L)
    }

    data class LogLine(val ts: Long, val level: String, val message: String, val detail: String?)
    data class Upcoming(val title: String, val triggerAtMs: Long)
    data class Diagnostics(
        val ownedDevices: Int,
        val registeredHere: Boolean,
        val upcoming: List<Upcoming>,
        val scheduledCount: Int,
        val logs: List<LogLine>,
    )

    /** Registers now (not via WorkManager) so a test or log check reflects the current state. */
    private suspend fun ensureRegistered(context: Context): String {
        if (!firebaseReady(context)) throw IllegalStateException("Push isn't available in this build")
        idToken() ?: throw IllegalStateException("Sign in to buh. Cloud with a verified account first")
        registeredEndpoint(context)?.let { return it }
        register(context)
        return registeredEndpoint(context) ?: throw IllegalStateException("This device isn't registered yet")
    }

    /** "Test": the server pushes a test message to this phone through FCM. Returns a short result line. */
    suspend fun sendServerTest(context: Context): String = try {
        val endpoint = ensureRegistered(context)
        post(
            "/api/push/send-test",
            buildJsonObject {
                put("subscription", subscriptionJson(endpoint))
                put("title", "buh. push works")
                put("body", "Reminders from your other devices will arrive here.")
            },
            idToken(),
        )
        note(context, "Test push sent by the server")
        "Sent — it should arrive in a few seconds"
    } catch (e: HttpFailure) {
        // 502 = Firebase refused the send (e.g. the server's FCM permission or project doesn't match).
        val text = "Server couldn't send (HTTP ${e.status}): ${e.body}"
        note(context, text)
        if (e.status == 410 || e.status == 404) setRegistered(context, null)
        text
    } catch (e: Exception) {
        e.message ?: e.javaClass.simpleName
    }

    /** /api/push/logs for this account: devices, upcoming server reminders and recent push events. */
    suspend fun fetchDiagnostics(context: Context): Result<Diagnostics> = runCatching {
        val id = idToken() ?: throw IllegalStateException("Sign in to buh. Cloud with a verified account first")
        val endpoint = registeredEndpoint(context)
        val text = post("/api/push/logs", buildJsonObject { endpoint?.let { put("endpoint", it) } }, id)
        val root = Json.parseToJsonElement(text).jsonObject
        val d = root["diagnostics"]?.jsonObject
        val upcoming = d?.get("nextScheduled")?.jsonArray.orEmpty().mapNotNull { el ->
            val o = el.jsonObject
            val at = o["triggerAtMs"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null
            Upcoming(o["title"]?.jsonPrimitive?.contentOrNull ?: "Task reminder", at)
        }
        val logs = root["logs"]?.jsonArray.orEmpty().mapNotNull { el ->
            val o = el.jsonObject
            LogLine(
                o["ts"]?.jsonPrimitive?.longOrNull ?: return@mapNotNull null,
                o["level"]?.jsonPrimitive?.contentOrNull ?: "info",
                o["message"]?.jsonPrimitive?.contentOrNull ?: "",
                o["detail"]?.jsonPrimitive?.contentOrNull,
            )
        }.sortedByDescending { it.ts }.take(30)
        Diagnostics(
            ownedDevices = d?.get("ownedDeviceCount")?.jsonPrimitive?.intOrNull ?: 0,
            registeredHere = endpoint != null,
            upcoming = upcoming,
            scheduledCount = d?.get("scheduledCount")?.jsonPrimitive?.intOrNull ?: upcoming.size,
            logs = logs,
        )
    }

    internal fun subscriptionJson(endpoint: String) = buildJsonObject {
        put("endpoint", endpoint)
        putJsonObject("keys") { put("p256dh", "native-fcm"); put("auth", "native-fcm") }
    }
}

class PushWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    companion object {
        const val OP = "op"
        const val OP_REGISTER = "register"
        const val OP_UNREGISTER = "unregister"
        const val OP_DISMISS = "dismiss"
        const val OP_SNOOZE = "snooze"
        const val ENDPOINT = "endpoint"
        const val TASK = "taskId"
        const val REMINDER = "reminderId"
        const val TRIGGER = "triggerAtMs"
        const val COMPLETE = "complete"
        const val TITLE = "title"
    }

    override suspend fun doWork(): Result {
        if (FirebaseApp.getApps(applicationContext).isEmpty()) return Result.success()
        return try {
            when (inputData.getString(OP)) {
                OP_REGISTER -> Push.register(applicationContext)
                OP_UNREGISTER -> inputData.getString(ENDPOINT)?.let {
                    Push.post("/api/push/unsubscribe", buildJsonObject { put("endpoint", it) }, null)
                }
                OP_DISMISS -> {
                    val endpoint = Push.registeredEndpoint(applicationContext) ?: return Result.success()
                    Push.post(
                        "/api/push/dismiss",
                        buildJsonObject {
                            put("endpoint", endpoint)
                            put("taskId", inputData.getString(TASK).orEmpty())
                            put("reminderId", inputData.getString(REMINDER).orEmpty())
                            inputData.getLong(TRIGGER, 0L).takeIf { it > 0 }?.let { put("triggerAtMs", JsonPrimitive(it)) }
                            put("completeTask", inputData.getBoolean(COMPLETE, false))
                        },
                        Push.idToken(),
                    )
                }
                OP_SNOOZE -> {
                    val endpoint = Push.registeredEndpoint(applicationContext) ?: return Result.success()
                    Push.post(
                        "/api/push/snooze",
                        buildJsonObject {
                            put("subscription", Push.subscriptionJson(endpoint))
                            put("taskId", inputData.getString(TASK).orEmpty())
                            put("reminderId", inputData.getString(REMINDER).orEmpty())
                            put("taskTitle", inputData.getString(TITLE).orEmpty())
                            put("snoozeMinutes", 10)
                        },
                        Push.idToken(),
                    )
                }
            }
            Result.success()
        } catch (e: Push.HttpFailure) {
            // 4xx: the server refused (e.g. the native-FCM patch isn't deployed yet) — retrying won't help.
            if (e.status in 400..499) Result.success() else Result.retry()
        } catch (e: Exception) {
            if (runAttemptCount < 5) Result.retry() else Result.success()
        }
    }
}

/** Receives the server's data messages and turns them into the same notification an alarm would post. */
class BuhMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        Push.registerSoon(applicationContext)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val d = message.data
        Push.notePushReceived(this, if (d["type"] == "test") "Test push" else d["title"] ?: "Reminder")
        val saved = AppStore(snapshotFile(this)).load()
        val settings = saved?.settings
        val silent = settings?.let { !it.reminderSound } ?: (d["silent"] == "true")
        when (d["type"]) {
            "reminder" -> {
                if (settings != null && !settings.taskRemindersEnabled) return
                val taskId = d["taskId"] ?: return
                val reminderId = d["reminderId"] ?: return
                val trigger = d["triggerAtMs"]?.toLongOrNull() ?: System.currentTimeMillis()
                // Same path as a local alarm: the fired-key check drops a reminder this phone already showed.
                ReminderReceiver().onReceive(
                    this,
                    Intent(this, ReminderReceiver::class.java).setAction(ACTION_FIRE)
                        .putExtra(EXTRA_TASK, taskId).putExtra(EXTRA_REMINDER, reminderId)
                        .putExtra(EXTRA_TAG, d["tag"] ?: ReminderSchedule.tag(taskId, reminderId))
                        .putExtra(EXTRA_TRIGGER, trigger)
                        .putExtra(EXTRA_TITLE, d["title"] ?: "Task reminder")
                        .putExtra(EXTRA_BODY, d["body"].orEmpty())
                        .putExtra(EXTRA_SILENT, silent)
                        .putExtra(EXTRA_VIA, "push"),
                )
            }
            "dismiss" -> {
                // Snooze / Done on another device (server-native-fcm patch, /api/push/dismiss fan-out).
                val taskId = d["taskId"] ?: return
                val reminderId = d["reminderId"].orEmpty()
                ReminderReceiver().onReceive(
                    this,
                    Intent(this, ReminderReceiver::class.java).setAction(ACTION_REMOTE_DISMISS)
                        .putExtra(EXTRA_TASK, taskId).putExtra(EXTRA_REMINDER, reminderId)
                        .putExtra(EXTRA_TAG, ReminderSchedule.tag(taskId, reminderId)),
                )
            }
            "test" -> {
                val now = System.currentTimeMillis()
                Notifications.post(
                    this,
                    ReminderSchedule.Scheduled(
                        "test", "test", now, d["title"] ?: "buh. push notifications active",
                        d["body"] ?: "Pushed from the buh. server", "", "buh-push-test",
                    ),
                    silent,
                )
            }
        }
    }
}

/** Used by Settings to describe the push state without touching Firebase. */
fun pushStatusLabel(context: Context, signedIn: Boolean): String = when {
    !Push.available -> "Not available in this build"
    !signedIn -> "Sign in to buh. Cloud to get them here"
    Push.registeredEndpoint(context) != null -> "On · arrive even when buh. is closed"
    else -> Push.lastNote(context)?.first ?: "Registering this device…"
}
