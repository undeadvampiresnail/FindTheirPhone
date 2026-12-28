package app.findtheirphone

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.IOException

/** The sound this phone makes when it is rung: the chime, or a file picked on this phone. */
object RingSound {
    private const val MAX_BYTES = 20_000_000L
    private val attributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private fun file(c: Context) = File(c.filesDir, "ring_sound")
    private fun settings(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** The picked file's name, or null for the chime. */
    fun name(c: Context): String? = settings(c).getString("ring_sound", null)

    /** A picked file that won't play gives way to the chime, so a ring is never silent because of it. */
    fun player(c: Context): MediaPlayer? =
        (if (name(c) != null) open(file(c)) else null)
            ?: MediaPlayer.create(c, R.raw.chime, attributes, c.getSystemService(AudioManager::class.java).generateAudioSessionId())

    /** Keeps a copy, so the ring still works if the original is moved or deleted. Keep it off the main thread. */
    fun pick(c: Context, from: Uri) {
        val copy = File(c.filesDir, "ring_sound.new")
        try {
            val input = c.contentResolver.openInputStream(from) ?: throw IOException("Nothing to read")
            input.use { source ->
                copy.outputStream().use { to ->
                    val buffer = ByteArray(65_536)
                    var total = 0L
                    while (true) {
                        val n = source.read(buffer)
                        if (n < 0) break
                        total += n
                        if (total > MAX_BYTES) throw IOException("Too big")
                        to.write(buffer, 0, n)
                    }
                }
            }
            (open(copy) ?: throw IOException("Not a sound")).release()
            if (!copy.renameTo(file(c))) throw IOException("Couldn't save it")
        } finally {
            copy.delete()
        }
        settings(c).edit().putString("ring_sound", label(c, from)).apply()
    }

    fun useChime(c: Context) {
        settings(c).edit().remove("ring_sound").apply()
        file(c).delete()
    }

    private fun open(sound: File): MediaPlayer? {
        val player = MediaPlayer()
        return try {
            player.setAudioAttributes(attributes)
            player.setDataSource(sound.path)
            player.prepare()
            player
        } catch (_: Exception) {
            player.release()
            null
        }
    }

    private fun label(c: Context, from: Uri): String = runCatching {
        c.contentResolver.query(from, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull() ?: "Your sound"
}
