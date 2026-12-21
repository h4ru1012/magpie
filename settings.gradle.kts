pluginManagement {
    // Gradle copies this into the test JVM's command line, where a stray quote in PATH breaks it.
    System.setProperty("java.library.path", System.getProperty("java.library.path").orEmpty().replace("\"", ""))

    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "magpie"
include(":core", ":app", ":desktop")
