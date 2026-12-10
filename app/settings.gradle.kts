// Maven Central rate-limits shared CI addresses with HTTP 429; Google's read-only mirror is tried first, Central stays as the fallback.
// (The URL is repeated because pluginManagement is evaluated before script-level values exist.)
pluginManagement { repositories { google(); maven("https://maven-central.storage-download.googleapis.com/maven2/"); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); maven("https://maven-central.storage-download.googleapis.com/maven2/"); mavenCentral() }
}
rootProject.name = "MotionSalt Upscaler"
include(":app", ":core", ":colabhost")
