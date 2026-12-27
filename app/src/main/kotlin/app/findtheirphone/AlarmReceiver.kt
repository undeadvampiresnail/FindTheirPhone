package app.findtheirphone

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

/** Starts a ring when an alarm set on this phone is due. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val ring = Intent(context, RingService::class.java)
        intent.extras?.let { ring.putExtras(it) }
        context.startForegroundService(ring)
    }

    companion object {
        fun allowed(context: Context) =
            Build.VERSION.SDK_INT < 31 || context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

        /** Android holds any app's alarm for at least 5 seconds, so fewer [seconds] still take 5. */
        fun ringIn(context: Context, seconds: Int, volume: Int, ring: String? = null, from: String? = null) {
            val due = System.currentTimeMillis() + seconds * 1000L
            val extras = RingService.intent(context, volume, ring, from, due).extras!!
            val alarm = PendingIntent.getBroadcast(
                context, 2, Intent(context, AlarmReceiver::class.java).putExtras(extras),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            context.getSystemService(AlarmManager::class.java)
                .setAlarmClock(AlarmManager.AlarmClockInfo(due, null), alarm)
        }
    }
}
