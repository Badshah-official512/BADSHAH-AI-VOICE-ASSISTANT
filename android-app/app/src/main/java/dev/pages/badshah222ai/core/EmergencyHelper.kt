package dev.pages.badshah222ai.core

import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * v7.9.0 Wave 2 Team A — #20 Emergency Mode (native side).
 *
 * - Location: LocationManager (GPS + Network), Play Services dependency
 *   NAHI. Pehle last-known location, phir 10 second tak fresh fix ka
 *   intezaar. Location sirf is phone par wapas milti hai (WebView ko) —
 *   server par coordinates KABHI store nahi hote (migration 022 ka rule:
 *   safety_events/location_shares mein koi coordinates nahi).
 * - Dial: ACTION_DIAL intent — dialer khulta hai, call user khud dabata
 *   hai. CALL_PHONE se direct call nahi lagayi jati.
 * - SMS: JAAN BOOJH KAR NAHI BANAYA. SEND_SMS naya permission decision hai
 *   (ARCHITECTURE §2d) — user ne abhi faisla nahi kiya. Emergency UI mein
 *   SMS toggle OFF + "decision pending" saaf likha hai.
 * - Medical card: khoon group + allergy + notes — sirf user ka likha hua,
 *   sirf is phone ki SharedPreferences mein. Lock screen par dikhana
 *   (feature list ka "screen par dikhaye") is version mein NAHI — us ke
 *   liye lock-screen widget/alag permission chahiye; UI mein ye had
 *   saaf likhi hai.
 */
object EmergencyHelper {
    const val MEDICAL_PREFS = "ba_w2_medical"
    private const val LOCATION_TIMEOUT_MS = 10_000L

    /** Medical card save karo (user-typed only). */
    fun saveMedicalCard(ctx: Context, json: String): String {
        return try {
            val o = JSONObject(json)
            val blood = o.optString("blood_group", "").trim().take(8)
            val allergy = o.optString("allergy", "").trim().take(300)
            val notes = o.optString("notes", "").trim().take(500)
            val contact = o.optString("emergency_note", "").trim().take(200)
            ctx.getSharedPreferences(MEDICAL_PREFS, Context.MODE_PRIVATE).edit()
                .putString("blood_group", blood)
                .putString("allergy", allergy)
                .putString("notes", notes)
                .putString("emergency_note", contact)
                .apply()
            "ok"
        } catch (e: Exception) { "fail" }
    }

    fun medicalCardJson(ctx: Context): String {
        return try {
            val p = ctx.getSharedPreferences(MEDICAL_PREFS, Context.MODE_PRIVATE)
            val o = JSONObject()
            o.put("blood_group", p.getString("blood_group", "") ?: "")
            o.put("allergy", p.getString("allergy", "") ?: "")
            o.put("notes", p.getString("notes", "") ?: "")
            o.put("emergency_note", p.getString("emergency_note", "") ?: "")
            o.toString()
        } catch (e: Exception) { "{}" }
    }

    /**
     * Location JSON: {"lat":..,"lng":..,"accuracy_m":..,"fresh":true/false,"provider":"gps|network"}.
     * "fresh":false = last-known location (purani ho sakti hai — UI ye batata hai).
     * Location permission na ho to {"error":"no-permission"}.
     */
    fun getLocationJson(ctx: Context): String {
        return try {
            val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val hasFine = ctx.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
            val hasCoarse = ctx.checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
            if (!hasFine && !hasCoarse) return JSONObject().put("error", "no-permission").toString()
            // 1) Last-known (foran).
            var best: Location? = null
            for (prov in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
                try {
                    val l = lm.getLastKnownLocation(prov)
                    if (l != null && (best == null || l.time > best.time)) best = l
                } catch (e: Exception) { }
            }
            // 2) Fresh fix ka intezaar (max 10s, koi ek provider).
            val latch = CountDownLatch(1)
            var fresh: Location? = null
            val listener = object : LocationListener {
                override fun onLocationChanged(l: Location) {
                    if (fresh == null) { fresh = l; latch.countDown() }
                }
                override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
                override fun onProviderEnabled(p: String) {}
                override fun onProviderDisabled(p: String) {}
            }
            try {
                val prov = if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) LocationManager.GPS_PROVIDER
                    else LocationManager.NETWORK_PROVIDER
                @Suppress("MissingPermission")
                lm.requestSingleUpdate(prov, listener, Looper.getMainLooper())
                latch.await(LOCATION_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            } catch (e: Exception) { } finally {
                try { lm.removeUpdates(listener) } catch (e: Exception) { }
            }
            val use = fresh ?: best ?: return JSONObject().put("error", "no-fix").toString()
            val o = JSONObject()
            o.put("lat", use.latitude)
            o.put("lng", use.longitude)
            o.put("accuracy_m", use.accuracy.toDouble())
            o.put("fresh", fresh != null)
            o.put("provider", use.provider ?: "")
            o.put("at", use.time)
            o.toString()
        } catch (e: Exception) {
            JSONObject().put("error", "fail").toString()
        }
    }

    /** Dialer kholo (user khud call dabata hai — direct call nahi). */
    fun dial(ctx: Context, number: String): String {
        return try {
            val clean = number.filter { it.isDigit() || it == '+' }
            if (clean.length < 7) return "fail"
            val i = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$clean"))
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i)
            "ok"
        } catch (e: Exception) { "fail" }
    }
}
