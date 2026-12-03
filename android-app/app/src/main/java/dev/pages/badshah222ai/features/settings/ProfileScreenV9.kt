package dev.pages.badshah222ai.features.settings

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.UserProfileChangeRequest
import dev.pages.badshah222ai.R
import dev.pages.badshah222ai.ui.motion.agFloat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

// A13 — Settings: Profile (APK-DESIGN §3).
// The USER's own photo IS changeable (Face Lock covers BADSHAH's face in
// chat/call avatars only — never the user's profile photo).
// WIRED (Fix pass, 2026-12-03): "Change photo" opens the system photo
// picker and saves the pick on this phone (app filesDir) — no server
// upload, the photo never leaves the phone.

const val ROUTE_A13_PROFILE = "a13_profile"

class ProfileViewModelV9(app: Application) : V9SettingsViewModel(app) {
    private val auth = FirebaseAuth.getInstance()
    private val _displayName = MutableStateFlow(auth.currentUser?.displayName ?: "BADSHAH")
    val displayName: StateFlow<String> = _displayName
    private val _email = MutableStateFlow(auth.currentUser?.email ?: "")
    val email: StateFlow<String> = _email
    val signedIn: Boolean get() = auth.currentUser != null
    val msg = UiMsg()

    /** The user's own photo, saved on this phone (filesDir). Null = default portrait. */
    private val photoFile = java.io.File(getApplication<Application>().filesDir, "profile_photo.jpg")
    private val _photoBitmap = MutableStateFlow<Bitmap?>(loadPhotoBitmap())
    val photoBitmap: StateFlow<Bitmap?> = _photoBitmap

    private fun loadPhotoBitmap(): Bitmap? = runCatching {
        if (!photoFile.exists()) null else BitmapFactory.decodeFile(photoFile.absolutePath)
    }.getOrNull()

    /**
     * Saves a gallery pick as the profile photo — ON THIS PHONE ONLY.
     * There is no server avatar upload in v9.0, so the photo is stored in
     * the app's own filesDir and never leaves the phone.
     */
    fun savePhoto(uri: Uri) = viewModelScope.launch(Dispatchers.IO) {
        runCatching {
            val app = getApplication<Application>()
            app.contentResolver.openInputStream(uri)?.use { input ->
                photoFile.outputStream().use { out -> input.copyTo(out) }
            } ?: throw IllegalStateException("Could not read that photo.")
            BitmapFactory.decodeFile(photoFile.absolutePath)
                ?: throw IllegalStateException("That file is not a photo.")
        }.onSuccess { bmp ->
            withContext(Dispatchers.Main) {
                _photoBitmap.value = bmp
                msg.ok("Photo updated on this phone.")
            }
        }.onFailure { e ->
            withContext(Dispatchers.Main) {
                msg.err("Photo could not be saved: ${e.message?.take(80) ?: "unknown error"}")
            }
        }
    }

    fun saveName(name: String) = viewModelScope.launch {
        val clean = name.trim().ifBlank { return@launch }
        val user = auth.currentUser
        if (user == null) {
            _displayName.value = clean
            msg.ok("Name saved on this phone. Sign in to keep it on your account.")
            return@launch
        }
        runCatching {
            user.updateProfile(UserProfileChangeRequest.Builder().setDisplayName(clean).build()).await()
        }.onSuccess {
            _displayName.value = clean
            msg.ok("Name updated.")
        }.onFailure {
            _displayName.value = clean
            msg.err("Could not update your account name, but it is saved on this phone.")
        }
    }

    fun signOut() {
        auth.signOut()
    }
}

@Composable
fun ProfileScreenV9(onBack: () -> Unit, vm: ProfileViewModelV9 = viewModel()) {
    val name by vm.displayName.collectAsState()
    val email by vm.email.collectAsState()
    val photoBitmap by vm.photoBitmap.collectAsState()
    val msg by vm.msg.msg.collectAsState()
    var editOpen by remember { mutableStateOf(false) }
    var nameDraft by remember(name) { mutableStateOf(name) }
    var signOutOpen by remember { mutableStateOf(false) }
    // Fix pass (2026-12-03): real photo picker — the pick is saved on
    // this phone by vm.savePhoto (no server upload).
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.savePhoto(uri)
    }

    if (editOpen) {
        AlertDialog(
            onDismissRequest = { editOpen = false },
            title = { Text("Edit name", color = V9Ink) },
            text = {
                OutlinedTextField(
                    nameDraft, { nameDraft = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("Display name") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = V9Ink, unfocusedTextColor = V9Ink,
                        focusedBorderColor = V9Blue, unfocusedBorderColor = V9Line2,
                        focusedLabelColor = V9Mut, unfocusedLabelColor = V9Mut,
                    ),
                )
            },
            confirmButton = {
                TextButton({
                    vm.saveName(nameDraft)
                    editOpen = false
                }) { Text("Save", color = V9Blue, fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton({ editOpen = false }) { Text("Cancel", color = V9Mut) } },
            containerColor = V9Panel,
        )
    }
    if (signOutOpen) {
        AlertDialog(
            onDismissRequest = { signOutOpen = false },
            title = { Text("Sign out?", color = V9Ink) },
            text = { Text("You will need to sign in again to use BADSHAH AI. Your API keys stay on this phone.", color = V9Mut) },
            confirmButton = {
                TextButton({ signOutOpen = false; vm.signOut() }) {
                    Text("Sign out", color = V9Red2, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = { TextButton({ signOutOpen = false }) { Text("Cancel", color = V9Mut) } },
            containerColor = V9Panel,
        )
    }

    V9SettingsScaffold("Profile", onBack) {
        item {
            Column(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // User's own photo (changeable). Face Lock does NOT apply here —
                // it locks BADSHAH's face in chat/call avatars, not this photo.
                // A picked photo (saved on this phone) wins over the default portrait.
                if (photoBitmap != null) {
                    Image(
                        photoBitmap!!.asImageBitmap(),
                        "Your profile photo",
                        Modifier
                            .size(112.dp)
                            // Antigravity (AG-A13): photo slow bob ±4dp, 3.0s.
                            .agFloat(4f)
                            .clip(CircleShape)
                            .border(3.dp, V9Blue, CircleShape),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    Image(
                        painterResource(R.drawable.badshah_portrait),
                        "Your profile photo",
                        Modifier
                            .size(112.dp)
                            // Antigravity (AG-A13): photo slow bob ±4dp, 3.0s.
                            .agFloat(4f)
                            .clip(CircleShape)
                            .border(3.dp, V9Blue, CircleShape),
                        contentScale = ContentScale.Crop,
                    )
                }
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        name, color = V9Ink, fontFamily = V9DisplayFamily,
                        fontWeight = FontWeight.ExtraBold, fontSize = 22.sp,
                    )
                    Text(" ✓", color = Color(0xFF5AA2FF), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                }
                Text("AI Developer & Creator", color = V9Mut, fontSize = 14.sp)
                Spacer(Modifier.height(10.dp))
                Box(
                    Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(V9Gold.copy(alpha = 0.15f))
                        .border(1.dp, V9Gold2, RoundedCornerShape(999.dp))
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    Text("★ Premium", color = V9Gold, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("badshah222", color = V9Mut, fontSize = 13.sp)
                    Text("  •  ", color = V9Mut2, fontSize = 13.sp)
                    Box(Modifier.size(8.dp).clip(CircleShape).background(V9Green))
                    Text("  Online", color = V9Green, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
                msg?.let {
                    Text(
                        it.second,
                        color = if (it.first) V9Green else V9Red2,
                        fontSize = 13.sp, textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                    )
                }
            }
        }
        item {
            V9SectionLabel("ACCOUNT")
            V9Card {
                V9Row(Icons.Default.Edit, "Edit name", "Shown across the app", onClick = { editOpen = true })
                V9Row(
                    Icons.Default.PhotoCamera, "Change photo", "Your own photo — saved on this phone",
                    onClick = {
                        photoPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                        )
                    },
                )
                V9Row(Icons.Default.Person, "Username", "badshah222")
                V9Row(
                    Icons.Default.Logout, "Sign out", "Signed in as ${email.ifBlank { "—" }}",
                    onClick = { signOutOpen = true },
                ) {
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(V9RedGradient)
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        Text("Sign out", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}
