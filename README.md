# Verba Translations — Gradle Plugin

Gradle plugin that keeps your Android app's string resources in sync with a
[Verba](https://verba.kred) translation project — in both directions — as part of
your normal build.

- **fetch** (web → app): pull translations from Verba and (re)generate `strings.xml`
- **push** (app → web): read `strings.xml` and send keys **with values** back to Verba
- **syncKeys** (app → web): scan `R.string.*` usage in code and report new keys as drafts
- **auto-translate**: optionally let Verba's AI fill in missing locales after a push/sync
- **OTA runtime**: automatically adds the `kred.verba:translations-runtime` library so the
  app can update translations over-the-air with a single `VerbaOta.init(context)` call

Plugin ID: **`kred.verba.translations`** · latest version: **`1.0.0`**

## Installation

```kotlin
// build.gradle.kts (Android app or library module)
plugins {
    id("kred.verba.translations") version "1.0.0"
}
```

The plugin auto-discovers the project slug, locales and folder mapping from the Verba
server (`/manifest`) using your token, so the minimal configuration is small:

```kotlin
translations {
    project = "your-project-slug"        // optional — inferred from /manifest if omitted
    locales = listOf("ro", "ru", "en")   // optional — inferred from /manifest if omitted
    baseLocale = "en"                    // base locale goes to values/, others to values-<locale>
}
```

## Tokens

Never commit tokens. The plugin resolves them, in order, from configuration → environment
→ Gradle property → `local.properties` (gitignored, per project):

| Purpose | Config field | Environment | Gradle / local.properties |
|--------|--------------|-------------|----------------------------|
| READ (fetch) | `readToken` / `token` | `VERBA_TOKEN` | `verbaToken` |
| WRITE (push / syncKeys) | `writeToken` | `VERBA_WRITE_TOKEN` | `verbaWriteToken` |

```properties
# local.properties (do NOT commit)
verbaToken=verba_read_xxx
verbaWriteToken=verba_write_xxx
```

## Tasks

All tasks are in the `verba` group.

| Task | Direction | What it does |
|------|-----------|--------------|
| `fetchTranslations` | web → app | Downloads each locale's bundle (`android-xml`) and writes `strings.xml` into the matching `values*/` folders. Also writes `assets/verba_config.json` for the OTA runtime. |
| `pushTranslations` | app → web | Parses local `strings.xml` (including `<plurals>`) and pushes keys **with values** to Verba, then triggers auto-translate for missing locales. |
| `syncKeys` | app → web | Scans `.kt` / `.java` / `.xml` sources for `R.string.<id>` and reports newly-used keys to Verba as drafts (optionally triggers auto-translate). |

At build time the plugin wires `push` then `fetch` into `preBuild`, so a normal build keeps
web and app in sync. Deletions are **not** resurrected — Verba keeps tombstones for removed keys.

## Configuration reference

The `translations { }` extension:

| Option | Default | Description |
|--------|---------|-------------|
| `server` | `https://verba.kred` | Verba server. Override only for self-hosting / testing. |
| `runtimeServer` | `null` | Override the server written into the OTA runtime asset (rare; e.g. a local emulator). `null` = `server`. |
| `project` | `""` | Project slug. Inferred from `/manifest` when blank. |
| `readToken` / `token` | `null` | READ key (see [Tokens](#tokens)). |
| `writeToken` | `null` | WRITE key (see [Tokens](#tokens)). |
| `locales` | `[]` | Locales to sync. Inferred from `/manifest` when empty. |
| `baseLocale` | `null` | Locale that maps to `values/` (others to `values-<locale>`). |
| `localeDirs` | `{}` | Explicit locale → Android res folder map, e.g. `"ro" to "values-ro-rMD"`. |
| `resDir` | `src/main/res` | Resource directory. |
| `failSoft` | `true` | On network/error, keep the existing file and warn instead of failing the build. |
| `autoTranslate` | `false` | After `syncKeys`, ask Verba's AI to fill in missing locales. |

## Over-the-air runtime

When applied to an Android module, the plugin adds `kred.verba:translations-runtime:1.0.0`
automatically (`api` for `com.android.library`, `implementation` for `com.android.application`).
Initialize it once in your `Application`:

```kotlin
VerbaOta.init(context)
```

The runtime reads `assets/verba_config.json` (written by `fetchTranslations`) and applies
OTA translation updates without an app release.

## Example

See [`example/`](example/) for a runnable configuration that applies the plugin via an
included build.

## License

[MIT](LICENSE)
