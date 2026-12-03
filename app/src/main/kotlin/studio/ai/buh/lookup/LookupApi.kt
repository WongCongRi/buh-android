package studio.ai.buh.lookup

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import studio.ai.buh.BuildConfig
import studio.ai.buh.logic.Lookup
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * POST {BUH_SERVER_URL}/api/agent/check — the same endpoint the web app calls. The server holds
 * the Gemini key; the app sends only the prompt, the chat so far and (optionally) the agenda.
 */
object LookupApi {
    val configured: Boolean get() = BuildConfig.BUH_SERVER_URL.startsWith("https://")

    class LookupFailed(message: String) : Exception(message)

    /** Throws [IOException] when the network is down, [LookupFailed] with a friendly message otherwise. */
    suspend fun check(body: String): Lookup.Response = withContext(Dispatchers.IO) {
        if (!configured) throw LookupFailed("Lookup isn't connected to the buh. server in this build.")
        val conn = URL("${BuildConfig.BUH_SERVER_URL}/api/agent/check").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 15_000
            conn.readTimeout = 90_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("Accept", "application/json")
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val status = conn.responseCode
            val text = (if (status in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val parsed = Lookup.parseResponse(text)
            if (status !in 200..299) throw LookupFailed(parsed.error ?: "Request failed ($status)")
            parsed
        } finally {
            conn.disconnect()
        }
    }
}
