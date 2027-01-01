plugins {
    id("com.android.application") version "9.4.1"
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21"
}

android {
    namespace = "io.github.bookcaseballpen.vibecodingbuddy"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.bookcaseballpen.vibecodingbuddy"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"

        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    // libtinyasr.so and libtinyasr_jni.so come prebuilt from scripts/tinyasr_android_build.py into
    // src/main/jniLibs/arm64-v8a (git-ignored; already stripped, linked for 16 KiB pages). They are stored
    // uncompressed and page-aligned in the APK and loaded from there (no extraction on install).

    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.material3:material3:1.4.0")

    testImplementation("junit:junit:4.13.2")
    // The real org.json for JVM tests (android.jar's copy only has stubs that throw).
    testImplementation("org.json:json:20250517")
}
