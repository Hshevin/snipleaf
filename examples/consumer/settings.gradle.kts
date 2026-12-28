pluginManagement {
    repositories { mavenCentral(); gradlePluginPortal() }
    plugins { kotlin("multiplatform") version "2.2.21" }
}
dependencyResolutionManagement { repositories { mavenCentral() } }
rootProject.name = "pinleaf-consumer"

includeBuild(file(providers.gradleProperty("markiSource").get()))
includeBuild(file(providers.gradleProperty("pinleafCore").orNull ?: "../../core"))
