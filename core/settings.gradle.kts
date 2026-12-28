pluginManagement {
    repositories { mavenCentral(); gradlePluginPortal() }
    plugins { kotlin("multiplatform") version "2.2.21" }
}
dependencyResolutionManagement { repositories { mavenCentral() } }
rootProject.name = "pinleaf-core"

// In a composite, the host supplies exactly one MarkI. Running the library alone is opt-in.
if (gradle.parent == null) {
    providers.gradleProperty("markiSource").orNull?.let { includeBuild(file(it)) }
}
