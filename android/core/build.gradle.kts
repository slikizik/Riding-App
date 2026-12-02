// Code shared by the rider and driver apps: API client, live connection, sign-in screens,
// map, theme and formatting. Libraries are exposed with `api` so both apps get them.
plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "bw.ridingapp.core"
    compileSdk = 36
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin {
        compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
    }
    buildFeatures { compose = true }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { it.testLogging { events("passed", "skipped", "failed") } }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.12.01")
    api(composeBom)
    api("androidx.compose.ui:ui")
    api("androidx.compose.material3:material3")
    api("androidx.compose.material:material-icons-core:1.7.8")
    api("androidx.compose.ui:ui-tooling-preview")

    api("androidx.core:core-ktx:1.17.0")
    api("androidx.activity:activity-compose:1.11.0")
    api("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    api("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")

    api("com.google.android.gms:play-services-location:21.3.0")
    api("org.maplibre.gl:android-sdk:11.13.5")
    // Push notifications; switched on only when the app has a Firebase config (see android/README.md)
    api("com.google.firebase:firebase-messaging:24.1.2")
    api("androidx.lifecycle:lifecycle-process:2.9.4")

    api("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    api("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.10.2")
    api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    api("com.squareup.okhttp3:okhttp:4.12.0")
    api("com.squareup.retrofit2:retrofit:2.11.0")
    api("com.squareup.retrofit2:converter-kotlinx-serialization:2.11.0")
    api("io.socket:socket.io-client:2.1.2") {
        exclude(group = "org.json", module = "json") // Android ships org.json
    }

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
    testImplementation("org.json:json:20250517")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("androidx.test:core:1.7.0")
}
