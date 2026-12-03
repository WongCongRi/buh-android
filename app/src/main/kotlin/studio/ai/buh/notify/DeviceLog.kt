package studio.ai.buh.notify

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * This phone's notification debug log (plan Phase 3, requirement 1.4): alarms armed / fired / deduped,
 * pushes received, Snooze / Done taken, registration results. Shown in Settings → Notifications next to
 * the server's log, with the web's filters (All / Issues / Server / Device / App). Kept on the device
 * only, capped at 400 entries like notifLogs.ts, and never synced (no PII: task ids and titles stay here).
 */
object DeviceLog {
    @Serializable
    data class Entry(
        val ts: Long,
        /** "info" | "warn" | "error" */
        val level: String,
        /** "device" (alarms, notifications, FCM) or "app" (sync, registration) */
        val source: String,
        val message: String,
        val detail: String? = null,
    )

    private const val PREFS = "buh-device-log"
    private const val MAX = 400
    private val serializer = ListSerializer(Entry.serializer())
    private val json = Json { ignoreUnknownKeys = true }

    @Synchronized
    fun load(context: Context): List<Entry> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("entries", null) ?: return emptyList()
        return runCatching { json.decodeFromString(serializer, raw) }.getOrDefault(emptyList())
    }

    @Synchronized
    fun add(context: Context, message: String, detail: String? = null, level: String = "info", source: String = "device") {
        val next = (load(context) + Entry(System.currentTimeMillis(), level, source, message.take(200), detail?.take(300))).takeLast(MAX)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("entries", json.encodeToString(serializer, next)).apply()
    }

    @Synchronized
    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove("entries").apply()
    }
}
