plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

android {
    namespace = "app.calm.maps"
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "app.calm.maps"
        minSdk = 34
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"

        // On-phone Valhalla (native/valhalla/build.sh) is built for 64-bit ARM only, the Pixel's; leaving the other
        // ABIs out also keeps MapLibre's native libraries for them out of the APK.
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    // Voice search's JNI layer over Vosk (native/vosk). AGP's default NDK, named so the build doesn't guess.
    ndkVersion = "27.0.12077973"
    externalNativeBuild {
        cmake {
            path = file("../native/vosk/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
    packaging {
        resources.excludes += setOf("META-INF/{AL2.0,LGPL2.1}", "META-INF/LICENSE*", "META-INF/NOTICE*")
    }
}

kotlin {
    jvmToolchain(17)
}

// Room writes each schema version here, so later versions can be migrated and checked (ADR 0004 decision 7).
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(project(":core"))

    val composeBom = platform("androidx.compose:compose-bom:2025.10.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
    implementation("androidx.core:core-ktx:1.17.0")

    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    // The map: MapLibre Native (OpenGL ES). Turn-by-turn (Ferrostar) comes later.
    implementation("org.maplibre.gl:android-sdk:13.8.0")

    // The once-a-day check for new camera lists (ADR 0008 point 2).
    implementation("androidx.work:work-runtime-ktx:2.11.2")

    // The app's own data: saved places, lists, Home and Work, recents, aliases (ADR 0004 decision 7).
    val room = "2.7.2"
    implementation("androidx.room:room-runtime:$room")
    implementation("androidx.room:room-ktx:$room")
    ksp("androidx.room:room-compiler:$room")

    // Voice search where the phone has no speech recogniser (GrapheneOS): Vosk (Apache-2.0), offline. Only its
    // prebuilt libvosk.so is used, through native/vosk's JNI; its JNA-based Java classes (and JNA) are left out.
    implementation("com.alphacephei:vosk-android:0.3.75") { isTransitive = false }

    testImplementation("junit:junit:4.13.2")
    // The search index's SQL on the JVM: a real SQLite with FTS4, like Android's (ADR 0006 decision 8).
    testImplementation("org.xerial:sqlite-jdbc:3.41.2.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
}
