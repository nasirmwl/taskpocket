package app.taskpocket

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent

/** The Pocket launcher sends this on every home press (at most once a minute): sync alarms in the background. */
class SyncReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val app = c.applicationContext
        SyncJob.ensure(app)
        if (!Alarms.configured(app)) return
        val done = goAsync()
        Thread { try { Tasks.flush(app); Alarms.syncThrottled(app, 30_000) } finally { done.finish() } }.start()
    }
}

/**
 * Commands typed in the Pocket launcher (same signature-only permission as SYNC):
 *   type=alarm|timer|notf  at=<epoch seconds>  msg=<text>   -> set here, synced to the laptop
 *   type=task              text="call bank project:life due:tomorrow"   -> added to tasks.json
 */
class CommandReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val app = c.applicationContext
        val type = i.getStringExtra("type") ?: return
        when (type) {
            "alarm", "timer", "notf" -> {
                val at = i.getLongExtra("at", 0L)
                if (at <= System.currentTimeMillis() / 1000) return
                Alarms.add(app, type, at, (i.getStringExtra("msg") ?: "").take(200))
            }
            "task" -> Tasks.queue(app, Tasks.parse(i.getStringExtra("text") ?: "") ?: return)
            else -> return
        }
        SyncJob.ensure(app)
        val done = goAsync()
        Thread { try { if (type == "task") Tasks.flush(app) else Alarms.sync(app) } finally { done.finish() } }.start()
    }
}

/** After a reboot, an app update or a clock / time-zone change: set the alarms again, then sync. */
class SystemReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val app = c.applicationContext
        Alarms.schedule(app)
        SyncJob.ensure(app)
        if (!Alarms.configured(app)) return
        val done = goAsync()
        Thread { try { Tasks.flush(app); Alarms.sync(app) } finally { done.finish() } }.start()
    }
}

/** Every ~15 minutes when online (Android decides the exact time): pull alarms made on the laptop. */
class SyncJob : JobService() {
    override fun onStartJob(p: JobParameters): Boolean {
        Thread { Tasks.flush(applicationContext); Alarms.sync(applicationContext); jobFinished(p, false) }.start()
        return true
    }
    override fun onStopJob(p: JobParameters) = true

    companion object {
        private const val ID = 4201
        fun ensure(c: Context) = runCatching {   // never let background-sync setup crash the app
            val js = c.getSystemService(JobScheduler::class.java)
            if (js.getPendingJob(ID) != null) return@runCatching
            js.schedule(JobInfo.Builder(ID, ComponentName(c, SyncJob::class.java))
                .setPeriodic(15 * 60 * 1000L)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .build())
        }
    }
}
