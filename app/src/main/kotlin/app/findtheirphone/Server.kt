package app.findtheirphone

import android.content.Context
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** What the server knows: who this phone is linked to, and how its last ring went. */
data class LinkState(
    val partner: String?,
    val partnerId: String?,
    val partnerSeen: Long,
    val ring: String?,
    val ringStatus: String?,
    /** Seconds until the other phone started to ring. */
    val ringTook: Int = 0,
) {
    companion object {
        val NONE = LinkState(null, null, 0, null, null)
    }
}

/** An answer from the server that says no, in words for the person. */
class ServerProblem(val status: Int, message: String) : Exception(message)

/** Talks to the server. Every call here waits for the network, so keep it off the main thread. */
object Server {
    /** Changed by tests. */
    var url = BuildConfig.SERVER_URL

    private fun prefs(c: Context) = c.getSharedPreferences("link", Context.MODE_PRIVATE)

    fun linked(c: Context) = prefs(c).contains("auth")

    /** What the server last said, for showing before it answers again. */
    fun known(c: Context) = prefs(c).let {
        LinkState(it.getString("partner", null), it.getString("partner_id", null), it.getLong("seen", 0), null, null)
    }

    /** Starts a link and returns the code to type on the other phone. */
    fun link(c: Context, name: String, push: String): String {
        val r = post(c, "link", JSONObject().put("name", name).put("push", push), auth = false)
        keep(c, r)
        return r.getString("code")
    }

    fun join(c: Context, name: String, push: String, code: String): LinkState =
        keep(c, post(c, "join", JSONObject().put("name", name).put("push", push).put("code", code), auth = false))

    /** A code for a new phone, which takes the place of the one linked now. */
    fun newCode(c: Context): String = post(c, "code", JSONObject()).getString("code")

    fun state(c: Context, push: String? = null) = read(c, post(c, "state", JSONObject().put("push", push ?: "")))

    fun ring(c: Context, volume: Int) = read(c, post(c, "ring", JSONObject().put("volume", volume)))

    /**
     * Rings, and keeps trying while the connection is bad, for at most [forMs].
     * A phone that just woke up or changed networks often fails at first.
     * Calls [again] before each new try, and gives up early once [cancelled].
     */
    fun ringPatiently(c: Context, volume: Int, forMs: Long = 40_000, cancelled: () -> Boolean, again: () -> Unit): LinkState =
        patiently(forMs, cancelled, again) { ring(c, volume) }

    private fun <T> patiently(forMs: Long, cancelled: () -> Boolean = { false }, again: () -> Unit = {}, work: () -> T): T {
        val end = System.nanoTime() + forMs * 1_000_000
        while (true) {
            try {
                return work()
            } catch (e: IOException) {
                if (cancelled() || System.nanoTime() > end) throw e
                again()
                Thread.sleep(1_000)
                if (cancelled()) throw e
            }
        }
    }

    fun stop(c: Context) = read(c, post(c, "stop", JSONObject()))

    fun report(c: Context, ring: String, status: String) {
        patiently(20_000) { post(c, "report", JSONObject().put("ring", ring).put("status", status)) }
    }

    fun unlink(c: Context) {
        try {
            post(c, "unlink", JSONObject())
        } catch (e: ServerProblem) {
            if (e.status != 401) throw e
        }
        forget(c)
    }

    fun forget(c: Context) = prefs(c).edit().clear().apply()

    private fun keep(c: Context, r: JSONObject): LinkState {
        prefs(c).edit().clear()
            .putString("auth", "${r.getString("link")}.${r.getString("phone")}.${r.getString("secret")}")
            .commit()
        return read(c, r)
    }

    private fun read(c: Context, r: JSONObject): LinkState {
        val partner = r.optJSONObject("partner")
        val ring = r.optJSONObject("ring")
        val state = LinkState(
            partner?.getString("name"),
            partner?.getString("id"),
            partner?.getLong("seen") ?: 0,
            ring?.getString("id"),
            ring?.getString("status"),
            ring?.optInt("took") ?: 0,
        )
        if (linked(c)) prefs(c).edit().putString("partner", state.partner).putString("partner_id", state.partnerId).putLong("seen", state.partnerSeen).apply()
        return state
    }

    private fun post(c: Context, path: String, body: JSONObject, auth: Boolean = true): JSONObject {
        val key = prefs(c).getString("auth", null)
        if (auth && key == null) throw ServerProblem(401, "This phone is not linked.")
        val connection = URL("$url/$path").openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 4_000
            connection.readTimeout = 15_000
            connection.requestMethod = "POST"
            connection.doOutput = true
            connection.setRequestProperty("content-type", "application/json")
            if (auth) connection.setRequestProperty("authorization", "Bearer $key")
            connection.outputStream.use { it.write(body.toString().toByteArray()) }
            val status = connection.responseCode
            val stream = if (status < 400) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            val answer = try { JSONObject(text) } catch (_: Exception) { JSONObject() }
            if (status >= 400) {
                // The other phone unlinked, or a new phone took this one's place.
                if (auth && status == 401 && prefs(c).getString("auth", null) == key) forget(c)
                throw ServerProblem(status, answer.optString("error").ifEmpty { "The server had a problem. Try again." })
            }
            return answer
        } finally {
            connection.disconnect()
        }
    }
}
