import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.h4ru.magpie"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.h4ru.magpie"
        minSdk = 29
        targetSdk = 35
        versionCode = (property("magpie.code") as String).toInt()
        versionName = property("magpie.version") as String
    }

    val ks = rootProject.file("local.properties").takeIf { it.isFile }?.let { f ->
        val p = Properties(); f.reader().use { p.load(it) }; p.getProperty("magpie.keystore")
    }
    if (ks != null) {
        val p = Properties(); rootProject.file("local.properties").reader().use { p.load(it) }
        signingConfigs {
            create("release") {
                storeFile = rootProject.file(ks)
                storePassword = p.getProperty("magpie.storePassword")
                keyAlias = p.getProperty("magpie.keyAlias")
                keyPassword = p.getProperty("magpie.keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures { compose = true }

    // The screen parts both apps use. Each compiles them against its own Compose.
    sourceSets["main"].kotlin.directories.add("../ui/src")

    // yt-dlp's Python and ffmpeg are started as programs, so they must be real files on disk.
    packaging { jniLibs { useLegacyPackaging = true; keepDebugSymbols += "**/*.zip.so" } }

    // About 50 MB per CPU type: the phone gets arm64, the emulator x86_64.
    splits { abi { isEnable = true; reset(); include("arm64-v8a", "x86_64"); isUniversalApk = false } }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.webkit:webkit:1.14.0")
    implementation(project(":core"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("io.github.junkfood02.youtubedl-android:library:0.18.1")
    implementation("io.github.junkfood02.youtubedl-android:ffmpeg:0.18.1")
}
