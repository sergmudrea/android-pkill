plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "io.github.sergmudrea.pkill"
    compileSdk = 35

    defaultConfig {
        applicationId = "io.github.sergmudrea.pkill"
        minSdk = 23
        targetSdk = 35
        versionCode = 25
        versionName = "2.2.1"
        // Conscrypt (TLS for adb pairing) ships native code: keep only real phone ABIs.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    signingConfigs {
        // One fixed key for every build, so each new APK installs over the previous one.
        // The key is never in the repo: CI writes it from the PKILL_KEYSTORE_B64 secret.
        val ks = System.getenv("PKILL_KEYSTORE")?.let { file(it) }
        if (ks != null && ks.exists()) {
            create("fixed") {
                storeFile = ks
                storePassword = System.getenv("PKILL_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("PKILL_KEY_ALIAS") ?: "pkill"
                keyPassword = System.getenv("PKILL_KEYSTORE_PASSWORD")
            }
        }
    }

    buildTypes {
        debug {
            // Same fixed key as release, so the debug APK installs over the release one and back.
            signingConfig = signingConfigs.findByName("fixed") ?: signingConfigs.getByName("debug")
        }
        release {
            // R8 shrinks the APK and the app's RAM footprint (fewer classes loaded).
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Fixed key from CI secrets (debug key as a fallback for local builds).
            signingConfig = signingConfigs.findByName("fixed") ?: signingConfigs.getByName("debug")
        }
    }

    // Two editions with the same id and key, so either installs over the other.
    // "std": installs from a browser or file manager like any APK.
    // "full": adds the auto-tap accessibility service. Google Play Protect blocks installing apps with
    // such a service from a browser or file manager, but not over adb, so the std app installs it via adb.
    flavorDimensions += "edition"
    productFlavors {
        create("std") { dimension = "edition" }
        create("full") { dimension = "edition" }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    // Built-in ADB client (Wireless debugging pairing + shell) instead of requiring Shizuku
    implementation("com.github.MuntashirAkon:libadb-android:3.1.1")
    implementation("org.conscrypt:conscrypt-android:2.5.3")

    // Xposed API for the optional LSPosed module: compile only, LSPosed provides it at runtime.
    compileOnly(project(":xposed-stubs"))
    testImplementation("junit:junit:4.13.2")
    // Real org.json for unit tests (the Android one is a stub there).
    testImplementation("org.json:json:20240303")
}
