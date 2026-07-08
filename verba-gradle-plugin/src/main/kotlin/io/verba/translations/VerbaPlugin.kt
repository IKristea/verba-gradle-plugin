package io.verba.translations

import org.gradle.api.DefaultTask
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.Task
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/**
 * Config-ul consumatorului:
 *   translations {
 *       server  = "https://verba.internal"
 *       project = "demo-mobile"
 *       locales = listOf("en","ro","ru")
 *       baseLocale = "en"           // en -> values/ (restul values-<locale>)
 *       // token din config sau env VERBA_TOKEN
 *   }
 */
abstract class VerbaExtension {
    var server: String = "https://verba.kred"      // serverul Verba (hardcodat). Nu trebuie configurat; overridabil doar pt. self-host/test
    var runtimeServer: String? = null              // override server pt. OTA runtime în asset (rar; ex. emulator local). Null = server
    var project: String = ""                 // opțional: se ia din /manifest (token-ul identifică proiectul)
    var readToken: String? = null            // cheia READ (sau env VERBA_TOKEN)
    var token: String? = null                // alias pentru readToken
    var locales: List<String> = emptyList()  // opțional: se iau din /manifest
    var baseLocale: String? = null
    var localeDirs: Map<String, String> = emptyMap()   // ex. "ro" -> "values-ro-rMD" (mapare limbă→folder Android)
    var resDir: String = "src/main/res"
    var failSoft: Boolean = true      // offline / eroare -> păstrează fișierul existent, nu bloca build-ul
    var writeToken: String? = null    // token 'write' pentru syncKeys (sau env VERBA_WRITE_TOKEN)
    var autoTranslate: Boolean = false // după syncKeys, cere agentului să completeze limbile lipsă (AI)
}

@DisableCachingByDefault(because = "face IO de rețea (fetch din Verba)")
open class FetchTranslationsTask : DefaultTask() {
    init {
        group = "verba"
        description = "Aduce traducerile din Verba și regenerează strings.xml"
    }

    @TaskAction
    fun run() {
        val ext = project.extensions.getByType(VerbaExtension::class.java)
        // cheia READ, în ordine: config -> env VERBA_TOKEN -> gradle property -> local.properties (per proiect, gitignored)
        val token = ext.readToken ?: ext.token
            ?: System.getenv("VERBA_TOKEN")
            ?: project.findProperty("verbaToken")?.toString()
            ?: localProperty(project, "verbaToken")
        require(ext.server.isNotBlank()) { "verba: 'server' lipsește" }
        require(!token.isNullOrBlank()) {
            "verba: cheie READ lipsește — pune 'verbaToken=...' în local.properties (per proiect, gitignored), ori env VERBA_TOKEN"
        }

        // proiect, limbi, limbă default și mapare foldere vin din server (/manifest); config client minim
        val man = fetchManifest(ext.server, token!!)
        val slug = ext.project.ifBlank { man?.slug ?: "" }
        val locales = ext.locales.ifEmpty { man?.locales ?: emptyList() }
        val defaultLocale = ext.baseLocale ?: man?.defaultLocale
        val localeDirs = if (ext.localeDirs.isNotEmpty()) ext.localeDirs else (man?.androidDirs ?: emptyMap())
        require(slug.isNotBlank()) { "verba: proiectul nu s-a putut determina (config 'project' sau /manifest)" }
        require(locales.isNotEmpty()) { "verba: limbile nu s-au putut determina (config 'locales' sau /manifest)" }

        // scrie config-ul pt. OTA runtime într-un asset (VerbaOta.init(context) îl citește) — app nu mai configurează nimic
        runCatching {
            val cfg = groovy.json.JsonOutput.toJson(
                mapOf("server" to (ext.runtimeServer ?: ext.server), "project" to slug, "token" to token, "locales" to locales))
            val assetFile = File(File(project.projectDir, ext.resDir).parentFile, "assets/verba_config.json")
            assetFile.parentFile.mkdirs()
            assetFile.writeText(cfg)
        }

        for (locale in locales) {
            // o limbă poate merge în mai multe foldere: default -> values/, plus maparea din Verba
            val dirs = buildList {
                if (locale == defaultLocale) add("values")
                localeDirs[locale]?.let { add(it) }
                if (isEmpty()) add("values-$locale")
            }
            try {
                val url = URI("${ext.server}/projects/$slug/bundle?locale=$locale&format=android-xml").toURL()
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    setRequestProperty("Authorization", "Bearer $token")
                    connectTimeout = 10_000
                    readTimeout = 10_000
                }
                when (val code = conn.responseCode) {
                    200 -> {
                        val body = conn.inputStream.bufferedReader().readText()
                        for (dir in dirs) {
                            val outFile = File(project.projectDir, "${ext.resDir}/$dir/strings.xml")
                            outFile.parentFile.mkdirs()
                            outFile.writeText(body)
                        }
                        logger.lifecycle("verba: [$locale] actualizat -> ${dirs.joinToString(", ")}")
                    }
                    else -> failOrWarn(ext, "verba: [$locale] HTTP $code")
                }
            } catch (e: Exception) {
                failOrWarn(ext, "verba: [$locale] eroare rețea: ${e.message} (păstrez fișierul existent)")
            }
        }
    }

    private data class Manifest(
        val slug: String, val locales: List<String>,
        val defaultLocale: String?, val androidDirs: Map<String, String>
    )

    /** GET /manifest folosind tokenul de proiect. */
    private fun fetchManifest(server: String, token: String): Manifest? {
        return try {
            val conn = (URI("$server/manifest").toURL().openConnection() as HttpURLConnection).apply {
                setRequestProperty("Authorization", "Bearer $token")
                connectTimeout = 10_000; readTimeout = 10_000
            }
            if (conn.responseCode != 200) return null
            val body = conn.inputStream.bufferedReader().readText()
            @Suppress("UNCHECKED_CAST")
            val m = groovy.json.JsonSlurper().parseText(body) as Map<String, Any?>
            val dirsRaw = (m["androidDirs"] as? Map<*, *>) ?: emptyMap<Any, Any>()
            Manifest(
                slug = m["slug"] as String,
                locales = (m["locales"] as List<*>).map { it.toString() },
                defaultLocale = m["defaultLocale"] as String?,
                androidDirs = dirsRaw.entries.associate { it.key.toString() to it.value.toString() }
            )
        } catch (e: Exception) {
            logger.warn("verba: nu am putut citi /manifest: ${e.message}")
            null
        }
    }

    /** Citește o cheie din local.properties (per proiect, gitignored). */
    private fun localProperty(project: Project, key: String): String? {
        val f = File(project.rootDir, "local.properties")
        if (!f.exists()) return null
        return try {
            java.util.Properties().apply { f.inputStream().use { load(it) } }.getProperty(key)
        } catch (e: Exception) { null }
    }

    private fun failOrWarn(ext: VerbaExtension, msg: String) {
        if (ext.failSoft) logger.warn(msg) else throw RuntimeException(msg)
    }
}

private data class VMan(val slug: String, val locales: List<String>, val defaultLocale: String?, val dirs: Map<String, String>)

/** app -> web CU valori: citește strings.xml și trimite cheile+valorile la Verba (completează ce lipsește). */
@DisableCachingByDefault(because = "face IO de rețea (push în Verba + translate)")
open class PushTranslationsTask : DefaultTask() {
    init {
        group = "verba"
        description = "Trimite strings.xml -> Verba (app -> web, cu valori)"
    }

    @TaskAction
    fun run() {
        val ext = project.extensions.getByType(VerbaExtension::class.java)
        val token = ext.writeToken
            ?: System.getenv("VERBA_WRITE_TOKEN")
            ?: project.findProperty("verbaWriteToken")?.toString()
            ?: localProp("verbaWriteToken")
        require(ext.server.isNotBlank()) { "verba: 'server' lipsește" }
        if (token.isNullOrBlank()) {
            if (ext.failSoft) { logger.info("verba: push sărit (fără cheie WRITE)"); return }
            throw RuntimeException("verba: cheie WRITE lipsește (verbaWriteToken în local.properties / env VERBA_WRITE_TOKEN)")
        }
        val man = fetchMan(ext.server, token)
        val slug = ext.project.ifBlank { man?.slug ?: "" }
        val locales = ext.locales.ifEmpty { man?.locales ?: emptyList() }
        val defaultLocale = ext.baseLocale ?: man?.defaultLocale
        val localeDirs = if (ext.localeDirs.isNotEmpty()) ext.localeDirs else (man?.dirs ?: emptyMap())
        if (slug.isBlank() || locales.isEmpty()) { logger.warn("verba: push - proiect/limbi indisponibile"); return }

        for (locale in locales) {
            // citește TOATE folderele limbii (values/ default + values-<regiune>), ca să prindă cheia oriunde ai pus-o
            val dirs = buildList {
                if (locale == defaultLocale) add("values")
                localeDirs[locale]?.let { add(it) }
                if (isEmpty()) add("values-$locale")
            }
            val values = LinkedHashMap<String, String>()
            for (dir in dirs) {
                val file = File(project.projectDir, "${ext.resDir}/$dir/strings.xml")
                if (file.exists()) values.putAll(parseStrings(file))
            }
            if (values.isEmpty()) continue
            try {
                val body = groovy.json.JsonOutput.toJson(mapOf("locale" to locale, "values" to values))
                val conn = (URI("${ext.server}/projects/$slug/push").toURL().openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"; doOutput = true
                    setRequestProperty("Authorization", "Bearer $token")
                    setRequestProperty("Content-Type", "application/json")
                    connectTimeout = 10_000; readTimeout = 30_000
                }
                conn.outputStream.use { it.write(body.toByteArray()) }
                val code = conn.responseCode
                val resp = (if (code in 200..299) conn.inputStream else conn.errorStream).bufferedReader().readText()
                if (code in 200..299) logger.lifecycle("verba: push [$locale] -> $resp")
                else logger.warn("verba: push [$locale] HTTP $code -> $resp")
            } catch (e: Exception) { logger.warn("verba: push [$locale] eroare: ${e.message}") }
        }

        // după push, agentul completează automat limbile lipsă (AI)
        try {
            val conn = (URI("${ext.server}/projects/$slug/translate").toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Authorization", "Bearer $token")
                connectTimeout = 10_000; readTimeout = 120_000
            }
            val code = conn.responseCode
            val resp = (if (code in 200..299) conn.inputStream else conn.errorStream).bufferedReader().readText()
            if (code in 200..299) logger.lifecycle("verba: auto-translate -> $resp")
            else logger.warn("verba: auto-translate HTTP $code -> $resp")
        } catch (e: Exception) { logger.warn("verba: auto-translate eroare: ${e.message}") }
    }

    private fun parseStrings(file: File): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val strings = doc.getElementsByTagName("string")
        for (i in 0 until strings.length) {
            val el = strings.item(i) as Element
            val name = el.getAttribute("name")
            if (name.isNotBlank()) out[name] = el.textContent
        }
        val plurals = doc.getElementsByTagName("plurals")
        for (i in 0 until plurals.length) {
            val pl = plurals.item(i) as Element
            val items = pl.getElementsByTagName("item")
            for (j in 0 until items.length) {
                val it = items.item(j) as Element
                out["${pl.getAttribute("name")}__${it.getAttribute("quantity")}"] = it.textContent
            }
        }
        return out
    }

    private fun fetchMan(server: String, token: String): VMan? = try {
        val conn = (URI("$server/manifest").toURL().openConnection() as HttpURLConnection).apply {
            setRequestProperty("Authorization", "Bearer $token"); connectTimeout = 10_000; readTimeout = 10_000
        }
        if (conn.responseCode != 200) null else {
            @Suppress("UNCHECKED_CAST")
            val m = groovy.json.JsonSlurper().parseText(conn.inputStream.bufferedReader().readText()) as Map<String, Any?>
            val dirs = (m["androidDirs"] as? Map<*, *> ?: emptyMap<Any, Any>()).entries.associate { it.key.toString() to it.value.toString() }
            VMan(m["slug"] as String, (m["locales"] as List<*>).map { it.toString() }, m["defaultLocale"] as String?, dirs)
        }
    } catch (e: Exception) { null }

    private fun localProp(key: String): String? {
        val f = File(project.rootDir, "local.properties"); if (!f.exists()) return null
        return try { java.util.Properties().apply { f.inputStream().use { load(it) } }.getProperty(key) } catch (e: Exception) { null }
    }
}

/** app -> web: scanează R.string.<id> din cod și raportează cheile la Verba (creează cele lipsă ca draft). */
@DisableCachingByDefault(because = "scanează codul și face IO de rețea (sync chei)")
open class SyncKeysTask : DefaultTask() {
    init {
        group = "verba"
        description = "Scanează R.string.* din cod și trimite cheile noi la Verba (app -> web)"
    }

    @TaskAction
    fun run() {
        val ext = project.extensions.getByType(VerbaExtension::class.java)
        val token = ext.writeToken ?: System.getenv("VERBA_WRITE_TOKEN")
        require(ext.server.isNotBlank()) { "verba: 'server' lipsește" }
        require(ext.project.isNotBlank()) { "verba: 'project' lipsește" }
        require(!token.isNullOrBlank()) { "verba: writeToken lipsește (config sau env VERBA_WRITE_TOKEN)" }

        val regex = Regex("""R\.string\.([A-Za-z0-9_]+)""")
        val sourceExts = setOf("kt", "java", "xml")
        val found = LinkedHashMap<String, String>()   // key -> primul sourceRef
        project.projectDir.walkTopDown()
            .filter { it.isFile && it.extension in sourceExts && !it.path.contains("/build/") }
            .forEach { f ->
                f.readLines().forEachIndexed { i, line ->
                    regex.findAll(line).forEach { m ->
                        found.putIfAbsent(m.groupValues[1], "${f.relativeTo(project.projectDir)}:${i + 1}")
                    }
                }
            }
        if (found.isEmpty()) { logger.lifecycle("verba: nicio cheie R.string.* găsită"); return }

        val body = buildString {
            append("{\"keys\":[")
            append(found.entries.joinToString(",") { (k, ref) ->
                "{\"key\":\"$k\",\"sourceRef\":\"${ref.replace("\\", "/").replace("\"", "\\\"")}\"}"
            })
            append("]}")
        }
        try {
            val url = URI("${ext.server}/projects/${ext.project}/keys/sync").toURL()
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"; doOutput = true
                setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("Content-Type", "application/json")
                connectTimeout = 10_000; readTimeout = 10_000
            }
            conn.outputStream.use { it.write(body.toByteArray()) }
            val code = conn.responseCode
            val resp = (if (code in 200..299) conn.inputStream else conn.errorStream).bufferedReader().readText()
            if (code in 200..299) {
                logger.lifecycle("verba: sync (${found.size} chei scanate) -> $resp")
                if (ext.autoTranslate) triggerTranslate(ext, token)
            }
            else if (ext.failSoft) logger.warn("verba: sync HTTP $code -> $resp")
            else throw RuntimeException("verba: sync HTTP $code -> $resp")
        } catch (e: Exception) {
            if (ext.failSoft) logger.warn("verba: sync eroare: ${e.message}") else throw e
        }
    }

    /** După sync, cere agentului să completeze limbile lipsă (AI) — trigger automat din build. */
    private fun triggerTranslate(ext: VerbaExtension, token: String) {
        try {
            val url = URI("${ext.server}/projects/${ext.project}/translate").toURL()
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Authorization", "Bearer $token")
                connectTimeout = 10_000; readTimeout = 60_000
            }
            val code = conn.responseCode
            val resp = (if (code in 200..299) conn.inputStream else conn.errorStream).bufferedReader().readText()
            if (code in 200..299) logger.lifecycle("verba: auto-translate -> $resp")
            else logger.warn("verba: auto-translate HTTP $code -> $resp")
        } catch (e: Exception) {
            logger.warn("verba: auto-translate eroare: ${e.message}")
        }
    }
}

class VerbaPlugin : Plugin<Project> {
    override fun apply(project: Project) {
        project.extensions.create("translations", VerbaExtension::class.java)
        // adaugă automat librăria runtime (OTA) în modulele Android — app doar cheamă VerbaOta.init(context)
        val runtimeDep = "kred.verba:translations-runtime:1.0.0"
        // 'api' la librărie → expusă tranzitiv (ex. app care depinde de common:ui vede VerbaOta)
        project.plugins.withId("com.android.library") { project.dependencies.add("api", runtimeDep) }
        project.plugins.withId("com.android.application") { project.dependencies.add("implementation", runtimeDep) }
        val push = project.tasks.register("pushTranslations", PushTranslationsTask::class.java)
        val fetch = project.tasks.register("fetchTranslations", FetchTranslationsTask::class.java)
        project.tasks.register("syncKeys", SyncKeysTask::class.java)
        // La build: push (app->web, chei noi + valori; NU reînvie ștergerile — tombstones în Verba) apoi fetch (web->app).
        fetch.configure { mustRunAfter(push) }
        project.tasks.configureEach {
            if (name == "preBuild") { dependsOn(push); dependsOn(fetch) }
        }
    }
}
