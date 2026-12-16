plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.vish.dayplanner"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.vish.dayplanner"
        minSdk = 26
        targetSdk = 34
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "1.0"
    }
    // One fixed key for every build, so a new download installs over the old app.
    signingConfigs {
        getByName("debug") {
            storeFile = rootProject.file("signing/dayplanner.jks")
            storePassword = "dayplanner"
            keyAlias = "dayplanner"
            keyPassword = "dayplanner"
        }
    }
    buildTypes { release { isMinifyEnabled = false } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
