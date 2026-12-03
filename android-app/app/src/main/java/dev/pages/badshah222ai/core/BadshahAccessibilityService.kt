package dev.pages.badshah222ai.core

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Base64
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject

/**
 * v7.2 Accessibility Control (user decision 2026-11-21): user apni marzi se
 * Android Settings mein isay ON kare to BADSHAH us ke kehne par doosri apps
 * mein type, tap, scroll, back/home kar sakta hai aur screen parh sakta hai.
 * Koi data phone se bahar nahi jata — actions sirf usi waqt chalte hain jab
 * web layer bridge command bheje (call/chat mein user ki command par).
 */
class BadshahAccessibilityService : AccessibilityService() {
    companion object {
        @Volatile var instance: BadshahAccessibilityService? = null

        fun isEnabled(ctx: Context): Boolean {
            return try {
                val flat = Settings.Secure.getString(
                    ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                ) ?: return false
                val me = ComponentName(ctx, BadshahAccessibilityService::class.java)
                flat.split(':').any { ComponentName.unflattenFromString(it) == me }
            } catch (e: Exception) { false }
        }
    }

    override fun onServiceConnected() {
        instance = this
        /* v7.8.2: XML config ko code se bhi pakka karo — kuch OEM (Tecno/HiOS
           waghera) XML ke flags adhoore parhte hain; serviceInfo runtime par
           wohi event types + flags dobara set karne se salahiyat poori rehti hai. */
        try {
            val info = serviceInfo ?: AccessibilityServiceInfo()
            info.eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or
                AccessibilityEvent.TYPE_VIEW_CLICKED or
                AccessibilityEvent.TYPE_VIEW_SCROLLED or
                AccessibilityEvent.TYPE_VIEW_FOCUSED or
                AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED or
                AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED or
                AccessibilityEvent.TYPE_WINDOWS_CHANGED
            info.flags = info.flags or
                AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
            info.feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
            info.notificationTimeout = 100
            serviceInfo = info
        } catch (e: Exception) { }
    }

    /* v7.8.2 Fault-2: system agar service ko unbind kare (masalan process par
       dabao) to TRUE wapas karo — is se framework dobara bind par poori
       onServiceConnected ki jagah onRebind bulata hai aur service baghair
       Settings toggle kiye wapas jud sakti hai. Pehle default (false) tha,
       jis par ek dafa unbind hone ke baad service murda padi rehti thi. */
    override fun onUnbind(intent: android.content.Intent?): Boolean {
        if (instance === this) instance = null
        return true
    }

    override fun onRebind(intent: android.content.Intent?) {
        super.onRebind(intent)
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // v7.9.0 Wave 3 Team D (#17): forward demo events to the skill recorder.
        val ev = event ?: return
        // Integration (Team A): feed window changes to the AwarenessMonitor
        // (§7.3) — it auto-pauses Awareness/Screen Watch when a
        // never-watch app (banking/finance) comes to the front. Best
        // effort: a missing label falls back to the package name.
        if (ev.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val pkg = ev.packageName?.toString()
            if (!pkg.isNullOrBlank()) {
                val label = try {
                    packageManager.getApplicationInfo(pkg, 0)
                        .let { packageManager.getApplicationLabel(it)?.toString() } ?: pkg
                } catch (e: Exception) { pkg }
                AwarenessMonitor.onWindow(pkg, label)
            }
        }
        SkillLearningRecorder.current?.let { rec ->
            when (ev.eventType) {
                AccessibilityEvent.TYPE_VIEW_CLICKED -> {
                    val anchor = ev.source?.text?.toString()
                        ?: ev.source?.contentDescription?.toString()
                    rec.onEvent("click", anchor, null, false)
                }
                AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {
                    val node = ev.source
                    val isPassword = node?.isPassword == true
                    val anchor = node?.text?.toString()
                        ?: node?.contentDescription?.toString()
                    // TYPE_VIEW_TEXT_CHANGED fires per keystroke; the recorder keeps
                    // only the final text per field (see SkillRecorder.onEvent).
                    rec.onEvent("text", anchor, ev.text?.joinToString("") , isPassword)
                }
                AccessibilityEvent.TYPE_VIEW_SCROLLED -> rec.onEvent("scroll", null, null, false)
            }
        }
    }
    override fun onInterrupt() { }
    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    private fun root(): AccessibilityNodeInfo? = try { rootInActiveWindow } catch (e: Exception) { null }

    fun typeText(text: String): String {
        val r = root() ?: return "fail"
        return try {
            var node = r.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (node == null) node = findEditable(r)
            if (node == null) return "noinput"
            node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            val args = Bundle()
            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                "ok"
            } else {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("badshah", text))
                if (node.performAction(AccessibilityNodeInfo.ACTION_PASTE)) "ok" else "fail"
            }
        } catch (e: Exception) { "fail" }
    }

    private fun findEditable(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (n == null) return null
        if (n.isEditable) return n
        for (i in 0 until n.childCount) {
            val c = findEditable(n.getChild(i))
            if (c != null) return c
        }
        return null
    }

    fun tapText(text: String): String {
        val r = root() ?: return "fail"
        return try {
            val q = text.lowercase().trim()
            if (q.isEmpty()) return "fail"
            val hits = ArrayList<AccessibilityNodeInfo>()
            collectByText(r, q, hits)
            val node = hits.firstOrNull() ?: return "notfound"
            var cur: AccessibilityNodeInfo? = node
            while (cur != null) {
                if (cur.isClickable) {
                    return if (cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) "ok" else "fail"
                }
                cur = cur.parent
            }
            "notfound"
        } catch (e: Exception) { "fail" }
    }

    private fun collectByText(n: AccessibilityNodeInfo?, q: String, out: ArrayList<AccessibilityNodeInfo>) {
        if (n == null) return
        val t = (n.text?.toString() ?: "").lowercase()
        val d = (n.contentDescription?.toString() ?: "").lowercase()
        if (t.contains(q) || d.contains(q)) out.add(n)
        for (i in 0 until n.childCount) collectByText(n.getChild(i), q, out)
    }

    fun scroll(dir: String): String {
        val r = root() ?: return "fail"
        return try {
            val node = findScrollable(r) ?: r
            val act = if (dir == "up" || dir == "back") {
                AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            } else {
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            }
            if (node.performAction(act)) "ok" else "fail"
        } catch (e: Exception) { "fail" }
    }

    private fun findScrollable(n: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (n == null) return null
        if (n.isScrollable) return n
        for (i in 0 until n.childCount) {
            val c = findScrollable(n.getChild(i))
            if (c != null) return c
        }
        return null
    }

    fun goBack(): String = try {
        if (performGlobalAction(GLOBAL_ACTION_BACK)) "ok" else "fail"
    } catch (e: Exception) { "fail" }

    fun goHome(): String = try {
        if (performGlobalAction(GLOBAL_ACTION_HOME)) "ok" else "fail"
    } catch (e: Exception) { "fail" }

    /* ----- v7.8.2: FULL phone control — recents, notifications, gestures, screenshot ----- */

    fun goRecents(): String = try {
        if (performGlobalAction(GLOBAL_ACTION_RECENTS)) "ok" else "fail"
    } catch (e: Exception) { "fail" }

    fun openNotifications(): String = try {
        if (performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)) "ok" else "fail"
    } catch (e: Exception) { "fail" }

    /** Screen par kisi bhi jagah (x,y) par asal ungli jaisa tap — dispatchGesture. */
    fun tapXY(x: Int, y: Int): String {
        return try {
            val p = Path(); p.moveTo(x.toFloat(), y.toFloat())
            val stroke = GestureDescription.StrokeDescription(p, 0, 70)
            if (dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)) "ok" else "fail"
        } catch (e: Exception) { "fail" }
    }

    /** Ek jagah se dusri jagah swipe (scroll/fling ka asal gesture rasta). */
    fun swipe(x1: Int, y1: Int, x2: Int, y2: Int): String {
        return try {
            val p = Path(); p.moveTo(x1.toFloat(), y1.toFloat()); p.lineTo(x2.toFloat(), y2.toFloat())
            val stroke = GestureDescription.StrokeDescription(p, 0, 320)
            if (dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)) "ok" else "fail"
        } catch (e: Exception) { "fail" }
    }

    /** Kisi text wale element ko der tak dabana (long-press menus ke liye). */
    fun longPressText(text: String): String {
        val r = root() ?: return "fail"
        return try {
            val q = text.lowercase().trim()
            if (q.isEmpty()) return "fail"
            val hits = ArrayList<AccessibilityNodeInfo>()
            collectByText(r, q, hits)
            val node = hits.firstOrNull() ?: return "notfound"
            var cur: AccessibilityNodeInfo? = node
            while (cur != null) {
                if (cur.isLongClickable) {
                    return if (cur.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) "ok" else "fail"
                }
                cur = cur.parent
            }
            "notfound"
        } catch (e: Exception) { "fail" }
    }

    /**
     * Screenshot (API 30+; canTakeScreenshot config lazmi hai). Bridge synchronous
     * hai is liye latch par zyada se zyada 3 second intezaar. Wapas: base64 JPEG
     * ya "fail"/"unsupported".
     */
    fun screenshotBase64(): String {
        if (Build.VERSION.SDK_INT < 30) return "unsupported"
        return try {
            val latch = CountDownLatch(1)
            var out = "fail"
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    try {
                        val bmp = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                        if (bmp != null) {
                            val copy = bmp.copy(Bitmap.Config.ARGB_8888, false)
                            bmp.recycle()
                            result.hardwareBuffer.close()
                            if (copy != null) {
                                val baos = ByteArrayOutputStream()
                                copy.compress(Bitmap.CompressFormat.JPEG, 65, baos)
                                copy.recycle()
                                out = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
                            }
                        } else {
                            result.hardwareBuffer.close()
                        }
                    } catch (e: Exception) { }
                    latch.countDown()
                }
                override fun onFailure(errorCode: Int) { latch.countDown() }
            })
            if (latch.await(3, TimeUnit.SECONDS)) out else "fail"
        } catch (e: Exception) { "fail" }
    }

    fun readScreen(): String {
        val r = root() ?: return ""
        val out = ArrayList<String>()
        try { collectTexts(r, out) } catch (e: Exception) { }
        val joined = out.distinct().joinToString(" | ")
        val cut = if (joined.length > 1500) joined.substring(0, 1500) else joined
        // Integration (Team A): redact secrets (OTP / card / email / phone
        // patterns) before the text leaves this service — the Live tool
        // result, the chat and the memory store only ever see the redacted
        // text. Password fields never reach `out` at all (collectTexts).
        return ScreenTextRedaction.redact(cut)
    }

    /* ----- v7.9.0 Wave 2 Team A (#11/#12/#13 + R1 ladder) -----
       Har send/submit ke liye web layer mein per-action "haan" chahiye hota hai.
       Native side us "haan" ko `confirmed` flag se enforce karta hai:
       confirmed != "yes" ho to "need-confirm" wapas milta hai — kabhi khamoshi
       se send/submit nahi hota. Form-fill sirf bharta hai, submit nahi karta
       (submit alag verb hai, alag "haan" ke saath). Ticket-booking verbs
       (#14, Wave 3) yahan NAHI hain — submitForm generic form submit hai.
       Har mutating verb actionLog mein likha jata hai (sirf is phone par,
       aakhri 50 actions) taake ladder UI audit trail dikha sake. */
    private val actionLog = ArrayDeque<JSONObject>()
    @Synchronized private fun logAction(verb: String, detail: String, result: String) {
        try {
            val o = JSONObject()
            o.put("at", System.currentTimeMillis())
            o.put("verb", verb)
            o.put("detail", detail.take(200))
            o.put("result", result)
            actionLog.addLast(o)
            while (actionLog.size > 50) actionLog.removeFirst()
        } catch (e: Exception) { }
    }
    /** Aakhri actions JSON array ke tor par (ladder/audit UI ke liye). */
    fun lastActionsJson(): String {
        return try {
            val arr = JSONArray()
            synchronized(actionLog) { for (o in actionLog) arr.put(o) }
            arr.toString()
        } catch (e: Exception) { "[]" }
    }

    private fun setNodeText(node: AccessibilityNodeInfo, value: String): Boolean {
        return try {
            node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            val args = Bundle()
            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
            if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) true
            else {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("badshah", value))
                node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            }
        } catch (e: Exception) { false }
    }

    /** Kisi editable field ka label dhoondho: hint, content-description,
        ya parent ke pehle text wale child se. */
    private fun fieldLabel(n: AccessibilityNodeInfo?): String {
        if (n == null) return ""
        val hint = try { n.hintText?.toString() } catch (e: Exception) { null }
        if (!hint.isNullOrBlank()) return hint
        val desc = n.contentDescription?.toString()
        if (!desc.isNullOrBlank()) return desc
        val parent = n.parent
        if (parent != null) {
            for (i in 0 until parent.childCount) {
                val sib = parent.getChild(i) ?: continue
                if (sib === n) break
                val t = sib.text?.toString()?.trim()
                if (!t.isNullOrEmpty()) return t
            }
        }
        return ""
    }

    private fun collectEditables(n: AccessibilityNodeInfo?, out: ArrayList<AccessibilityNodeInfo>) {
        if (n == null) return
        if (n.isEditable) out.add(n)
        for (i in 0 until n.childCount) collectEditables(n.getChild(i), out)
    }

    private fun findClickableByLabels(labels: Set<String>): AccessibilityNodeInfo? {
        val r = root() ?: return null
        val hits = ArrayList<AccessibilityNodeInfo>()
        collectByTextAny(r, labels, hits)
        for (node in hits) {
            var cur: AccessibilityNodeInfo? = node
            while (cur != null) {
                if (cur.isClickable) return cur
                cur = cur.parent
            }
        }
        return null
    }

    private fun collectByTextAny(n: AccessibilityNodeInfo?, labels: Set<String>, out: ArrayList<AccessibilityNodeInfo>) {
        if (n == null) return
        val t = (n.text?.toString() ?: "").lowercase().trim()
        val d = (n.contentDescription?.toString() ?: "").lowercase().trim()
        if (labels.any { it == t || it == d || t.contains(it) || d.contains(it) }) out.add(n)
        for (i in 0 until n.childCount) collectByTextAny(n.getChild(i), labels, out)
    }

    /**
     * Form-fill (#13). fieldsJson = '[{"label":"Naam","value":"Zain"}, ...]'.
     * Sirf bharta hai — submit NAHI karta. Har field ka label screen par
     * dhoondha jata hai; jo field na mile wo "missed" mein gin-ti hai.
     * Wapas: "ok:N" (sab bhar gaye), "partial:FILLED/TOTAL", "noinput", "fail".
     */
    fun formFill(fieldsJson: String, confirmed: String): String {
        if (confirmed != "yes") return "need-confirm"
        val r = root() ?: return "fail"
        return try {
            val arr = JSONArray(fieldsJson)
            if (arr.length() == 0 || arr.length() > 30) return "fail"
            val fields = ArrayList<Pair<String, String>>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val label = o.optString("label", "").trim()
                val value = o.optString("value", "")
                if (label.isEmpty() || value.isEmpty()) continue
                fields.add(label to value)
            }
            if (fields.isEmpty()) return "fail"
            val editables = ArrayList<AccessibilityNodeInfo>()
            collectEditables(r, editables)
            var filled = 0
            for ((label, value) in fields) {
                val q = label.lowercase()
                // Sirf label match par bharo — positional fallback NAHI:
                // ghalat field mein ghalat value bharna mis-fill hai (R1).
                val node = editables.firstOrNull {
                    val l = fieldLabel(it).lowercase()
                    l.isNotEmpty() && (l == q || l.contains(q) || q.contains(l))
                }
                if (node != null && setNodeText(node, value)) filled++
            }
            val res = if (filled == fields.size) "ok:$filled" else "partial:$filled/${fields.size}"
            logAction("form-fill", "fields=${fields.size}", res)
            res
        } catch (e: Exception) { "fail" }
    }

    private val SUBMIT_LABELS = setOf(
        "submit", "save", "send", "confirm", "register", "apply", "continue",
        "jama karo", "jama karen", "bhejo", "bhej do", "save karo", "tasdeeq karo", "aagay"
    )
    private val SEND_LABELS = setOf("send", "bhejo", "bhej do", "send message", "message bhejo")

    /**
     * Generic form submit (#13) — sirf tab jab confirmed == "yes".
     * Booking/payment wale submit (#14, Wave 3) is verb se NAHI hote:
     * un ke liye alag confirmation sheet + provider flow chahiye.
     */
    fun submitForm(confirmed: String): String {
        if (confirmed != "yes") return "need-confirm"
        val node = try { findClickableByLabels(SUBMIT_LABELS) } catch (e: Exception) { null }
            ?: return "notfound".also { logAction("form-submit", "", "notfound") }
        val res = try { if (node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) "ok" else "fail" }
            catch (e: Exception) { "fail" }
        logAction("form-submit", "", res)
        return res
    }

    /** Send button dabana (#11) — sirf tab jab confirmed == "yes". */
    fun pressSend(confirmed: String): String {
        if (confirmed != "yes") return "need-confirm"
        val node = try { findClickableByLabels(SEND_LABELS) } catch (e: Exception) { null }
            ?: return "notfound".also { logAction("press-send", "", "notfound") }
        val res = try { if (node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) "ok" else "fail" }
            catch (e: Exception) { "fail" }
        logAction("press-send", "", res)
        return res
    }

    private fun collectTexts(n: AccessibilityNodeInfo?, out: ArrayList<String>) {
        if (n == null) return
        // Integration (Team A): password fields are skipped entirely —
        // neither their text nor their content description is ever read.
        if (n.isPassword) return
        if (n.isVisibleToUser) {
            val t = n.text?.toString()?.trim()
            val d = n.contentDescription?.toString()?.trim()
            if (!t.isNullOrEmpty()) out.add(t) else if (!d.isNullOrEmpty()) out.add(d)
        }
        for (i in 0 until n.childCount) collectTexts(n.getChild(i), out)
    }
}
