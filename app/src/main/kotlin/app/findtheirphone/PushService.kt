package app.findtheirphone

import android.content.Context
import com.google.android.gms.tasks.Tasks
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import java.util.concurrent.TimeUnit

/** Receives rings from the other phone, also while this one is asleep. */
class PushService : FirebaseMessagingService() {
    override fun onMessageReceived(message: RemoteMessage) = handle(message.data)

    fun handle(data: Map<String, String>) {
        if (!Server.linked(this)) return
        when (data["type"]) {
            "ring" -> ring(data["ring"] ?: return, data["volume"]?.toIntOrNull() ?: 100, data["name"])
            "stop" -> {
                // Remembered in case the stop overtakes its ring.
                prefs(this).edit().putString("done", data["ring"]).putString("stopped", data["ring"]).apply()
                App.onMain { RingService.stop(data["ring"]) }
            }
            "unlinked" -> Server.forget(this)
        }
    }

    private fun ring(id: String, volume: Int, from: String?) {
        // Google can deliver a message twice.
        if (prefs(this).getString("done", null) == id) return
        prefs(this).edit().putString("done", id).apply()
        try {
            startForegroundService(RingService.intent(this, volume, id, from))
        } catch (_: IllegalStateException) {
            // Google made the message less urgent, so Android won't let it start a ring.
            // An alarm still may, about 5 seconds later.
            AlarmReceiver.ringIn(this, 1, volume, id, from)
        }
    }

    override fun onNewToken(token: String) {
        if (Server.linked(this)) {
            App.background {
                try {
                    Server.state(this, token)
                } catch (_: Exception) {
                    // The daily check-in sends it again.
                }
            }
        }
    }

    companion object {
        private fun prefs(c: Context) = c.getSharedPreferences("push", MODE_PRIVATE)

        fun wasStopped(c: Context, ring: String) = prefs(c).getString("stopped", null) == ring

        /** This phone's push address. Waits for Google, so keep it off the main thread. */
        fun token(): String = Tasks.await(FirebaseMessaging.getInstance().token, 20, TimeUnit.SECONDS)
    }
}
