package app.taskpocket

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Alarms, timers and reminders shared with the laptop (`timer` / `alarm` / `notf`) through
 * alarms.json in the tasks repo. Same rules as the laptop's tsync:
 *  - an alarm never changes, it is only created or deleted; merge = union by id
 *  - a deletion on either side wins (deleted entries stay as tombstones)
 *  - fired and deleted alarms are forgotten two days after their time
 * id = "<epoch seconds>-<a|t|n><tag>", tag starts with "p" for alarms made on the phone.
 */
object Alarms {
    data class Alarm(val id: String, val kind: String, val at: Long, val msg: String, val src: String, val deleted: Boolean)

    private const val PREFS = "alarms"
    private const val FILE = "alarms.json"
    private const val KEEP = 2 * 86400L
    private val ID_RE = Regex("^\\d{9,11}-[atn][A-Za-z0-9]{0,24}$")
    private val LETTER = mapOf("alarm" to 'a', "timer" to 't', "notf" to 'n')

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun now() = System.currentTimeMillis() / 1000

    /** The page hands over the repo + token it already keeps (both stay on this phone). */
    fun setConfig(c: Context, repo: String, token: String) {
        prefs(c).edit().putString("repo", repo.trim()).putString("token", token.trim()).apply()
    }
    fun configured(c: Context) = !prefs(c).getString("repo", "").isNullOrBlank() && !prefs(c).getString("token", "").isNullOrBlank()

    // ---------- store ----------
    @Synchronized fun load(c: Context): MutableMap<String, Alarm> = parse(prefs(c).getString("list", "[]") ?: "[]")
    @Synchronized private fun save(c: Context, m: Map<String, Alarm>) { prefs(c).edit().putString("list", serialize(m)).apply() }

    fun get(c: Context, id: String) = load(c)[id]

    @Synchronized fun add(c: Context, kind: String, at: Long, msg: String): String {
        val letter = LETTER[kind] ?: 'a'
        val id = "$at-${letter}p${(1000..9999).random()}"
        val m = load(c); m[id] = Alarm(id, kind, at, msg, "phone", false); save(c, m)
        schedule(c)
        return id
    }

    @Synchronized fun delete(c: Context, id: String) {
        val m = load(c); val a = m[id] ?: return
        m[id] = a.copy(deleted = true); save(c, m)
        schedule(c)
    }

    /** For the page: everything not deleted from the last day on, soonest first. */
    fun listJson(c: Context): String {
        val arr = JSONArray()
        load(c).values.filter { !it.deleted && it.at > now() - 86400 }.sortedBy { it.at }.forEach {
            arr.put(JSONObject().put("id", it.id).put("kind", it.kind).put("at", it.at).put("msg", it.msg).put("src", it.src))
        }
        return arr.toString()
    }

    fun merge(local: Map<String, Alarm>, remote: Map<String, Alarm>): MutableMap<String, Alarm> {
        val out = mutableMapOf<String, Alarm>()
        for (id in local.keys + remote.keys) {
            val l = local[id]; val r = remote[id]
            val a = l ?: r!!
            out[id] = if (l?.deleted == true || r?.deleted == true) a.copy(deleted = true) else a
        }
        val cut = now() - KEEP
        return out.filterValues { it.at > cut }.toMutableMap()
    }

    // ---------- GitHub sync ----------
    private var lastSync = 0L

    /** Sync unless one ran in the last [minGapMs] (the launcher pokes us on every home press). */
    fun syncThrottled(c: Context, minGapMs: Long): String? {
        if (System.currentTimeMillis() - lastSync < minGapMs) return null
        return sync(c)
    }

    /** Pull alarms.json, merge, push if anything changed, then set the Android alarms. Returns an error or null. */
    @Synchronized fun sync(c: Context): String? {
        val repo = prefs(c).getString("repo", "") ?: ""; val token = prefs(c).getString("token", "") ?: ""
        if (repo.isBlank() || token.isBlank()) return "sync isn't set up"
        lastSync = System.currentTimeMillis()
        return try {
            for (attempt in 0 until 4) {
                val got = http("GET", repo, token, null)
                var remote: Map<String, Alarm> = emptyMap(); var sha: String? = null
                when (got.first) {
                    200 -> { val j = JSONObject(got.second); sha = j.getString("sha")
                             remote = parse(String(Base64.decode(j.getString("content"), Base64.DEFAULT), Charsets.UTF_8)) }
                    404 -> {}   // no alarms.json yet: the first push creates it
                    401 -> return "the token was rejected"
                    else -> return "GitHub error ${got.first}"
                }
                val merged = merge(load(c), remote)
                val text = serialize(merged)
                if (text != serialize(remote)) {
                    val body = JSONObject().put("message", "alarms from phone")
                        .put("content", Base64.encodeToString(text.toByteArray(Charsets.UTF_8), Base64.NO_WRAP))
                    if (sha != null) body.put("sha", sha)
                    val put = http("PUT", repo, token, body.toString())
                    if (put.first == 409 || put.first == 422) { Thread.sleep(800L * (attempt + 1)); continue }
                    if (put.first == 403 || put.first == 404) return "the token can't write to the repo"
                    if (put.first !in 200..299) return "upload failed (${put.first})"
                }
                save(c, merge(load(c), merged))   // keeps anything added or deleted while we were syncing
                schedule(c)
                prefs(c).edit().putLong("lastSync", System.currentTimeMillis()).apply()
                return null
            }
            "GitHub was busy"
        } catch (e: Exception) {
            schedule(c)
            "offline or GitHub unreachable"
        }
    }

    private fun http(method: String, repo: String, token: String, body: String?): Pair<Int, String> {
        val u = URL("https://api.github.com/repos/$repo/contents/$FILE")
        val con = u.openConnection() as HttpURLConnection
        con.requestMethod = method; con.connectTimeout = 10000; con.readTimeout = 15000; con.useCaches = false
        con.setRequestProperty("Authorization", "Bearer $token")
        con.setRequestProperty("Accept", "application/vnd.github+json")
        con.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        con.setRequestProperty("User-Agent", "pocket-android")
        if (body != null) {
            con.doOutput = true; con.setRequestProperty("Content-Type", "application/json")
            con.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        }
        val code = con.responseCode
        val text = (if (code in 200..299) con.inputStream else con.errorStream)?.bufferedReader()?.use { it.readText() } ?: ""
        con.disconnect()
        return code to text
    }

    // ---------- Android alarms ----------
    private fun fireIntent(c: Context, id: String) = PendingIntent.getBroadcast(c, 0,
        Intent(c, AlarmReceiver::class.java).setData(Uri.parse("pocketalarm://$id")),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun showIntent(c: Context) = PendingIntent.getActivity(c, 1,
        Intent(c, MainActivity::class.java).putExtra("view", "alarms"), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /** Make the phone's AlarmManager match the store: set what's coming, cancel what's gone. */
    @Synchronized fun schedule(c: Context) {
        val am = c.getSystemService(AlarmManager::class.java)
        val want = load(c).values.filter { !it.deleted && it.at > now() }
        val p = prefs(c)
        val before = p.getStringSet("scheduled", emptySet()) ?: emptySet()
        for (id in before - want.map { it.id }.toSet()) am.cancel(fireIntent(c, id))
        for (a in want) {
            val pi = fireIntent(c, a.id); val ms = a.at * 1000
            try {
                if (a.kind == "notf") am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, pi)
                else am.setAlarmClock(AlarmManager.AlarmClockInfo(ms, showIntent(c)), pi)   // shows in the status bar, wakes the phone
            } catch (e: SecurityException) {
                android.util.Log.w("pocket", "exact alarm refused, using inexact: $e")
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ms, pi)   // exact alarms not allowed: close enough
            }
        }
        p.edit().putStringSet("scheduled", want.map { it.id }.toSet()).apply()
    }

    // ---------- JSON, written exactly like the laptop's Python (indent=1, sorted keys) so the file doesn't churn ----------
    private fun parse(text: String): MutableMap<String, Alarm> {
        val out = mutableMapOf<String, Alarm>()
        val arr = try { JSONArray(text.ifBlank { "[]" }) } catch (_: Exception) { return out }
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id"); if (!ID_RE.matches(id)) continue
            out[id] = Alarm(id, o.optString("kind", "alarm"), o.optLong("at"), o.optString("msg"), o.optString("src", "laptop"), o.optBoolean("deleted"))
        }
        return out
    }

    private fun q(s: String): String {
        val b = StringBuilder("\"")
        for (ch in s) when {
            ch == '"' -> b.append("\\\""); ch == '\\' -> b.append("\\\\")
            ch == '\n' -> b.append("\\n"); ch == '\r' -> b.append("\\r"); ch == '\t' -> b.append("\\t")
            ch == '\b' -> b.append("\\b"); ch == '\u000c' -> b.append("\\f")
            ch < ' ' -> b.append(String.format("\\u%04x", ch.code))
            else -> b.append(ch)
        }
        return b.append('"').toString()
    }

    fun serialize(m: Map<String, Alarm>): String {
        val list = m.values.sortedWith(compareBy({ it.at }, { it.id }))
        if (list.isEmpty()) return "[]\n"
        return list.joinToString(",\n", "[\n", "\n]\n") { a ->
            " {\n  \"at\": ${a.at},\n  \"deleted\": ${a.deleted},\n  \"id\": ${q(a.id)},\n  \"kind\": ${q(a.kind)},\n  \"msg\": ${q(a.msg)},\n  \"src\": ${q(a.src)}\n }"
        }
    }
}
