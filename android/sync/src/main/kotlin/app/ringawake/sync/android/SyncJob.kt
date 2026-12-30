package app.ringawake.sync.android

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import app.ringawake.core.HOUR
import app.ringawake.sync.Answer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Asks the server for everything when there is a network: every 6 hours, and once after something that could not be done. */
class SyncJob : JobService() {
    private val working = HashMap<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        val sync = Sync.current() ?: return false
        sync.askForAddress()
        working[params.jobId] = CoroutineScope(Dispatchers.Main.immediate).launch {
            val answer = sync.account.synchronize()
            working.remove(params.jobId)
            // The system waits longer each time.
            jobFinished(params, params.jobId == ONCE && answer !is Answer.Done && answer != Answer.SignedOut)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        working.remove(params.jobId)?.cancel()
        return true
    }

    companion object {
        /** Next to that of `KeeperJob`. */
        private const val PERIODIC = 2_000_000_002
        private const val ONCE = 2_000_000_003

        private fun builder(context: Context, id: Int) =
            JobInfo.Builder(id, ComponentName(context, SyncJob::class.java)).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true)

        private fun jobs(context: Context) = context.getSystemService(JobScheduler::class.java)

        internal fun everyFewHours(context: Context) {
            // Scheduling it again would start its 6 hours over.
            if (jobs(context).getPendingJob(PERIODIC) == null) jobs(context).schedule(builder(context, PERIODIC).setPeriodic(6 * HOUR).build())
        }

        internal fun whenPossible(context: Context) {
            // The one that waits keeps its turn: replacing it would start its wait over.
            if (jobs(context).getPendingJob(ONCE) == null) jobs(context).schedule(builder(context, ONCE).build())
        }

        internal fun cancel(context: Context) {
            jobs(context).cancel(PERIODIC)
            jobs(context).cancel(ONCE)
        }
    }
}

/** After the first unlock, an update or a trip. What rings does not wait for this. */
class SyncReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val sync = Sync.current() ?: return
        val result = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                // It could not be read until now.
                sync.account.refresh()
                if (sync.account.synchronize().let { it !is Answer.Done && it != Answer.SignedOut }) SyncJob.whenPossible(context)
            } finally {
                result.finish()
            }
        }
    }
}
