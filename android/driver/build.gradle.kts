import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// Values from local.properties (not committed) win over gradle.properties
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun prop(name: String): String =
    localProps.getProperty(name) ?: (project.findProperty(name) as String?) ?: ""

// Firebase project values for this app, from google-services.json (in android/ or this folder).
// Without the file they're empty and push notifications stay off. See android/README.md.
@Suppress("UNCHECKED_CAST")
fun firebaseValues(packageName: String): Map<String, String> {
    val file = listOf(project.file("google-services.json"), rootProject.file("google-services.json")).firstOrNull { it.exists() }
        ?: return emptyMap()
    val json = groovy.json.JsonSlurper().parse(file) as Map<String, Any?>
    val info = json["project_info"] as? Map<String, Any?> ?: return emptyMap()
    val client = (json["client"] as? List<Map<String, Any?>>)?.firstOrNull { c ->
        val ci = c["client_info"] as? Map<String, Any?>
        (ci?.get("android_client_info") as? Map<String, Any?>)?.get("package_name") == packageName
    } ?: return emptyMap()
    val clientInfo = client["client_info"] as Map<String, Any?>
    val apiKey = (client["api_key"] as? List<Map<String, Any?>>)?.firstOrNull()?.get("current_key") as? String ?: ""
    return mapOf(
        "FIREBASE_APP_ID" to (clientInfo["mobilesdk_app_id"] as? String ?: ""),
        "FIREBASE_API_KEY" to apiKey,
        "FIREBASE_PROJECT_ID" to (info["project_id"] as? String ?: ""),
        "FIREBASE_SENDER_ID" to (info["project_number"] as? String ?: ""),
    )
}

android {
    namespace = "bw.ridingapp.driver"
    compileSdk = 36

    defaultConfig {
        applicationId = "bw.ridingapp.driver"
        minSdk = 26
        targetSdk = 36
        versionCode = 3
        versionName = "0.3.0"

        buildConfigField("String", "API_BASE_URL", "\"${prop("API_URL")}\"")
        // Free OpenStreetMap tiles; set MAP_STYLE_URL to another MapLibre style to change the look
        buildConfigField("String", "MAP_STYLE_URL", "\"${prop("MAP_STYLE_URL").ifBlank { "https://tiles.openfreemap.org/styles/liberty" }}\"")
        buildConfigField("String", "MAP_DARK_STYLE_URL", "\"${prop("MAP_DARK_STYLE_URL").ifBlank { "https://tiles.openfreemap.org/styles/dark" }}\"")

        val firebase = firebaseValues("bw.ridingapp.driver")
        listOf("FIREBASE_APP_ID", "FIREBASE_API_KEY", "FIREBASE_PROJECT_ID", "FIREBASE_SENDER_ID").forEach {
            buildConfigField("String", it, "\"${firebase[it] ?: ""}\"")
        }

        // Phones only (ARM); keeps the APK small
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    signingConfigs {
        // Shared test key so new builds install over old ones on testers' phones.
        // Not for the Play Store: use Play App Signing with a private upload key for that.
        create("testing") {
            storeFile = rootProject.file("keystore/testing.keystore")
            storePassword = "android"
            keyAlias = "testing"
            keyPassword = "android"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("testing")
            manifestPlaceholders["usesCleartextTraffic"] = "true"
        }
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("testing")
            // Allows http:// servers while we test on local networks; switch off once the API has HTTPS
            manifestPlaceholders["usesCleartextTraffic"] = "true"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin {
        compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    // Test helpers shared with the rider app (plays the other side against a real backend)
    sourceSets { getByName("test") { java.srcDir("../testing/src") } }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all { test ->
            // Integration tests read these to reach a running backend (see README)
            listOf("RIDER_IT_BASE_URL", "RIDER_IT_SMS_LOG", "RIDER_IT_ADMIN_PHONE", "SCREENSHOT_DIR", "APP_THEME").forEach { key ->
                System.getenv(key)?.let { test.environment(key, it) }
            }
            test.testLogging { events("passed", "skipped", "failed"); showStandardStreams = true }
        }
    }
}

dependencies {
    implementation(project(":core"))
    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.test:core:1.7.0")
    testImplementation(platform("androidx.compose:compose-bom:2025.12.01"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
    testImplementation("org.json:json:20250517") // org.json for socket.io on the JVM
}
