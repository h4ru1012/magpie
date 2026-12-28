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
                phone.lib.autoBackup()
                phone.lib.resume()
                // What waits for its time looks at the clock every other second.
                if (phone.lib.items.any { it.asleep || it.waits }) delay(5000)
                if (params.jobId == ID) phone.lib.subs.look()
                while (phone.lib.items.any { it.running && !it.asleep }) delay(1000)
                if (phone.lib.items.any { it.asleep }) phone.waiting()
            } finally { jobFinished(params, false) }
        }
        return true
    }

    /** True: Android starts it again, for what is not here yet. */
    override fun onStopJob(params: JobParameters): Boolean { job?.cancel(); return params.jobId == LATER && Phone.get(this).lib.items.any { it.running } }

    companion object {
        private const val ID = 1
        private const val LATER = 2

        /** Starts the app when it is night or when it is charged, for what waits for that. */
        fun later(context: Context, night: Boolean, freeOnly: Boolean) {
            val job = JobInfo.Builder(LATER, ComponentName(context, WatchJob::class.java)).setPersisted(true)
                .setRequiredNetworkType(if (freeOnly) JobInfo.NETWORK_TYPE_UNMETERED else JobInfo.NETWORK_TYPE_ANY)
            if (night) {
                val now = java.time.LocalDateTime.now()
                val one = now.toLocalDate().atTime(1, 0).let { if (it.isAfter(now)) it else it.plusDays(1) }
                job.setMinimumLatency(java.time.Duration.between(now, one).toMillis())
            } else job.setRequiresCharging(true)
            context.getSystemService(JobScheduler::class.java).schedule(job.build())
        }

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
