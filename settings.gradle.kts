pluginManagement {
    // R8/D8 passend zu Kotlin 2.3. Die Version aus dem Android-Plugin 8.10 versteht dessen Metadaten
    // nicht und schrieb bei jedem Build über 2000 Warnungen samt Stacktrace ins Log.
    // Entfällt mit Android-Plugin 8.13.2 oder neuer.
    buildscript {
        repositories {
            google()
            mavenCentral()
            maven { url = uri("https://storage.googleapis.com/r8-releases/raw") }
        }
        dependencies { classpath("com.android.tools:r8:8.13.19") }
    }
    repositories {
        google { content { includeGroupByRegex("com\\.android.*"); includeGroupByRegex("com\\.google.*"); includeGroupByRegex("androidx.*") } }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
}
rootProject.name = "NutriSnap"
include(":app")
