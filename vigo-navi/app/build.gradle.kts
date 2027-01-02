plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.molloy.navi"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.molloy.navi"
        minSdk = 26
        targetSdk = 35
        versionCode = 82
        versionName = "5.32"
    }
    buildFeatures {
        aidl = true
        buildConfig = true
    }

    // Fester Schlüssel aus dem GitHub-Secret SIGNING_KEYSTORE_B64 (der Workflow legt ihn als Datei ab).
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
    // Der scrcpy-Server liegt unverändert als Datei in den Assets
    androidResources { noCompress += "jar" }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    sourceSets["main"].java.srcDir("../fahrten")
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    testImplementation("junit:junit:4.13.2")
}

// Jeder Build prüft zuerst die Tests; schlägt einer fehl, entsteht keine APK.
tasks.matching { it.name == "assembleDebug" }.configureEach { dependsOn("testDebugUnitTest") }
