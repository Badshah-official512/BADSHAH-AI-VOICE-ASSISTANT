package dev.pages.badshah222ai.core

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import android.os.Build
import android.os.StatFs
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import dev.pages.badshah222ai.MainActivity
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.concurrent.TimeUnit

/**
 * Proactive engine (ported from the companion app's ProactiveEngine, 363
 * lines, adapted to BADSHAH AI). The assistant acts herself when the phone
 * needs something, on her own initiative — bounded by the Boss's own rule:
 * safe/permitted actions only, on her own; sensitive operations need his
 * confirmation first.
 *
 * Two lists — a new action cannot be added to SAFE_ALONE without a spec
 * line saying so; dev does not improvise the list.
 *   SAFE_ALONE:    clear BADSHAH's own cache, set a reminder, lower
 *                  brightness at night (only with the Modify-settings
 *                  grant, and only 21:00-06:00).
 *   NEEDS_CONFIRM: everything else — anything that deletes, sends, pays,
 *                  shares, changes a password, or contacts another person.
 *
 * HONEST LIMIT (Android-restricted): turning Battery Saver ON needs
 * WRITE_SECURE_SETTINGS (signature permission) — a normal app cannot do
 * it. So battery-saver is NEVER done alone: the assistant suggests it and
 * offers to open the battery-saver page. The item says so plainly.
 *
 * Checks run 6-hourly (WorkManager — [ProactiveWorker] + [schedule]) + on
 * cold start (the integration team calls [checkNow] from the app start
 * path). At most ONE proactive item per day per type, max 3
 * notifications/day. Every action taken alone is announced in the next
 * conversation (recall block) + listed in Settings → Proactive with undo
 * where reversible. Master switch OFF stops all of it.
 *
 * Privacy — APK-DESIGN §7.7: confirmation before every sensitive
 * operation. [needsConfirm] is the gate: anything not in SAFE_ALONE must
 * ask first, never done alone.
 *
 * Overlap note (merge decision): BADSHAH already has [RoutineWorker]
 * (time-of-day routines, 15-min sweep + exact alarms, mirror in
 * "ba_routines_mirror"). ProactiveEngine does NOT replace it: routines
 * are user-defined schedules; this engine is the assistant's own
 * phone-health checks. The two share nothing except the reminder JSON
 * shape ([EnginePrefs.tasksJson]) — a reminder created by either side is
 * visible to the other, and only ProactiveEngine fires the due-soon item.
 */
class ProactiveEngine(private val ctx: Context, private val prefs: EnginePrefs) {
    private val appCtx = ctx.applicationContext

    companion object {
        val SAFE_ALONE = listOf("clear_own_cache", "set_reminder", "lower_brightness_night")
        val NEEDS_CONFIRM = listOf(
            "delete_file", "send_message", "make_payment", "share_data",
            "change_password", "contact_person", "battery_saver_on", "factory_reset",
        )
        fun needsConfirm(action: String): Boolean = action !in SAFE_ALONE

        const val UNIQUE_WORK = "badshah-proactive-checks"

        /** Schedule the 6-hourly WorkManager checks. Call once at app start. */
        fun schedule(ctx: Context) {
            try {
                val req = PeriodicWorkRequestBuilder<ProactiveWorker>(6, TimeUnit.HOURS)
                    .setConstraints(
                        Constraints.Builder()
                            .setRequiredNetworkType(NetworkType.NOT_REQUIRED)
                            .build()
                    )
                    .build()
                WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(
                    UNIQUE_WORK, ExistingPeriodicWorkPolicy.KEEP, req
                )
            } catch (e: Exception) { }
        }
    }

    /**
     * Missed-call / unread-SMS counts (check (e)). Honest wiring point:
     * counts may ONLY come from a NotificationListenerService the user
     * granted. BADSHAH has no notification-listener service yet, so the
     * default provider is null and the check is SKIPPED honestly (never
     * guessed, never read from the call log or SMS store without that
     * grant). The integration team sets this when the listener exists.
     */
    @Volatile var missedCountProvider: (() -> Pair<Int, Int>?)? = null

    private fun history(): JSONArray =
        runCatching { JSONArray(prefs.proactiveHistoryJson) }.getOrNull() ?: JSONArray()

    private fun saveHistory(arr: JSONArray) {
        while (arr.length() > 20) arr.remove(0)
        prefs.proactiveHistoryJson = arr.toString()
    }

    private fun record(action: String, text: String, prev: Int? = null) {
        val arr = history()
        val o = JSONObject().put("at", System.currentTimeMillis()).put("action", action).put("text", text)
        if (prev != null) o.put("prev", prev)
        arr.put(o)
        saveHistory(arr)
    }

    private fun alreadyToday(type: String): Boolean {
        val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ENGLISH).format(java.util.Date())
        val arr = history()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val at = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ENGLISH).format(java.util.Date(o.optLong("at")))
            if (at == today && o.optString("action") == type) return true
        }
        return false
    }

    private fun notifCountToday(): Int {
        val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ENGLISH).format(java.util.Date())
        var n = 0
        val arr = history()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val at = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ENGLISH).format(java.util.Date(o.optLong("at")))
            if (at == today) n++
        }
        return n
    }

    fun historyItems(): List<Triple<Long, String, String>> {
        val out = ArrayList<Triple<Long, String, String>>()
        val arr = history()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(Triple(o.optLong("at"), o.optString("action"), o.optString("text")))
        }
        return out.reversed()
    }

    /** Undo a reversible proactive action (brightness only — cache clearing
     *  cannot be undone). Returns true when something was undone. */
    fun undo(indexFromLatest: Int): Boolean {
        val items = historyItems()
        if (indexFromLatest !in items.indices) return false
        val arr = history()
        val o = arr.optJSONObject(arr.length() - 1 - indexFromLatest) ?: return false
        if (o.optString("action") != "lower_brightness_night") return false
        if (!Settings.System.canWrite(appCtx)) return false
        return try {
            Settings.System.putInt(appCtx.contentResolver, Settings.System.SCREEN_BRIGHTNESS, o.optInt("prev", 128))
            record("undo_brightness", "Brightness restored to how it was.")
            true
        } catch (e: Exception) { false }
    }

    /** One check pass. Returns the items (max 3) for the recall block. */
    fun checkNow(): List<String> {
        if (!prefs.proactiveEnabled) return emptyList()
        val items = ArrayList<String>()
        // (a) Battery < 20% and not charging — suggest only (restricted).
        if (prefs.proactiveBattery && !alreadyToday("battery_low")) {
            try {
                val bm = appCtx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
                val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                if (pct in 1..19 && !bm.isCharging) {
                    items.add("Your battery is at $pct%. Shall I open battery saver for you?")
                    record("battery_low", "Battery was at $pct% — suggested battery saver (opening it needs your tap).")
                }
            } catch (e: Exception) { }
        }
        // (b) Storage < 1 GB free — clear BADSHAH's own cache (safe alone).
        if (prefs.proactiveStorage && !alreadyToday("clear_own_cache")) {
            try {
                val stat = StatFs(appCtx.filesDir.path)
                val freeBytes = stat.availableBytes
                if (freeBytes < 1024L * 1024L * 1024L) {
                    var cleared = 0L
                    fun clearDir(dir: java.io.File?) {
                        dir?.listFiles()?.forEach { f ->
                            if (f.isDirectory) clearDir(f) else { cleared += f.length(); f.delete() }
                        }
                    }
                    clearDir(appCtx.cacheDir)
                    items.add("Storage is low — I cleared BADSHAH AI's own cache to free some space.")
                    record("clear_own_cache", "Storage was low — cleared BADSHAH AI's own cache (${cleared / 1024} KB).")
                }
            } catch (e: Exception) { }
        }
        // (c) A reminder is due within 1 hour.
        if (prefs.proactiveReminders && !alreadyToday("reminder_due")) {
            try {
                val arr = runCatching { JSONArray(prefs.tasksJson) }.getOrNull() ?: JSONArray()
                val now = System.currentTimeMillis()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    if (o.optString("status") != "pending") continue
                    val due = o.optLong("dueEpoch", 0L).takeIf { it > 0 }
                        ?: ReminderTime.parseDue(o.optString("due"), now)
                    if (due != null && due in now..now + 60 * 60 * 1000L) {
                        items.add("Reminder coming up: ${o.optString("title")}.")
                        record("reminder_due", "Reminded about '${o.optString("title")}' (due soon).")
                        break
                    }
                }
            } catch (e: Exception) { }
        }
        // (d) BADSHAH's own new version available — only when the update
        // check has supplied a latest version code. Unknown (0) = skipped
        // honestly; third-party app updates are NEVER claimed.
        if (!alreadyToday("app_update")) {
            try {
                val latest = prefs.latestAppVersionCode
                if (latest > 0) {
                    val installed = appCtx.packageManager
                        .getPackageInfo(appCtx.packageName, 0)
                        .let { if (Build.VERSION.SDK_INT >= 28) it.longVersionCode else it.versionCode.toLong() }
                    if (latest > installed) {
                        items.add("A new BADSHAH AI update is available — shall I show you what is new?")
                        record("app_update", "A new BADSHAH AI update is available.")
                    }
                }
            } catch (e: Exception) { }
        }
        // (e) Missed call / unread SMS count rose — notification-listener
        // count ONLY (see missedCountProvider). No listener = skipped.
        if (!alreadyToday("missed_calls")) {
            try {
                val counts = missedCountProvider?.invoke()
                if (counts != null && (counts.first > 0 || counts.second > 0)) {
                    val parts = ArrayList<String>()
                    if (counts.first > 0) parts.add("${counts.first} missed call${if (counts.first > 1) "s" else ""}")
                    if (counts.second > 0) parts.add("${counts.second} unread message${if (counts.second > 1) "s" else ""}")
                    items.add("You have ${parts.joinToString(" and ")}.")
                    record("missed_calls", "Missed calls/messages: ${parts.joinToString(", ")}.")
                }
            } catch (e: Exception) { }
        }
        // (f) A special day is tomorrow.
        if (prefs.proactiveSpecialDays && !alreadyToday("special_day")) {
            try {
                val arr = runCatching { JSONArray(prefs.specialDaysJson) }.getOrNull() ?: JSONArray()
                val cal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, 1) }
                val m = cal.get(Calendar.MONTH) + 1
                val d = cal.get(Calendar.DAY_OF_MONTH)
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    if (o.optInt("month") == m && o.optInt("day") == d) {
                        items.add("Tomorrow is ${o.optString("name")} — shall I help you get ready?")
                        record("special_day", "Tomorrow is ${o.optString("name")}.")
                        break
                    }
                }
            } catch (e: Exception) { }
        }
        // (g) Night brightness: 21:00-06:00, only with the grant.
        if (!alreadyToday("lower_brightness_night")) {
            try {
                val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
                if ((hour >= 21 || hour < 6) && Settings.System.canWrite(appCtx)) {
                    val cur = Settings.System.getInt(appCtx.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
                    if (cur > 90) {
                        Settings.System.putInt(appCtx.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 70)
                        items.add("It is late — I dimmed the screen a little so it is easier on your eyes.")
                        record("lower_brightness_night", "Dimmed the screen for the night.", prev = cur)
                    }
                }
            } catch (e: Exception) { }
        }
        val kept = items.take(3)
        prefs.proactiveItemsJson = JSONArray().apply { kept.forEach { put(it) } }.toString()
        if (kept.isNotEmpty() && notifCountToday() < 3) {
            notify("BADSHAH AI noticed something", kept.first())
        }
        return kept
    }

    private fun notify(title: String, text: String) {
        try {
            val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(NotificationChannel("badshah_proactive", "BADSHAH AI proactive", NotificationManager.IMPORTANCE_DEFAULT))
            }
            val open = PendingIntent.getActivity(
                appCtx, 0, Intent(appCtx, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notif = NotificationCompat.Builder(appCtx, "badshah_proactive")
                .setSmallIcon(android.R.drawable.presence_audio_online)
                .setContentTitle(title).setContentText(text)
                .setContentIntent(open).setAutoCancel(true).build()
            nm.notify(9101, notif)
        } catch (e: Exception) { }
    }
}

/** WorkManager 6-hourly check pass. WorkManager's minimum interval is 15
 *  minutes, so 6 hours is fine. Runs even when the app is closed. */
class ProactiveWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        return try {
            ProactiveEngine(applicationContext, EnginePrefs(applicationContext)).checkNow()
            Result.success()
        } catch (e: Exception) {
            Result.retry()
        }
    }
}

/** Parses reminder due-text ("at 5 pm", "tomorrow morning", "in 30 minutes")
 *  into epoch millis. Returns null when it cannot be understood — the
 *  reminder then stays a saved list item with no firing time. */
object ReminderTime {
    fun parseDue(raw: String, nowMs: Long = System.currentTimeMillis()): Long? {
        val s = raw.trim().lowercase()
        if (s.isEmpty()) return null
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        Regex("in (\\d+)\\s*(?:min|mins|minute|minutes)").find(s)?.let {
            return nowMs + (it.groupValues[1].toLongOrNull() ?: return null) * 60_000L
        }
        Regex("in (\\d+)\\s*(?:h|hour|hours)").find(s)?.let {
            return nowMs + (it.groupValues[1].toLongOrNull() ?: return null) * 3_600_000L
        }
        var dayOffset = 0
        if (s.contains("tomorrow")) dayOffset = 1
        if (s.contains("tonight") || s.contains("tonite")) {
            cal.set(Calendar.HOUR_OF_DAY, 20); cal.set(Calendar.MINUTE, 0)
            cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
            if (dayOffset == 0 && cal.timeInMillis <= nowMs) cal.add(Calendar.DAY_OF_YEAR, 1)
            return cal.timeInMillis
        }
        if (s.contains("morning")) {
            cal.add(Calendar.DAY_OF_YEAR, dayOffset)
            cal.set(Calendar.HOUR_OF_DAY, 8); cal.set(Calendar.MINUTE, 0)
            cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
            return cal.timeInMillis
        }
        val m = Regex("(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)?").find(s) ?: return null
        var h = m.groupValues[1].toIntOrNull() ?: return null
        val min = m.groupValues[2].toIntOrNull() ?: 0
        val ap = m.groupValues[3]
        if (ap == "pm" && h < 12) h += 12
        if (ap == "am" && h == 12) h = 0
        if (h !in 0..23 || min !in 0..59) return null
        cal.add(Calendar.DAY_OF_YEAR, dayOffset)
        cal.set(Calendar.HOUR_OF_DAY, h); cal.set(Calendar.MINUTE, min)
        cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
        if (dayOffset == 0 && cal.timeInMillis <= nowMs) cal.add(Calendar.DAY_OF_YEAR, 1)
        return cal.timeInMillis
    }
}

/** Reminders that FIRE. Schedules an exact alarm; ReminderReceiver posts
 *  the notification at the due time and marks the task done.
 *  SCHEDULE_EXACT_ALARM is declared in the manifest. */
object ReminderScheduler {
    fun schedule(ctx: Context, id: String, epochMs: Long, title: String) {
        try {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val i = Intent(ctx, ReminderReceiver::class.java)
                .putExtra("id", id).putExtra("title", title)
            val pi = PendingIntent.getBroadcast(
                ctx, id.hashCode(), i,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, epochMs, pi)
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, epochMs, pi)
            }
        } catch (e: Exception) { }
    }

    fun cancel(ctx: Context, id: String) {
        try {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pi = PendingIntent.getBroadcast(
                ctx, id.hashCode(), Intent(ctx, ReminderReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            am.cancel(pi)
        } catch (e: Exception) { }
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        val ctx = context ?: return
        val id = intent?.getStringExtra("id") ?: return
        val title = intent.getStringExtra("title") ?: "Reminder"
        try {
            val prefs = EnginePrefs(ctx)
            val arr = runCatching { JSONArray(prefs.tasksJson) }.getOrNull() ?: JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (o.optString("id") == id) o.put("status", "done")
            }
            prefs.tasksJson = arr.toString()
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(NotificationChannel("badshah_reminders", "BADSHAH AI reminders", NotificationManager.IMPORTANCE_DEFAULT))
            }
            val open = PendingIntent.getActivity(
                ctx, 0, Intent(ctx, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val notif = NotificationCompat.Builder(ctx, "badshah_reminders")
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("Reminder").setContentText(title)
                .setContentIntent(open).setAutoCancel(true).build()
            nm.notify(id.hashCode(), notif)
        } catch (e: Exception) { }
    }
}
