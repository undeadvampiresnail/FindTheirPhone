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
    private var focus: AudioFocusRequest? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            finish("Stopped")
            return START_NOT_STICKY
        }
        // Android ends the app if a service started this way doesn't do this at once.
        startForeground(RING_ID, ringNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        if (!ringing) ring(intent?.getLongExtra(EXTRA_DUE, 0L) ?: 0L)
        return START_NOT_STICKY
    }

    private fun ring(due: Long) {
        ringing = true
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "findphone:ring")
            .apply { acquire(MAX_RING_MS + 5_000) }

        val volumeBefore = sound.volume()
        val mutedBefore = sound.alarmsMuted()
        val liftedDnd = sound.liftDoNotDisturb()
        sound.raiseVolume()
        // Leaving Do Not Disturb can reset the volume a moment later, so set it again.
        handler.postDelayed({ sound.raiseVolume() }, 700)

        val alarm = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val audio = getSystemService(AudioManager::class.java)
        focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(alarm)
            .build()
            .also { audio.requestAudioFocus(it) }
        player = MediaPlayer.create(this, R.raw.siren, alarm, audio.generateAudioSessionId())?.apply {
            isLooping = true
            start()
        }
        @Suppress("DEPRECATION")
        getSystemService(Vibrator::class.java)
            .vibrate(VibrationEffect.createWaveform(longArrayOf(0, 700, 300), 0), alarm)

        val late = if (due > 0) ", ${(System.currentTimeMillis() - due) / 100 / 10.0} s after the set time" else ""
        LastRing.save(
            this,
            "${if (player == null) "The sound failed to play" else "Rang"}$late. " +
                "Alarm volume was $volumeBefore, now ${sound.volume()}. " +
                "Do Not Disturb ${if (!mutedBefore) "wasn't muting alarms" else if (liftedDnd) "was muting alarms and was turned off" else "was muting alarms and couldn't be turned off"}.",
        )
        if (liftedDnd) tellDndOff()
        handler.postDelayed({ finish("Nobody stopped it, so it ended after 2 minutes") }, MAX_RING_MS)
    }

    private fun finish(how: String) {
        if (ringing) LastRing.add(this, "$how.")
        stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        player?.release()
        getSystemService(Vibrator::class.java).cancel()
        focus?.let { getSystemService(AudioManager::class.java).abandonAudioFocusRequest(it) }
        sound.restoreVolume()
        wakeLock?.let { if (it.isHeld) it.release() }
        ringing = false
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
            .setContentTitle("Your phone is being rung")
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
        private const val ACTION_STOP = "stop"
        private const val EXTRA_DUE = "due"
        private const val RING_ID = 1
        private const val DND_ID = 2

        @Volatile
        var ringing = false
            private set

        /** Called on the main thread when a ring ends, so the Stop screen can close. */
        var onEnd: (() -> Unit)? = null

        fun start(context: Context, due: Long = 0) {
            context.startForegroundService(Intent(context, RingService::class.java).putExtra(EXTRA_DUE, due))
        }

        fun stop(context: Context) {
            if (ringing) context.startService(Intent(context, RingService::class.java).setAction(ACTION_STOP))
        }
    }
}
