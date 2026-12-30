package app.taskpocket

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/**
 * Tasks added from outside the page: the Pocket launcher's "task ..." command.
 * A new task goes into a small inbox, then whoever is first takes it:
 *  - flush(): appends it to tasks.json on GitHub (the laptop and the page pull it like any new task), or
 *  - the page, if it is open, through Bridge.takeInbox() (it saves and syncs it itself).
 * The inbox keeps it while offline; every background sync tries again.
 */
object Tasks {
    private const val PREFS = "tasks_inbox"

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun cfg(c: Context) = c.getSharedPreferences("alarms", Context.MODE_PRIVATE)   // repo + token, set by the page

    /** Taskwarrior time: 20261230T074500Z (UTC). */
    fun tw(d: Date): String = SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(d)

    /**
     * "call bank project:life due:tomorrow +phone pri:H" -> a task, the same words the page's editor understands.
     * Returns null when there is no description left.
     */
    fun parse(text: String): JSONObject? {
        var project: String? = null; var due: Date? = null; var pri: String? = null
        val tags = linkedSetOf<String>(); val words = mutableListOf<String>()
        for (w in text.trim().split(Regex("\\s+"))) {
            if (w.isEmpty()) continue
            val low = w.lowercase()
            when {
                Regex("^(pro|proj|project):(.+)$").matches(low) -> project = w.substringAfter(':')
                low.startsWith("due:") && parseDue(low.substringAfter(':')) != null -> due = parseDue(low.substringAfter(':'))
                Regex("^(pri|priority):[hml]$").matches(low) -> pri = w.substringAfter(':').uppercase()
                Regex("^\\+[^\\s+]+$").matches(w) -> tags += w.drop(1)
                else -> words += w
            }
        }
        val desc = words.joinToString(" ")
        if (desc.isBlank()) return null
        val now = tw(Date())
        return JSONObject().apply {
            put("uuid", UUID.randomUUID().toString()); put("entry", now); put("modified", now)
            put("status", "pending"); put("description", desc)
            project?.let { put("project", it) }
            due?.let { put("due", tw(it)) }
            pri?.let { put("priority", it) }
            if (tags.isNotEmpty()) put("tags", JSONArray(tags.toList()))
        }
    }

    /** Same words as the page: today, tomorrow/tom, 3d, 2w, 2027-01-15, eow, eom, mon..sun. Local midnight. */
    fun parseDue(w: String): Date? {
        fun day(n: Int) = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            add(Calendar.DAY_OF_YEAR, n)
        }.time
        val dow = Calendar.getInstance().get(Calendar.DAY_OF_WEEK) - 1   // 0 = sunday, like JS getDay()
        Regex("^(\\d+)d$").find(w)?.let { return day(it.groupValues[1].toInt()) }
        Regex("^(\\d+)w$").find(w)?.let { return day(it.groupValues[1].toInt() * 7) }
        Regex("^(\\d{4})-(\\d{2})-(\\d{2})$").find(w)?.let { m ->
            val (y, mo, d) = m.destructured
            return Calendar.getInstance().apply { clear(); set(y.toInt(), mo.toInt() - 1, d.toInt()) }.time
        }
        return when (w) {
            "today" -> day(0)
            "tomorrow", "tom" -> day(1)
            "eow" -> day((7 - dow) % 7)
            "eom" -> Calendar.getInstance().apply {
                set(Calendar.DAY_OF_MONTH, getActualMaximum(Calendar.DAY_OF_MONTH))
                set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            }.time
            else -> {
                val i = listOf("sun", "mon", "tue", "wed", "thu", "fri", "sat").indexOf(w.take(3))
                if (i < 0 || w.length < 3) null else day(((i - dow + 7) % 7).let { if (it == 0) 7 else it })
            }
        }
    }

    // ---------- inbox ----------
    @Synchronized fun queue(c: Context, t: JSONObject) {
        val arr = inbox(c); arr.put(t); prefs(c).edit().putString("list", arr.toString()).commit()
        bumpCounts(c, t)
    }
    @Synchronized private fun inbox(c: Context) = try { JSONArray(prefs(c).getString("list", "[]")) } catch (_: Exception) { JSONArray() }

    /** For the page: hand over everything waiting and forget it here. */
    @Synchronized fun takeInbox(c: Context): String {
        val s = inbox(c).toString(); prefs(c).edit().putString("list", "[]").commit(); return s
    }

    /** The launcher's task count goes up at once instead of at the next time the page draws. */
    private fun bumpCounts(c: Context, t: JSONObject) {
        val p = c.getSharedPreferences(CountsProvider.PREFS, Context.MODE_PRIVATE)
        val today = tw(Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 23); set(Calendar.MINUTE, 59); set(Calendar.SECOND, 59) }.time)
        val due = t.optString("due").let { it.isNotEmpty() && it <= today }
        p.edit().putInt("open", p.getInt("open", 0) + 1).putInt("due", p.getInt("due", 0) + if (due) 1 else 0).apply()
        c.contentResolver.notifyChange(CountsProvider.URI, null)
    }

    /** Append waiting tasks to tasks.json. Returns an error, or null when the inbox is empty afterwards. */
    @Synchronized fun flush(c: Context): String? {
        val waiting = inbox(c)
        if (waiting.length() == 0) return null
        val repo = cfg(c).getString("repo", "") ?: ""; val token = cfg(c).getString("token", "") ?: ""
        if (repo.isBlank() || token.isBlank()) return "sync isn't set up"
        return try {
            for (attempt in 0 until 4) {
                val got = http("GET", repo, token, null)
                val list: JSONArray; var sha: String? = null
                when (got.first) {
                    200 -> { val j = JSONObject(got.second); sha = j.getString("sha")
                             list = JSONArray(String(Base64.decode(j.getString("content"), Base64.DEFAULT), Charsets.UTF_8).ifBlank { "[]" }) }
                    404 -> list = JSONArray()
                    401 -> return "the token was rejected"
                    else -> return "GitHub error ${got.first}"
                }
                val have = (0 until list.length()).mapNotNull { list.optJSONObject(it)?.optString("uuid") }.toSet()
                val all = (0 until list.length()).mapNotNull { list.optJSONObject(it) }.toMutableList()
                for (i in 0 until waiting.length()) waiting.optJSONObject(i)?.let { if (it.optString("uuid") !in have) all += it }
                val body = JSONObject().put("message", "task from phone launcher")
                    .put("content", Base64.encodeToString(serialize(all).toByteArray(Charsets.UTF_8), Base64.NO_WRAP))
                if (sha != null) body.put("sha", sha)
                val put = http("PUT", repo, token, body.toString())
                if (put.first == 409 || put.first == 422) { Thread.sleep(800L * (attempt + 1)); continue }
                if (put.first == 403 || put.first == 404) return "the token can't write to the repo"
                if (put.first !in 200..299) return "upload failed (${put.first})"
                // drop only what was sent: something queued meanwhile stays for next time
                val sent = (0 until waiting.length()).mapNotNull { waiting.optJSONObject(it)?.optString("uuid") }.toSet()
                val left = inbox(c).let { a -> JSONArray((0 until a.length()).mapNotNull { a.optJSONObject(it) }.filter { it.optString("uuid") !in sent }) }
                prefs(c).edit().putString("list", left.toString()).commit()
                return null
            }
            "GitHub was busy"
        } catch (_: Exception) { "offline or GitHub unreachable" }
    }

    private fun http(method: String, repo: String, token: String, body: String?): Pair<Int, String> {
        val con = URL("https://api.github.com/repos/$repo/contents/tasks.json").openConnection() as HttpURLConnection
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

    // ---------- JSON exactly like tsync: json.dump(indent=1, sort_keys=True, ensure_ascii=False), sorted by (entry, uuid) ----------
    fun serialize(tasks: List<JSONObject>): String {
        val list = tasks.map { t -> JSONObject(t.toString()).apply { remove("id"); remove("urgency") } }
            .sortedWith(compareBy({ it.optString("entry") }, { it.optString("uuid") }))
        val b = StringBuilder(); write(b, JSONArray(list), 0); return b.append('\n').toString()
    }

    private fun write(b: StringBuilder, v: Any?, depth: Int) {
        val pad = " ".repeat(depth + 1); val end = " ".repeat(depth)
        when (v) {
            null, JSONObject.NULL -> b.append("null")
            is JSONObject -> {
                val keys = v.keys().asSequence().toList().sorted()
                if (keys.isEmpty()) { b.append("{}"); return }
                b.append("{\n")
                keys.forEachIndexed { i, k -> b.append(pad).append(str(k)).append(": "); write(b, v.get(k), depth + 1); if (i < keys.size - 1) b.append(",\n") }
                b.append('\n').append(end).append('}')
            }
            is JSONArray -> {
                if (v.length() == 0) { b.append("[]"); return }
                b.append("[\n")
                for (i in 0 until v.length()) { b.append(pad); write(b, v.get(i), depth + 1); if (i < v.length() - 1) b.append(",\n") }
                b.append('\n').append(end).append(']')
            }
            is String -> b.append(str(v))
            is Boolean -> b.append(v.toString())
            is Int, is Long -> b.append(v.toString())
            is Number -> v.toDouble().let { d -> b.append(if (d == Math.floor(d) && !d.isInfinite() && Math.abs(d) < 1e16) "${d.toLong()}.0" else d.toString()) }
            else -> b.append(str(v.toString()))
        }
    }

    private fun str(s: String): String {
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
}
