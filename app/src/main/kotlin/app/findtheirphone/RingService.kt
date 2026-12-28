package app.findtheirphone

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator

/** Sounds the alarm until someone stops it, for at most [MAX_RING_MS]. */
class RingService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val sound by lazy { SoundOverride(this) }
    private var player: MediaPlayer? = null
    private var ringId: String? = null
    private var volume = 100
    private var fade = 1f
    private var focus: AudioFocusRequest? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            finish("stopped", "Stopped.")
            return START_NOT_STICKY
        }
        from = intent?.getStringExtra(EXTRA_FROM)
        ringId = intent?.getStringExtra(EXTRA_RING)
        volume = intent?.getIntExtra(EXTRA_VOLUME, 100) ?: 100
        // Android ends the app if a service started this way doesn't do this at once.
        startForeground(RING_ID, ringNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        if (ringId?.let { PushService.wasStopped(this, it) } == true) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!ringing) {
            ring(intent?.getLongExtra(EXTRA_DUE, 0L) ?: 0L)
        } else {
            // Rung again while ringing, perhaps louder.
            applyVolume()
        }
        handler.removeCallbacks(timeUp)
        handler.postDelayed(timeUp, MAX_RING_MS)
        report(if (player == null) "failed" else "ringing")
        return START_NOT_STICKY
    }

    private val timeUp = Runnable { finish("ended", "Nobody stopped it, so it ended after 2 minutes.") }

    /** Tells the phone that sent this ring what happened to it. */
    private fun report(status: String) {
        val id = ringId ?: return
        App.background {
            try {
                Server.report(this, id, status)
            } catch (_: Exception) {
                // The other phone then shows that it doesn't know.
            }
        }
    }

    private fun ring(due: Long) {
        ringing = true
        running = this
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "findphone:ring")
            .apply {
                setReferenceCounted(false)
                acquire(MAX_RING_MS + 5_000)
            }

        val volumeBefore = sound.volume()
        val mutedBefore = sound.alarmsMuted()
        val liftedDnd = sound.liftDoNotDisturb()
        fade = FADE_FROM
        sound.setVolume(volume)
        // Leaving Do Not Disturb can reset the volume a moment later, so set it again.
        handler.postDelayed({ sound.setVolume(volume) }, 700)

        val alarm = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val audio = getSystemService(AudioManager::class.java)
        focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(alarm)
            .build()
            .also { audio.requestAudioFocus(it) }
        player = MediaPlayer.create(this, R.raw.chime, alarm, audio.generateAudioSessionId())?.apply {
            isLooping = true
        }
        applyVolume()
        player?.start()
        handler.postDelayed(fadeIn, FADE_STEP_MS)
        @Suppress("DEPRECATION")
        getSystemService(Vibrator::class.java)
            .vibrate(VibrationEffect.createWaveform(longArrayOf(0, 250, 250, 250, 1650), 0), alarm)

        val late = if (due > 0) ", ${(System.currentTimeMillis() - due) / 100 / 10.0} s after the set time" else ""
        LastRing.save(
            this,
            "${if (player == null) "The sound failed to play" else "Rang"}$late. " +
                "Alarm volume was $volumeBefore, now ${sound.volume()}. " +
                "Do Not Disturb ${if (!mutedBefore) "wasn't muting alarms" else if (liftedDnd) "was muting alarms and was turned off" else "was muting alarms and couldn't be turned off"}.",
        )
        if (liftedDnd) tellDndOff()
    }

    /** The phone's own volume steps are coarse, so the player makes the quiet end finer. */
    private fun applyVolume() {
        sound.setVolume(volume)
        val gain = sound.gain(volume) * fade
        player?.setVolume(gain, gain)
    }

    /** Starts softly and reaches the chosen volume after a few seconds. */
    private val fadeIn = object : Runnable {
        override fun run() {
            fade = (fade + (1 - FADE_FROM) * FADE_STEP_MS / FADE_MS).coerceAtMost(1f)
            val gain = sound.gain(volume) * fade
            player?.setVolume(gain, gain)
            if (fade < 1f) handler.postDelayed(this, FADE_STEP_MS)
        }
    }

    private fun finish(status: String, words: String) {
        if (ringing) {
            LastRing.add(this, words)
            report(status)
        }
        stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        player?.release()
        getSystemService(Vibrator::class.java).cancel()
        focus?.let { getSystemService(AudioManager::class.java).abandonAudioFocusRequest(it) }
        sound.restoreVolume()
        // Keeps the phone awake just long enough to send the last report.
        wakeLock?.acquire(5_000)
        ringing = false
        running = null
        onEnd?.invoke()
        super.onDestroy()
    }

    private fun channel(id: String, name: String, importance: Int): String {
        val c = NotificationChannel(id, name, importance)
        // The service makes the sound and the vibration itself.
        c.setSound(null, null)
        c.enableVibration(false)
        c.setBypassDnd(true)
        c.lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        getSystemService(NotificationManager::class.java).createNotificationChannel(c)
        return id
    }

    private fun ringNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, RingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, RingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, channel("ring", "Ringing", NotificationManager.IMPORTANCE_HIGH))
            .setSmallIcon(R.drawable.ic_ring)
            .setContentTitle(title())
            .setContentText("Tap Stop to end the alarm.")
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setContentIntent(open)
            .setFullScreenIntent(open, true)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .apply { if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE) }
            .build()
    }

    private fun tellDndOff() {
        val n = Notification.Builder(this, channel("notes", "Notes", NotificationManager.IMPORTANCE_DEFAULT))
            .setSmallIcon(R.drawable.ic_ring)
            .setContentTitle("Do Not Disturb is off now")
            .setContentText("It was muting alarms. Turn it back on if you still want it.")
            .setAutoCancel(true)
            .build()
        getSystemService(NotificationManager::class.java).notify(DND_ID, n)
    }

    companion object {
        const val MAX_RING_MS = 2 * 60_000L
        private const val FADE_FROM = 0.2f
        private const val FADE_MS = 6_000L
        private const val FADE_STEP_MS = 200L
        private const val ACTION_STOP = "stop"
        private const val EXTRA_DUE = "due"
        private const val EXTRA_VOLUME = "volume"
        private const val EXTRA_RING = "ring"
        private const val EXTRA_FROM = "from"
        private const val RING_ID = 1
        private const val DND_ID = 2

        @Volatile
        var ringing = false
            private set

        /** Who is ringing, or null for a test on this phone. */
        var from: String? = null
            private set

        private var running: RingService? = null

        /** Called on the main thread when a ring ends, so the Stop screen can close. */
        var onEnd: (() -> Unit)? = null

        fun title() = from?.let { "$it is ringing your phone" } ?: "Test ring"

        fun intent(context: Context, volume: Int, ring: String? = null, from: String? = null, due: Long = 0): Intent =
            Intent(context, RingService::class.java)
                .putExtra(EXTRA_VOLUME, volume)
                .putExtra(EXTRA_RING, ring)
                .putExtra(EXTRA_FROM, from)
                .putExtra(EXTRA_DUE, due)

        /** Call on the main thread. */
        fun stop() {
            running?.finish("stopped", "Stopped.")
        }

        /** Stops the ring only if it is still the one with this id. */
        fun stop(ring: String?) {
            if (running?.ringId == ring) stop()
        }
    }
}
