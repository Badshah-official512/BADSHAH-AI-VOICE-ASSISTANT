package dev.pages.badshah222ai.features.briefing

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.pages.badshah222ai.BadshahApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * A11 — Daily Briefing ViewModel. APK-DESIGN §3 A11 + §5.4.
 * Weather is REAL: Open-Meteo (free, no key — Tier 1 shortlist) for Swabi,
 * Pakistan (lat 34.1262, lon 72.4743 — from the live Geoapify check
 * 2026-12-03). Today list is the user's own on-device list (add/remove).
 * Money strip: no bank or wallet is connected, so it honestly says so
 * instead of inventing amounts. Listen reads the briefing aloud with the
 * app's own TTS. The gold quote rotates from a fixed on-device list.
 */
data class WeatherNow(val tempC: Double?, val condition: String, val loaded: Boolean = false, val error: String? = null)

class DailyBriefingViewModelV9(app: Application) : AndroidViewModel(app) {
    private val container = (app as BadshahApp).container
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()

    val weather = MutableStateFlow(WeatherNow(null, "Loading weather…"))
    val todayItems = MutableStateFlow<List<String>>(emptyList())
    val greeting = MutableStateFlow("Good morning, Boss")
    val quote = MutableStateFlow("")
    val speaking = MutableStateFlow(false)

    val dateLine: String
        get() = SimpleDateFormat("EEEE, d MMMM yyyy", Locale.ENGLISH).format(Date())

    private val quotes = listOf(
        "Dream big, start small, stay consistent.",
        "A small step today is still a step forward.",
        "Discipline is choosing what you want most over what you want now.",
        "Your future is built by what you do today.",
        "Stay hungry, stay humble, keep building.",
        "Every expert was once a beginner.",
        "Hard work beats talent when talent does not work hard.",
    )

    init {
        greeting.value = when (java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)) {
            in 5..11 -> "Good morning, Boss"
            in 12..16 -> "Good afternoon, Boss"
            in 17..20 -> "Good evening, Boss"
            else -> "Good night, Boss"
        }
        quote.value = quotes[(System.currentTimeMillis() / 86_400_000 % quotes.size).toInt()]
        loadToday()
        refreshWeather()
    }

    private fun prefs() = getApplication<Application>().getSharedPreferences("v9_briefing", Context.MODE_PRIVATE)

    fun loadToday() {
        val raw = prefs().getString("today", "") ?: ""
        todayItems.value = raw.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
    }

    fun addToday(item: String) {
        val clean = item.trim()
        if (clean.isEmpty()) return
        val list = todayItems.value + clean
        todayItems.value = list
        prefs().edit().putString("today", list.joinToString("\n")).apply()
    }

    fun removeToday(index: Int) {
        val list = todayItems.value.toMutableList().also { if (index in it.indices) it.removeAt(index) }
        todayItems.value = list
        prefs().edit().putString("today", list.joinToString("\n")).apply()
    }

    /** Open-Meteo current weather for Swabi (no key needed). */
    fun refreshWeather() {
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching {
                val url = "https://api.open-meteo.com/v1/forecast?latitude=34.1262&longitude=72.4743&current=temperature_2m,weather_code"
                val req = Request.Builder().url(url).build()
                http.newCall(req).execute().use { res ->
                    val body = res.body?.string().orEmpty()
                    val json = JSONObject(body)
                    val cur = json.getJSONObject("current")
                    val temp = cur.optDouble("temperature_2m")
                    val code = cur.optInt("weather_code")
                    WeatherNow(temp, conditionFor(code), loaded = true)
                }
            }.getOrElse {
                WeatherNow(null, "Weather unavailable", loaded = true, error = "Could not load weather. Check your connection.")
            }
            withContext(Dispatchers.Main) { weather.value = result }
        }
    }

    private fun conditionFor(code: Int): String = when (code) {
        0 -> "Clear sky"
        1, 2, 3 -> "Partly cloudy"
        45, 48 -> "Foggy"
        51, 53, 55 -> "Drizzle"
        61, 63, 65 -> "Rain"
        71, 73, 75, 77 -> "Snow"
        80, 81, 82 -> "Rain showers"
        95 -> "Thunderstorm"
        else -> "Cloudy"
    }

    /** Reads the whole briefing aloud with the app's TTS (real). */
    fun listen() {
        val w = weather.value
        val weatherLine = if (w.tempC != null) "Weather in Swabi: ${w.tempC.toInt()} degrees, ${w.condition}." else "Weather is unavailable right now."
        val todayLine = if (todayItems.value.isEmpty()) "Nothing planned for today yet."
        else "Today: " + todayItems.value.joinToString("; ") + "."
        val text = "${greeting.value}. $dateLine. $weatherLine $todayLine One good thought: ${quote.value}"
        speaking.value = true
        viewModelScope.launch {
            container.tts.speak(text, onDone = { speaking.value = false })
        }
    }

    fun stopListening() {
        container.tts.stop()
        speaking.value = false
    }

    override fun onCleared() {
        container.tts.stop()
        super.onCleared()
    }
}
