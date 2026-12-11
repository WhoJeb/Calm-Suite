plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
}

android {
    namespace = "app.calm.notes"
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "app.calm.notes"
        minSdk = 34
        targetSdk = 36
        versionCode = 3
        versionName = "0.2.0"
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
        // Robolectric (the Room store test and the screen renders) needs the merged resources.
        unitTests.isIncludeAndroidResources = true
        unitTests.all { test ->
            // The shared vectors live next to this project: Calm Notes/shared/test-vectors
            test.systemProperty("calm.vectors", rootProject.file("../shared/test-vectors").absolutePath)
            // Screen renders (ScreenshotTest) are written here, next to the README.
            test.systemProperty("calm.shots", rootProject.file("docs").absolutePath)
            test.maxHeapSize = "2g"
        }
    }
    packaging {
        resources.excludes += setOf("META-INF/{AL2.0,LGPL2.1}", "META-INF/LICENSE*", "META-INF/NOTICE*")
    }
}

kotlin {
    jvmToolchain(17)
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

/*
 * The editor is NOT written twice: the page screen hosts the shared editor package
 * (`Calm Notes/editor`, built with `npm run build`) in a WebView. This task copies its
 * WebView bundle into the APK's assets under `editor/`, next to our own
 * `assets/editor/index.html`. It runs on every build, so a rebuilt editor is picked up
 * without copying files by hand, and the copies never get checked in.
 */
abstract class CopyEditorBundle : DefaultTask() {
    @get:InputFiles
    abstract val bundle: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun copy() {
        val out = outputDir.get().asFile.resolve("editor")
        out.deleteRecursively()
        out.mkdirs()
        for (f in bundle.files) {
            if (!f.exists()) {
                throw GradleException("Missing ${f.path}: build the editor first (cd \"Calm Notes/editor\" && npm install && npm run build)")
            }
            f.copyTo(out.resolve(f.name), overwrite = true)
        }
    }
}

val editorDist = rootProject.file("../editor/dist")
val copyEditorBundle = tasks.register<CopyEditorBundle>("copyEditorBundle") {
    bundle.from(
        editorDist.resolve("editor-webview.js"),
        editorDist.resolve("editor-webview.css"),
        editorDist.resolve("editor-mermaid.js"),
    )
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(copyEditorBundle, CopyEditorBundle::outputDir)
    }
}

dependencies {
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
    implementation("androidx.lifecycle:lifecycle-process:2.9.4")
    implementation("androidx.core:core-ktx:1.17.0")
    // WebViewAssetLoader: serves the editor bundle and cached images over https://appassets.androidplatform.net
    implementation("androidx.webkit:webkit:1.14.0")

    implementation("androidx.room:room-runtime:2.7.2")
    implementation("androidx.room:room-ktx:2.7.2")
    ksp("androidx.room:room-compiler:2.7.2")

    implementation("androidx.work:work-runtime-ktx:2.10.5")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    testImplementation("junit:junit:4.13.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
    // Robolectric: runs the real Room database and Compose screens on the JVM (no emulator).
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation(composeBom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
