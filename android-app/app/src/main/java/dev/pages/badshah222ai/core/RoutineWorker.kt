package dev.pages.badshah222ai.core

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * v7.9.0 Wave 2 Team A — #18 Routine Autopilot execution + #48 work-while-asleep.
 *
 * Design (honest limits, see RESULT.md):
 * - Routines server par rehti hain (`routines` table, migration 018). WebView
 *   jab bhi /api/routines load kare, enabled routines ka mirror
 *   SharedPreferences `ba_routines_mirror` mein likhta hai (bridge
 *   w2RoutineSchedule). Is worker ko server token nahi chahiye — mirror hi
 *   source of truth hai jab WebView dead ho.
 * - Trigger: time_of_day routines ke liye AlarmManager exact alarm
 *   (SCHEDULE_EXACT_ALARM pehle se manifest mein hai); baqi ke liye
 *   WorkManager periodic sweep (15 min — WorkManager ka minimum interval;
 *   is se zyada frequent ka wada nahi).
 * - Execution: worker sirf phone-local steps kar sakta hai — notification +
 *   MainActivity kholna (routine payload ke saath). Screen par type/tap
 *   wale steps (accessibility) ke liye WebView zinda hona lazmi hai, is liye
 *   wo steps MainActivity ke intent se chalte hain, worker se nahi.
 *   Koi step khamoshi se send/submit nahi karta — har consequential step
 *   ke liye app khul kar user se "haan" mangta hai (R1).
 * - Battery: HiOS battery saver worker ko maar sakta hai; statusJson()
 *   batata hai ke aakhri sweep kab chala — app jhooti "chal gaya" report
 *   nahi deta.
 *
 * NOTE: androidx.work:work-runtime-ktx dependency build.gradle.kts mein
 * staged add hai (Wave 2 Team A) — CI build par verify karna baqi hai.
 */
object RoutineScheduler {
    const val MIRROR_PREFS = "ba_routines_mirror"
    const val KEY_ROUTINES = "routines_json"
    const val KEY_LAST_SWEEP = "last_sweep_at"
    const val KEY_LAST_FIRED = "last_fired"
    const val UNIQUE_WORK = "badshah-routine-sweep"
    const val CHANNEL_ID = "badshah_routines"
    const val EXTRA_ROUTINE_ID = "w2_routine_id"
    const val EXTRA_ROUTINE_NAME = "w2_routine_name"

    /** WebView se mirror save karo (enabled routines ka JSON array). */
    fun saveMirror(ctx: Context, routinesJson: String): String {
        return try {
            val arr = JSONArray(routinesJson)
            ctx.getSharedPreferences(MIRROR_PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_ROUTINES, arr.toString()).apply()
            scheduleAll(ctx)
            "ok:${arr.length()}"
        } catch (e: Exception) { "fail" }
    }

    fun loadMirror(ctx: Context): JSONArray {
        return try {
            val s = ctx.getSharedPreferences(MIRROR_PREFS, Context.MODE_PRIVATE)
                .getString(KEY_ROUTINES, "[]") ?: "[]"
            JSONArray(s)
        } catch (e: Exception) { JSONArray() }
    }

    /** Sab time_of_day routines ke exact alarms + periodic sweep schedule karo. */
    fun scheduleAll(ctx: Context): String {
        return try {
            scheduleSweep(ctx)
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val mirror = loadMirror(ctx)
            var n = 0
            for (i in 0 until mirror.length()) {
                val r = mirror.optJSONObject(i) ?: continue
                if (r.optBoolean("enabled", true) != true) continue
                if (r.optString("trigger_type") != "time_of_day") continue
                val time = r.optJSONObject("trigger_value")?.optString("time") ?: continue
                val parts = time.split(":")
                if (parts.size != 2) continue
                val hh = parts[0].toIntOrNull() ?: continue
                val mm = parts[1].toIntOrNull() ?: continue
                val cal = java.util.Calendar.getInstance().apply {
                    set(java.util.Calendar.HOUR_OF_DAY, hh)
                    set(java.util.Calendar.MINUTE, mm)
                    set(java.util.Calendar.SECOND, 0)
                    set(java.util.Calendar.MILLISECOND, 0)
                    if (timeInMillis <= System.currentTimeMillis()) add(java.util.Calendar.DAY_OF_YEAR, 1)
                }
                val pi = routinePendingIntent(ctx, r.optString("id"), r.optString("name"), i)
                try {
                    if (Build.VERSION.SDK_INT >= 31) {
                        if (am.canScheduleExactAlarms()) {
                            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pi)
                        } else {
                            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pi)
                        }
                    } else {
                        @Suppress("DEPRECATION")
                        am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cal.timeInMillis, pi)
                    }
                    n++
                } catch (e: Exception) { /* ek routine ka alarm fail ho to baqi chalte rahein */ }
            }
            "ok:$n"
        } catch (e: Exception) { "fail" }
    }

    fun scheduleSweep(ctx: Context) {
        try {
            val req = PeriodicWorkRequestBuilder<RoutineWorker>(15, TimeUnit.MINUTES)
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

    fun routinePendingIntent(ctx: Context, routineId: String, name: String, reqCode: Int): PendingIntent {
        val i = Intent(ctx, RoutineAlarmReceiver::class.java).apply {
            putExtra(EXTRA_ROUTINE_ID, routineId)
            putExtra(EXTRA_ROUTINE_NAME, name)
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
        return PendingIntent.getBroadcast(ctx, 5000 + reqCode, i, flags)
    }

    /** WebView / v-routines UI ke liye status: aakhri sweep, aakhri fired routine. */
    fun statusJson(ctx: Context): String {
        return try {
            val p = ctx.getSharedPreferences(MIRROR_PREFS, Context.MODE_PRIVATE)
            val o = JSONObject()
            o.put("mirror_count", loadMirror(ctx).length())
            o.put("last_sweep_at", p.getLong(KEY_LAST_SWEEP, 0))
            o.put("last_fired", p.getString(KEY_LAST_FIRED, "") ?: "")
            val pm = ctx.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            o.put("battery_unrestricted", pm.isIgnoringBatteryOptimizations(ctx.packageName))
            o.put("exact_alarm_allowed", runCatching {
                if (Build.VERSION.SDK_INT >= 31) {
                    (ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager).canScheduleExactAlarms()
                } else true
            }.getOrDefault(true))
            o.toString()
        } catch (e: Exception) { "{}" }
    }

    fun fireRoutine(ctx: Context, routineId: String, name: String) {
        try {
            val p = ctx.getSharedPreferences(MIRROR_PREFS, Context.MODE_PRIVATE)
            p.edit().putString(KEY_LAST_FIRED, routineId + "|" + System.currentTimeMillis()).apply()
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= 26) {
                val ch = NotificationChannel(CHANNEL_ID, "Routines", NotificationManager.IMPORTANCE_DEFAULT)
                nm.createNotificationChannel(ch)
            }
            val open = Intent(ctx, dev.pages.badshah222ai.MainActivity::class.java).apply {
                putExtra(EXTRA_ROUTINE_ID, routineId)
                putExtra(EXTRA_ROUTINE_NAME, name)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
            val pi = PendingIntent.getActivity(ctx, 6000 + routineId.hashCode() and 0xFFFF, open, flags)
            val notif = NotificationCompat.Builder(ctx, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Routine: $name")
                .setContentText("Routine ka waqt ho gaya — kholo aur steps chalao (har send/submit par tumhari haan chahiye).")
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()
            nm.notify(7000 + (routineId.hashCode() and 0xFFFF), notif)
        } catch (e: Exception) { }
    }
}

/** WorkManager periodic sweep: due time_of_day routines fire karo (15-min granularity). */
class RoutineWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {
    override fun doWork(): Result {
        return try {
            val p = applicationContext.getSharedPreferences(
                RoutineScheduler.MIRROR_PREFS, Context.MODE_PRIVATE
            )
            p.edit().putLong(RoutineScheduler.KEY_LAST_SWEEP, System.currentTimeMillis()).apply()
            val mirror = RoutineScheduler.loadMirror(applicationContext)
            val now = java.util.Calendar.getInstance()
            val hhmm = String.format("%02d:%02d", now.get(java.util.Calendar.HOUR_OF_DAY), now.get(java.util.Calendar.MINUTE))
            for (i in 0 until mirror.length()) {
                val r = mirror.optJSONObject(i) ?: continue
                if (r.optBoolean("enabled", true) != true) continue
                if (r.optString("trigger_type") != "time_of_day") continue
                val time = r.optJSONObject("trigger_value")?.optString("time") ?: continue
                // Sweep 15-min ka hai: aaj ke waqt ±7 min ke andar ho to fire karo.
                if (withinMinutes(time, hhmm, 7)) {
                    RoutineScheduler.fireRoutine(applicationContext, r.optString("id"), r.optString("name"))
                }
            }
            Result.success()
        } catch (e: Exception) { Result.retry() }
    }

    private fun withinMinutes(t1: String, t2: String, window: Int): Boolean {
        val a = t1.split(":").mapNotNull { it.toIntOrNull() }
        val b = t2.split(":").mapNotNull { it.toIntOrNull() }
        if (a.size != 2 || b.size != 2) return false
        val diff = (a[0] * 60 + a[1]) - (b[0] * 60 + b[1])
        return diff in -window..window
    }
}

/** Exact-alarm receiver: alarm baje to routine fire karo. */
class RoutineAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        try {
            val id = intent.getStringExtra(RoutineScheduler.EXTRA_ROUTINE_ID) ?: return
            val name = intent.getStringExtra(RoutineScheduler.EXTRA_ROUTINE_NAME) ?: ""
            RoutineScheduler.fireRoutine(ctx, id, name)
            // Agle din ka alarm dobara lagao (exact alarms repeat nahi hote).
            RoutineScheduler.scheduleAll(ctx)
        } catch (e: Exception) { }
    }
}

/** Boot receiver: phone restart par alarms + sweep dobara schedule karo. */
class RoutineBootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            try { RoutineScheduler.scheduleAll(ctx) } catch (e: Exception) { }
        }
    }
}
