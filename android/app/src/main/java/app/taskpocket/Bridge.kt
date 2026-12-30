package app.taskpocket

import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.webkit.JavascriptInterface

/** window.Native for the page. [onAlarms] is called (off the main thread) after an alarm sync, with an error or null. */
class Bridge(private val act: Activity, private val onAlarms: (String?) -> Unit) {
    private val ctx: Context get() = act.applicationContext

    /** Called whenever the task list is drawn: lets the Pocket launcher show the counts. */
    @JavascriptInterface
    fun counts(open: Int, due: Int) {
        ctx.getSharedPreferences(CountsProvider.PREFS, Context.MODE_PRIVATE).edit()
            .putInt("open", open).putInt("due", due).apply()
        ctx.contentResolver.notifyChange(CountsProvider.URI, null)
    }

    /** The page's sync settings, so alarms can sync in the background too. */
    @JavascriptInterface
    fun config(repo: String, token: String) {
        Alarms.setConfig(ctx, repo, token)
        SyncJob.ensure(ctx)
    }

    @JavascriptInterface fun alarms(): String = Alarms.listJson(ctx)

    /** kind = alarm | timer | notf, at = epoch seconds (as text: JS numbers are doubles). Returns the new id. */
    @JavascriptInterface
    fun addAlarm(kind: String, at: String, msg: String): String {
        val id = Alarms.add(ctx, kind, at.toDouble().toLong(), msg.trim())
        syncAlarms()
        return id
    }

    @JavascriptInterface
    fun deleteAlarm(id: String) { Alarms.delete(ctx, id); syncAlarms() }

    @JavascriptInterface
    fun syncAlarms() { Thread { onAlarms(Alarms.sync(ctx)) }.start() }

    /** Tasks typed in the launcher that haven't reached GitHub yet: the page adds them itself. */
    @JavascriptInterface
    fun takeInbox(): String = Tasks.takeInbox(ctx)

    /** "ok", or what stops alarms from ringing properly: "notifications" or "fullscreen". */
    @JavascriptInterface
    fun ringStatus(): String {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return "notifications"
        if (!nm.areNotificationsEnabled()) return "notifications"
        if (Build.VERSION.SDK_INT >= 31 && !ctx.getSystemService(android.app.AlarmManager::class.java).canScheduleExactAlarms()) return "exact"
        if (Build.VERSION.SDK_INT >= 34 && !nm.canUseFullScreenIntent()) return "fullscreen"
        return "ok"
    }

    /** Ask for whatever ringStatus() says is missing. */
    @JavascriptInterface
    fun fixRing() = act.runOnUiThread {
        when (ringStatus()) {
            "notifications" -> {
                val perm = android.Manifest.permission.POST_NOTIFICATIONS
                val missing = Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED
                // The system dialog only shows the first times; after "don't allow" twice, only Settings can turn it on.
                if (missing && (!askedBefore() || act.shouldShowRequestPermissionRationale(perm))) { markAsked(); act.requestPermissions(arrayOf(perm), 7) }
                else act.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))
            }
            "exact" -> if (Build.VERSION.SDK_INT >= 31)
                act.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${ctx.packageName}")))
            "fullscreen" -> if (Build.VERSION.SDK_INT >= 34)
                act.startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:${ctx.packageName}")))
        }
    }

    private fun askedBefore() = ctx.getSharedPreferences("alarms", Context.MODE_PRIVATE).getBoolean("askedNotif", false)
    private fun markAsked() = ctx.getSharedPreferences("alarms", Context.MODE_PRIVATE).edit().putBoolean("askedNotif", true).apply()
}
