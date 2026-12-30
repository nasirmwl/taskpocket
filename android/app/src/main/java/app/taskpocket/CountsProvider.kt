package app.taskpocket

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri

/** content://app.taskpocket.counts -> one row: open, due (due today or overdue). Read by the Pocket launcher. */
class CountsProvider : ContentProvider() {
    override fun onCreate() = true
    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? {
        val prefs = context?.getSharedPreferences(PREFS, Context.MODE_PRIVATE) ?: return null
        if (!prefs.contains("open")) return null
        return MatrixCursor(arrayOf("open", "due")).apply { addRow(arrayOf(prefs.getInt("open", 0), prefs.getInt("due", 0))) }
    }
    override fun getType(uri: Uri) = "vnd.android.cursor.item/vnd.app.taskpocket.counts"
    override fun insert(uri: Uri, v: ContentValues?) = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0

    companion object {
        const val PREFS = "counts"
        val URI: Uri = Uri.parse("content://app.taskpocket.counts")
    }
}
