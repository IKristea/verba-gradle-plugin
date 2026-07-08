plugins {
    `kotlin-dsl`                                   // suport Kotlin + java-gradle-plugin
    id("com.gradle.plugin-publish") version "1.3.0"   // publish pe Gradle Plugin Portal
}

group = "kred.verba"       // = verba.kred inversat (namespace verificat pe Plugin Portal via același domeniu)
version = "1.0.0"

repositories { mavenCentral() }

// metadata comună (Plugin Portal le cere)
gradlePlugin {
    website.set("https://github.com/IKristea/verba-gradle-plugin")
    vcsUrl.set("https://github.com/IKristea/verba-gradle-plugin.git")

    plugins {
        create("verba") {
            id = "kred.verba.translations"
            implementationClass = "io.verba.translations.VerbaPlugin"
            displayName = "Verba Translations"
            description = "Sync bidirecțional de traduceri cu Verba: fetch (web→app) + push (app→web) legate de build, " +
                "auto-translate AI și auto-adăugarea librăriei runtime OTA (io.verba:translations-runtime)."
            tags.set(listOf("i18n", "localization", "translations", "android", "verba"))
        }
    }
}
