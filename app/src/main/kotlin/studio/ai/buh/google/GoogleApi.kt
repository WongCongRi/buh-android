package studio.ai.buh.google

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import studio.ai.buh.logic.DriveNotes
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject
import studio.ai.buh.logic.GoogleMapping
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant

/** Google needs the user to (re)approve access: shown as the single "Reconnect Google" banner. */
class GoogleAuthRequired : Exception("Google access needs to be approved again")

/** A non-auth HTTP failure from a Google API. */
class GoogleApiException(val status: Int, message: String) : Exception(message)

/**
 * OAuth for Google Tasks + Calendar through the Play services AuthorizationClient.
 *
 * Unlike the web app (a PWA that can only get a token from an interactive popup), Android can
 * refresh access silently once the user has approved it once, including from background work.
 * The access token lives in memory only and is never written to disk (requirement 5).
 */
object GoogleAuth {
    private val scopes = listOf(Scope(GoogleMapping.SCOPE_TASKS), Scope(GoogleMapping.SCOPE_CALENDAR_EVENTS))
    private const val TOKEN_TTL_MS = 50 * 60 * 1000L

    @Volatile private var cachedToken: String? = null
    @Volatile private var cachedAt = 0L

    sealed interface Outcome {
        data class Granted(val token: String, val email: String?) : Outcome
        data class NeedsConsent(val intent: PendingIntent) : Outcome
        data class Failed(val error: Exception) : Outcome
    }

    /** The account signed in to buh. Cloud, so one Google sign-in covers both (no second account picker). */
    @Volatile var accountEmail: String? = null

    /**
     * Notes → Google Drive is on: also ask for drive.file, the narrowest Drive scope (buh. can only
     * see the files and folders it created itself, never the rest of the user's Drive).
     */
    @Volatile var includeDrive = false
    private const val SCOPE_DRIVE_FILE = "https://www.googleapis.com/auth/drive.file"

    private fun request(): AuthorizationRequest {
        val requested = if (includeDrive) scopes + Scope(SCOPE_DRIVE_FILE) else scopes
        val builder = AuthorizationRequest.builder().setRequestedScopes(requested)
        accountEmail?.takeIf { it.contains('@') }?.let { builder.setAccount(android.accounts.Account(it, "com.google")) }
        return builder.build()
    }

    private fun remember(result: AuthorizationResult): Outcome {
        val token = result.accessToken ?: return Outcome.Failed(IOException("No access token"))
        cachedToken = token
        cachedAt = System.currentTimeMillis()
        @Suppress("DEPRECATION")
        val email = runCatching { result.toGoogleSignInAccount()?.email }.getOrNull()
        return Outcome.Granted(token, email)
    }

    /** Silent when access was already approved; otherwise returns the consent screen to show. */
    suspend fun authorize(context: Context): Outcome = try {
        val result = Identity.getAuthorizationClient(context.applicationContext).authorize(request()).await()
        val pending = result.pendingIntent
        if (result.hasResolution() && pending != null) Outcome.NeedsConsent(pending) else remember(result)
    } catch (e: Exception) {
        Outcome.Failed(e)
    }

    /** Result of the consent screen launched from [Outcome.NeedsConsent]. */
    fun fromConsent(context: Context, data: Intent?): Outcome = try {
        remember(Identity.getAuthorizationClient(context.applicationContext).getAuthorizationResultFromIntent(data))
    } catch (e: Exception) {
        Outcome.Failed(e)
    }

    /** A valid access token, refreshed silently when needed. */
    suspend fun token(context: Context, forceRefresh: Boolean): String {
        val cached = cachedToken
        if (!forceRefresh && cached != null && System.currentTimeMillis() - cachedAt < TOKEN_TTL_MS) return cached
        if (cached != null) {
            cachedToken = null
            if (forceRefresh) withContext(Dispatchers.IO) { runCatching { GoogleAuthUtil.clearToken(context.applicationContext, cached) } }
        }
        return when (val outcome = authorize(context)) {
            is Outcome.Granted -> outcome.token
            is Outcome.NeedsConsent -> throw GoogleAuthRequired()
            is Outcome.Failed -> throw IOException("Google authorization unavailable", outcome.error)
        }
    }

    /** Drop the cached token (e.g. after the requested scopes changed). */
    fun invalidate() {
        cachedToken = null
    }

    fun forget(context: Context) {
        val cached = cachedToken
        cachedToken = null
        if (cached != null) runCatching { GoogleAuthUtil.clearToken(context.applicationContext, cached) }
    }
}

/** Minimal REST client for the Google Tasks v1 and Calendar v3 endpoints the web app uses. */
class GoogleApi(private val token: suspend (forceRefresh: Boolean) -> String) {
    private val json = Json { ignoreUnknownKeys = true }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private suspend fun call(method: String, url: String, body: JsonObject? = null, okMissing: Boolean = false): JsonObject? {
        val text = callRaw(method, url, body?.toString()?.toByteArray(Charsets.UTF_8), "application/json; charset=utf-8", okMissing)
        return if (text.isNullOrBlank()) null else json.parseToJsonElement(text).jsonObject
    }

    private suspend fun callRaw(method: String, url: String, body: ByteArray?, contentType: String?, okMissing: Boolean = false): String? {
        var bearer = token(false)
        for (attempt in 0..1) {
            val (code, text) = withContext(Dispatchers.IO) { send(method, url, body, contentType, bearer) }
            when {
                code in 200..299 -> return text
                okMissing && (code == 404 || code == 410) -> return null
                code == 401 && attempt == 0 -> bearer = token(true)
                code == 401 -> throw GoogleAuthRequired()
                code == 403 && (text.contains("insufficient", ignoreCase = true) || text.contains("SCOPE", ignoreCase = false)) ->
                    throw GoogleAuthRequired()
                else -> throw GoogleApiException(code, "Google API $method failed ($code)")
            }
        }
        throw GoogleAuthRequired()
    }

    private fun send(method: String, url: String, body: ByteArray?, contentType: String?, bearer: String): Pair<Int, String> {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 20_000
            conn.readTimeout = 25_000
            // HttpURLConnection has no PATCH: Google APIs accept the method override header.
            if (method == "PATCH") {
                conn.requestMethod = "POST"
                conn.setRequestProperty("X-HTTP-Method-Override", "PATCH")
            } else {
                conn.requestMethod = method
            }
            conn.setRequestProperty("Authorization", "Bearer $bearer")
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", contentType ?: "application/json; charset=utf-8")
                conn.outputStream.use { it.write(body) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            return code to text
        } finally {
            conn.disconnect()
        }
    }

    // ---- Tasks -------------------------------------------------------------------------------

    /** GETs up to [maxPages] pages of [url] (each with the previous page's token), collecting [items]. */
    private suspend fun <T> paged(url: String, maxPages: Int, items: (JsonObject?) -> List<T>): List<T> {
        val out = mutableListOf<T>()
        var pageToken: String? = null
        repeat(maxPages) {
            val page = call("GET", url + (pageToken?.let { "&pageToken=${enc(it)}" } ?: ""))
            out += items(page)
            pageToken = GoogleMapping.nextPageToken(page) ?: return out
        }
        return out
    }

    suspend fun taskLists(): List<GoogleMapping.TaskList> = paged("$TASKS/users/@me/lists?maxResults=100", 5, GoogleMapping::taskLists)

    suspend fun createTaskList(title: String): GoogleMapping.TaskList {
        val created = call("POST", "$TASKS/users/@me/lists", JsonObject(mapOf("title" to JsonPrimitive(title))))
        return GoogleMapping.taskLists(JsonObject(mapOf("items" to JsonArray(listOfNotNull(created))))).firstOrNull()
            ?: throw GoogleApiException(500, "Google Tasks returned an invalid list")
    }

    /** Rename a Google Task list in place. Null when the list no longer exists. */
    suspend fun renameTaskList(listId: String, title: String): JsonObject? =
        call("PATCH", "$TASKS/users/@me/lists/${enc(listId)}", JsonObject(mapOf("title" to JsonPrimitive(title))), okMissing = true)

    suspend fun tasks(listId: String): List<JsonObject> =
        paged("$TASKS/lists/${enc(listId)}/tasks?showCompleted=true&showHidden=true&maxResults=100", 20, GoogleMapping::items)

    suspend fun insertTask(listId: String, body: JsonObject): JsonObject =
        call("POST", "$TASKS/lists/${enc(listId)}/tasks", body) ?: throw GoogleApiException(500, "Empty Google Tasks response")

    /** Returns null when the task no longer exists in Google (deleted elsewhere). */
    suspend fun patchTask(listId: String, taskId: String, body: JsonObject): JsonObject? =
        call("PATCH", "$TASKS/lists/${enc(listId)}/tasks/${enc(taskId)}", body, okMissing = true)

    suspend fun deleteTask(listId: String, taskId: String) {
        call("DELETE", "$TASKS/lists/${enc(listId)}/tasks/${enc(taskId)}", okMissing = true)
    }

    // ---- Calendar ----------------------------------------------------------------------------

    suspend fun events(timeMin: Instant, timeMax: Instant): List<JsonObject> = paged(
        "$CALENDAR/calendars/primary/events?singleEvents=true&orderBy=startTime&maxResults=250" +
            "&timeMin=${enc(timeMin.toString())}&timeMax=${enc(timeMax.toString())}",
        4, GoogleMapping::items,
    )

    suspend fun insertEvent(body: JsonObject): JsonObject =
        call("POST", "$CALENDAR/calendars/primary/events", body) ?: throw GoogleApiException(500, "Empty Google Calendar response")

    suspend fun patchEvent(eventId: String, body: JsonObject): JsonObject? =
        call("PATCH", "$CALENDAR/calendars/primary/events/${enc(eventId)}", body, okMissing = true)

    suspend fun deleteEvent(eventId: String) {
        call("DELETE", "$CALENDAR/calendars/primary/events/${enc(eventId)}", okMissing = true)
    }

    // ---- Drive (notes as Google Docs; drive.file scope = only files buh. created) ---------------

    /** Every folder and Doc buh. created (drive.file can't see anything else in the user's Drive). */
    suspend fun driveFiles(mimeType: String): List<JsonObject> = paged(
        "$DRIVE/files?q=${enc("mimeType='$mimeType' and trashed=false")}&spaces=drive&pageSize=200" +
            "&fields=${enc("nextPageToken,files(id,name,modifiedTime,parents,appProperties)")}",
        20,
    ) { page -> (page?.get("files") as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty() }

    suspend fun createFolder(name: String, parentId: String?, appProperties: Map<String, String>): JsonObject {
        val meta = buildMeta(name, DriveNotes.FOLDER_MIME, parentId?.let { listOf(it) }, appProperties)
        return call("POST", "$DRIVE/files?fields=${enc(FILE_FIELDS)}", meta) ?: throw GoogleApiException(500, "Empty Drive response")
    }

    /** Upload plain text converted to a Google Doc. */
    suspend fun createDoc(name: String, parentId: String, appProperties: Map<String, String>, text: String): JsonObject {
        val meta = buildMeta(name, DriveNotes.DOC_MIME, listOf(parentId), appProperties)
        val (bytes, type) = multipart(meta, text)
        val raw = callRaw("POST", "$UPLOAD/files?uploadType=multipart&fields=${enc(FILE_FIELDS)}", bytes, type)
        return raw?.let { json.parseToJsonElement(it).jsonObject } ?: throw GoogleApiException(500, "Empty Drive response")
    }

    /** Replace a Doc's name, folder and text. Null when the file is gone. */
    suspend fun updateDoc(fileId: String, name: String, addParent: String?, removeParent: String?, text: String): JsonObject? {
        val meta = buildMeta(name, null, null, null)
        val (bytes, type) = multipart(meta, text)
        val parents = (addParent?.let { "&addParents=${enc(it)}" } ?: "") + (removeParent?.let { "&removeParents=${enc(it)}" } ?: "")
        val raw = callRaw("PATCH", "$UPLOAD/files/${enc(fileId)}?uploadType=multipart&fields=${enc(FILE_FIELDS)}$parents", bytes, type, okMissing = true)
        return raw?.takeIf { it.isNotBlank() }?.let { json.parseToJsonElement(it).jsonObject }
    }

    /** Rename a Drive file or folder in place. Null when it no longer exists. */
    suspend fun renameFile(fileId: String, name: String): JsonObject? =
        call("PATCH", "$DRIVE/files/${enc(fileId)}", JsonObject(mapOf("name" to JsonPrimitive(name))), okMissing = true)

    /** Move to Drive's trash (recoverable for 30 days), never a permanent delete. */
    suspend fun trashFile(fileId: String) {
        call("PATCH", "$DRIVE/files/${enc(fileId)}", JsonObject(mapOf("trashed" to JsonPrimitive(true))), okMissing = true)
    }

    /** A Doc's text; null when the file is gone. */
    suspend fun exportText(fileId: String): String? =
        callRaw("GET", "$DRIVE/files/${enc(fileId)}/export?mimeType=text%2Fplain", null, null, okMissing = true)

    private fun buildMeta(name: String, mimeType: String?, parents: List<String>?, appProperties: Map<String, String>?) = JsonObject(
        buildMap {
            put("name", JsonPrimitive(name))
            if (mimeType != null) put("mimeType", JsonPrimitive(mimeType))
            if (parents != null) put("parents", JsonArray(parents.map { JsonPrimitive(it) }))
            if (appProperties != null) {
                put("appProperties", JsonObject(appProperties.mapValues { JsonPrimitive(it.value) }))
            }
        },
    )

    private fun multipart(meta: JsonObject, text: String): Pair<ByteArray, String> {
        val boundary = "buh" + java.util.UUID.randomUUID().toString().replace("-", "")
        val body = buildString {
            append("--").append(boundary).append("\r\n")
            append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
            append(meta.toString()).append("\r\n")
            append("--").append(boundary).append("\r\n")
            append("Content-Type: text/plain; charset=UTF-8\r\n\r\n")
            append(text).append("\r\n")
            append("--").append(boundary).append("--")
        }
        return body.toByteArray(Charsets.UTF_8) to "multipart/related; boundary=$boundary"
    }

    private companion object {
        const val TASKS = "https://tasks.googleapis.com/tasks/v1"
        const val CALENDAR = "https://www.googleapis.com/calendar/v3"
        const val DRIVE = "https://www.googleapis.com/drive/v3"
        const val UPLOAD = "https://www.googleapis.com/upload/drive/v3"
        const val FILE_FIELDS = "id,name,modifiedTime,parents,appProperties"
    }
}
