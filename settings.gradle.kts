pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        // Google's public mirror of Maven Central, used only for Robolectric's ~150 MB Android SDK jar.
        // Maven Central answered HTTP 429 (Too Many Requests) for it from CI on 2026-12-12.
        maven("https://maven-central.storage-download.googleapis.com/maven2/") {
            content { includeModule("org.robolectric", "android-all-instrumented") }
        }
        mavenCentral()
        maven("https://download.linphone.org/maven_repository") { content { includeGroup("org.linphone") } }
    }
}
rootProject.name = "VictorSMS"
include(":app")
include(":mail-core")
include(":comms-core")
