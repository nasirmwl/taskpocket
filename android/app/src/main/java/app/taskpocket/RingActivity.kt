package app.taskpocket

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Full-screen ringing screen, shown over the lock screen: big time, the message, Stop and Snooze. */
class RingActivity : Activity() {
    private var alarmId = ""
    private val main = Handler(Looper.getMainLooper())
    private val closeRx = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) = finish() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true); setTurnScreenOn(true)
        alarmId = intent.getStringExtra("id") ?: ""
        fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
        fun text(s: String, sp: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
            text = s; setTextSize(TypedValue.COMPLEX_UNIT_SP, sp); setTextColor(color); gravity = Gravity.CENTER
            if (bold) typeface = Typeface.DEFAULT_BOLD; setPadding(dp(24), dp(6), dp(24), dp(6))
        }
        fun button(s: String, bg: Int, fg: Int, onClick: () -> Unit) = Button(this).apply {
            text = s; isAllCaps = false; setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f); setTextColor(fg)
            background = GradientDrawable().apply { setColor(bg); cornerRadius = dp(20).toFloat() }
            minHeight = dp(64); setOnClickListener { onClick() }
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setBackgroundColor(0xFF101217.toInt())
            setPadding(dp(28), dp(48), dp(28), dp(48))
            addView(text(intent.getStringExtra("title") ?: "⏰ Alarm", 22f, 0xFF8A90A6.toInt()))
            addView(text(SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date()), 84f, 0xFFE2E5F0.toInt(), true))
            addView(text((intent.getStringExtra("msg") ?: "").ifBlank { "Time is up!" }, 24f, 0xFFE2E5F0.toInt()))
            val lp = { top: Int -> LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) } }
            addView(button("Stop", 0xFF7AA2F7.toInt(), 0xFF0C1222.toInt()) { Ring.stop(this@RingActivity, alarmId); finish() }, lp(56))
            addView(button("Snooze 5 min", 0xFF20242E.toInt(), 0xFFE2E5F0.toInt()) {
                val ctx = applicationContext; val aid = alarmId
                Thread { Ring.snooze(ctx, aid) }.start(); finish()
            }, lp(14))
        }
        setContentView(col)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(closeRx, IntentFilter(CLOSE), RECEIVER_NOT_EXPORTED)
        else @Suppress("UnspecifiedRegisterReceiverFlag") registerReceiver(closeRx, IntentFilter(CLOSE))
        main.postDelayed({ finish() }, 120_000)   // the notification stops ringing then too
    }

    override fun onDestroy() { runCatching { unregisterReceiver(closeRx) }; main.removeCallbacksAndMessages(null); super.onDestroy() }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { /* use Stop or Snooze */ }

    companion object { const val CLOSE = "app.taskpocket.RING_CLOSE" }
}
