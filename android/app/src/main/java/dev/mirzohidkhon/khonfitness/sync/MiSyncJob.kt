package dev.mirzohidkhon.khonfitness.sync

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import dev.mirzohidkhon.khonfitness.KhonApp
import kotlinx.coroutines.*

class MiSyncJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var running: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        running?.cancel()
        running = scope.launch {
            try {
                (application as KhonApp).miSync.background()
            } finally {
                if (isActive) jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running?.cancel()
        return false
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    internal companion object {
        const val ID = 3817

        fun scheduled(context: Context): Boolean = runCatching {
            context.getSystemService(JobScheduler::class.java).getPendingJob(ID) != null
        }.getOrDefault(false)

        fun schedule(context: Context, enabled: Boolean): Boolean = runCatching {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            val existing = scheduler.getPendingJob(ID)
            if (!enabled) {
                if (existing != null) scheduler.cancel(ID)
                false
            } else if (existing != null) true
            else {
                val job = JobInfo.Builder(ID, ComponentName(context, MiSyncJob::class.java))
                    .setPeriodic(30 * 60_000L).setPersisted(true).build()
                scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS
            }
        }.getOrDefault(false)
    }
}
