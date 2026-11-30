import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.lorris.mediacontrol"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.lorris.mediacontrol"
        minSdk = 34
        targetSdk = 36
        versionCode = 6
        versionName = "0.6"
    }

    signingConfigs {
        getByName("debug") {
            // On GitHub Actions, a debug key kept from one build to the next (see the workflow),
            // so each new APK installs over the previous one.
            val ciKeystore = System.getenv("MC_DEBUG_KEYSTORE")?.let { file(it) }
            if (ciKeystore != null && ciKeystore.exists()) {
                storeFile = ciKeystore
                storePassword = "android"
                keyAlias = "androiddebugkey"
                keyPassword = "android"
            }
        }
    }

    buildTypes {
        release {
            // R8 stays off: Shizuku's newProcess is called by reflection.
            isMinifyEnabled = false
            // Personal sideloaded app: the debug key is enough, so the release APK installs as is.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    // Shizuku client: lets the app run a few `am` / `cmd` commands with ADB rights.
    val shizuku = "13.1.5"
    implementation("dev.rikka.shizuku:api:$shizuku")
    implementation("dev.rikka.shizuku:provider:$shizuku")
}
