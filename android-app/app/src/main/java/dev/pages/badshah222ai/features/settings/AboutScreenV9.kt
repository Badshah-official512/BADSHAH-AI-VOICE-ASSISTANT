package dev.pages.badshah222ai.features.settings

import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Article
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pages.badshah222ai.BuildConfig
import dev.pages.badshah222ai.ui.motion.agEntrance
import dev.pages.badshah222ai.ui.motion.agFloat
import dev.pages.badshah222ai.R

// A24 — Settings: About, in-app (APK-DESIGN §3).
// Ribbon-B logo: the real gold-to-red ribbon B, generated in the
// integration pass from ~/workspace/user/files/289272_0_7pt4.jpg into
// res/drawable/ic_launcher_fg.png (432×432, B mark on #060202) — the
// lockup below shows it. The B is never redrawn, and the old red-dot
// placeholder is never used.
// Creator photo: the EXISTING about_creator.webp drawable, shown whole
// (ContentScale.Fit — his face is never cropped).
// Social links are the EXACT links from the task brief — no others invented.
// (Note: the YouTube link here is @BadshahAIWebsites, the channel link from
// the brief — NOT the @BadshahOfficial-222 link in Config.)

const val ROUTE_A24_ABOUT = "a24_about"

private data class V9Social(val name: String, val handle: String, val url: String)

private val V9_SOCIALS = listOf(
    V9Social("YouTube", "@BadshahAIWebsites", "https://www.youtube.com/@BadshahAIWebsites"),
    V9Social("TikTok", "@zain_ff45", "https://www.tiktok.com/@zain_ff45"),
    V9Social("Instagram", "@badshahofficial222", "https://www.instagram.com/badshahofficial222"),
    V9Social("Facebook", "BADSHAH official", "https://www.facebook.com/share/1Jgyv3r7vG/"),
    V9Social("WhatsApp", "+92 325 1787969", "https://wa.me/923251787969"),
)

private const val V9_WHATS_NEW =
    "v9.0 — fully native Android (Kotlin, no WebView), 24 screens, floating red orb, " +
        "Awareness camera, Screen Watch, stronger memory, proactive safe actions, " +
        "voice-print and boss recognition. Updates come only as a new APK."

private const val V9_LICENCES =
    "Some Live-voice, floating-orb and screen ideas come from open-source MYRA Ultra " +
        "(MIT License, © Vikas) — thank you. BADSHAH AI's own code is open source. " +
        "Gemini Live voices are Google's prebuilt voices."

private const val V9_PRIVACY_SUMMARY =
    "Your Gemini key never leaves your phone. Contacts, screen text, camera frames, " +
        "voice-prints, face-prints and screen recordings never leave your phone. Only text " +
        "memory rows sync, to your own account rows, behind the Memory sync switch. " +
        "Full policy: badshah222-ai.pages.dev/legal/privacy.html"

private const val V9_TERMS_SUMMARY =
    "BADSHAH AI is your personal assistant. You are responsible for what you ask it to " +
        "do — it always asks before anything sensitive (delete, send, pay, share). " +
        "Full terms: badshah222-ai.pages.dev/legal/terms.html"

@Composable
fun AboutScreenV9(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var openSection by remember { mutableStateOf<String?>(null) }

    fun openUrl(url: String) {
        runCatching {
            ctx.startActivity(
                Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    V9SettingsScaffold("About", onBack) {
        item {
            // L4 lockup: real ribbon-B + "BADSHAH AI" + version.
            // (Integration, Team A: the text "B" is replaced by the real
            // ribbon-B drawable generated from the Boss's logo.)
            Column(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // Antigravity (AG-A19): ribbon-B logo slow bob ±4dp, 3.0s.
                Box(
                    Modifier
                        .size(96.dp)
                        .agFloat(4f)
                        .clip(CircleShape)
                        .background(V9BlueGradient)
                        .border(2.dp, V9Gold2, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        painterResource(R.drawable.ic_launcher_fg), "BADSHAH AI logo",
                        Modifier.fillMaxSize().clip(CircleShape),
                        contentScale = ContentScale.Crop,
                    )
                }
                Row(
                    Modifier.padding(top = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "BADSHAH ", color = V9Ink, fontFamily = V9DisplayFamily,
                        fontWeight = FontWeight.ExtraBold, fontSize = 28.sp,
                    )
                    Text(
                        "AI", color = V9Gold, fontFamily = V9DisplayFamily,
                        fontWeight = FontWeight.ExtraBold, fontSize = 28.sp,
                    )
                }
                Text(
                    "Version ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})",
                    color = V9Mut, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        item {
            // Creator mini-card — existing drawable, shown whole, face never cropped.
            // Antigravity (AG-A19): creator card rises on scroll.
            Column(
                Modifier
                    .fillMaxWidth()
                    .agEntrance(80)
                    .clip(RoundedCornerShape(20.dp))
                    .background(V9Panel)
                    .border(1.dp, V9Gold2.copy(alpha = 0.6f), RoundedCornerShape(20.dp))
                    .padding(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Image(
                    painterResource(R.drawable.about_creator),
                    "BADSHAH — creator of BADSHAH AI",
                    Modifier
                        .fillMaxWidth()
                        .height(240.dp)
                        .clip(RoundedCornerShape(14.dp)),
                    contentScale = ContentScale.Fit,
                )
                Text(
                    "Made with ❤ by BADSHAH",
                    color = V9Gold,
                    fontFamily = V9DisplayFamily,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 17.sp,
                    modifier = Modifier.padding(top = 10.dp),
                )
                Text(
                    "Zain Shah (Badshah222) — AI Developer & Creator",
                    color = V9Mut, fontSize = 13.sp, textAlign = TextAlign.Center,
                )
            }
        }
        item {
            V9SectionLabel("ABOUT")
            V9Card {
                listOf(
                    Triple("whats_new", "What's new", V9_WHATS_NEW),
                    Triple("licences", "Third-party licences", V9_LICENCES),
                    Triple("privacy", "Privacy", V9_PRIVACY_SUMMARY),
                    Triple("terms", "Terms", V9_TERMS_SUMMARY),
                ).forEach { (key, label, body) ->
                    val icon = when (key) {
                        "whats_new" -> Icons.Default.NewReleases
                        "licences" -> Icons.Default.Article
                        "privacy" -> Icons.Default.PrivacyTip
                        else -> Icons.Default.Description
                    }
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clickable { openSection = if (openSection == key) null else key }
                            .padding(vertical = 4.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.material3.Icon(icon, null, tint = V9Blue, modifier = Modifier.size(20.dp))
                            Text(
                                label, color = V9Ink, fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 12.dp),
                            )
                        }
                        if (openSection == key) {
                            Text(body, color = V9Mut, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
                            if (key == "privacy") {
                                Text(
                                    "Read the full policy",
                                    color = V9Gold, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                                    modifier = Modifier
                                        .padding(top = 6.dp)
                                        .clickable { openUrl(V9_PRIVACY_URL) },
                                )
                            }
                            if (key == "terms") {
                                Text(
                                    "Read the full terms",
                                    color = V9Gold, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                                    modifier = Modifier
                                        .padding(top = 6.dp)
                                        .clickable { openUrl("https://badshah222-ai.pages.dev/legal/terms.html") },
                                )
                            }
                        }
                    }
                }
            }
        }
        item {
            V9SectionLabel("FOLLOW BADSHAH")
            V9Card {
                V9_SOCIALS.forEach { s ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { openUrl(s.url) }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(s.name, color = V9Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Text(s.handle, color = V9Mut, fontSize = 13.sp)
                        }
                        Text("Open", color = V9Gold, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        item {
            Text(
                "Dream • Create • Achieve",
                Modifier.fillMaxWidth().padding(top = 4.dp),
                textAlign = TextAlign.Center,
                color = V9Gold,
                fontFamily = V9DisplayFamily,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 16.sp,
            )
        }
    }
}
