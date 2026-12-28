pluginManagement {
    repositories { mavenCentral(); gradlePluginPortal() }
    plugins { kotlin("multiplatform") version "2.2.21" }
}
dependencyResolutionManagement { repositories { mavenCentral() } }

rootProject.name = "pinleaf"
apply(from = "gradle/marki.settings.gradle.kts")
includeBuild("core")
