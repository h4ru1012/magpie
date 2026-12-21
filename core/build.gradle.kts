// Plain Kotlin shared by the Android app and the desktop app (both run on a JVM).
plugins {
    id("org.jetbrains.kotlin.jvm")
}

// Built with the JDK on this PC, run on Java 17 and later (Android reads 17 too).
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

dependencies {
    // Android has org.json built in; the desktop app adds the jar itself.
    compileOnly("org.json:json:20240303")
    testImplementation("org.json:json:20240303")
    testImplementation("junit:junit:4.13.2")
}

// The license travels inside every build.
tasks.processResources {
    from(rootProject.file("LICENSE")) { into("licenses"); rename { "Magpie-GPL-3.0.txt" } }
}
