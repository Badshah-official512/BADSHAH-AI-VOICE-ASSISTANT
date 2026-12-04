import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.gms.google-services")
    id("com.google.firebase.crashlytics")
}

// ---- Release signing: read from keystore.properties (local) or environment (CI). Never committed. ----
val ksProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun signingValue(propKey: String, envKey: String): String? = ksProps.getProperty(propKey) ?: System.getenv(envKey)
val releaseStoreFile = signingValue("storeFile", "BADSHAH_KEYSTORE_FILE")
val hasReleaseSigning = releaseStoreFile != null && file(releaseStoreFile).exists() &&
    signingValue("storePassword", "BADSHAH_KEYSTORE_PASSWORD") != null &&
    signingValue("keyAlias", "BADSHAH_KEY_ALIAS") != null &&
    signingValue("keyPassword", "BADSHAH_KEY_PASSWORD") != null

android {
    namespace = "dev.pages.badshah222ai"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.pages.badshah222ai"   // must match Firebase (google-services.json)
        minSdk = 26
        targetSdk = 35
        versionCode = 37
        versionName = "8.1.0" // v8.1.0 update: bumped from 34/8.0.0 — v8.1.0 Dev Phase, Boss order 2026-12-04
        buildConfigField("String", "SUPABASE_URL", "\"${project.property("SUPABASE_URL")}\"")
        buildConfigField("String", "SUPABASE_PUBLISHABLE_KEY", "\"${project.property("SUPABASE_PUBLISHABLE_KEY")}\"")
        buildConfigField("String", "FUNCTIONS_REGION", "\"${project.property("FIREBASE_FUNCTIONS_REGION")}\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseStoreFile!!)
                storePassword = signingValue("storePassword", "BADSHAH_KEYSTORE_PASSWORD")
                keyAlias = signingValue("keyAlias", "BADSHAH_KEY_ALIAS")
                keyPassword = signingValue("keyPassword", "BADSHAH_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug { applicationIdSuffix = ""; isDebuggable = true }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Without signing secrets this yields an UNSIGNED release APK/AAB (clearly named by Gradle).
            if (hasReleaseSigning) signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.navigation:navigation-compose:2.8.5")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime:2.8.7") // v8.1.0 CI #230 fix: restored from v9.0.1 gradle (2a9739c)
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.core:core-splashscreen:1.0.1")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.9.0")
    // v7.9.0 Wave 2 Team A (#18/#48): RoutineWorker periodic sweep (WorkManager).
    // TO-VERIFY at CI: version pin 2.9.0 — is VM mein koi Android toolchain nahi,
    // is liye ye dependency yahan compile nahi hui; CI build is ko prove karega.
    implementation("androidx.work:work-runtime-ktx:2.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.security:security-crypto:1.1.0-alpha06")

    // v8.1.0 CI #230 fix (2026-12-04): RESTORED from the v9.0.1 build.gradle.kts
    // (commit 2a9739c, CI #228 GREEN). These deps were lost when the v8.0.0-based
    // gradle replaced the v9.0.1 one; the v9 native files (AppLock.kt,
    // AwarenessCamera.kt, BossFaceCheck.kt, ScreenWatch*V9.kt) need them to
    // compile — dead code still must compile. Versions are the v9.0.1 ones.
    // v9.0 Phase 3 Integration (Team A, 2026-12-03) — versions verified live:
    // CameraX 1.3.4 (stable, Maven Central 2024-06-12; newer stable 1.7.0 exists
    // but 1.3.4 is the briefed, known-stable train for the ported engine).
    implementation("androidx.camera:camera-camera2:1.3.4")
    implementation("androidx.camera:camera-lifecycle:1.3.4")
    implementation("androidx.camera:camera-view:1.3.4")
    // ML Kit face detection — brief said 16.1.6; verified latest is 16.1.7
    // (Google ML Kit release notes, 2024-08-07), so 16.1.7 is used. Bundled
    // model: works offline, no Play Services download. Presence check ONLY
    // (see core/BossFaceCheck.kt) — ML Kit cannot do 1:1 face matching.
    implementation("com.google.mlkit:face-detection:16.1.7")
    // Biometric — 1.2.0-alpha05 exists (AndroidX releases, 2022-09-21);
    // used for fingerprint enrolment on A18 (AppLock.kt).
    implementation("androidx.biometric:biometric:1.2.0-alpha05")

    // Firebase (versions managed by the BoM)
    implementation(platform("com.google.firebase:firebase-bom:33.7.0"))
    implementation("com.google.firebase:firebase-auth")
    implementation("com.google.firebase:firebase-analytics")
    implementation("com.google.firebase:firebase-crashlytics")
    implementation("com.google.firebase:firebase-messaging")
    implementation("com.google.firebase:firebase-functions")
    // Google Sign-In via Credential Manager
    implementation("androidx.credentials:credentials:1.3.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.3.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")

    testImplementation("junit:junit:4.13.2")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
