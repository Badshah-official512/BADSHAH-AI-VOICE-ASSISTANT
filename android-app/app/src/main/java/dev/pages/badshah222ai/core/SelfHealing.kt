package dev.pages.badshah222ai.core

import android.content.Context
import android.os.Environment
import android.os.StatFs
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * v7.9.0 Wave 2 Team A — #15 Self-Healing (Phone Saaf Karna), cut scope.
 *
 * Android asal mein kya deta hai (ARCHITECTURE §2d — scope yahin tak hai):
 * - APNI app ka cache saaf karna: YES (cacheDir delete).
 * - Doosri apps ka cache/junk saaf karna: NO — normal app ko ye ijazat
 *   nahi milti. "Full cleaning" ka wada NAHI kiya jata.
 * - Per-app battery usage: NO — is ke liye PACKAGE_USAGE_STATS chahiye,
 *   jo 2026-11-22 ko Play Protect ki wajah se jaan boojh kar hataya gaya
 *   tha aur dobara add NAHI kiya jayega (user ke naye faisle ke baghair).
 *   Report sirf ye deta hai: battery % + charging + battery-optimisation
 *   exemption state + storage free/total. Koi per-app "battery khane wali
 *   apps" list NAHI — aisi list dikhana jhoot hota.
 */
object SelfHealing {

    private fun dirSize(f: File): Long {
        var total = 0L
        try {
            val list = f.listFiles() ?: return if (f.isFile) f.length() else 0L
            for (c in list) total += if (c.isDirectory) dirSize(c) else c.length()
        } catch (e: Exception) { }
        return total
    }

    private fun deleteContents(dir: File): Long {
        var freed = 0L
        try {
            val list = dir.listFiles() ?: return 0L
            for (c in list) {
                freed += if (c.isDirectory) { val s = dirSize(c); deleteRecursive(c); s }
                    else { val s = c.length(); if (c.delete()) s else 0L }
            }
        } catch (e: Exception) { }
        return freed
    }

    private fun deleteRecursive(f: File) {
        try {
            if (f.isDirectory) f.listFiles()?.forEach { deleteRecursive(it) }
            f.delete()
        } catch (e: Exception) { }
    }

    /** Report JSON — sirf wohi jo Android asal mein batata hai. */
    fun reportJson(ctx: Context): String {
        return try {
            val o = JSONObject()
            val cacheDir = ctx.cacheDir
            val codeCache = ctx.codeCacheDir
            val ownCache = dirSize(cacheDir) + (codeCache?.let { dirSize(it) } ?: 0L)
            o.put("own_cache_bytes", ownCache)
            o.put("own_cache_mb", (ownCache / 1024.0 / 1024.0).let { Math.round(it * 100) / 100.0 })
            val stat = StatFs(Environment.getDataDirectory().path)
            val free = stat.availableBytes
            val total = stat.totalBytes
            o.put("storage_free_bytes", free)
            o.put("storage_total_bytes", total)
            o.put("storage_free_mb", Math.round(free / 1024.0 / 1024.0))
            val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as android.os.BatteryManager
            o.put("battery_pct", bm.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY))
            o.put("battery_charging", bm.isCharging)
            val pm = ctx.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            o.put("battery_unrestricted", pm.isIgnoringBatteryOptimizations(ctx.packageName))
            // Had saaf likhi hai: per-app usage is report mein NAHI hai.
            o.put("per_app_usage", JSONObject.NULL)
            o.put("per_app_usage_note", "Per-app battery/cache usage ke liye PACKAGE_USAGE_STATS chahiye — wo permission Play Protect ki wajah se hatayi gayi thi aur dobara add nahi ki gayi. Sirf is app ka cache + phone storage + battery state dikhaya jata hai.")
            val notes = JSONArray()
            if (ownCache > 100 * 1024 * 1024) notes.put("Is app ka cache 100 MB se zyada hai — neeche 'Apna cache saaf karo' dabao.")
            if (free < 1024L * 1024 * 1024) notes.put("Phone storage 1 GB se kam bacha hai — bari videos/photos check karo.")
            if (!pm.isIgnoringBatteryOptimizations(ctx.packageName)) notes.put("Battery optimisation ON hai — background kaam (routines) ruk sakta hai. Floating Dost screen se 'Unrestricted' karo.")
            o.put("notes", notes)
            o.toString()
        } catch (e: Exception) { "{}" }
    }

    /** Sirf APNI app ka cache saaf karo. Wapas: {"freed_bytes":N}. */
    fun clearOwnCache(ctx: Context): String {
        return try {
            var freed = 0L
            ctx.cacheDir?.let { freed += deleteContents(it) }
            ctx.codeCacheDir?.let { freed += deleteContents(it) }
            JSONObject().put("freed_bytes", freed)
                .put("freed_mb", Math.round(freed / 1024.0 / 1024.0 * 100) / 100.0)
                .toString()
        } catch (e: Exception) { "{\"freed_bytes\":0}" }
    }
}
