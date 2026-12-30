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
        /** False for a build made without a server: it can only ring its own phone. Changed by tests. */
        var connected = BuildConfig.SERVER_URL.isNotEmpty() && BuildConfig.FCM_APP_ID.isNotEmpty()

        private val urgent = Executors.newSingleThreadExecutor()
        private val background = Executors.newSingleThreadExecutor()
        private val slow = Executors.newSingleThreadExecutor()
        private val main = Handler(Looper.getMainLooper())

        /** For what a person is waiting for. Nothing else goes here, so that a ring never has to queue. */
        fun urgent(work: () -> Unit) = urgent.execute(work)

        /** For short talks with the server that nobody is waiting for. */
        fun background(work: () -> Unit) = background.execute(work)

        /** For downloads and copying files. */
        fun slow(work: () -> Unit) = slow.execute(work)

        fun onMain(work: () -> Unit) {
            main.post(work)
        }
    }
}
