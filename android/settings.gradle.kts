pluginManagement {
    repositories { google(); mavenCentral(); maven("https://maven-central.storage-download.googleapis.com/maven2/"); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral(); maven("https://maven-central.storage-download.googleapis.com/maven2/") }  // the mirror: same artifacts, used when Central rate-limits
}
rootProject.name = "JStarsAndroidPort"
include(":app")
