plugins {
    id("kred.verba.translations") version "1.0.0"
}

// Minimal example. In a real Android module the plugin auto-discovers project,
// locales and folder mapping from the Verba server (/manifest) using the token.
translations {
    // server defaults to https://verba.kred — override only for self-hosting/tests
    project = "demo-mobile"
    locales = listOf("ro", "ru", "en")
    localeDirs = mapOf(
        "ro" to "values-ro-rMD",
        "ru" to "values-ru-rMD",
        "en" to "values-en-rUS"
    )
    // READ token from env VERBA_TOKEN (or verbaToken in local.properties)
}
