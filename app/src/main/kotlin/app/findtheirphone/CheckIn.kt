package app.findtheirphone

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context

/** Once a day, tells the server this phone's push address and that it is still there. */
class CheckIn : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        if (!App.connected || !Server.linked(this)) return false
        App.background {
            val failed = try {
                Server.state(this, PushService.token())
                false
            } catch (_: Exception) {
                true
            }
            jobFinished(params, failed)
        }
        return true
    }

    override fun onStopJob(params: JobParameters) = true

    companion object {
        private const val ID = 1

        fun schedule(context: Context) {
            val jobs = context.getSystemService(JobScheduler::class.java)
            if (jobs.getPendingJob(ID) != null) return
            jobs.schedule(
                JobInfo.Builder(ID, ComponentName(context, CheckIn::class.java))
                    .setPeriodic(24 * 3_600_000L)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPersisted(true)
                    .build(),
            )
        }
    }
}
