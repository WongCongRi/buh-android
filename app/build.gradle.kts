import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Release signing comes only from environment variables (CI secrets or a local shell).
// The PWABuilder keystore / passwords are never committed to this repository.
val releaseKeystore: String? = System.getenv("BUH_KEYSTORE_FILE")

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
        }
        release {
            isMinifyEnabled = false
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
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
}
