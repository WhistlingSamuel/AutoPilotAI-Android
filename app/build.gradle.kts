import org.jetbrains.kotlin.gradle.dsl.JvmTarget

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
        versionCode = 10
        versionName = "1.0.0-survey"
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
    // Bundled Latin OCR model: runs locally without a runtime model download.
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.18.0")
}