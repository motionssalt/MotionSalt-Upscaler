// Maven Central rate-limits shared CI addresses with HTTP 429; Google's read-only mirror is tried first, Central stays as the fallback.
val centralMirror = "https://maven-central.storage-download.googleapis.com/maven2/"
pluginManagement { repositories { google(); maven(centralMirror); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); maven(centralMirror); mavenCentral() }
}
rootProject.name = "MotionSalt Upscaler"
include(":app", ":core")
