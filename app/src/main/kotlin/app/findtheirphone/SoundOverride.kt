package app.findtheirphone

import android.app.NotificationManager
import android.app.NotificationManager.INTERRUPTION_FILTER_ALL
import android.app.NotificationManager.INTERRUPTION_FILTER_NONE
import android.app.NotificationManager.INTERRUPTION_FILTER_PRIORITY
import android.app.NotificationManager.Policy.PRIORITY_CATEGORY_ALARMS
import android.content.Context
import android.media.AudioManager

/** Makes sure an alarm sound can be heard, and puts the alarm volume back after. */
class SoundOverride(private val context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val prefs = context.getSharedPreferences("sound", Context.MODE_PRIVATE)

    fun volume() = audio.getStreamVolume(AudioManager.STREAM_ALARM)

    /** True when Do Not Disturb is on in a way that mutes alarms too. */
    fun alarmsMuted(): Boolean = when (notifications.currentInterruptionFilter) {
        INTERRUPTION_FILTER_NONE -> true
        INTERRUPTION_FILTER_PRIORITY ->
            notifications.isNotificationPolicyAccessGranted &&
                notifications.notificationPolicy.priorityCategories and PRIORITY_CATEGORY_ALARMS == 0
        else -> false
    }

    /**
     * Turns Do Not Disturb off if it would mute the alarm. Returns true if it did.
     * It isn't turned back on: Android would keep it on until someone turned it off
     * by hand, even if it had been on a schedule, and they'd miss calls.
     */
    fun liftDoNotDisturb(): Boolean {
        if (!alarmsMuted() || !notifications.isNotificationPolicyAccessGranted) return false
        notifications.setInterruptionFilter(INTERRUPTION_FILTER_ALL)
        return true
    }

    /** Saved to disk first, so the old volume survives if the app is killed mid-ring. */
    fun raiseVolume() {
        if (!prefs.contains(OLD_VOLUME)) prefs.edit().putInt(OLD_VOLUME, volume()).commit()
        audio.setStreamVolume(AudioManager.STREAM_ALARM, audio.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0)
    }

    fun restoreVolume() {
        if (!prefs.contains(OLD_VOLUME)) return
        audio.setStreamVolume(AudioManager.STREAM_ALARM, prefs.getInt(OLD_VOLUME, 0), 0)
        prefs.edit().remove(OLD_VOLUME).apply()
    }

    private companion object {
        const val OLD_VOLUME = "old_volume"
    }
}
