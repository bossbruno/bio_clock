import java.net.URI
import java.security.MessageDigest

plugins {
    id("com.android.application")
    id("kotlin-android")
    // The Flutter Gradle Plugin must be applied after the Android and Kotlin Gradle plugins.
    id("dev.flutter.flutter-gradle-plugin")
}

android {
    namespace = "com.TheDen.bio_clock"
    compileSdk = flutter.compileSdkVersion
    ndkVersion = flutter.ndkVersion

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    kotlinOptions {
        jvmTarget = JavaVersion.VERSION_11.toString()
    }

    defaultConfig {
        // TODO: Specify your own unique Application ID (https://developer.android.com/studio/build/application-id.html).
        applicationId = "com.TheDen.bio_clock"
        // You can update the following values to match your application needs.
        // For more information, see: https://flutter.dev/to/review-gradle-config.
        minSdk = 24
        targetSdk = flutter.targetSdkVersion
        versionCode = flutter.versionCode
        versionName = flutter.versionName
    }

    testOptions { unitTests.isIncludeAndroidResources = true }

    buildTypes {
        release {
            // TODO: Add your own signing config for the release build.
            // Signing with the debug keys for now, so `flutter run --release` works.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
}

flutter {
    source = "../.."
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
    // 4.12 ships 16 KB-aligned OpenCV and libc++ for arm64-v8a/x86_64.
    implementation("org.opencv:opencv:4.12.0")
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
}

// Download at build time so the installed kiosk works entirely offline.
val modelAssets = layout.buildDirectory.dir("generated/faceAssets")
val fetchFaceModels = tasks.register("fetchFaceModels") {
    val files = mapOf(
        "face_detection_yunet/face_detection_yunet_2023mar.onnx" to
            "8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4",
        "face_recognition_sface/face_recognition_sface_2021dec.onnx" to
            "0ba9fbfa01b5270c96627c4ef784da859931e02f04419c829e83484087c34e79"
    )
    inputs.properties(files)
    outputs.dir(modelAssets)
    doLast {
        val dir = modelAssets.get().asFile.apply { mkdirs() }
        for ((path, expected) in files) {
            val target = dir.resolve(path.substringAfterLast('/'))
            fun hash(file: File) = MessageDigest.getInstance("SHA-256")
                .digest(file.readBytes()).joinToString("") { "%02x".format(it) }
            if (target.exists() && hash(target) == expected) continue
            val temp = File.createTempFile("model", ".tmp", dir)
            try {
                val url = URI("https://media.githubusercontent.com/media/opencv/opencv_zoo/main/models/$path").toURL()
                url.openStream().use { input -> temp.outputStream().use { input.copyTo(it) } }
                check(hash(temp) == expected) { "Unexpected model contents: $path" }
                temp.copyTo(target, overwrite = true)
            } finally { temp.delete() }
        }
    }
}
android.sourceSets["main"].assets.srcDir(modelAssets)
tasks.named("preBuild") { dependsOn(fetchFaceModels) }
