pluginManagement {
    includeBuild("../verba-gradle-plugin")   // plugin-ul din build alăturat, fără publish
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}
rootProject.name = "verba-example"
