package dev.pages.badshah222ai.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * v8.1.2 Issue 2.4 — crash log (so the next phone test can PROVE the cause).
 *
 * Installs a global uncaught-exception handler that appends timestamp +
 * thread + exception + full stack trace to filesDir/crash-log.txt
 * (rolling: last 5 crashes, max 200 KB), then chains to the previous
 * default handler — the crash is NOT swallowed, the system still reports
 * it normally. No auto-upload: Boss sends the log himself from Settings
 * ("Send crash log") or via the BadshahBridge sendCrashLog() hook.
 */
object CrashLog {
    const val FILE_NAME = "crash-log.txt"
    private const val MAX_BYTES = 200 * 1024L
    private const val MAX_CRASHES = 5
    private const val SEP = "===== CRASH "

    fun install(app: Context) {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching { appendCrash(app.applicationContext, thread, throwable) }
            // Chain to the previous handler — the crash still goes through
            // the normal system path (report dialog / Firebase Crashlytics).
            prev?.uncaughtException(thread, throwable)
        }
    }

    private fun appendCrash(app: Context, thread: Thread, throwable: Throwable) {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val sb = StringBuilder()
        sb.append(SEP).append(stamp).append(" | thread: ").append(thread.name).append(" =====\n")
        sb.append(throwable.toString()).append('\n')
        val sw = java.io.StringWriter()
        throwable.printStackTrace(java.io.PrintWriter(sw))
        sb.append(sw.toString())
        if (!sb.endsWith("\n")) sb.append('\n')
        val file = File(app.filesDir, FILE_NAME)
        var kept = runCatching { if (file.exists()) file.readText() else "" }.getOrDefault("") + sb.toString()
        // Rolling: keep the last 5 crashes — drop the oldest entry first.
        while (kept.split(SEP).size - 1 > MAX_CRASHES) {
            val idx = kept.indexOf(SEP, SEP.length)
            if (idx < 0) break
            kept = kept.substring(idx)
        }
        // Rolling: max 200 KB — drop the oldest entry first; if a single
        // entry alone is still too big, hard-truncate it.
        while (kept.toByteArray(Charsets.UTF_8).size > MAX_BYTES) {
            val idx = kept.indexOf(SEP, SEP.length)
            if (idx < 0) {
                kept = kept.take(MAX_BYTES.toInt())
                break
            }
            kept = kept.substring(idx)
        }
        runCatching { file.writeText(kept) }
    }

    /** Full log text ("" when nothing has crashed yet). */
    fun readLog(app: Context): String =
        runCatching {
            val f = File(app.filesDir, FILE_NAME)
            if (f.exists()) f.readText() else ""
        }.getOrDefault("")

    fun hasLog(app: Context): Boolean =
        runCatching { File(app.filesDir, FILE_NAME).let { it.exists() && it.length() > 0 } }
            .getOrDefault(false)

    /** The most recent crash entry only — the part Boss sends. */
    fun lastCrash(app: Context): String {
        val text = readLog(app)
        if (text.isBlank()) return ""
        val idx = text.lastIndexOf(SEP)
        return if (idx >= 0) text.substring(idx) else text
    }

    /**
     * Opens the email composer with the last crash in the body (truncated
     * to 8,000 chars so the composer stays usable). No auto-upload, no
     * background sending — Boss taps Send himself.
     */
    fun sendViaEmail(app: Context) {
        val body = lastCrash(app).take(8000)
            .ifBlank { "No crash recorded yet — the app has not crashed since install." }
        val intent = Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("mailto:")
            putExtra(Intent.EXTRA_SUBJECT, "BADSHAH AI crash log")
            putExtra(Intent.EXTRA_TEXT, body)
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { app.startActivity(Intent.createChooser(intent, "Send crash log")) }
    }
}
