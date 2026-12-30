package app.taskpocket

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri

/** Fires when an alarm / timer / reminder is due (set by Alarms.schedule). Also handles Stop and Snooze. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        when (i.action) {
            STOP -> { Ring.stop(c, i.getStringExtra("id") ?: return); return }
            SNOOZE -> { val id = i.getStringExtra("id") ?: return; val done = goAsync()
                        Thread { try { Ring.snooze(c, id) } finally { done.finish() } }.start(); return }
        }
        val id = i.data?.schemeSpecificPart?.removePrefix("//") ?: return
        val a = Alarms.get(c, id) ?: return
        if (a.deleted) return
        Ring.fire(c, a)
    }

    companion object {
        const val STOP = "app.taskpocket.STOP"
        const val SNOOZE = "app.taskpocket.SNOOZE"
    }
}

/** Notifications that ring: alarm + timer ring (full screen, alarm sound, repeats until stopped); notf is one chime. */
object Ring {
    private const val CH_ALARM = "alarm"
    private const val CH_NOTF = "notf"
    private const val RING_MS = 120_000L       // like the laptop: stop ringing after 2 minutes

    fun channels(c: Context) {
        val nm = c.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CH_ALARM) == null) nm.createNotificationChannel(
            NotificationChannel(CH_ALARM, "Alarms and timers", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Alarms and timers from pocket and the laptop"
                setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                enableVibration(true); vibrationPattern = longArrayOf(0, 600, 400, 600, 400, 600)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            })
        if (nm.getNotificationChannel(CH_NOTF) == null) nm.createNotificationChannel(
            NotificationChannel(CH_NOTF, "Reminders", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "One-chime reminders (notf) from pocket and the laptop"
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            })
    }

    private fun nid(id: String) = id.hashCode()

    private fun action(c: Context, act: String, id: String, req: Int) = PendingIntent.getBroadcast(c, req,
        Intent(c, AlarmReceiver::class.java).setAction(act).putExtra("id", id).setData(Uri.parse("pocketalarm-$act://$id")),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    fun fire(c: Context, a: Alarms.Alarm) {
        channels(c)
        val nm = c.getSystemService(NotificationManager::class.java)
        val open = PendingIntent.getActivity(c, 2, Intent(c, MainActivity::class.java).putExtra("view", "alarms"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (a.kind == "notf") {
            nm.notify(nid(a.id), Notification.Builder(c, CH_NOTF)
                .setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle("🔔 Reminder").setContentText(a.msg.ifBlank { "Reminder" })
                .setCategory(Notification.CATEGORY_REMINDER).setContentIntent(open).setAutoCancel(true).build())
            return
        }
        val title = if (a.kind == "timer") "⏱ Timer" else "⏰ Alarm"
        val full = PendingIntent.getActivity(c, nid(a.id),
            Intent(c, RingActivity::class.java).putExtra("id", a.id).putExtra("title", title).putExtra("msg", a.msg)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = Notification.Builder(c, CH_ALARM)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(title).setContentText(a.msg.ifBlank { "Time is up!" })
            .setCategory(Notification.CATEGORY_ALARM).setVisibility(Notification.VISIBILITY_PUBLIC)
            .setFullScreenIntent(full, true).setContentIntent(full).setOngoing(true)
            .setTimeoutAfter(RING_MS)
            .addAction(Notification.Action.Builder(null, "Stop", action(c, AlarmReceiver.STOP, a.id, 3)).build())
            .addAction(Notification.Action.Builder(null, "Snooze 5 min", action(c, AlarmReceiver.SNOOZE, a.id, 4)).build())
            .build()
        n.flags = n.flags or Notification.FLAG_INSISTENT   // the sound repeats until the notification goes away
        nm.notify(nid(a.id), n)
    }

    fun stop(c: Context, id: String) {
        c.getSystemService(NotificationManager::class.java).cancel(nid(id))
        c.sendBroadcast(Intent(RingActivity.CLOSE).setPackage(c.packageName))
    }

    /** Snooze = a new phone alarm 5 minutes from now (it syncs to the laptop like any other). */
    fun snooze(c: Context, id: String) {
        val a = Alarms.get(c, id)
        stop(c, id)
        val at = System.currentTimeMillis() / 1000 + 300
        Alarms.add(c, a?.kind ?: "alarm", at, (a?.msg ?: "").ifBlank { "Snoozed" })
        Alarms.sync(c.applicationContext)   // callers run this off the main thread
    }
}
