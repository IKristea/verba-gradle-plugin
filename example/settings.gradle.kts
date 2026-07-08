pluginManagement {
    // This example resolves the plugin from the sibling source build so it stays in
    // sync with this repo. A real consumer drops this line and resolves it from the
    // Gradle Plugin Portal instead (gradlePluginPortal() below).
    includeBuild("../verba-gradle-plugin")
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}
rootProject.name = "verba-example"
