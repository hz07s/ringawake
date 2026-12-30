package app.ringawake.ring

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import app.ringawake.core.HOUR
import app.ringawake.core.Wake

/** Works outside the main thread; the system keeps the phone awake until it finishes. */
private fun BroadcastReceiver.work(context: Context, block: RingController.() -> Unit) {
    val result = goAsync()
    val ring = RingController.of(context)
    ring.post {
        try {
            ring.block()
        } finally {
            result.finish()
        }
    }
}

/** An alarm went off, or a button of a notification was pressed. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            RING -> work(context) { tick(Wake.ALARM) }
            WATCH -> work(context) { tick(Wake.WATCHDOG) }
            STOP -> goAsync().let { RingController.of(context).stop(it::finish) }
            SNOOZE -> goAsync().let { RingController.of(context).snooze(it::finish) }
            AWAKE -> goAsync().let { RingController.of(context).awake(it::finish) }
        }
    }

    internal companion object {
        const val RING = "app.ringawake.RING"
        const val WATCH = "app.ringawake.WATCH"
        const val STOP = "app.ringawake.STOP"
        const val SNOOZE = "app.ringawake.SNOOZE"
        const val AWAKE = "app.ringawake.AWAKE"
    }
}

/** Reboot, update, clock, time zone or permission of alarms: whatever was programmed may be gone or wrong. */
class SystemReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val wake = when (intent.action) {
            Intent.ACTION_LOCKED_BOOT_COMPLETED, Intent.ACTION_BOOT_COMPLETED -> Wake.BOOT
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> Wake.CLOCK
            else -> Wake.APP
        }
        work(context) {
            if (wake == Wake.BOOT) boots.told()
            tick(wake)
            KeeperJob.schedule(app)
        }
    }
}

/**
 * A second net. Some brands erase the alarms of an app or do not tell it that the phone was rebooted. The system keeps
 * this job by itself: every hour or so it checks that the alarms are set and warns of what was lost.
 */
class KeeperJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val ring = RingController.of(this)
        ring.post {
            try {
                ring.tick(Wake.KEEPER)
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = true

    companion object {
        /** Far from those of WorkManager, which count from 0. */
        private const val ID = 2_000_000_001

        fun schedule(context: Context) {
            val jobs = context.getSystemService(JobScheduler::class.java)
            // Scheduling it again would start its hour over.
            if (jobs.getPendingJob(ID) != null) return
            jobs.schedule(JobInfo.Builder(ID, ComponentName(context, KeeperJob::class.java)).setPeriodic(HOUR).setPersisted(true).build())
        }
    }
}
