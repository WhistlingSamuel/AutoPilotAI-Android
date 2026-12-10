plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.autopilotai.mobile"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.autopilotai.mobile"
        minSdk = 26
        targetSdk = 35
        versionCode = 9
        versionName = "0.9.0-survey"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.16.1")
}