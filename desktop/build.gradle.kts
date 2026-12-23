import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Windows and Linux app. Videos come from the yt-dlp program, which it downloads on first use.
plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}

java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    sourceSets["main"].kotlin.srcDir("../ui/src") // shared with app/
}

dependencies {
    implementation(project(":core"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("org.json:json:20240303")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.11.0")
    // Linux ffmpeg builds come as .tar.xz.
    implementation("org.apache.commons:commons-compress:1.28.0")
    implementation("org.tukaani:xz:1.10")
    testImplementation("junit:junit:4.13.2")
}

tasks.processResources { from(rootProject.file("extension")) { into("extension") } }

compose.desktop {
    application {
        mainClass = "com.h4ru.magpie.desktop.MainKt"
        nativeDistributions {
            // Only the app folder is used (createDistributable): installing is done by installer/.
            targetFormats(TargetFormat.AppImage)
            packageName = "Magpie"
            packageVersion = property("magpie.version") as String
            description = "Video downloader for X, YouTube and more"
            vendor = "h4ru"
            // https (jdk.crypto.ec), Korean console output (jdk.charsets), Compose (jdk.unsupported).
            modules("java.net.http", "java.naming", "jdk.crypto.ec", "jdk.charsets", "jdk.unsupported", "jdk.httpserver")
            windows {
                iconFile.set(project.file("icons/magpie.ico"))
            }
            linux {
                iconFile.set(project.file("icons/magpie.png"))
            }
        }
    }
}
