package dev.pages.badshah222ai

import android.Manifest
import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.app.Activity
import android.graphics.Bitmap
import android.media.projection.MediaProjectionManager
import android.util.Base64
import androidx.activity.result.contract.ActivityResultContracts
import dev.pages.badshah222ai.core.BadshahAccessibilityService
import dev.pages.badshah222ai.core.SkillLearning
import dev.pages.badshah222ai.core.SkillLearningRecorder
import dev.pages.badshah222ai.core.SkillLearningRecorderPending
import dev.pages.badshah222ai.core.CallService
import dev.pages.badshah222ai.core.FloatingOrbService
import dev.pages.badshah222ai.core.ScreenShareService
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.delay
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.graphics.Color
import android.net.Uri
import android.app.role.RoleManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.Environment
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.util.Log
import android.view.WindowInsets
import android.view.WindowManager
import android.view.WindowInsetsController
import android.webkit.JavascriptInterface
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import dev.pages.badshah222ai.core.AgentService
import dev.pages.badshah222ai.core.CallAnswerPolicy
import dev.pages.badshah222ai.core.EmergencyHelper
import dev.pages.badshah222ai.core.RoutineScheduler
import dev.pages.badshah222ai.core.SelfHealing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * BADSHAH AI v4 — the app IS the living web assistant (same experience as the
 * website: living logo, chat, live calls, key pool). This shell adds the native
 * powers the browser cannot: mic permission for Live calls, real downloads,
 * and the background AgentService.
 */
class MainActivity : ComponentActivity() {
    private lateinit var web: WebView
    private var rootLayout: FrameLayout? = null
    private var triedFallback = false
    private var pendingPermReq: PermissionRequest? = null
    private val uiScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var audioFocusReq: AudioFocusRequest? = null
    @Volatile private var screenPumpOn = false
    // v7.8.3 A9: call-session state shared by micTakeover/micRelease and the
    // audio-focus listener. callActive = a voice call is in progress;
    // focusWasHeld = we had audio focus before a loss, so GAIN should restore.
    @Volatile private var callActive = false
    @Volatile private var focusWasHeld = false

    private val projectionLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK && res.data != null) {
            ScreenShareService.start(this, res.resultCode, res.data!!)
            startFramePump()
        } else {
            runOnUiThread { if (this::web.isInitialized) web.evaluateJavascript("window.__bhScreenOff&&window.__bhScreenOff()", null) }
        }
    }

    private fun startFramePump() {
        screenPumpOn = true
        uiScope.launch {
            var lastSent = 0L
            while (screenPumpOn) {
                val bmp = ScreenShareService.frame.value
                val now = System.currentTimeMillis()
                if (bmp != null && ScreenShareService.running.value && now - lastSent >= 1000) {
                    lastSent = now
                    try {
                        val scaled = if (bmp.width > 640) Bitmap.createScaledBitmap(bmp, 640, (bmp.height * 640f / bmp.width).toInt().coerceAtLeast(2), true) else bmp
                        val baos = ByteArrayOutputStream()
                        scaled.compress(Bitmap.CompressFormat.JPEG, 55, baos)
                        if (scaled !== bmp) scaled.recycle()
                        val b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
                        runOnUiThread { if (this@MainActivity::web.isInitialized) web.evaluateJavascript("window.__bhScreenFrame&&window.__bhScreenFrame('" + b64 + "')", null) }
                    } catch (e: Exception) { }
                }
                delay(250)
            }
        }
    }

    companion object {
        private const val TAG = "BadshahCall"
        const val PRIMARY_URL = "https://badshah222-ai.pages.dev/app.html"
        const val FALLBACK_URL = "https://badshah-xjc.pages.dev/app.html"
        private const val REQ_WEB = 45
        private const val REQ_ALL = 47
        private const val REQ_ONE = 48
        private const val REQ_MIC_PRE = 44
        @Volatile var appInForeground = false
        // v7.9.0 Wave 2 Team A (#18/#48): routine notification/alarm se app khula ho
        // to WebView w2PendingRoutine() se routine id/name parh kar steps dikhata hai.
        @Volatile var pendingRoutineId: String? = null
        @Volatile var pendingRoutineName: String? = null
    }

    /** Routine intent extras pakdo (onCreate + onNewIntent — singleTop). */
    private fun captureRoutineIntent(intent: Intent?) {
        try {
            val id = intent?.getStringExtra(RoutineScheduler.EXTRA_ROUTINE_ID)
            if (!id.isNullOrBlank()) {
                pendingRoutineId = id
                pendingRoutineName = intent.getStringExtra(RoutineScheduler.EXTRA_ROUTINE_NAME) ?: ""
            }
        } catch (e: Exception) { }
    }

    // v7.8.3 A9: REAL audio-focus listener (v7.8.2 registered an empty one).
    // Mid-call focus loss (notification sounds, another app, system UI) used
    // to be silently ignored for the rest of the call. Now: on loss we tell
    // the web layer so it can pause/rebuild; on gain we re-request focus,
    // restore MODE_IN_COMMUNICATION + speakerphone exactly as micTakeover
    // set them, and tell the web layer it can resume.
    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                Log.d(TAG, "audio focus lost (change=$change, callActive=$callActive)")
                if (callActive) {
                    focusWasHeld = true
                    notifyWebAudioFocus("lost")
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                Log.d(TAG, "audio focus duck (change=$change, callActive=$callActive)")
                if (callActive) notifyWebAudioFocus("lost")
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                Log.d(TAG, "audio focus gained (callActive=$callActive, focusWasHeld=$focusWasHeld)")
                if (callActive) {
                    // Capture + clear BEFORE the async restore runs:
                    // requestCallAudioFocus sets focusWasHeld again on grant,
                    // and that fresh value must survive for the next loss.
                    val wasHeld = focusWasHeld
                    focusWasHeld = false
                    runOnUiThread {
                        try {
                            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                            if (wasHeld) requestCallAudioFocus(am)
                            am.mode = AudioManager.MODE_IN_COMMUNICATION
                            @Suppress("DEPRECATION") am.isSpeakerphoneOn = true
                        } catch (e: Exception) {
                            Log.d(TAG, "audio focus restore failed: ${e.message}")
                        }
                    }
                    notifyWebAudioFocus("gained")
                }
            }
            else -> Log.d(TAG, "audio focus change=$change (callActive=$callActive)")
        }
    }

    /** Builds and requests the call's audio focus with the real listener.
     *  Used by micTakeover and by the focus-regain path. Returns true when
     *  focus was granted. Never throws. */
    private fun requestCallAudioFocus(am: AudioManager): Boolean {
        return try {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener(audioFocusListener)
                .build()
            audioFocusReq = req
            val granted = am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            if (granted) focusWasHeld = true
            granted
        } catch (e: Exception) {
            Log.d(TAG, "requestCallAudioFocus failed: ${e.message}")
            false
        }
    }

    /** Tells the web layer about a call audio-focus transition so it can
     *  pause/rebuild its Live session. Hook contract:
     *  window.__bhAudioFocus('lost' | 'gained'). Never throws. */
    private fun notifyWebAudioFocus(state: String) {
        runOnUiThread {
            try {
                if (this::web.isInitialized) {
                    web.evaluateJavascript("window.__bhAudioFocus&&window.__bhAudioFocus('$state')", null)
                }
            } catch (e: Exception) {
                Log.d(TAG, "notifyWebAudioFocus($state) failed: ${e.message}")
            }
        }
    }

    // v7.8.3 A4: keep the screen on ONLY while a voice call is active, so the
    // display timeout cannot stall the call's WebView JS/socket mid-call.
    // FLAG_KEEP_SCREEN_ON needs no permission; set at call start, cleared at
    // call end. Must run on the UI thread. Never throws.
    private fun setCallScreenOn(on: Boolean) {
        try {
            if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            Log.d(TAG, "FLAG_KEEP_SCREEN_ON ${if (on) "set" else "cleared"}")
        } catch (e: Exception) {
            Log.d(TAG, "setCallScreenOn($on) failed: ${e.message}")
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_WEB) {
            val req = pendingPermReq ?: return
            pendingPermReq = null
            val grant = ArrayList<String>()
            for (res in req.resources) {
                val perm = when (res) {
                    PermissionRequest.RESOURCE_AUDIO_CAPTURE -> Manifest.permission.RECORD_AUDIO
                    PermissionRequest.RESOURCE_VIDEO_CAPTURE -> Manifest.permission.CAMERA
                    else -> null
                }
                if (perm != null && ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED) grant.add(res)
            }
            if (grant.isNotEmpty()) req.grant(grant.toTypedArray()) else {
                req.deny()
                Toast.makeText(this, "Permission ke baghair ye feature nahi chal sakta", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onResume() { super.onResume(); appInForeground = true }

    override fun onPause() { appInForeground = false; super.onPause() }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        captureRoutineIntent(intent)
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        captureRoutineIntent(intent)
        AgentService.start(this)

        web = WebView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
            // v7.9.0 fix-round-1 D3-1b: Royal Red bg0 #060202 (was #F7F7F4 — light flash
            // behind the WebView while the dark web app loads).
            setBackgroundColor(Color.parseColor("#060202"))
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                mediaPlaybackRequiresUserGesture = false
                allowFileAccess = false
                allowContentAccess = true
                cacheMode = WebSettings.LOAD_DEFAULT
                useWideViewPort = true
                loadWithOverviewMode = true
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) safeBrowsingEnabled = true
            }
            addJavascriptInterface(BadshahBridge(), "BadshahBridge")
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

            webChromeClient = object : WebChromeClient() {
                override fun onPermissionRequest(request: PermissionRequest) {
                    // v6.2: NEVER deny outright — hold the web request, ask Android,
                    // then grant/deny in onRequestPermissionsResult so the SAME call connects.
                    // v7.2: AUDIO (call) + VIDEO (Camera Share) — jo permission missing ho, wahi mango.
                    val wantsAudio = request.resources.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE)
                    val wantsVideo = request.resources.contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE)
                    if (!wantsAudio && !wantsVideo) { request.deny(); return }
                    val missing = ArrayList<String>()
                    if (wantsAudio && ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) missing.add(Manifest.permission.RECORD_AUDIO)
                    if (wantsVideo && ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) missing.add(Manifest.permission.CAMERA)
                    if (missing.isEmpty()) { request.grant(request.resources); return }
                    if (pendingPermReq != null) { runCatching { pendingPermReq?.deny() }; pendingPermReq = null }
                    pendingPermReq = request
                    ActivityCompat.requestPermissions(this@MainActivity, missing.toTypedArray(), REQ_WEB)
                }
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
                    val host = req.url.host ?: ""
                    val internal = host.endsWith("pages.dev") || host.contains("google") ||
                        host.contains("firebase") || host.contains("gstatic") || host.contains("googleapis")
                    if (internal) return false
                    startActivity(Intent(Intent.ACTION_VIEW, req.url))
                    return true
                }

                override fun onReceivedError(view: WebView, req: WebResourceRequest, err: WebResourceError) {
                    if (req.isForMainFrame && !triedFallback) {
                        triedFallback = true
                        view.loadUrl(FALLBACK_URL)
                    }
                }
            }
            setDownloadListener { url, _, contentDisposition, mime, _ ->
                try {
                    val name = URLUtil.guessFileName(url, contentDisposition, mime)
                    val req = DownloadManager.Request(Uri.parse(url))
                        .setMimeType(mime)
                        .setTitle(name)
                        .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                        .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
                    (getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(req)
                    Toast.makeText(this@MainActivity, "Download shuru ho gaya ⬇", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(this@MainActivity, "Download nahi ho saka", Toast.LENGTH_SHORT).show()
                }
            }
            loadUrl(PRIMARY_URL)
        }
        // v6.3 top-bar fix: WebView ko ek container mein rakh kar MARGIN se neeche kiya —
        // status bar + camera cutout ke neeche, upar aur ~30dp extra. Padding WebView par
        // kuch phones (TECNO waghera) par kaam nahi karti thi, margin hamesha kaam karta hai.
        val root = FrameLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            // v7.9.0 fix-round-1 D3-1b: Royal Red bg0 #060202 (was #F7F7F4 light flash).
            setBackgroundColor(Color.parseColor("#060202"))
            addView(web)
        }
        rootLayout = root
        setContentView(root)
        val extraTop = (30 * resources.displayMetrics.density).toInt()
        root.setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val lp = web.layoutParams as FrameLayout.LayoutParams
            lp.setMargins(bars.left, bars.top + extraTop, bars.right, bars.bottom)
            web.layoutParams = lp
            insets
        }
        root.post { root.requestApplyInsets() }
    }

    /** v6.1 device bridge: the web assistant (window.BadshahBridge) can open apps,
     *  play YouTube, search the web and draft messages on the user's own command. */
    inner class BadshahBridge {
        @JavascriptInterface
        fun openApp(target: String) {            runOnUiThread {
                try {
                    when (target) {
                        "camera" -> startActivity(Intent(MediaStore.ACTION_IMAGE_CAPTURE))
                        "settings" -> startActivity(Intent(Settings.ACTION_SETTINGS))
                        "gallery" -> startActivity(Intent(Intent.ACTION_VIEW).setType("image/*"))
                        else -> {
                            val launch = packageManager.getLaunchIntentForPackage(target)
                            if (launch != null) startActivity(launch) else {
                                Toast.makeText(this@MainActivity, "Ye app is phone mein nahi mili", Toast.LENGTH_SHORT).show()
                                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/search?q=" + Uri.encode(target) + "&c=apps")))
                            }
                        }
                    }
                } catch (e: Exception) {
                    Toast.makeText(this@MainActivity, "App nahi khul saka", Toast.LENGTH_SHORT).show()
                }
            }
        }

        @JavascriptInterface
        fun openAppByName(name: String): String {
            // v7.1: phone mein installed KOI BHI app naam se kholo — installed apps ke
            // labels search karke best match launch karte hain. Koi naya permission nahi:
            // manifest ki <queries> MAIN/LAUNCHER declaration hi kaafi hai.
            return try {
                val q = name.lowercase().replace(" ", "").trim()
                if (q.length < 2) return "notfound"
                val qi = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                val apps = packageManager.queryIntentActivities(qi, 0)
                var bestPkg: String? = null
                var bestScore = -1
                for (ri in apps) {
                    val label = ri.loadLabel(packageManager).toString().lowercase().replace(" ", "")
                    val score = when {
                        label == q -> 100
                        label.startsWith(q) -> 80
                        label.contains(q) -> 60
                        label.length >= 3 && q.contains(label) -> 40
                        else -> -1
                    }
                    if (score > bestScore) { bestScore = score; bestPkg = ri.activityInfo.packageName }
                }
                val pkg = bestPkg
                if (pkg == null || bestScore < 0) return "notfound"
                runOnUiThread {
                    try {
                        val launch = packageManager.getLaunchIntentForPackage(pkg)
                        if (launch != null) startActivity(launch)
                    } catch (e: Exception) { }
                }
                "ok"
            } catch (e: Exception) { "notfound" }
        }

        @JavascriptInterface
        fun openYouTube(query: String) {
            runOnUiThread {
                val url = "https://www.youtube.com/results?search_query=" + Uri.encode(query)
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage("com.google.android.youtube"))
                } catch (e: Exception) {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                }
            }
        }

        @JavascriptInterface
        fun searchWeb(query: String) {
            runOnUiThread {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(query))))
            }
        }

        @JavascriptInterface
        fun openUrl(url: String) {
            runOnUiThread {
                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (e: Exception) { }
            }
        }

        @JavascriptInterface
        fun shareText(text: String) {
            runOnUiThread {
                val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                startActivity(Intent.createChooser(i, "Message bhejo"))
            }
        }

        @JavascriptInterface
        fun dial(number: String) {
            runOnUiThread {
                startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number")))
            }
        }

        @JavascriptInterface
        fun micTakeover() {
            // v6.6: MIC CHHEEN-LO system — asal call apps ki tarah. Audio focus +
            // MODE_IN_COMMUNICATION se system dusri apps ka mic khali kar deta hai,
            // phir WebView ka getUserMedia araam se mic le leta hai. Speaker ON.
            // v7.8.3: callActive set hoti hai (A9 focus listener isi par kaam
            // karta hai), focus request ab asal listener ke saath jati hai, aur
            // A4 — call ke doran screen on rehti hai (FLAG_KEEP_SCREEN_ON).
            runOnUiThread {
                callActive = true
                try {
                    val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                    am.mode = AudioManager.MODE_IN_COMMUNICATION
                    requestCallAudioFocus(am)
                    @Suppress("DEPRECATION") am.isSpeakerphoneOn = true
                } catch (e: Exception) { }
                setCallScreenOn(true)
                // Call ko minimize/background mein zinda rakho (foreground service)
                try { CallService.start(this@MainActivity) } catch (e: Exception) { }
                // v7.2: floating bubble — sirf jab overlay permission pehle se granted ho
                try { if (Settings.canDrawOverlays(this@MainActivity)) FloatingOrbService.start(this@MainActivity) } catch (e: Exception) { }
            }
        }

        @JavascriptInterface
        fun micRelease() {
            runOnUiThread {
                // v7.8.3: pehle call state band karo taake koi late focus event
                // khatam-shuda call par restore/notify na kare.
                callActive = false
                focusWasHeld = false
                try {
                    val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                    audioFocusReq?.let { runCatching { am.abandonAudioFocusRequest(it) } }
                    audioFocusReq = null
                    @Suppress("DEPRECATION") am.isSpeakerphoneOn = false
                    am.mode = AudioManager.MODE_NORMAL
                } catch (e: Exception) { }
                setCallScreenOn(false)
                try { CallService.stop(this@MainActivity) } catch (e: Exception) { }
                try { FloatingOrbService.stop(this@MainActivity) } catch (e: Exception) { }
            }
        }

        // v7.9.0 BRIDGE-ROUND: live voice level -> floating orb. Called from the
        // call page (app.html, v7.1 AVATAR MOTION IIFE) ~8x/s while a call is on,
        // with the combined mic + AI-speaking level (0..1). Runs on the WebView
        // JS-bridge thread; FloatingOrbService.reportVoiceLevel is @JvmStatic
        // with @Volatile fields, so no runOnUiThread is needed. No new strings.
        @JavascriptInterface
        fun reportVoiceLevel(level: Float) {
            FloatingOrbService.reportVoiceLevel(level)
        }

        @JavascriptInterface
        fun openWhatsApp(number: String, text: String) {
            // v6.7: WhatsApp chat kholo, message type karke tayyar — send user khud dabayega
            // (WhatsApp kisi app ko auto-send ki ijazat nahi deta).
            runOnUiThread {
                val num = number.replace(Regex("[^0-9]"), "")
                val url = "https://wa.me/" + num + if (text.isNotEmpty()) "?text=" + Uri.encode(text) else ""
                try {
                    val i = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                    i.setPackage("com.whatsapp")
                    startActivity(i)
                } catch (e: Exception) {
                    try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                    catch (e2: Exception) { Toast.makeText(this@MainActivity, "WhatsApp nahi khul saka", Toast.LENGTH_SHORT).show() }
                }
            }
        }

        @JavascriptInterface
        fun findContact(query: String): String {
            // v7.7: WhatsApp by NAME — phone contacts mein naam dhoondh kar best match ka {name, number} JSON.
            // READ_CONTACTS pehle se manifest mein hai (call-by-name feature). Permission na ho to "" wapas.
            return try {
                if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return ""
                val q = query.trim().lowercase()
                if (q.length < 2) return ""
                val proj = arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER)
                var bestName = ""; var bestNum = ""; var bestScore = 0; var scanned = 0
                contentResolver.query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI, proj, null, null, null)?.use { cur ->
                    val ni = cur.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                    val pi = cur.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                    while (cur.moveToNext() && scanned < 4000) {
                        scanned++
                        val nm = (if (ni >= 0) cur.getString(ni) else null) ?: continue
                        val num = (if (pi >= 0) cur.getString(pi) else null) ?: continue
                        val low = nm.lowercase()
                        val score = when { low == q -> 3; low.startsWith(q) -> 2; low.contains(q) -> 1; else -> 0 }
                        if (score > bestScore) { bestScore = score; bestName = nm; bestNum = num; if (score == 3) break }
                    }
                }
                if (bestScore <= 0) "" else org.json.JSONObject().put("name", bestName).put("number", bestNum).toString()
            } catch (e: Exception) { "" }
        }

        @JavascriptInterface
        fun startScreenShare() {
            // v6.7: Android ka apna consent dialog aayega — user Allow kare to hi screen Gemini ko jayegi.
            runOnUiThread {
                try {
                    val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                    projectionLauncher.launch(mpm.createScreenCaptureIntent())
                } catch (e: Exception) {
                    if (this@MainActivity::web.isInitialized) web.evaluateJavascript("window.__bhScreenOff&&window.__bhScreenOff()", null)
                }
            }
        }

        @JavascriptInterface
        fun stopScreenShare() {
            screenPumpOn = false
            ScreenShareService.stop(this@MainActivity)
        }

        @JavascriptInterface
        fun ensureMic() {
            // v6.4: Call dabane par pehle hi Android mic permission pakki kar lo —
            // phir getUserMedia ko sirf grant karna rehta hai, race khatam.
            if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                runOnUiThread { ActivityCompat.requestPermissions(this@MainActivity, arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC_PRE) }
            }
        }

        @JavascriptInterface
        fun googleSignIn() {
            // v6.4: ASLI Google sign-in — phone ke Gmail accounts ka native picker
            // (Credential Manager). WebView ke andar popup OAuth Google band karta hai,
            // is liye token yahan se la kar web Firebase ko dete hain.
            uiScope.launch {
                try {
                    val option = GetGoogleIdOption.Builder()
                        .setFilterByAuthorizedAccounts(false)
                        .setServerClientId(getString(R.string.default_web_client_id))
                        .build()
                    val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
                    val result = CredentialManager.create(this@MainActivity).getCredential(this@MainActivity, request)
                    val cred = result.credential
                    if (cred is CustomCredential && cred.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                        val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                        runOnUiThread { web.evaluateJavascript("window.__bhGoogleToken&&window.__bhGoogleToken(" + JSONObject.quote(token) + ")", null) }
                    } else {
                        runOnUiThread { web.evaluateJavascript("window.__bhGoogleError&&window.__bhGoogleError('Google account nahi mila')", null) }
                    }
                } catch (e: Exception) {
                    val msg = if (e is androidx.credentials.exceptions.NoCredentialException) "Is phone par koi Google account nahi mila — pehle phone ki Settings mein Gmail add karo" else "Google sign-in cancel ya fail ho gaya"
                    runOnUiThread { web.evaluateJavascript("window.__bhGoogleError&&window.__bhGoogleError(" + JSONObject.quote(msg) + ")", null) }
                }
            }
        }


        @JavascriptInterface
        fun a11yStatus(): String {
            return if (BadshahAccessibilityService.isEnabled(this@MainActivity)) "on" else "off"
        }

        @JavascriptInterface
        fun openA11ySettings() {
            runOnUiThread {
                try { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } catch (e: Exception) { }
            }
        }

        @JavascriptInterface
        fun overlayStatus(): String {
            return try { if (Settings.canDrawOverlays(this@MainActivity)) "on" else "off" } catch (e: Exception) { "off" }
        }

        @JavascriptInterface
        fun openOverlaySettings() {
            runOnUiThread {
                try { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + packageName))) } catch (e: Exception) { }
            }
        }

        @JavascriptInterface
        fun a11yType(text: String): String {
            val s = BadshahAccessibilityService.instance ?: return "off"
            return s.typeText(text)
        }

        @JavascriptInterface
        fun a11yTap(text: String): String {
            val s = BadshahAccessibilityService.instance ?: return "off"
            return s.tapText(text)
        }

        @JavascriptInterface
        fun a11yScroll(dir: String): String {
            val s = BadshahAccessibilityService.instance ?: return "off"
            return s.scroll(dir)
        }

        @JavascriptInterface
        fun a11yBack(): String {
            val s = BadshahAccessibilityService.instance ?: return "off"
            return s.goBack()
        }

        @JavascriptInterface
        fun a11yHome(): String {
            val s = BadshahAccessibilityService.instance ?: return "off"
            return s.goHome()
        }

        @JavascriptInterface
        fun a11yRead(): String {
            val s = BadshahAccessibilityService.instance ?: return "off"
            return s.readScreen()
        }

        /* v7.8.2 Fault-2: Settings mein ON hona aur service ka asal mein CHAL
           raha hona do alag baatein hain. Call khatam hone par CallService
           (foreground service) rukta hai to kuch phones (Tecno/HiOS) background
           process ko maar dete hain — Settings ka switch ON rehta hai lekin
           service murda ho jati hai. Web layer ab ye farq dekh sakta hai:
           a11yStatus() = Settings grant, a11yRunning() = zinda service. */
        @JavascriptInterface
        fun a11yRunning(): String {
            return if (BadshahAccessibilityService.instance != null) "on" else "off"
        }

        @JavascriptInterface
        fun a11yRecents(): String {
            val s = BadshahAccessibilityService.instance ?: return "off"
            return s.goRecents()
        }

        @JavascriptInterface
        fun a11yNotifications(): String {
            val s = BadshahAccessibilityService.instance ?: return "off"
            return s.openNotifications()
        }

        @JavascriptInterface
        fun a11yTapXY(x: Int, y: Int): String {
            val s = BadshahAccessibilityService.instance ?: return "off"
            return s.tapXY(x, y)
        }

        @JavascriptInterface
        fun a11ySwipe(x1: Int, y1: Int, x2: Int, y2: Int): String {
            val s = BadshahAccessibilityService.instance ?: return "off"
            return s.swipe(x1, y1, x2, y2)
        }

        @JavascriptInterface
        fun a11yLongPress(text: String): String {
            val s = BadshahAccessibilityService.instance ?: return "off"
            return s.longPressText(text)
        }

        @JavascriptInterface
        fun a11yScreenshot(): String {
            val s = BadshahAccessibilityService.instance ?: return "off"
            return s.screenshotBase64()
        }

        /* ----- v7.9.0 Wave 2 Team A bridge additions (minimal, permission-gated) -----
           - w2FormFill / w2SubmitForm / w2PressSend: R1 — confirmed=="yes" ke baghair
             native side "need-confirm" deta hai; "haan" sirf web confirm sheet se aati hai.
           - w2SelfHeal / w2ClearOwnCache: #15 — sirf apni app ka cache; koi per-app data nahi.
           - w2RoutineSchedule / w2WorkStatus / w2PendingRoutine: #18/#48.
           - w2EmergencyLocation / w2MedicalCard / w2MedicalSave / w2DialEmergency: #20.
             SMS yahan NAHI hai (decision open).
           - w2CallPolicy / w2CallPolicySave / w2CallPolicyDecide: #3 native policy hook.
             Voice hamesha "assistant" — clone Wave 3 (#2) tak nahi.
           Koi bhi method throw nahi karta; service off ho to "off"/"fail"/"{}" wapas. */
        @JavascriptInterface
        fun w2FormFill(fieldsJson: String, confirmed: String): String {
            val s = BadshahAccessibilityService.instance ?: return "off"
            return s.formFill(fieldsJson, confirmed)
        }

        @JavascriptInterface
        fun w2SubmitForm(confirmed: String): String {
            val s = BadshahAccessibilityService.instance ?: return "off"
            return s.submitForm(confirmed)
        }

        @JavascriptInterface
        fun w2PressSend(confirmed: String): String {
            val s = BadshahAccessibilityService.instance ?: return "off"
            return s.pressSend(confirmed)
        }

        @JavascriptInterface
        fun w2A11yActions(): String {
            val s = BadshahAccessibilityService.instance ?: return "[]"
            return s.lastActionsJson()
        }

        @JavascriptInterface
        fun w2SelfHeal(): String {
            return try { SelfHealing.reportJson(this@MainActivity) } catch (e: Exception) { "{}" }
        }

        @JavascriptInterface
        fun w2ClearOwnCache(): String {
            return try { SelfHealing.clearOwnCache(this@MainActivity) } catch (e: Exception) { "{\"freed_bytes\":0}" }
        }

        @JavascriptInterface
        fun w2RoutineSchedule(routinesJson: String): String {
            return try { RoutineScheduler.saveMirror(this@MainActivity, routinesJson) } catch (e: Exception) { "fail" }
        }

        @JavascriptInterface
        fun w2WorkStatus(): String {
            return try { RoutineScheduler.statusJson(this@MainActivity) } catch (e: Exception) { "{}" }
        }

        @JavascriptInterface
        fun w2PendingRoutine(): String {
            return try {
                val id = pendingRoutineId
                if (id.isNullOrBlank()) return ""
                pendingRoutineId = null
                val name = pendingRoutineName ?: ""
                pendingRoutineName = null
                org.json.JSONObject().put("id", id).put("name", name).toString()
            } catch (e: Exception) { "" }
        }

        @JavascriptInterface
        fun w2EmergencyLocation(): String {
            return try { EmergencyHelper.getLocationJson(this@MainActivity) } catch (e: Exception) { "{\"error\":\"fail\"}" }
        }

        @JavascriptInterface
        fun w2MedicalCard(): String {
            return try { EmergencyHelper.medicalCardJson(this@MainActivity) } catch (e: Exception) { "{}" }
        }

        @JavascriptInterface
        fun w2MedicalSave(json: String): String {
            return try { EmergencyHelper.saveMedicalCard(this@MainActivity, json) } catch (e: Exception) { "fail" }
        }

        @JavascriptInterface
        fun w2DialEmergency(number: String): String {
            return try { EmergencyHelper.dial(this@MainActivity, number) } catch (e: Exception) { "fail" }
        }

        @JavascriptInterface
        fun w2CallPolicy(): String {
            return try { CallAnswerPolicy.toJson(CallAnswerPolicy.load(this@MainActivity)) } catch (e: Exception) { "{}" }
        }

        @JavascriptInterface
        fun w2CallPolicySave(json: String): String {
            return try { CallAnswerPolicy.save(this@MainActivity, json) } catch (e: Exception) { "fail" }
        }

        @JavascriptInterface
        fun w2CallPolicyDecide(voiceprintEnrolled: String, callerKnown: String): String {
            return try {
                val p = CallAnswerPolicy.load(this@MainActivity)
                CallAnswerPolicy.decideJson(p, voiceprintEnrolled == "yes", callerKnown == "yes")
            } catch (e: Exception) { "{\"allowed\":false,\"voice\":\"assistant\",\"reason\":\"fail\",\"clone_available\":false}" }
        }

        /* ----- v7.9.0 Wave 3 Team D bridge additions (#17 Skill Learning) -----
           - w3dSkillRecordStart / w3dSkillRecordStop: record a demonstrated task.
             Steps stay ON THE DEVICE (SharedPreferences "ba_skills"); the server
             only ever receives skill metadata (name/app/step-count) via /api/skills.
           - w3dSkillReplay: replay a stored skill. Refuses unless approved=="yes"
             (web layer only sends "yes" after /api/skills/replay opened the gate).
             Replay verifies every anchor before acting; mismatch stops it.
           - w3dSkillList: stored skill ids on this phone (metadata only).
           - w3dSkillSaveLocal: persists the just-recorded steps under the server
             id returned by /api/skills, on-device only.
           No new permission. No coordinates anywhere (tapXY is never used). */
        @JavascriptInterface
        fun w3dSkillRecordStart(appPackage: String): String {
            val s = BadshahAccessibilityService.instance ?: return "off"
            return try {
                SkillLearningRecorder.start(appPackage)
                "recording"
            } catch (e: Exception) { "fail" }
        }

        @JavascriptInterface
        fun w3dSkillRecordStop(): String {
            val s = BadshahAccessibilityService.instance ?: return "off"
            return try {
                SkillLearningRecorder.stop(this@MainActivity)
            } catch (e: Exception) { "fail" }
        }

        @JavascriptInterface
        fun w3dSkillReplay(skillId: String, approved: String): String {
            val s = BadshahAccessibilityService.instance ?: return "off"
            return try {
                val store = SkillLearning.SkillStore(this@MainActivity)
                val driver = SkillLearning.SkillServiceDriver(s)
                SkillLearning.replay(driver, store, skillId, approved).toJson().toString()
            } catch (e: Exception) { "fail" }
        }

        @JavascriptInterface
        fun w3dSkillList(): String {
            return try {
                val store = SkillLearning.SkillStore(this@MainActivity)
                org.json.JSONArray(store.listIds()).toString()
            } catch (e: Exception) { "[]" }
        }

        @JavascriptInterface
        fun w3dSkillSaveLocal(serverId: String): String {
            // Called by the web layer right after /api/skills returns skill_id:
            // persists the just-recorded steps under that id, on-device only.
            return try {
                val json = SkillLearningRecorderPending.json ?: return "fail"
                val arr = org.json.JSONObject(json).optJSONArray("steps") ?: return "fail"
                val prefs = this@MainActivity.getSharedPreferences(SkillLearning.PREFS, android.content.Context.MODE_PRIVATE)
                prefs.edit().putString("skill:$serverId", json).apply()
                SkillLearningRecorderPending.json = null
                "{\"saved\":true,\"step_count\":" + arr.length() + "}"
            } catch (e: Exception) { "fail" }
        }

        /* v7.8.2 Part A — accessibility persistence helpers. Dono one-time
           SYSTEM allows hain jo user khud deta hai; koi app khud ko battery
           exemption ya auto-start nahi de sakta. Ye methods sirf sahi
           Settings screen kholte hain aur asal state report karte hain. */
        @JavascriptInterface
        fun batteryOptStatus(): String {
            // "unrestricted" = battery optimization OFF for this app (zinda
            // rehne ki ijazat), "restricted" = system maar sakta hai.
            return try {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                if (pm.isIgnoringBatteryOptimizations(packageName)) "unrestricted" else "restricted"
            } catch (e: Exception) { "unknown" }
        }

        @JavascriptInterface
        fun batteryOptRequest(): String {
            return try {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                if (pm.isIgnoringBatteryOptimizations(packageName)) return "already"
                val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                i.data = Uri.parse("package:$packageName")
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(i)
                "opened"
            } catch (e: Exception) {
                try {
                    val j = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                    j.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(j)
                    "opened-list"
                } catch (e2: Exception) { "failed" }
            }
        }

        @JavascriptInterface
        fun autostartSettings(): String {
            // Tecno/HiOS (Transsion) auto-start screen — best effort: pehle
            // maloom HiOS/PhoneMaster components, phir Phone Master app,
            // warna is app ki details screen. Jo khula, wahi report hota hai.
            val candidates = listOf(
                ComponentName("com.transsion.phonemaster", "com.transsion.phonemaster.autostart.AutoStartActivity"),
                ComponentName("com.transsion.phonemaster", "com.transsion.phonemaster.manager.AutoStartActivity"),
                ComponentName("com.transsion.hilauncher", "com.transsion.hilauncher.autostart.AutoStartActivity"),
                ComponentName("com.infinix.xos", "com.infinix.xos.autostart.AutoStartActivity")
            )
            for (c in candidates) {
                try {
                    val i = Intent()
                    i.component = c
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    if (packageManager.resolveActivity(i, 0) != null) { startActivity(i); return "hios" }
                } catch (e: Exception) { /* agla candidate */ }
            }
            try {
                val launch = packageManager.getLaunchIntentForPackage("com.transsion.phonemaster")
                if (launch != null) { launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(launch); return "phonemaster" }
            } catch (e: Exception) { /* fallback neeche */ }
            return try {
                val d = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                d.data = Uri.parse("package:$packageName")
                d.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(d)
                "details"
            } catch (e: Exception) { "failed" }
        }

        @JavascriptInterface
        fun permStatus(): String {
            // v7.3: Settings > Permissions page ke liye — kaunsi permission mili hui hai
            fun g(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
            return try {
                val o = JSONObject()
                o.put("mic", g(Manifest.permission.RECORD_AUDIO))
                o.put("camera", g(Manifest.permission.CAMERA))
                o.put("contacts", g(Manifest.permission.READ_CONTACTS))
                o.put("call", g(Manifest.permission.CALL_PHONE))
                o.put("location", g(Manifest.permission.ACCESS_FINE_LOCATION) || g(Manifest.permission.ACCESS_COARSE_LOCATION))
                o.put("media", if (Build.VERSION.SDK_INT >= 33) g(Manifest.permission.READ_MEDIA_IMAGES) else g(Manifest.permission.READ_EXTERNAL_STORAGE))
                o.put("bluetooth", if (Build.VERSION.SDK_INT >= 31) g(Manifest.permission.BLUETOOTH_CONNECT) else true)
                o.put("calendar", g(Manifest.permission.READ_CALENDAR))
                o.put("notifications", if (Build.VERSION.SDK_INT >= 33) g(Manifest.permission.POST_NOTIFICATIONS) else true)
                o.toString()
            } catch (e: Exception) { "{}" }
        }

        @JavascriptInterface
        fun requestAllPerms() {
            // v7.3: saari runtime permissions ek saath mango (sirf user ke button dabane par)
            val list = mutableListOf(
                Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA,
                Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE,
                Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
            if (Build.VERSION.SDK_INT >= 33) { list += Manifest.permission.POST_NOTIFICATIONS; list += Manifest.permission.READ_MEDIA_IMAGES; list += Manifest.permission.READ_MEDIA_VIDEO; list += Manifest.permission.READ_MEDIA_AUDIO }
            else { list += Manifest.permission.READ_EXTERNAL_STORAGE }
            if (Build.VERSION.SDK_INT >= 31) list += Manifest.permission.BLUETOOTH_CONNECT
            val missing = list.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
            if (missing.isNotEmpty()) runOnUiThread { ActivityCompat.requestPermissions(this@MainActivity, missing.toTypedArray(), REQ_ALL) }
        }

        @JavascriptInterface
        fun requestPerm(which: String) {
            // v7.3: login ke baad sawal-tour — ek waqt mein EK permission group mango
            val list = when (which) {
                "mic" -> listOf(Manifest.permission.RECORD_AUDIO)
                "camera" -> listOf(Manifest.permission.CAMERA)
                "contacts" -> listOf(Manifest.permission.READ_CONTACTS)
                "call" -> listOf(Manifest.permission.CALL_PHONE)
                "location" -> listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                "media" -> if (Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO) else listOf(Manifest.permission.READ_EXTERNAL_STORAGE)
                "bluetooth" -> if (Build.VERSION.SDK_INT >= 31) listOf(Manifest.permission.BLUETOOTH_CONNECT) else listOf("android.permission.BLUETOOTH")
                "calendar" -> listOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
                "notifications" -> if (Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList()
                else -> emptyList()
            }
            val missing = list.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
            if (missing.isNotEmpty()) runOnUiThread { ActivityCompat.requestPermissions(this@MainActivity, missing.toTypedArray(), REQ_ONE) }
        }

        @JavascriptInterface
        fun openBatterySettings() {
            try { val i = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS); i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(i) } catch (e: Exception) {}
        }

        @JavascriptInterface
        fun deviceInfo(): String {
            // v7.2 Phase 5: Settings > Performance & Device ke liye asal device maloomat
            return try {
                val pi = packageManager.getPackageInfo(packageName, 0)
                JSONObject()
                    .put("model", Build.MODEL ?: "")
                    .put("maker", Build.MANUFACTURER ?: "")
                    .put("android", Build.VERSION.RELEASE ?: "")
                    .put("app", pi.versionName ?: "")
                    .toString()
            } catch (e: Exception) { "{}" }
        }

        @JavascriptInterface
        fun assistantStatus(): String {
            // v7.2 Phase 5: kya BADSHAH AI phone ka default assistant hai?
            if (Build.VERSION.SDK_INT < 29) return "na"
            return try {
                val rm = getSystemService(RoleManager::class.java)
                if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_ASSISTANT) && rm.isRoleHeld(RoleManager.ROLE_ASSISTANT)) "on" else "off"
            } catch (e: Exception) { "na" }
        }

        @JavascriptInterface
        fun requestAssistant() {
            // v7.2 Phase 5: Android ki apni screen se default assistant chunne do (user khud tap karega)
            if (Build.VERSION.SDK_INT < 29) return
            runOnUiThread {
                try {
                    val rm = getSystemService(RoleManager::class.java)
                    if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_ASSISTANT) && !rm.isRoleHeld(RoleManager.ROLE_ASSISTANT)) {
                        @Suppress("DEPRECATION")
                        startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT), 46)
                    }
                } catch (e: Exception) { }
            }
        }

        @JavascriptInterface
        fun floatingForm(): String {
            // v7.9.0 native-round: Settings "Floating bubble" ki current choice
            // ("orb" = red-dots circle, "bar" = pill). Default "orb".
            return try {
                getSharedPreferences(FloatingOrbService.PREFS_FILE, android.content.Context.MODE_PRIVATE)
                    .getString(FloatingOrbService.KEY_FORM, "orb") ?: "orb"
            } catch (e: Exception) { "orb" }
        }

        @JavascriptInterface
        fun setFloatingForm(form: String) {
            // v7.9.0 native-round: Settings toggle — sirf "orb"/"bar" qabool,
            // baqi ignore. Preference likho + live service ko foran switch karo
            // (service restart nahi). Pill-avatar tap live form badalta hai,
            // preference nahi — Settings default ko chhoota nahi.
            if (form != "orb" && form != "bar") return
            try {
                getSharedPreferences(FloatingOrbService.PREFS_FILE, android.content.Context.MODE_PRIVATE)
                    .edit().putString(FloatingOrbService.KEY_FORM, form).apply()
            } catch (e: Exception) { return }
            FloatingOrbService.setFormFromSettings(
                if (form == "bar") FloatingOrbService.Form.BAR else FloatingOrbService.Form.ORB
            )
        }

        @JavascriptInterface
        fun setChromeTheme(mode: String) {
            // v7.2 G4: call screen (dark) par status-bar hissa bhi dark, warna light
            runOnUiThread {
                try {
                    val dark = mode == "dark"
                    // v7.9.0 fix-round-1 D3-1b: dark chrome = Royal Red bg0 #060202 (was #0A0F2E navy).
                    rootLayout?.setBackgroundColor(Color.parseColor(if (dark) "#060202" else "#F7F7F4"))
                    if (Build.VERSION.SDK_INT >= 30) {
                        val ctl = window.insetsController
                        if (dark) ctl?.setSystemBarsAppearance(0, WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS)
                        else ctl?.setSystemBarsAppearance(WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS, WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS)
                    }
                } catch (e: Exception) { }
            }
        }

        @JavascriptInterface
        fun appVersionCode(): Int {
            return try {
                val pi = packageManager.getPackageInfo(packageName, 0)
                if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode.toInt() else @Suppress("DEPRECATION") pi.versionCode
            } catch (e: Exception) { 0 }
        }

        @JavascriptInterface
        fun toast(msg: String) {
            runOnUiThread { Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show() }
        }

        @JavascriptInterface
        fun setTorch(on: String) {
            // v7: Phone Control — Gemini Live tool / chat command se torch on/off.
            // CameraManager.setTorchMode ko CAMERA permission nahi chahiye.
            runOnUiThread {
                try {
                    val cm = getSystemService(Context.CAMERA_SERVICE) as android.hardware.camera2.CameraManager
                    val id = cm.cameraIdList.firstOrNull {
                        cm.getCameraCharacteristics(it).get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                    }
                    if (id != null) cm.setTorchMode(id, on == "on")
                } catch (e: Exception) { }
            }
        }

        @JavascriptInterface
        fun adjustVolume(dir: String) {
            // v7: Phone Control — media volume barhao/kam karo (system UI ke saath).
            runOnUiThread {
                try {
                    val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                    val d = if (dir == "down") AudioManager.ADJUST_LOWER else AudioManager.ADJUST_RAISE
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, d, AudioManager.FLAG_SHOW_UI)
                } catch (e: Exception) { }
            }
        }
    }

    override fun onBackPressed() {
        if (this::web.isInitialized && web.canGoBack()) web.goBack() else super.onBackPressed()
    }

    override fun onDestroy() {
        uiScope.cancel()
        if (this::web.isInitialized) web.destroy()
        super.onDestroy()
    }
}
