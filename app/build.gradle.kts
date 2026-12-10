import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Firebase config (google-services.json) is never committed: CI writes it from the
// GOOGLE_SERVICES_JSON secret. Without it the app builds normally and cloud sync stays off.
val firebaseConfigured = file("google-services.json").exists()
if (firebaseConfigured) apply(plugin = "com.google.gms.google-services")

// Signing comes only from environment variables (CI secrets or a local shell).
// The PWABuilder keystore / passwords are never committed to this repository.
val releaseKeystore: String? = System.getenv("BUH_KEYSTORE_FILE")?.takeIf { file(it).exists() }

android {
    namespace = "studio.ai.buh"
    compileSdk = 35

    defaultConfig {
        // Same package as the published TWA so the native app installs as an upgrade.
        applicationId = "studio.ai.buh_studio.twa"
        minSdk = 31
        targetSdk = 35
        // Must stay above the last PWABuilder upload (v0.0.4).
        versionCode = 100
        versionName = "1.0.0-alpha01"

        buildConfigField("boolean", "FIREBASE_CONFIGURED", firebaseConfigured.toString())
        // Public identifiers from the web app's firebase-applet-config.json (not secrets).
        buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", "\"862814696745-5bte3ouvhc5m17fdflvip5knkgih6up4.apps.googleusercontent.com\"")
        buildConfigField("String", "FIRESTORE_DATABASE_ID", "\"ai-studio-buh-a72757e2-732d-4d2b-9b59-7d141045dcc1\"")
        // The buh. web server (Lookup calls its /api/agent/check). A public URL, not a secret:
        // defaults to the production server; override with the BUH_SERVER_URL env/repository variable
        // or -PbuhServerUrl=... (blank values are ignored).
        val serverUrl = listOf(System.getenv("BUH_SERVER_URL"), project.findProperty("buhServerUrl") as String?, "https://buh-studio.ai.studio")
            .first { !it.isNullOrBlank() }!!.trim().trimEnd('/')
        buildConfigField("String", "BUH_SERVER_URL", "\"$serverUrl\"")
    }

    signingConfigs {
        if (releaseKeystore != null) {
            create("release") {
                storeFile = file(releaseKeystore)
                storePassword = System.getenv("BUH_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("BUH_KEY_ALIAS")
                keyPassword = System.getenv("BUH_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            // Installs alongside the Play/TWA build instead of clashing with its signature.
            applicationIdSuffix = ".dev"
            resValue("string", "app_name", "buh. dev")
            // Same key as release when available, so the .dev app has a fixed SHA-1 for Google sign-in
            // (otherwise every CI run would generate a new random debug key).
            if (releaseKeystore != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        release {
            // R8: shrinks, optimises and obfuscates the release build (rules in proguard-rules.pro).
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            resValue("string", "app_name", "buh.")
            if (releaseKeystore != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint {
        // lifecycle 2.9's NullSafeMutableLiveData check crashes AGP 8.7's lint (IncompatibleClassChangeError).
        disable += "NullSafeMutableLiveData"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }

    sourceSets["main"].java.srcDirs("src/main/kotlin")
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    implementation(project(":core:logic"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    debugImplementation(libs.compose.ui.tooling)

    // Cloud sync: Firebase Auth + Firestore (same project/database as the web app), Google sign-in.
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth)
    implementation(libs.firebase.firestore)
    implementation(libs.firebase.messaging)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services)
    implementation(libs.googleid)
    implementation(libs.kotlinx.coroutines.play.services)

    // Google Calendar & Tasks: OAuth scopes via the Identity AuthorizationClient (token kept in
    // memory only), background sync with WorkManager.
    implementation(libs.play.services.auth)
    implementation(libs.androidx.work.runtime)

    // Lookup: web images and video thumbnails.
    implementation(libs.coil.compose)
    implementation(libs.androidx.window)
    implementation(libs.play.app.update)
}
