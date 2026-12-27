package app.findtheirphone

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

/** Rings when a test alarm set on this phone is due. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        RingService.start(context, intent.getLongExtra("due", 0L))
    }

    companion object {
        fun allowed(context: Context) =
            Build.VERSION.SDK_INT < 31 || context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

        /** Android holds any app's alarm for at least 5 seconds, so [seconds] must be more. */
        fun ringIn(context: Context, seconds: Int) {
            val due = System.currentTimeMillis() + seconds * 1000L
            val ring = PendingIntent.getBroadcast(
                context, 2, Intent(context, AlarmReceiver::class.java).putExtra("due", due),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            context.getSystemService(AlarmManager::class.java)
                .setAlarmClock(AlarmManager.AlarmClockInfo(due, null), ring)
        }
    }
}
