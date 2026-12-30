package app.taskpocket

import android.content.Context
import android.webkit.JavascriptInterface

/** Called by the page (window.Native) whenever the task list is drawn. */
class Bridge(private val ctx: Context) {
    @JavascriptInterface
    fun counts(open: Int, due: Int) {
        ctx.getSharedPreferences(CountsProvider.PREFS, Context.MODE_PRIVATE).edit()
            .putInt("open", open).putInt("due", due).apply()
        ctx.contentResolver.notifyChange(CountsProvider.URI, null)
    }
}
