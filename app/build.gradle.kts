import java.io.File
import java.util.Properties

plugins {
    id("com.android.application")
}

// Release signing lives OUTSIDE the repo: ~/workspace/airink-signing/signing.properties
// (storeFile, storePassword, keyAlias, keyPassword). Never commit a keystore.
val signingPropsFile = File(System.getenv("HOME") ?: System.getProperty("user.home"), "workspace/airink-signing/signing.properties")
val signingProps = Properties().apply {
    if (signingPropsFile.exists()) signingPropsFile.inputStream().use { load(it) }
}

android {
    namespace = "com.abdullahsherify.airink"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.abdullahsherify.airink"
        minSdk = 26
        targetSdk = 34
        versionCode = 104
        versionName = "1.0.4"
        ndk { abiFilters += setOf("arm64-v8a", "armeabi-v7a") }
    }

    signingConfigs {
        if (signingPropsFile.exists()) {
            create("release") {
                storeFile = file(signingProps.getProperty("storeFile"))
                storePassword = signingProps.getProperty("storePassword")
                keyAlias = signingProps.getProperty("keyAlias")
                keyPassword = signingProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            // R8 obfuscation renamed the caller class (tc), breaking
            // MediaPipe Graph static init stack-walking:
            // "IllegalStateException: no caller found on the stack for: tc".
            // Keep names unobfuscated; do not re-enable without
            // -keepnames for app + MediaPipe caller classes.
            isMinifyEnabled = false
            isShrinkResources = false
            vcsInfo.include = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (signingPropsFile.exists()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        debug {
            isMinifyEnabled = false
        }
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = true
    }

    // MediaPipe loads the .task bundle via mmap; AAPT compression breaks it.
    androidResources {
        noCompress += listOf("task", "tflite")
    }

    packaging {
        // Extract .so to filesystem: loading MediaPipe JNI straight from the
        // APK failed in Graph's static initializer on the target phone.
        jniLibs {
            useLegacyPackaging = true
        }
        resources {
            excludes += setOf(
                "META-INF/DEPENDENCIES",
                "META-INF/LICENSE",
                "META-INF/LICENSE.txt",
                "META-INF/NOTICE",
                "META-INF/NOTICE.txt",
                "META-INF/*.kotlin_module"
            )
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-ktx:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")

    val cameraX = "1.4.1"
    implementation("androidx.camera:camera-core:$cameraX")
    implementation("androidx.camera:camera-camera2:$cameraX")
    implementation("androidx.camera:camera-lifecycle:$cameraX")
    implementation("androidx.camera:camera-view:$cameraX")

    // Real on-device hand tracking (21 landmarks), model bundled in assets.
    implementation("com.google.mediapipe:tasks-vision:0.10.14")
}

// Kotlin-only module: javac has nothing to compile, and its worker daemon
// cannot connect on the maintainer's build machine.
tasks.matching { it.name == "compileReleaseJavaWithJavac" || it.name == "compileDebugJavaWithJavac" }
    .configureEach { enabled = false }
