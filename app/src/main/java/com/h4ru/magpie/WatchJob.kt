package com.h4ru.magpie

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Looks at the subscriptions while the app is closed. Android chooses the moment and gives it about ten minutes. */
class WatchJob : JobService() {
    private var job: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val phone = Phone.get(this)
        job = phone.scope.launch {
            try {
                phone.lib.resume()
                phone.lib.subs.look()
                while (phone.lib.items.any { it.running }) delay(1000)
            } finally { jobFinished(params, false) }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean { job?.cancel(); return false }

    companion object {
        private const val ID = 1

        /** Call when the subscriptions or the network setting changed. */
        fun plan(context: Context, on: Boolean, freeOnly: Boolean) {
            val jobs = context.getSystemService(JobScheduler::class.java)
            if (!on) return jobs.cancel(ID)
            val network = if (freeOnly) JobInfo.NETWORK_TYPE_UNMETERED else JobInfo.NETWORK_TYPE_ANY
            if (jobs.getPendingJob(ID)?.extras?.getInt("network") == network) return // planning anew would start the wait again
            // More often than is looked: a run that comes a little early finds nothing to do.
            jobs.schedule(JobInfo.Builder(ID, ComponentName(context, WatchJob::class.java)).setPeriodic(2 * 3_600_000L).setPersisted(true)
                .setRequiredNetworkType(network).setExtras(android.os.PersistableBundle().apply { putInt("network", network) }).build())
        }
    }
}
