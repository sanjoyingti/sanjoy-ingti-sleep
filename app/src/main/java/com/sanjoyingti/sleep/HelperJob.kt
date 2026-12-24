package com.sanjoyingti.sleep

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.sanjoyingti.sleep.calls.Wifi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/**
 * The app's helper ends when the phone restarts, and starting it again takes Wi-Fi. This waits for that, so the
 * helper is there when the user is away from Wi-Fi later on.
 */
class HelperJob : JobService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onStartJob(params: JobParameters): Boolean {
        scope.launch { jobFinished(params, cutter.helper.startQuietly()) }
        return true
    }

    /** Wi-Fi is gone again, so it goes on waiting. */
    override fun onStopJob(params: JobParameters): Boolean = true

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val ID = 1

        fun schedule(context: Context) {
            val state = context.store.now
            if (!state.hasCut && !(state.callMode == CallMode.NOT_REACHABLE && state.keepsInternet)) return
            val job = JobInfo.Builder(ID, ComponentName(context, HelperJob::class.java))
                .setRequiredNetwork(Wifi.REQUEST)
                .setBackoffCriteria(TimeUnit.MINUTES.toMillis(15), JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .build()
            context.getSystemService(JobScheduler::class.java).schedule(job)
        }
    }
}
