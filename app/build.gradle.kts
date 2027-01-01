import java.net.URI

plugins {
    id("com.android.application")
}

android {
    namespace = "dev.handar"
    compileSdk = 37

    defaultConfig {
        applicationId = "dev.handar"
        minSdk = 30
        targetSdk = 36
        versionCode = 1
        versionName = "0.1-stage1"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    // A fixed, debug-only key, so each CI build installs over the previous one.
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    val cameraX = "1.7.0"
    implementation("androidx.activity:activity:1.13.0")
    implementation("androidx.camera:camera-core:$cameraX")
    implementation("androidx.camera:camera-camera2:$cameraX")
    implementation("androidx.camera:camera-lifecycle:$cameraX")
    implementation("com.google.mediapipe:tasks-vision:1.5.0")
    // MediaPipe brings Guava at runtime; declaring it keeps ListenableFuture visible to CameraX code.
    implementation("com.google.guava:guava:33.8.0-android")
}

// Fetch the hand model before the first build. It is not committed to git.
val handModel = layout.projectDirectory.file("src/main/assets/hand_landmarker.task").asFile

val downloadHandModel = tasks.register("downloadHandModel") {
    val target = handModel
    doLast {
        if (!target.exists()) {
            target.parentFile.mkdirs()
            val part = target.resolveSibling(target.name + ".part")
            URI("https://storage.googleapis.com/mediapipe-models/hand_landmarker/hand_landmarker/float16/1/hand_landmarker.task")
                .toURL().openStream().use { input -> part.outputStream().use { input.copyTo(it) } }
            check(part.renameTo(target)) { "Could not save the hand model" }
        }
    }
}

tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(downloadHandModel) }
