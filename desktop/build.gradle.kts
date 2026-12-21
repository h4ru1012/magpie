import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Windows and Linux app. Videos come from the yt-dlp program, which it downloads on first use.
plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}

java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

dependencies {
    implementation(project(":core"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("org.json:json:20240303")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.11.0")
    // Linux ffmpeg builds come as .tar.xz.
    implementation("org.apache.commons:commons-compress:1.28.0")
    implementation("org.tukaani:xz:1.10")
}

compose.desktop {
    application {
        mainClass = "com.h4ru.magpie.desktop.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Deb)
            packageName = "Magpie"
            packageVersion = "0.3.0"
            // ASCII only: the MSI tables cannot hold Korean (WiX error 311).
            description = "Video downloader for X, YouTube and more"
            vendor = "h4ru"
            // https (jdk.crypto.ec), Korean console output (jdk.charsets), Compose (jdk.unsupported).
            modules("java.net.http", "java.naming", "jdk.crypto.ec", "jdk.charsets", "jdk.unsupported")
            windows {
                iconFile.set(project.file("icons/magpie.ico"))
                upgradeUuid = "7c0f3a52-5d0e-4b1e-9a57-3f6c1b8e2d41" // keep: lets a new version replace the old one
                perUserInstall = true
                menu = true
                shortcut = true
            }
            linux {
                iconFile.set(project.file("icons/magpie.png"))
                packageName = "magpie"
                menuGroup = "AudioVideo;Network"
                shortcut = true
            }
        }
    }
}
