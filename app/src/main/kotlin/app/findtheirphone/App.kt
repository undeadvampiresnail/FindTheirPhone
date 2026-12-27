package app.findtheirphone

import android.app.Application
import android.os.Handler
import android.os.Looper
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import java.util.concurrent.Executors

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        if (!connected) return
        // Set up here, not in a file in the repo, because the repo is public.
        FirebaseApp.initializeApp(
            this,
            FirebaseOptions.Builder()
                .setProjectId(BuildConfig.FCM_PROJECT_ID)
                .setApplicationId(BuildConfig.FCM_APP_ID)
                .setApiKey(BuildConfig.FCM_API_KEY)
                .setGcmSenderId(BuildConfig.FCM_SENDER_ID)
                .build(),
        )
        CheckIn.schedule(this)
    }

    companion object {
        /** False for a build made without a server: it can only ring its own phone. */
        val connected = BuildConfig.SERVER_URL.isNotEmpty() && BuildConfig.FCM_APP_ID.isNotEmpty()

        private val thread = Executors.newSingleThreadExecutor()
        private val main = Handler(Looper.getMainLooper())

        fun background(work: () -> Unit) = thread.execute(work)

        fun onMain(work: () -> Unit) {
            main.post(work)
        }
    }
}
