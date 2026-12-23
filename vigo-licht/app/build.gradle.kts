plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.molloy.licht"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.molloy.licht"
        minSdk = 26
        targetSdk = 35
        versionCode = 21
        versionName = "3.0"
    }

    // Fester Schlüssel aus dem GitHub-Secret SIGNING_KEYSTORE_B64 (der Workflow legt ihn als Datei ab).
    // Nur mit gleichem Schlüssel installiert Android Updates über die vorhandene App.
    val keystorePath = System.getenv("SIGNING_KEYSTORE_PATH")
    signingConfigs {
        if (keystorePath != null) {
            create("molloy") {
                storeFile = file(keystorePath)
                storePassword = "android"
                keyAlias = "molloy"
                keyPassword = "android"
            }
        }
    }

    buildTypes {
        getByName("debug") {
            if (keystorePath != null) signingConfig = signingConfigs.getByName("molloy")
        }
        release { isMinifyEnabled = false }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    testImplementation("junit:junit:4.13.2")
}

// Jeder APK-Bau prüft vorher die Tests
tasks.matching { it.name == "assembleDebug" }.configureEach { dependsOn("testDebugUnitTest") }
