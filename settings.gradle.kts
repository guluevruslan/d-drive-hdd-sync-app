pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "photo-sync-android"

include("core")

if (System.getenv("ANDROID_HOME") != null && file("app").isDirectory) {
    include("app")
}
