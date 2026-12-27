package app.findtheirphone

import android.content.Context

/** What happened on the last ring, shown on the main screen. */
object LastRing {
    private fun prefs(c: Context) = c.getSharedPreferences("last_ring", Context.MODE_PRIVATE)

    fun save(c: Context, text: String) = prefs(c).edit().putString("text", text).apply()

    fun add(c: Context, text: String) = save(c, "${read(c).orEmpty()} $text")

    fun read(c: Context): String? = prefs(c).getString("text", null)
}
